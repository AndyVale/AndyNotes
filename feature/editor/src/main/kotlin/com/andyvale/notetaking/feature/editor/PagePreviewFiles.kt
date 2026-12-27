package com.andyvale.notetaking.feature.editor

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.andyvale.notetaking.core.document.NotePage
import com.andyvale.notetaking.core.document.PageBackground
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext

/** Disposable, app-private images. Only verified immutable record identities may address a preview. */
internal class PagePreviewFiles(cache:File) {
    private val dir=File(cache,"page-images-v1")

    private fun file(page:NotePage):File? {
        if(page.pendingContent)return null
        val pdf=page.background as? PageBackground.Pdf
        val digest=page.verifiedRecord ?: if(pdf!=null && page.layers.all { it.elements.isEmpty() }) "empty" else return null
        // Ordinary paper is drawn separately below the transparent bitmap.
        val key="$digest/${page.widthPoints}/${page.heightPoints}/$pdf"
        val hash=MessageDigest.getInstance("SHA-256").digest(key.encodeToByteArray())
        return File(dir,android.util.Base64.encodeToString(hash,android.util.Base64.URL_SAFE or android.util.Base64.NO_WRAP)+".png")
    }

    suspend fun read(page:NotePage):Bitmap?=withContext(Dispatchers.IO) {
        val path=file(page) ?: return@withContext null
        if(path.length() !in 1..MAX_FILE)return@withContext null
        try {
            val bytes=path.readBytes()
            val bounds=BitmapFactory.Options().apply { inJustDecodeBounds=true }
            BitmapFactory.decodeByteArray(bytes,0,bytes.size,bounds)
            if(bounds.outWidth !in 1..1024 || bounds.outHeight !in 1..1024)return@withContext null
            BitmapFactory.decodeByteArray(bytes,0,bytes.size)?.also { path.setLastModified(System.currentTimeMillis()) }
        } catch(_:IOException) { null }
    }

    suspend fun exists(page:NotePage) = withContext(Dispatchers.IO) { file(page)?.isFile == true }

    // Drop speculative writes under contention instead of queuing large bitmaps.
    suspend fun store(page:NotePage,image:Bitmap) {
        if(!writer.tryLock())return
        try {
            write(page,image)
        } catch(_:OutOfMemoryError) {
            // Optional PNG compression can fail under memory pressure.
        } finally { writer.unlock() }
    }

    private suspend fun write(page:NotePage,image:Bitmap)=withContext(Dispatchers.IO) {
        val target=file(page) ?: return@withContext
        try {
            if(!dir.isDirectory && !dir.mkdirs())return@withContext
            val temp=File.createTempFile("writing-", ".tmp",dir)
            try {
                if(!temp.outputStream().buffered().use { image.compress(Bitmap.CompressFormat.PNG,100,it) })return@withContext
                if(temp.length() !in 1..MAX_FILE)return@withContext
                ensureActive()
                Files.move(temp.toPath(),target.toPath(),StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING)
                var bytes=0L
                val entries=dir.listFiles().orEmpty()
                entries.filter { it.extension=="tmp" }.forEach { it.delete() }
                entries.filter { it.extension=="png" }.sortedByDescending { it.lastModified() }
                    .forEachIndexed { index,f ->
                        bytes+=f.length()
                        if(index>=128 || bytes>64L*1024*1024)f.delete()
                    }
            } finally { temp.delete() }
        } catch(_:IOException) { /* Cache eviction or a full disk must not fail the note. */ }
    }
    private companion object {
        const val MAX_FILE=5L*1024*1024
        val writer=Mutex()
    }
}
