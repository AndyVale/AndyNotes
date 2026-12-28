package com.andyvale.notetaking.data.transfer

import android.content.Context
import android.os.ParcelFileDescriptor
import com.andyvale.notetaking.core.contracts.*
import com.andyvale.notetaking.core.document.*
import com.andyvale.notetaking.engine.pdf.*
import com.andyvale.notetaking.format.xopp.*
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import java.io.*
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.encodeToStream

internal const val DEVICE_IMAGE_EXPORT_NOTICE = "Export is unavailable for notes with device images until private image data can be removed safely."

@Module @InstallIn(SingletonComponent::class)
abstract class XoppTransferModule { @Binds abstract fun xopp(implementation:AndroidXoppTransfer):XoppTransfer }

@Singleton
class AndroidXoppTransfer @Inject constructor(@ApplicationContext private val context:Context,private val repository:DocumentRepository):XoppTransfer {
    private val gate=Mutex()
    private val cleanupScope=CoroutineScope(SupervisorJob()+Dispatchers.IO)
    private val activeStaging=java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    private val publisher=XoppPublisher(context)
    @OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
    override suspend fun prepare(documentId:String,progress:(XoppProgress)->Unit):PreparedXoppExport=gate.withLock {
        withContext(Dispatchers.IO) {
            val stagingRoot=File(context.cacheDir,"xopp-export").apply { check(mkdirs() || isDirectory) }
            stagingRoot.listFiles().orEmpty().filter { it.name !in activeStaging }.forEach { check(it.deleteRecursively()) { "Interrupted export staging could not be cleaned up." } }
            val work=File(stagingRoot,UUID.randomUUID().toString()).apply { check(mkdir()) }
            activeStaging.add(work.name)
            try {
                requireNotNull(repository.pdfExportSnapshot(documentId)) { "The note is unavailable or could not be saved." }.use { snapshot ->
                    val job=currentCoroutineContext();val started=System.nanoTime()
                    fun active() { job.ensureActive();require(System.nanoTime()-started<120_000_000_000L) { "XOPP preparation exceeded its time limit." } }
                    val document=snapshot.document
                    check(!document.containsDeviceImages) { DEVICE_IMAGE_EXPORT_NOTICE }
                    val stem=document.title.replace(Regex("[^\\p{L}\\p{N} _.-]"),"_").trim().take(80).trim('.',' ').ifEmpty { "Note" }
                    // Native attachment reference stays ASCII; the sidecar follows the main XOPP basename.
                    val main=File(work,"$stem.xopp");val background=File(work,"$stem.xopp.bg.pdf")
                    progress(XoppProgress("Capturing durable revision ${document.revision}…"))
                    val pdfPages=document.pages.mapNotNull { page->(page.background as? PageBackground.Pdf)?.let { b->b.asset to b.pageIndex } }.distinct()
                    val mergedOffsets=linkedMapOf<PdfAssetReference,Int>()
                    if(pdfPages.isNotEmpty()) {
                        val sources=snapshot.assets.keys.toList()
                        if(sources.size==1) {
                            val source=checkNotNull(snapshot.assets[sources.single()]);source.channel.position(0)
                            background.outputStream().use { out -> val buffer=ByteArray(65536);while(true) { active();val count=source.read(buffer);if(count<0)break;out.write(buffer,0,count) } }
                        } else {
                            val counts=PdfBackend(context).use { backend -> sources.map { ref ->
                                active();val metadata=File(work,"background-inspection.bin")
                                ParcelFileDescriptor.dup(checkNotNull(snapshot.assets[ref]).fd).use { input -> ParcelFileDescriptor.open(metadata,ParcelFileDescriptor.MODE_CREATE or ParcelFileDescriptor.MODE_READ_WRITE or ParcelFileDescriptor.MODE_TRUNCATE).use { output ->
                                    check(backend.run(PdfOperation.INSPECT,input,output).status=="OK") { "A background dependency could not be validated." }
                                } }
                                val count=DataInputStream(metadata.inputStream()).use { stream -> val values=stream.readInt();require(values>0 && values%12==0);values/12 }
                                metadata.delete();count
                            } }
                            require(counts.sum()<=500) { "The combined PDF background exceeds the supported page-reference limit." }
                            var offset=0;sources.forEachIndexed { i,asset -> mergedOffsets[asset]=offset;offset+=counts[i] }
                            val request=File(work,"background.request")
                            DataOutputStream(request.outputStream()).use { out ->
                                out.writeInt(0x4e544231);out.writeInt(sources.size)
                                var total=0L
                                sources.forEach { ref -> val source=checkNotNull(snapshot.assets[ref]);val size=source.channel.size();total+=size;require(size in 1..64L*1024*1024 && total<60L*1024*1024) { "PDF dependencies exceed the portable merge limit." };out.writeInt(size.toInt());source.channel.position(0);source.copyTo(out) }
                                out.writeInt(counts.sum());sources.indices.forEach { asset->repeat(counts[asset]) { index->out.writeInt(asset);out.writeInt(index) } }
                            }
                            PdfBackend(context).use { backend ->
                                ParcelFileDescriptor.open(request,ParcelFileDescriptor.MODE_READ_ONLY).use { input -> ParcelFileDescriptor.open(background,ParcelFileDescriptor.MODE_CREATE or ParcelFileDescriptor.MODE_READ_WRITE or ParcelFileDescriptor.MODE_TRUNCATE).use { output ->
                                    check(backend.run(PdfOperation.MERGE_BACKGROUNDS,input,output,input).status=="OK") { "Portable PDF background composition failed." }
                                } }
                            }
                            request.delete()
                        }
                        require(background.length() in 1..64L*1024*1024) { "The portable background exceeds the transfer size limit." }
                    }
                    val dependencyDigest=if(background.exists())background.inputStream().use { input->val digest=java.security.MessageDigest.getInstance("SHA-256");val buffer=ByteArray(65536);while(true) { active();val count=input.read(buffer);if(count<0)break;digest.update(buffer,0,count) };digest.digest().joinToString("") { "%02x".format(it) } } else null
                    val projection=XoppProjection(context,::active)
                    val pages=document.pages.mapIndexed { i,page->
                        active();progress(XoppProgress("Preparing XOPP page ${i+1} of ${document.pages.size}…",i.toFloat()/document.pages.size))
                        val pdf=(page.background as? PageBackground.Pdf)?.let { b->XoppBackground.Pdf("bg.pdf",true,if(snapshot.assets.size==1)b.pageIndex else checkNotNull(mergedOffsets[b.asset])+b.pageIndex) }
                        projection.page(page,pdf)
                    }
                    require(document.pages.size<=500 && document.pages.all { p->p.widthPoints in 1f..14400f && p.heightPoints in 1f..14400f }) { "The note exceeds the supported XOPP page limits." }
                    val assetBudget=(Runtime.getRuntime().maxMemory()/16).coerceIn(4L*1024*1024,16L*1024*1024)
                    val codec=XoppCodec(XoppLimits(pages=500,decompressedBytes=minOf(128L*1024*1024,Runtime.getRuntime().maxMemory()/8),totalDecodedAssetBytes=assetBudget,
                        decodedAssetBytes=minOf(8L*1024*1024,assetBudget/2).toInt(),samples=minOf(1000000L,assetBudget/128).toInt()))
                    FileOutputStream(main).use { out->codec.write(XoppDocument(pages),out,::active);out.fd.sync() }
                    // Validate the actual emitted subset before offering any destination.
                    val parsed=codec.read(main.inputStream(),::active)
                    validateAssets(parsed,work,::active)
                    val metadata=File(work,"$stem.xopp.ntmeta.json")
                    val companion=XoppCompanion(version=CURRENT_COMPANION_VERSION,revision=document.revision,pages=parsed.pages.mapIndexed { i,page->CompanionPage(projectionFingerprint(page,dependencyDigest),document.pages[i]) })
                    FileOutputStream(metadata).use { raw ->
                        val limit=minOf(32L*1024*1024,Runtime.getRuntime().maxMemory()/16)
                        val bounded=object:FilterOutputStream(raw) { var size=0L
                            override fun write(b:Int) { active();require(++size<=limit) { "Companion source data exceeds the supported metadata limit." };out.write(b) }
                            override fun write(b:ByteArray,off:Int,len:Int) { active();size+=len;require(size<=limit) { "Companion source data exceeds the supported metadata limit." };out.write(b,off,len) }
                        }
                        Json.encodeToStream(companion,bounded);raw.fd.sync()
                    }
                    val files=listOfNotNull(background.takeIf(File::exists),metadata,main)
                    object:PreparedXoppExport {
                        override val title=document.title
                        override val revision=document.revision
                        override val supportsStandalone=!background.exists()
                        private val closed=AtomicBoolean(false)
                        private val publishing=AtomicBoolean(false)
                        override suspend fun publish(destination:XoppDestination,progress:(XoppProgress)->Unit):XoppExportOutcome {
                            check(!closed.get() && publishing.compareAndSet(false,true))
                            try {
                                require(destination !is XoppDestination.Standalone || (supportsStandalone && destination.metadataOmissionConfirmed)) { "This project requires a directory with its dependencies." }
                                return publisher.publish(destination,files,progress)
                            } finally { close() }
                        }
                        override fun close() { if(closed.compareAndSet(false,true))cleanupScope.launch { work.deleteRecursively();activeStaging.remove(work.name) } }
                    }
                }
            } catch(error:Exception) { work.deleteRecursively();activeStaging.remove(work.name);throw error }
        }
    }
    private suspend fun validateAssets(document:XoppDocument,work:File,active:()->Unit) {
        var decoded=0L;var pixels=0L
        PdfBackend(context).use { backend ->
            for(page in document.pages) {
                var preparation=8192L
                for(element in page.layers.flatMap { it.elements }) {
                    active()
                    when(element) {
                        is XoppElement.Image -> {
                            val bitmap=com.andyvale.notetaking.engine.ink.NativeGraphicRenderer.decodePng(element.encoded)
                            try { pixels+=bitmap.width.toLong()*bitmap.height;preparation+=bitmap.allocationByteCount+2048L } finally { bitmap.recycle() }
                        }
                        is XoppElement.Formula -> {
                            val input=File(work,"formula-validation.pdf");val output=File(work,"formula-validation.bin");input.writeBytes(element.encoded)
                            ParcelFileDescriptor.open(input,ParcelFileDescriptor.MODE_READ_ONLY).use { original -> ParcelFileDescriptor.open(output,ParcelFileDescriptor.MODE_CREATE or ParcelFileDescriptor.MODE_READ_WRITE or ParcelFileDescriptor.MODE_TRUNCATE).use { target ->
                                check(backend.run(PdfOperation.INSPECT_FORMULA,original,target).status=="OK") { "A formula cache cannot be exported safely." }
                            } }
                            DataInputStream(output.inputStream()).use { stream -> check(stream.readInt()==14);val values=DoubleArray(14) { stream.readDouble() };decoded+=values[12].toLong();pixels+=values[13].toLong() }
                            val extent=minOf(2048.0,maxOf(element.bounds.right-element.bounds.left,element.bounds.bottom-element.bounds.top).toDouble()*8,maxOf(page.width,page.height).toDouble()*8).coerceAtLeast(1.0)
                            preparation+=(extent*extent*4).toLong()+2048;input.delete();output.delete()
                        }
                        is XoppElement.Stroke -> preparation+=2048L+element.points.size*512L
                        is XoppElement.Text -> preparation+=2048L+element.text.length*80L
                        is XoppElement.Rectangle -> preparation+=512
                    }
                    require(decoded<=64L*1024*1024 && pixels<=16L*1024*1024 && preparation<=64L*1024*1024) { "The project exceeds supported import preparation limits." }
                }
            }
        }
    }

}
