package com.andyvale.notetaking.data.transfer

import android.content.Context
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import com.andyvale.notetaking.core.contracts.*
import com.andyvale.notetaking.core.document.*
import com.andyvale.notetaking.engine.ink.NativeGraphicRenderer
import com.andyvale.notetaking.engine.pdf.PdfBackend
import com.andyvale.notetaking.engine.pdf.PdfOperation
import com.andyvale.notetaking.engine.text.TextTypesetter
import com.andyvale.notetaking.format.xopp.*
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import java.io.DataInputStream
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.Base64
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

@Module @InstallIn(SingletonComponent::class)
abstract class FileImportModule {
    @Binds abstract fun importer(implementation:AndroidFileImport):FileImport
}

/** Granted inputs are staged privately; codecs never receive providers or filesystem authority. */
@Singleton
class AndroidFileImport @Inject constructor(
    @ApplicationContext private val context:Context,
    private val repository:DocumentRepository,
    private val assets:AssetStore,
    private val pdfTransfer:PdfTransfer,
):FileImport {
    private val gate=Mutex()
    private val backend by lazy { PdfBackend(context) }
    private val inputs=GrantedInputIo(context)
    private data class Staged(val selected:GrantedInput,val file:File,val sha256:String)
    override suspend fun importFiles(sourceTokens:List<String>,parentFolderId:String?,progress:(PdfProgress)->Unit):PdfImportOutcome = gate.withLock {
        withContext(Dispatchers.IO) {
            val started=System.nanoTime()
            val job=currentCoroutineContext()
            fun checkActive() {
                job.ensureActive()
                if(System.nanoTime()-started>120000000000L)throw XoppRejected(XoppRejected.Reason.LIMIT)
            }
            val documentId=UUID.randomUUID().toString()
            var published=false
            var staging:File?=null
            try {
                require(sourceTokens.size in 1..3 && sourceTokens.distinct().size==sourceTokens.size) { "Select one XOPP document, its PDF dependency and optional companion metadata, or one PDF document." }
                val selected=sourceTokens.map { token ->
                    checkActive()
                    inputs.inspect(token)
                }
                if(selected.size==1) {
                    val input=selected.single()
                    val gzip=input.prefix.size>=2 && input.prefix[0]==0x1f.toByte() && input.prefix[1]==0x8b.toByte()
                    val zip=input.prefix.size>=2 && input.prefix[0]==80.toByte() && input.prefix[1]==75.toByte()
                    require(!zip) { "ZIP projects are not ordinary XOPP documents." }
                    if(!gzip && input.name?.endsWith(".xopp",ignoreCase=true)!=true)
                        return@withContext pdfTransfer.importPdf(sourceTokens.single(),parentFolderId,progress)
                }
                val originals=selected.filter { it.prefix.size>=2 && it.prefix[0]==0x1f.toByte() && it.prefix[1]==0x8b.toByte() }
                require(originals.size==1) { "Select one ordinary gzip/XML XOPP document. ZIP projects are not supported." }
                val directory=File(context.cacheDir,"xopp-staging").apply { check(mkdirs() || isDirectory) }
                // This singleton serializes imports. Old per-operation directories belong to interrupted imports.
                directory.listFiles().orEmpty().forEach { check(it.deleteRecursively()) { "Interrupted import cleanup failed." } }
                val work=File(directory,UUID.randomUUID().toString()).apply { check(mkdir()) };staging=work
                progress(PdfProgress("Copying selected XOPP inputs…"))
                val staged=selected.mapIndexed { index,item -> checkActive();stage(item,File(work,"input-$index")) }
                val original=staged.single { it.selected===originals.single() }
                // Budget the temporary AST and base64 copies against this process's heap, before allocation.
                val assetBudget=(Runtime.getRuntime().maxMemory()/16).coerceIn(4L*1024*1024,16L*1024*1024)
                val parsed=XoppCodec(XoppLimits(pages=500,decompressedBytes=minOf(128L*1024*1024,Runtime.getRuntime().maxMemory()/8),totalDecodedAssetBytes=assetBudget,decodedAssetBytes=minOf(8L*1024*1024,assetBudget/2).toInt(),
                    samples=minOf(1000000L,assetBudget/128).toInt())).read(original.file.inputStream()) { checkActive() }
                val formulaCount=parsed.pages.sumOf { p -> p.layers.sumOf { l -> l.elements.count { it is XoppElement.Formula } } }
                require(parsed.pages.size+formulaCount*2<=10000) { "The XOPP exceeds the supported formula composition limit." }
                val requests=parsed.pages.mapNotNull { it.background as? XoppBackground.Pdf }.distinctBy { it.filename to it.attached }
                val companionInput=staged.singleOrNull { it!==original && it.selected.name?.endsWith(".xopp.ntmeta.json",ignoreCase=true)==true }
                val dependencies=staged.filter { it!==original && it!==companionInput }
                var pdfReference:PdfAssetReference?=null
                var pdfMetadata:List<List<Double>> = emptyList()
                if(requests.isNotEmpty()) {
                    require(requests.size==1)
                    val request=requests.single()
                    val name=if(request.attached) {
                        val documentName=original.selected.name ?: error("The provider must expose the project filename to resolve its attachment.")
                        "$documentName.${request.filename}"
                    } else request.filename
                    require(dependencies.size <= 1) { "Select only the required PDF and optional companion metadata with the XOPP document." }
                    val dependency=dependencies.singleOrNull { it.selected.name==name }
                        ?: error("The required PDF was not selected. Select the XOPP document and its matching PDF dependency together.")
                    pdfMetadata=inspect(dependency.file,File(work,"background-metadata")).chunked(12)
                    pdfReference=PdfAssetReference(documentId,UUID.randomUUID().toString(),dependency.sha256)
                } else require(dependencies.isEmpty()) { "The additional selected document is not a dependency of this project." }
                val typesetter=TextTypesetter(context)
                var pixels=0L
                var decodedCacheBytes=0L
                val formulaDigests=HashSet<String>()
                val pages=parsed.pages.mapIndexed { pageIndex,page ->
                    var preparationBytes=8192L
                    fun charge(bytes:Long) {
                        preparationBytes+=bytes
                        require(preparationBytes<=64L*1024*1024) { "An imported page exceeds the supported preparation memory limit." }
                    }
                    require(page.width in 1f..14400f && page.height in 1f..14400f) { "A page exceeds the supported physical dimensions." }
                    checkActive();progress(PdfProgress("Validating XOPP page ${pageIndex+1} of ${parsed.pages.size}…",pageIndex.toFloat()/parsed.pages.size))
                    val background=when(val value=page.background) {
                        is XoppBackground.Paper -> {
                            if(value.style=="dotted") {
                                val dots=(page.width/14.17)*(page.height/14.17)
                                require(dots<=200000) { "The dotted paper exceeds the supported pattern limit." }
                                charge((dots*256).toLong())
                            }
                            PageBackground.XoppPaper(argb(value.rgba),XoppPaperStyle.valueOf(value.style.uppercase(java.util.Locale.ROOT)))
                        }
                        is XoppBackground.Pdf -> {
                            val values=pdfMetadata.getOrNull(value.page) ?: error("The XOPP background references a missing PDF page.")
                            val geometry=geometry(values)
                            require(page.width==geometry.widthPoints.toFloat() && page.height==geometry.heightPoints.toFloat()) { "Resized PDF backgrounds are not supported without an explicit conversion." }
                            PageBackground.Pdf(checkNotNull(pdfReference),value.page,geometry)
                        }
                    }
                    val layers=page.layers.mapIndexed { layerIndex,layer ->
                        require((layer.name?.length ?: 0)<=1024) { "An imported layer name exceeds the supported size." }
                        val elements=layer.elements.mapIndexed { elementIndex,element ->
                            checkActive()
                            val id=identity(documentId,"$pageIndex/$layerIndex/$elementIndex")
                            when(element) {
                                is XoppElement.Rectangle -> {
                                    val b=element.bounds;charge(512)
                                    DocumentElement.NativeGraphic(id,b.left,b.top,b.right-b.left,b.bottom-b.top,NativeGraphicKind.FILLED_RECTANGLE,"",rectangle=NativeRectangleStyle(argb(element.rgba),element.fillOpacity,element.strokeWidth))
                                }
                                is XoppElement.Stroke -> {
                                    charge(2048L+element.points.size*512L)
                                    DocumentElement.NativeStroke(id,element.points.map { NativePoint(it.x,it.y) },element.baseWidth,element.segmentWidths,argb(element.rgba),element.highlighter,
                                        if(element.dashes.isEmpty())StrokePattern() else StrokePattern(
                                            if(element.dashes[0]/element.dashes[1]>=1f)LineStyle.DASHED else LineStyle.DOTTED,
                                            element.dashes[0],element.dashes[1]))
                                }
                                is XoppElement.Text -> {
                                    // Reserve before layout, including the worst case of a line per character.
                                    charge(2048L+element.text.length*80L)
                                    val style=style(element)
                                    val prepared=typesetter.prepare(element.text,style,nativeLayout=true)
                                    DocumentElement.TextElement(id,element.text,style,element.x,element.y,prepared.widthPoints,prepared.heightPoints,1,nativeLayout=true)
                                }
                                is XoppElement.Image -> {
                                    val bitmap=NativeGraphicRenderer.decodePng(element.encoded)
                                    try { pixels+=bitmap.width.toLong()*bitmap.height;charge(bitmap.allocationByteCount+2048L);require(pixels<=16L*1024*1024) { "The imported images exceed the aggregate pixel limit." } }
                                    finally { bitmap.recycle() }
                                    graphic(id,element.bounds,NativeGraphicKind.PNG_IMAGE,element.encoded,null)
                                }
                                is XoppElement.Formula -> {
                                    val input=File(work,"formula.pdf");input.writeBytes(element.encoded)
                                    val inspection=inspect(input,File(work,"formula-metadata"),true)
                                    decodedCacheBytes+=inspection[12].toLong();pixels+=inspection[13].toLong()
                                    require(decodedCacheBytes<=64L*1024*1024 && pixels<=16L*1024*1024) { "The formula caches exceed the aggregate decoding limit." }
                                    formulaDigests+=MessageDigest.getInstance("SHA-256").digest(element.encoded).hex()
                                    require(formulaDigests.size<=500) { "The project exceeds the supported distinct formula cache limit." }
                                    val extent=minOf(2048.0,maxOf(element.bounds.right-element.bounds.left,element.bounds.bottom-element.bounds.top).toDouble()*8,maxOf(page.width,page.height).toDouble()*8).coerceAtLeast(1.0)
                                    charge((extent*extent*4).toLong()+2048)
                                    graphic(id,element.bounds,NativeGraphicKind.PDF_FORMULA,element.encoded,element.source)
                                }
                            }.requireValidElement()
                        }
                        NoteLayer(identity(documentId,"layer/$pageIndex/$layerIndex"),elements,layer.name)
                    }
                    require(preparationBytes<=64L*1024*1024) { "An imported page exceeds the supported preparation memory limit." }
                    NotePage(identity(documentId,"page/$pageIndex"),page.width,page.height,background,layers)
                }
                val now=System.currentTimeMillis()
                val title=original.selected.name?.replace(Regex("(?i)\\.xopp$"),"")?.truncateLibraryName()?.let { runCatching { normalizeLibraryName(it) }.getOrNull() } ?: "Imported Xournal++ note"
                val source=ImportedSource(UUID.randomUUID().toString(),original.sha256)
                val warnings=ArrayList<String>()
                var restoredPages=pages
                val companionSource=companionInput?.let { ImportedSource(UUID.randomUUID().toString(),it.sha256) }
                if(companionInput!=null) {
                    try {
                        require(companionInput.file.length()<=minOf(32L*1024*1024,Runtime.getRuntime().maxMemory()/16))
                        val metadata=kotlinx.serialization.json.Json.decodeFromString<XoppCompanion>(companionInput.file.readText())
                        require(metadata.version==1 && metadata.pages.size==parsed.pages.size && metadata.revision>=0)
                        val fingerprint=parsed.pages.map { projectionFingerprint(it,pdfReference?.sha256) }
                        val nativeDuplicates=fingerprint.groupingBy { it }.eachCount()
                        val metadataDuplicates=metadata.pages.groupingBy { it.fingerprint }.eachCount()
                        var samples=0L
                        val candidates=pages.mapIndexed { index,native ->
                            val saved=metadata.pages[index]
                            if(saved.fingerprint==fingerprint[index] && nativeDuplicates[saved.fingerprint]==1 && metadataDuplicates[saved.fingerprint]==1) {
                                val restored=saved.source.copy(background=if(saved.source.background is PageBackground.Pdf)native.background else saved.source.background)
                                require(restored.widthPoints==native.widthPoints && restored.heightPoints==native.heightPoints)
                                when(val paper=restored.background) {
                                    is PageBackground.Ruled->require(restored.heightPoints/paper.spacingPoints<=10000)
                                    is PageBackground.SquareGrid->require((restored.widthPoints+restored.heightPoints)/paper.spacingPoints<=10000)
                                    is PageBackground.XoppPaper->if(paper.style==XoppPaperStyle.DOTTED)require((restored.widthPoints/14.17)*(restored.heightPoints/14.17)<=200000)
                                    else->Unit
                                }
                                var restoredPreparation=8192L
                                restored.layers.forEach { layer->layer.elements.forEach { value->
                                    checkActive();value.requireValidElement()
                                    when(value) {
                                        is DocumentElement.InkStroke->{samples+=value.samples.size;restoredPreparation+=2048L+value.samples.size*256L}
                                        is DocumentElement.NativeStroke->{ samples+=value.points.size+(value.sourceInk?.samples?.size ?: 0)+(value.recognition?.original?.samples?.size ?: 0);restoredPreparation+=2048L+value.points.size*512L }
                                        is DocumentElement.TextElement->{restoredPreparation+=2048L+value.text.length*80L;typesetter.prepare(value)}
                                        is DocumentElement.NativeGraphic-> {
                                            restoredPreparation+=if(value.kind==NativeGraphicKind.PNG_IMAGE) {
                                                val bitmap=NativeGraphicRenderer.decodePng(Base64.getDecoder().decode(value.encodedAsset))
                                                try { bitmap.allocationByteCount.toLong()+2048 } finally { bitmap.recycle() }
                                            } else if(value.kind==NativeGraphicKind.PDF_FORMULA)16L*1024*1024 else 512
                                            // Companion graphics must use cache bytes admitted from the actual projection.
                                            if(value.kind!=NativeGraphicKind.FILLED_RECTANGLE) {
                                                val digest=sha256(Base64.getDecoder().decode(value.encodedAsset))
                                                val admitted=parsed.pages[index].layers.flatMap { it.elements }.any { e -> when(e) {
                                                    is XoppElement.Image->digest==sha256(e.encoded)
                                                    is XoppElement.Formula->digest==sha256(e.encoded)
                                                    else->false
                                                } }
                                                require(admitted)
                                            }
                                        }
                                    }
                                    require(samples<=1000000 && restoredPreparation<=64L*1024*1024)
                                } }
                                restored
                            } else { warnings+="Some companion metadata did not match the desktop projection. Current native objects were imported.";native }
                        }
                        NoteDocument(documentId,title,0,now,now,candidates).requireValid()
                        restoredPages=candidates
                    } catch(cancelled:CancellationException) { throw cancelled }
                    catch(_:Exception) { warnings+="Companion metadata was invalid or unsupported. Current native objects were imported." }
                }
                val document=NoteDocument(documentId,title,0,now,now,restoredPages,importedSource=source,importedCompanion=companionSource,importWarnings=warnings.distinct()).requireValid()
                checkActive();progress(PdfProgress("Saving validated XOPP note…",canCancel=false))
                original.file.inputStream().use { assets.putOriginal(documentId,source,it) }
                pdfReference?.let { reference -> dependencies.single().file.inputStream().use { assets.putPdf(reference,it) } }
                if(companionSource!=null && companionInput!=null)companionInput.file.inputStream().use { assets.putOriginal(documentId,companionSource,it) }
                when(val outcome=repository.importDocument(document,parentFolderId)) {
                    is CreateDocumentOutcome.Created -> { published=true;PdfImportOutcome.Imported(outcome.documentId) }
                    is CreateDocumentOutcome.Failed -> PdfImportOutcome.Failed(outcome.message)
                }
            } catch (cancellation:CancellationException) { throw cancellation }
            catch (failure:XoppRejected) { PdfImportOutcome.Failed(failure.reason.description) }
            catch (failure:IllegalArgumentException) { PdfImportOutcome.Failed(failure.message ?: "The XOPP contains unsupported or invalid content.") }
            catch (failure:IllegalStateException) { PdfImportOutcome.Failed(failure.message ?: "The XOPP dependency could not be validated.") }
            catch (_:Exception) { PdfImportOutcome.Failed("XOPP import failed. Check the selected inputs and available storage, then retry.") }
            finally {
                staging?.deleteRecursively()
                if(!published && repository.libraryState.value.documents.none { it.summary.id==documentId })
                    withContext(NonCancellable) { assets.deleteDocumentAssets(documentId) }
            }
        }
    }
    private suspend fun stage(selected:GrantedInput,file:File)=Staged(selected,file,inputs.copy(selected,file))
    private suspend fun inspect(input:File,output:File,formula:Boolean=false):List<Double> {
        ParcelFileDescriptor.open(input,ParcelFileDescriptor.MODE_READ_ONLY).use { source ->
            ParcelFileDescriptor.open(output,ParcelFileDescriptor.MODE_READ_WRITE or ParcelFileDescriptor.MODE_TRUNCATE or ParcelFileDescriptor.MODE_CREATE).use { target ->
                require(backend.run(if(formula)PdfOperation.INSPECT_FORMULA else PdfOperation.INSPECT,source,target).status=="OK") { "A PDF dependency or formula cache is invalid, unsafe or unsupported." }
            }
        }
        return DataInputStream(output.inputStream()).use { data -> val count=data.readInt();require(if(formula)count==14 else count in 12..36000 && count%12==0);List(count) { data.readDouble() } }
    }
    private fun geometry(v:List<Double>):PdfPageGeometry {
        val media=PdfBox(v[0],v[1],v[2],v[3]);val crop=PdfBox(v[4],v[5],v[6],v[7]);val unit=v[9]
        val l=maxOf(media.left,crop.left);val b=maxOf(media.bottom,crop.bottom);val r=minOf(media.right,crop.right);val t=minOf(media.top,crop.top)
        val matrix=when(v[8].toInt()) {
            90->PdfTransform(0.0,unit,unit,0.0,-b*unit,-l*unit)
            180->PdfTransform(-unit,0.0,0.0,unit,r*unit,-b*unit)
            270->PdfTransform(0.0,-unit,-unit,0.0,t*unit,r*unit)
            else->PdfTransform(unit,0.0,0.0,-unit,-l*unit,t*unit)
        }
        return PdfPageGeometry(media,crop,v[8].toInt(),unit,v[10],v[11],matrix)
    }
    private fun identity(document:String,path:String)=UUID.nameUUIDFromBytes("$document/$path".toByteArray(Charsets.UTF_8)).toString()
    private fun argb(rgba:String):Long { val value=rgba.drop(1).toLong(16);return ((value and 255L) shl 24) or (value ushr 8) }
    private fun style(text:XoppElement.Text):TextStyle = TextStyle(
        when { text.font.startsWith("DejaVu Sans Mono")->TextFont.MONO;text.font.startsWith("DejaVu Serif")->TextFont.SERIF;else->TextFont.SANS },
        text.size,argb(text.rgba),text.font.contains("Bold"),text.font.contains("Italic"))
    private fun graphic(id:String,bounds:XoppBounds,kind:NativeGraphicKind,bytes:ByteArray,source:String?) =
        DocumentElement.NativeGraphic(id,bounds.left,bounds.top,bounds.right-bounds.left,bounds.bottom-bounds.top,kind,Base64.getEncoder().encodeToString(bytes),source)
}
