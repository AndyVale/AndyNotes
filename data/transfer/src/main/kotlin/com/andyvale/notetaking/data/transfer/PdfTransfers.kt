package com.andyvale.notetaking.data.transfer

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import com.andyvale.notetaking.core.contracts.*
import com.andyvale.notetaking.core.document.*
import com.andyvale.notetaking.engine.ink.prepareInkVectorOutlines
import com.andyvale.notetaking.engine.pdf.*
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

@Module @InstallIn(SingletonComponent::class)
abstract class PdfTransferModule {
    @Binds abstract fun assets(implementation:FilePdfAssetStore):AssetStore
    @Binds abstract fun transfer(implementation:AndroidPdfTransfer):PdfTransfer
    @Binds abstract fun pages(implementation:AndroidPdfTransfer):PdfPageProvider
}

@Singleton
class AndroidPdfTransfer @Inject constructor(
    @ApplicationContext private val context:Context,
    private val repository:DocumentRepository,
    private val assets:AssetStore,
) : PdfTransfer,PdfPageProvider {
    private val backend=PdfBackend(context)
    private val readMutex=Mutex()
    private val transfers=Mutex()
    private val recovery=Mutex()
    private var recovered=false
    private fun temporary(suffix:String)=File.createTempFile("pdf-",suffix,context.cacheDir)
    private fun selectedUri(token:String)=Uri.parse(token).also { require(it.scheme=="content") }
    private suspend fun recoverTemporaryFiles() = recovery.withLock {
        if(!recovered) withContext(Dispatchers.IO) {
            context.cacheDir.listFiles().orEmpty().filter { it.isFile && it.name.startsWith("pdf-") }
                .forEach { check(it.delete()) { "Interrupted PDF work could not be cleaned up." } }
            recovered=true
        }
    }

    override suspend fun importPdf(sourceToken:String,parentFolderId:String?,progress:(PdfProgress)->Unit):PdfImportOutcome = transfers.withLock {
        withContext(Dispatchers.IO) {
            recoverTemporaryFiles()
            val documentId=UUID.randomUUID().toString()
            var published=false
            val original=temporary(".pdf");val metadata=temporary(".metadata")
            try {
                progress(PdfProgress("Copying PDF into private storage…"))
                val source=selectedUri(sourceToken)
                val digest=MessageDigest.getInstance("SHA-256")
                context.contentResolver.openInputStream(source).use { input ->
                    checkNotNull(input)
                    FileOutputStream(original).use { output ->
                        val buffer=ByteArray(65536);var bytes=0L
                        while(true) {
                            currentCoroutineContext().ensureActive()
                            val count=input.read(buffer);if(count<0)break
                            bytes+=count;check(bytes<=64L*1024*1024) { "PDF exceeds the 64 MiB import limit." }
                            output.write(buffer,0,count);digest.update(buffer,0,count)
                        }
                        output.fd.sync()
                    }
                }
                progress(PdfProgress("Checking PDF pages…"))
                readMutex.withLock { operation(PdfOperation.INSPECT,original,metadata) }
                val values=numbers(metadata)
                check(values.isNotEmpty() && values.size%12==0)
                val reference=PdfAssetReference(documentId,UUID.randomUUID().toString(),digest.digest().hex())
                val now=System.currentTimeMillis()
                val title=context.contentResolver.query(source,arrayOf(OpenableColumns.DISPLAY_NAME),null,null,null)?.use { cursor ->
                    if(cursor.moveToFirst()) cursor.getString(0) else null
                }?.replace(Regex("(?i)\\.pdf$"),"")?.truncateLibraryName()?.let(::normalizeLibraryName) ?: "Imported PDF"
                val pages=values.asList().chunked(12).mapIndexed { index,v ->
                    val media=PdfBox(v[0],v[1],v[2],v[3]);val crop=PdfBox(v[4],v[5],v[6],v[7]);val unit=v[9]
                    val l=maxOf(media.left,crop.left);val b=maxOf(media.bottom,crop.bottom)
                    val r=minOf(media.right,crop.right);val t=minOf(media.top,crop.top)
                    val matrix=when(v[8].toInt()) {
                        90->PdfTransform(0.0,unit,unit,0.0,-b*unit,-l*unit)
                        180->PdfTransform(-unit,0.0,0.0,unit,r*unit,-b*unit)
                        270->PdfTransform(0.0,-unit,-unit,0.0,t*unit,r*unit)
                        else->PdfTransform(unit,0.0,0.0,-unit,-l*unit,t*unit)
                    }
                    NotePage(UUID.randomUUID().toString(),v[10].toFloat(),v[11].toFloat(),
                        PageBackground.Pdf(reference,index,PdfPageGeometry(media,crop,v[8].toInt(),unit,v[10],v[11],matrix)),
                        listOf(NoteLayer(UUID.randomUUID().toString(),emptyList())))
                }
                val document=NoteDocument(documentId,title,0,now,now,pages).requireValid()
                progress(PdfProgress("Saving the PDF note…",canCancel=false))
                original.inputStream().use { assets.putPdf(reference,it) }
                when(val result=repository.importDocument(document,parentFolderId)) {
                    is CreateDocumentOutcome.Created -> { published=true;PdfImportOutcome.Imported(result.documentId) }
                    is CreateDocumentOutcome.Failed -> PdfImportOutcome.Failed(result.message)
                }
            } catch(cancellation:CancellationException) { throw cancellation }
            catch(error:Exception) { PdfImportOutcome.Failed(friendly(error)) }
            finally {
                original.delete();metadata.delete()
                // Cancellation can arrive just after the atomic publication point.
                if(!published && repository.libraryState.value.documents.none { it.summary.id==documentId })
                    withContext(NonCancellable) { assets.deleteDocumentAssets(documentId) }
            }
        }
    }

    override suspend fun exportPdf(documentId:String,destinationToken:String,mode:PdfExportMode,progress:(PdfProgress)->Unit):PdfExportOutcome = transfers.withLock {
        withContext(Dispatchers.IO) {
            recoverTemporaryFiles()
            val request=temporary(".vectors");val result=temporary(".pdf");val validation=temporary(".metadata");val empty=temporary(".empty")
            val destination=try { selectedUri(destinationToken) } catch(_:Exception) { return@withContext PdfExportOutcome.Failed("Choose a PDF destination using the file picker.") }
            var captured:PdfExportSnapshot?=null
            var destinationStarted=false
            try {
                progress(PdfProgress("Waiting for the note to finish saving…"))
                captured=checkNotNull(repository.pdfExportSnapshot(documentId)) { "The note is unavailable." }
                val document=checkNotNull(captured).document
                val references=document.pages.mapNotNull { (it.background as? PageBackground.Pdf)?.asset }.distinct()
                check(references.size<=1) { "Multiple PDF sources are not supported yet." }
                // A descriptor lease remains valid if the note is deleted during export.
                val source=references.singleOrNull()?.let { checkNotNull(captured).assets.getValue(it) }
                try {
                    val hasText=document.pages.any { page -> page.background is PageBackground.XoppPaper || page.layers.any { layer -> layer.elements.any { it !is DocumentElement.InkStroke } } }
                    val composed=if(hasText)temporary(".text-overlay.pdf") else null
                    try {
                    if(composed!=null)withContext(Dispatchers.Default) { composed.outputStream().use { writeAppOverlay(context,document,it) } }
                    DataOutputStream(request.outputStream()).use { output ->
                        output.writeInt(if(hasText)0x50444634 else 0x50444633);output.writeInt(if(mode==PdfExportMode.VIEWING_PRINTING) 0 else 1);output.writeInt(document.pages.size)
                        document.pages.forEachIndexed { index,page ->
                            currentCoroutineContext().ensureActive()
                            progress(PdfProgress("Preparing page ${index+1} of ${document.pages.size}…",index.toFloat()/document.pages.size))
                            val background=page.background
                            output.writeInt((background as? PageBackground.Pdf)?.pageIndex ?: -1)
                            output.writeFloat(page.widthPoints);output.writeFloat(page.heightPoints)
                            output.writeInt(when(background) { is PageBackground.Ruled->1;is PageBackground.SquareGrid->2;else->0 })
                            output.writeFloat(when(background) { is PageBackground.Ruled->background.spacingPoints;is PageBackground.SquareGrid->background.spacingPoints;else->24f })
                            output.writeInt(when(background) { is PageBackground.Ruled->background.lineColorArgb.toInt();is PageBackground.SquareGrid->background.lineColorArgb.toInt();else->0xffd7dee8.toInt() })
                            if(hasText) { output.writeInt(if(page.background is PageBackground.XoppPaper || page.layers.any { it.elements.isNotEmpty() })1 else 0);return@forEachIndexed }
                            val shapes=withContext(Dispatchers.Default) {
                                prepareInkVectorOutlines(page.layers.flatMap { it.elements }.filterIsInstance<DocumentElement.InkStroke>())
                            }
                            output.writeInt(shapes.size)
                            shapes.forEach { shape ->
                                output.writeInt(shape.colorArgb);output.writeInt(shape.contours.size)
                                shape.contours.forEach { contour ->
                                    output.writeInt(contour.size);contour.forEach { output.writeFloat(it.x);output.writeFloat(it.y) }
                                }
                            }
                            check(request.length()<=8L*1024*1024) { "The vector export exceeds the current size limit." }
                        }
                    }
                    composed?.let { check(it.length()<=60L*1024*1024) { "The text overlay exceeds the supported size." }
                        java.io.FileOutputStream(request,true).use { raw -> DataOutputStream(raw).use { output ->
                            output.writeInt(it.length().toInt());it.inputStream().use { input -> input.copyTo(output) }
                        } }
                    }
                    progress(PdfProgress("Building PDF…",0.7f))
                    val input=source?.let { ParcelFileDescriptor.dup(it.fd) } ?: ParcelFileDescriptor.open(empty,ParcelFileDescriptor.MODE_READ_ONLY)
                    input.use { operation(PdfOperation.EXPORT,it,result,request) }
                    } finally { composed?.delete() }
                } finally { source?.close() }
                progress(PdfProgress("Verifying PDF…",0.85f))
                readMutex.withLock { operation(PdfOperation.INSPECT,result,validation) }
                check(numbers(validation).size==document.pages.size*12) { "Export verification failed." }
                currentCoroutineContext().ensureActive()
                progress(PdfProgress("Writing PDF to the selected destination…",0.95f))
                destinationStarted=true
                context.contentResolver.openOutputStream(destination,"wt").use { output ->
                    checkNotNull(output)
                    result.inputStream().use { input ->
                        val buffer=ByteArray(65536)
                        while(true) { currentCoroutineContext().ensureActive();val count=input.read(buffer);if(count<0)break;output.write(buffer,0,count) }
                    }
                    output.flush()
                }
                progress(PdfProgress("PDF exported",1f,canCancel=false))
                PdfExportOutcome.Exported
            } catch(cancellation:CancellationException) {
                if(destinationStarted) removePartial(destination)
                throw cancellation
            } catch(error:Exception) {
                val removed=!destinationStarted || removePartial(destination)
                PdfExportOutcome.Failed(friendly(error)+if(!removed) " The provider could not remove the incomplete destination; delete it manually." else "")
            } finally { captured?.close();request.delete();result.delete();validation.delete();empty.delete() }
        }
    }
    private fun removePartial(uri:Uri):Boolean = try { android.provider.DocumentsContract.deleteDocument(context.contentResolver,uri) } catch(_:Exception) { false }
    override suspend fun render(background:PageBackground.Pdf):Bitmap = readMutex.withLock {
        recoverTemporaryFiles()
        withContext(Dispatchers.IO) {
            val png=temporary(".png")
            try {
                assets.openPdf(background.asset).use { source ->
                    ParcelFileDescriptor.dup(source.fd).use {
                        val g=background.geometry;val scale=2048.0/maxOf(g.widthPoints,g.heightPoints)
                        operation(PdfOperation.RENDER,it,png,page=background.pageIndex,width=(g.widthPoints*scale).toInt().coerceAtLeast(1),height=(g.heightPoints*scale).toInt().coerceAtLeast(1))
                    }
                }
                checkNotNull(BitmapFactory.decodeFile(png.path))
            } finally { png.delete() }
        }
    }
    override suspend fun text(background:PageBackground.Pdf):PdfTextPage = readMutex.withLock {
        recoverTemporaryFiles()
        withContext(Dispatchers.IO) {
            val output=temporary(".text")
            try {
                assets.openPdf(background.asset).use { source -> ParcelFileDescriptor.dup(source.fd).use { operation(PdfOperation.TEXT,it,output,page=background.pageIndex) } }
                val values=numbers(output)
                check(values.size%5==0)
                PdfTextPage(values.asList().chunked(5).map { PdfGlyph(it[0].toInt(),it[1].toFloat(),it[2].toFloat(),it[3].toFloat(),it[4].toFloat()) })
            } finally { output.delete() }
        }
    }
    private suspend fun operation(op:PdfOperation,input:File,output:File,request:File?=null) =
        ParcelFileDescriptor.open(input,ParcelFileDescriptor.MODE_READ_ONLY).use { operation(op,it,output,request) }
    private suspend fun operation(op:PdfOperation,input:ParcelFileDescriptor,output:File,request:File?=null,page:Int=0,width:Int=1000,height:Int=1000) {
        ParcelFileDescriptor.open(output,ParcelFileDescriptor.MODE_READ_WRITE or ParcelFileDescriptor.MODE_TRUNCATE).use { dest ->
            request?.let { ParcelFileDescriptor.open(it,ParcelFileDescriptor.MODE_READ_ONLY) }.use { vectors ->
                val response=backend.run(op,input,dest,vectors,page,width,height)
                check(response.status=="OK") { response.status }
            }
        }
    }
    private fun numbers(file:File):DoubleArray=DataInputStream(file.inputStream()).use { stream ->
        val count=stream.readInt();check(count in 0..100000);DoubleArray(count) { stream.readDouble() }
    }
    private fun friendly(error:Exception)=when(error.message) {
        "ENCRYPTED"->"Password-protected or encrypted PDFs cannot be imported. Save an unencrypted copy first."
        "FORMS"->"Interactive PDF forms are not supported. Use a static PDF copy."
        "UNSUPPORTED"->"This PDF contains unsupported interactive or document-level features. Use a static PDF copy."
        "LIMIT"->"This PDF exceeds the current page, size, or text limits."
        "INVALID"->"The PDF is damaged or invalid."
        else->"The PDF operation failed. Check the file, destination and available storage, then retry."
    }
}
