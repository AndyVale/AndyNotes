package com.andyvale.notetaking.data.transfer

import android.content.Context
import com.andyvale.notetaking.core.contracts.AssetStore
import com.andyvale.notetaking.core.document.PdfAssetReference
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.security.MessageDigest
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.coroutines.coroutineContext

@Singleton
class FilePdfAssetStore @Inject constructor(@ApplicationContext context: Context) : AssetStore {
    private val root=File(context.filesDir,"pdf-assets")
    private val verified=java.util.concurrent.ConcurrentHashMap<String,Pair<Long,Long>>()
    private val ownership=Mutex()
    private val activeImports=mutableSetOf<String>()
    private fun original(documentId:String,source:com.andyvale.notetaking.core.document.ImportedSource):File {
        val checked=file(PdfAssetReference(documentId,source.assetId,source.sha256))
        return File(checked.parentFile,source.assetId+".xopp")
    }
    override suspend fun putOriginal(documentId:String,source:com.andyvale.notetaking.core.document.ImportedSource,input:InputStream):Unit = withContext(Dispatchers.IO) {
        ownership.withLock {
            val destination=original(documentId,source)
            activeImports+=documentId
            check(destination.parentFile?.let { it.mkdirs() || it.isDirectory }==true)
            check(!destination.exists())
            val pending=File(destination.parentFile,".${UUID.randomUUID()}.partial")
            try {
                val digest=MessageDigest.getInstance("SHA-256")
                FileOutputStream(pending).use { output ->
                    val buffer=ByteArray(65536);var total=0L
                    while(true) {
                        coroutineContext.ensureActive()
                        val count=input.read(buffer);if(count<0)break
                        total+=count;check(total<=64L*1024*1024)
                        output.write(buffer,0,count);digest.update(buffer,0,count)
                    }
                    check(total>0 && digest.digest().hex()==source.sha256)
                    output.fd.sync()
                }
                check(pending.renameTo(destination));syncDirectory(checkNotNull(destination.parentFile))
                syncDirectory(root);syncDirectory(checkNotNull(root.parentFile))
                openOriginal(documentId,source).close()
            } finally { pending.delete() }
        }
    }
    override suspend fun openOriginal(documentId:String,source:com.andyvale.notetaking.core.document.ImportedSource):FileInputStream = withContext(Dispatchers.IO) {
        val file=original(documentId,source)
        check(file.isFile && file.length() in 1..64L*1024*1024) { "The recovery original is unavailable." }
        val digest=MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer=ByteArray(65536)
            while(true) { coroutineContext.ensureActive();val count=input.read(buffer);if(count<0)break;digest.update(buffer,0,count) }
        }
        check(digest.digest().hex()==source.sha256) { "The recovery original is damaged." }
        FileInputStream(file)
    }
    private fun file(reference: PdfAssetReference): File {
        require(reference.documentId.matches(Regex("[A-Za-z0-9_-]{1,100}")))
        require(reference.assetId.matches(Regex("[A-Za-z0-9_-]{1,100}")))
        require(reference.sha256.matches(Regex("[a-f0-9]{64}")))
        return File(File(root,reference.documentId),reference.assetId+".pdf")
    }
    override suspend fun putPdf(reference: PdfAssetReference,input: InputStream): Unit = withContext(Dispatchers.IO) {
        ownership.withLock {
        val destination=file(reference)
        activeImports+=reference.documentId
        check(destination.parentFile?.let { it.mkdirs() || it.isDirectory } == true)
        check(!destination.exists())
        val pending=File(destination.parentFile,".${UUID.randomUUID()}.partial")
        try {
            val digest=MessageDigest.getInstance("SHA-256")
            FileOutputStream(pending).use { output ->
                val buffer=ByteArray(65536);var total=0L
                while(true) {
                    coroutineContext.ensureActive()
                    val count=input.read(buffer);if(count<0)break
                    total+=count;check(total<=64L*1024*1024) { "PDF exceeds 64 MiB." }
                    output.write(buffer,0,count);digest.update(buffer,0,count)
                }
                check(total>0);check(digest.digest().hex()==reference.sha256)
                output.fd.sync()
            }
            check(pending.renameTo(destination));syncDirectory(checkNotNull(destination.parentFile))
            syncDirectory(root);syncDirectory(checkNotNull(root.parentFile))
            openPdf(reference).close()
        } finally { pending.delete() }
        }
    }
    override suspend fun openPdf(reference: PdfAssetReference): FileInputStream = withContext(Dispatchers.IO) {
        val asset=file(reference)
        check(asset.isFile && asset.length() in 1..64L*1024*1024) { "The PDF background is missing or damaged." }
        val stamp=asset.length() to asset.lastModified()
        val key=reference.documentId+":"+reference.assetId+":"+reference.sha256
        if(verified[key]!=stamp) {
            val digest=MessageDigest.getInstance("SHA-256")
            asset.inputStream().use { stream ->
                val buffer=ByteArray(65536)
                while(true) { coroutineContext.ensureActive(); val count=stream.read(buffer);if(count<0)break;digest.update(buffer,0,count) }
            }
            check(digest.digest().hex()==reference.sha256) { "The PDF background is damaged." }
            verified[key]=stamp
        }
        FileInputStream(asset)
    }
    override suspend fun deleteDocumentAssets(documentId: String): Unit = withContext(Dispatchers.IO) {
        require(documentId.matches(Regex("[A-Za-z0-9_-]{1,100}")))
        val directory=File(root,documentId)
        check(!directory.exists() || directory.deleteRecursively())
        verified.keys.removeIf { it.startsWith("$documentId:") }
    }
    override suspend fun discardUnpublishedAssets(documentIds:Set<String>): Unit = withContext(Dispatchers.IO) {
        ownership.withLock {
            root.listFiles().orEmpty().filter { it.isDirectory && it.name !in documentIds && it.name !in activeImports }
                .forEach { check(it.deleteRecursively()) { "Interrupted PDF import could not be cleaned up." } }
        }
    }
}
internal fun ByteArray.hex()=joinToString("") { "%02x".format(it) }
internal fun syncDirectory(directory:File) {
    val fd=android.system.Os.open(directory.absolutePath,android.system.OsConstants.O_RDONLY,0)
    try { android.system.Os.fsync(fd) } finally { android.system.Os.close(fd) }
}
