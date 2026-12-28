package com.andyvale.notetaking.data.library

import com.andyvale.notetaking.core.document.GraphicAsset
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.attribute.BasicFileAttributes
import java.nio.file.attribute.FileTime
import java.util.UUID

/** Private sources are immutable. Recheck bytes on every reopen and on file changes.
 * Keep only file identities between operations, never the source bytes. */
internal class VerifiedImageFiles {
    private data class Stamp(val key: Any?, val size: Long, val modified: FileTime)
    private val recent = object : LinkedHashMap<File, Stamp>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<File, Stamp>) = size > 512
    }

    fun <T> checkFile(file: File, bytes: Int, force: Boolean, verify: () -> T): T? {
        val attributes = Files.readAttributes(file.toPath(), BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS)
        check(attributes.isRegularFile && attributes.size() == bytes.toLong())
        val stamp = Stamp(attributes.fileKey(), attributes.size(), attributes.lastModifiedTime())
        if (!force && synchronized(recent) { recent[file] == stamp }) return null
        val result = verify()
        synchronized(recent) { recent[file] = stamp }
        return result
    }
}

/**
 * One operation on one note. A staged import moves this directory with the page records.
 * Only verified bytes are shared across placements.
 */
internal class NoteImageFiles(note: File, private val verified: VerifiedImageFiles = VerifiedImageFiles()) {
    private val directory = File(note, "images")
    private val sources = mutableMapOf<String, GraphicAsset>()
    private val stored = mutableSetOf<String>()

    private fun file(digest: String): File {
        require(DIGEST.matches(digest))
        return File(directory, digest)
    }

    /** Cheap preflight, even for later pages. Verify the digest when the page loads. */
    fun checkPresent(digest: String) {
        val target = file(digest)
        check(target.isFile && target.length() in 1..GraphicAsset.MAX_BYTES.toLong())
    }

    /** Called on the store worker, including when a later page is verified on demand. */
    fun read(digest: String): GraphicAsset = sources.getOrPut(digest) {
        val target = file(digest)
        val size = target.length()
        check(size in 1..GraphicAsset.MAX_BYTES.toLong())
        val source = verified.checkFile(target, size.toInt(), force = true) {
            val bytes = target.inputStream().use { input ->
                input.readNBytes(size.toInt()).also { check(it.size.toLong() == size && input.read() == -1) }
            }
            GraphicAsset.fromBytes(bytes).also { check(it.sha256 == digest) }
        }
        checkNotNull(source)
    }

    fun store(asset: GraphicAsset) {
        if (!stored.add(asset.sha256)) return
        val target = file(asset.sha256)
        val creating = !target.exists()
        if (creating) {
            check(directory.mkdirs() || directory.isDirectory)
            val pending = File(directory, ".${UUID.randomUUID()}.tmp")
            try {
                FileOutputStream(pending).use {
                    it.write(asset.copyBytes())
                    it.fd.sync()
                }
                check(pending.renameTo(target))
            } finally {
                pending.delete()
            }
        }
        verified.checkFile(target, asset.size, force = creating) {
            verifyRecord(target, asset.size.toLong(), asset.sha256)
        }
    }

    /** Sync even on retry after a failed directory sync. */
    fun sync(syncDirectory: (File) -> Unit) {
        if (stored.isNotEmpty()) syncDirectory(directory)
    }

    /** History and active exports hold immutable source bytes and can republish after undo. */
    fun prune(retained: Set<String>) {
        directory.listFiles().orEmpty().filter {
            (DIGEST.matches(it.name) && it.name !in retained) || TEMP.matches(it.name)
        }.forEach { check(it.delete()) { "Unable to prune unused image data." } }
    }

    companion object {
        private val DIGEST = Regex("[a-f0-9]{64}")
        private val TEMP = Regex("\\.[a-f0-9-]{36}\\.tmp")
    }
}
