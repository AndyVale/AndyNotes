package com.andyvale.notetaking.data.library

import android.system.Os
import android.system.OsConstants
import java.io.File
import java.io.FileOutputStream
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive

internal class FileLibraryIndexStore(
    private val rootDirectory: File,
    private val ioDispatcher: CoroutineDispatcher,
    private val directorySync: (File) -> Unit = AndroidDirectorySync::sync,
    private val json: Json = Json {
        encodeDefaults = true
        ignoreUnknownKeys = true
    },
) : LibraryIndexStore {
    override suspend fun load(): LibraryIndex = withContext(ioDispatcher) {
        val directory = revisionsDirectory()
        if (!directory.exists()) return@withContext LibraryIndex()
        val candidates = revisionFiles(directory)
        if (candidates.isEmpty()) return@withContext LibraryIndex()
        var lastFailure: Throwable? = null
        candidates.forEach { candidate ->
            try {
                return@withContext read(candidate)
            } catch (failure: LibraryIndexCorruptionException) {
                lastFailure = failure
            }
        }
        throw LibraryIndexCorruptionException("No valid library index remains.", lastFailure)
    }

    override suspend fun write(index: LibraryIndex): Unit = withContext(ioDispatcher) {
        index.requireValid()
        val directory = revisionsDirectory().apply {
            check(mkdirs() || isDirectory) { "Unable to create library metadata storage." }
        }
        val encoded = json.encodeToString(
            StoredLibraryIndex.serializer(),
            StoredLibraryIndex(index = index),
        ).encodeToByteArray()
        check(encoded.size <= MAX_INDEX_BYTES) { "The library index is too large." }

        val target = File(directory, revisionFileName(index.revision))
        if (target.exists()) {
            check(read(target) == index) { "A different library index uses this revision." }
            pruneOldRevisions(directory)
            return@withContext
        }
        val temporary = File(directory, ".${target.name}.${UUID.randomUUID()}.tmp")
        try {
            FileOutputStream(temporary).use { output ->
                output.write(encoded)
                output.fd.sync()
            }
            check(readTemporary(temporary) == index) { "Library metadata verification failed." }
            try {
                Files.move(temporary.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE)
            } catch (_: AtomicMoveNotSupportedException) {
                check(temporary.renameTo(target)) { "Unable to publish library metadata." }
            }
            directorySync(directory)
            check(read(target) == index) { "Published library metadata verification failed." }
            pruneOldRevisions(directory)
        } finally {
            temporary.delete()
        }
    }

    private fun read(file: File): LibraryIndex {
        if (file.length() !in 1..MAX_INDEX_BYTES.toLong()) {
            throw LibraryIndexCorruptionException("Library metadata size is invalid.")
        }
        return readEncoded(file.readBytes())
    }

    private fun readTemporary(file: File): LibraryIndex = read(file)

    private fun readEncoded(encoded: ByteArray): LibraryIndex {
        if (encoded.size !in 1..MAX_INDEX_BYTES) {
            throw LibraryIndexCorruptionException("Library metadata size is invalid.")
        }
        val text = encoded.toString(Charsets.UTF_8)
        val schemaVersion = try {
            (json.parseToJsonElement(text) as? JsonObject)
                ?.get("schemaVersion")
                ?.jsonPrimitive
                ?.intOrNull
        } catch (failure: IllegalArgumentException) {
            throw LibraryIndexCorruptionException("Library metadata is invalid.", failure)
        }
        if (schemaVersion == null) {
            throw LibraryIndexCorruptionException("Library metadata schema is missing.")
        }
        if (schemaVersion != CURRENT_SCHEMA_VERSION) {
            throw UnsupportedLibraryIndexVersionException(
                "The library was written by an unsupported metadata version.",
            )
        }
        val envelope = try {
            json.decodeFromString(StoredLibraryIndex.serializer(), text)
        } catch (failure: SerializationException) {
            throw LibraryIndexCorruptionException("Library metadata is invalid.", failure)
        }
        return try {
            envelope.index.requireValid()
        } catch (failure: IllegalArgumentException) {
            throw LibraryIndexCorruptionException("Library metadata values are invalid.", failure)
        }
    }

    private fun revisionsDirectory(): File =
        File(File(rootDirectory, INDEX_DIRECTORY), REVISIONS_DIRECTORY)

    private fun revisionFiles(directory: File): List<File> = directory.listFiles()
        .orEmpty()
        .filter { it.isFile && REVISION_FILE.matches(it.name) }
        .sortedByDescending { it.name }

    private fun pruneOldRevisions(directory: File) {
        revisionFiles(directory).drop(RETAINED_REVISIONS).forEach { file ->
            check(file.delete()) { "Unable to prune old library metadata." }
        }
        directorySync(directory)
    }

    private fun revisionFileName(revision: Long): String =
        revision.toString().padStart(REVISION_DIGITS, '0') + INDEX_SUFFIX

    @Serializable
    private data class StoredLibraryIndex(
        val schemaVersion: Int = CURRENT_SCHEMA_VERSION,
        val index: LibraryIndex,
    )

    private object AndroidDirectorySync {
        fun sync(directory: File) {
            val descriptor = Os.open(directory.absolutePath, OsConstants.O_RDONLY, 0)
            try {
                Os.fsync(descriptor)
            } finally {
                Os.close(descriptor)
            }
        }
    }

    private companion object {
        const val CURRENT_SCHEMA_VERSION = 1
        const val MAX_INDEX_BYTES = 4 * 1024 * 1024
        const val RETAINED_REVISIONS = 3
        const val REVISION_DIGITS = 20
        const val INDEX_DIRECTORY = ".library-index"
        const val REVISIONS_DIRECTORY = "revisions"
        const val INDEX_SUFFIX = ".json"
        val REVISION_FILE = Regex("[0-9]{$REVISION_DIGITS}\\.json")
    }
}

internal class LibraryIndexCorruptionException(
    message: String,
    cause: Throwable? = null,
) : Exception(message, cause)

internal class UnsupportedLibraryIndexVersionException(message: String) : Exception(message)
