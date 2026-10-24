package com.andyvale.notetaking.data.library

import android.system.Os
import android.system.OsConstants
import com.andyvale.notetaking.core.document.NoteDocument
import com.andyvale.notetaking.core.document.requireValid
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

internal class FileDocumentStore(
    private val rootDirectory: File,
    private val ioDispatcher: CoroutineDispatcher,
    private val directorySync: (File) -> Unit = AndroidDirectorySync::sync,
    private val json: Json = Json {
        encodeDefaults = true
        ignoreUnknownKeys = true
    },
) : DocumentStore {
    override suspend fun scan(): StoreScan = withContext(ioDispatcher) {
        if (!rootDirectory.exists()) return@withContext StoreScan(emptyList(), emptyList())
        val documents = mutableListOf<NoteDocument>()
        val warnings = mutableListOf<String>()
        rootDirectory.listFiles()
            .orEmpty()
            .filter { it.isDirectory && SAFE_ID.matches(it.name) }
            .forEach { directory ->
                runCatching { loadBlocking(directory.name) }
                    .onSuccess { document -> if (document != null) documents += document }
                    .onFailure { warnings += "A stored note could not be read." }
            }
        StoreScan(
            documents = documents.sortedByDescending { it.updatedAtEpochMillis },
            warnings = warnings,
        )
    }

    override suspend fun load(documentId: String): NoteDocument? = withContext(ioDispatcher) {
        loadBlocking(documentId)
    }

    override suspend fun write(document: NoteDocument): Unit = withContext(ioDispatcher) {
        document.requireValid()
        val revisionsDirectory = revisionsDirectory(document.id).apply {
            check(mkdirs() || isDirectory) { "Unable to create private note storage." }
        }
        val envelope = StoredDocumentEnvelope(document = document)
        val encoded = json.encodeToString(StoredDocumentEnvelope.serializer(), envelope)
            .encodeToByteArray()
        check(encoded.size <= MAX_SNAPSHOT_BYTES) { "The note is too large for this storage version." }

        val target = File(revisionsDirectory, revisionFileName(document.revision))
        if (target.exists()) {
            try {
                val existing = readSnapshot(target)
                check(existing == document) { "A different note revision already uses this identity." }
                pruneOldRevisions(revisionsDirectory)
                return@withContext
            } catch (_: StorageCorruptionException) {
                val quarantined = File(
                    revisionsDirectory,
                    ".${target.name}.${UUID.randomUUID()}.corrupt",
                )
                check(target.renameTo(quarantined)) {
                    "Unable to isolate a damaged note revision."
                }
                directorySync(revisionsDirectory)
                pruneCorruptRevisions(revisionsDirectory)
            }
        }

        val temporary = File(revisionsDirectory, ".${target.name}.${UUID.randomUUID()}.tmp")
        try {
            FileOutputStream(temporary).use { output ->
                output.write(encoded)
                output.fd.sync()
            }
            try {
                Files.move(
                    temporary.toPath(),
                    target.toPath(),
                    StandardCopyOption.ATOMIC_MOVE,
                )
            } catch (_: AtomicMoveNotSupportedException) {
                check(temporary.renameTo(target)) { "Unable to publish the saved note revision." }
            }
            directorySync(revisionsDirectory)
            check(readSnapshot(target) == document) { "Saved note verification failed." }
            pruneOldRevisions(revisionsDirectory)
        } finally {
            temporary.delete()
        }
    }

    override suspend fun stageImport(document: NoteDocument) {
        FileDocumentStore(File(rootDirectory,".imports"),ioDispatcher,directorySync,json).write(document)
    }
    override suspend fun discardInterruptedImports(): Unit = withContext(ioDispatcher) {
        val staging=File(rootDirectory,".imports")
        check(!staging.exists() || staging.deleteRecursively())
    }
    override suspend fun publishImport(documentId: String): Unit = withContext(ioDispatcher) {
        require(SAFE_ID.matches(documentId))
        val source=File(File(rootDirectory,".imports"),documentId)
        val destination=File(rootDirectory,documentId)
        check(!destination.exists() && source.renameTo(destination)) { "Unable to publish imported note." }
        directorySync(rootDirectory)
        check(loadBlocking(documentId) != null)
    }
    override suspend fun discardImport(documentId: String): Unit = withContext(ioDispatcher) {
        require(SAFE_ID.matches(documentId))
        val directory=File(File(rootDirectory,".imports"),documentId)
        check(!directory.exists() || directory.deleteRecursively())
    }

    override suspend fun delete(documentId: String): Unit = withContext(ioDispatcher) {
        require(SAFE_ID.matches(documentId)) { "Unsafe document identity." }
        val documentDirectory = File(rootDirectory, documentId)
        val trashDirectory = File(rootDirectory, TRASH_DIRECTORY).apply {
            check(mkdirs() || isDirectory) { "Unable to create private deletion staging." }
        }
        if (documentDirectory.exists()) {
            val stagedDeletion = File(trashDirectory, "$documentId-${UUID.randomUUID()}")
            check(documentDirectory.renameTo(stagedDeletion)) {
                "Unable to stage the note for deletion."
            }
            directorySync(rootDirectory)
        }
        trashDirectory.listFiles()
            .orEmpty()
            .filter { it.name.startsWith("$documentId-") }
            .forEach { stagedDeletion ->
                check(stagedDeletion.deleteRecursively()) { "Unable to finish deleting the note." }
            }
        directorySync(trashDirectory)
    }

    private fun loadBlocking(documentId: String): NoteDocument? {
        val directory = revisionsDirectory(documentId)
        if (!directory.exists()) return null
        val candidates = revisionFiles(directory)
        if (candidates.isEmpty()) return null
        var lastFailure: Throwable? = null
        candidates.forEach { candidate ->
            try {
                return readSnapshot(candidate)
            } catch (failure: StorageCorruptionException) {
                lastFailure = failure
            }
        }
        throw StorageCorruptionException("No valid saved revision remains.", lastFailure)
    }

    private fun readSnapshot(file: File): NoteDocument {
        if (file.length() !in 1..MAX_SNAPSHOT_BYTES.toLong()) {
            throw StorageCorruptionException("Saved note size is invalid.")
        }
        val encoded = file.readText(Charsets.UTF_8)
        val schemaVersion = try {
            (json.parseToJsonElement(encoded) as? JsonObject)
                ?.get("schemaVersion")
                ?.jsonPrimitive
                ?.intOrNull
        } catch (failure: IllegalArgumentException) {
            throw StorageCorruptionException("Saved note data is invalid.", failure)
        }
        if (schemaVersion == null) {
            throw StorageCorruptionException("Saved note schema is missing.")
        }
        if (schemaVersion !in SUPPORTED_SCHEMA_VERSIONS) {
            throw UnsupportedStorageVersionException(
                "This note was written by an unsupported storage version.",
            )
        }
        val envelope = try {
            json.decodeFromString(
                StoredDocumentEnvelope.serializer(),
                encoded,
            )
        } catch (failure: SerializationException) {
            throw StorageCorruptionException("Saved note data is invalid.", failure)
        }
        return try {
            envelope.document.requireValid()
        } catch (failure: IllegalArgumentException) {
            throw StorageCorruptionException("Saved note values are invalid.", failure)
        }
    }

    private fun revisionsDirectory(documentId: String): File {
        require(SAFE_ID.matches(documentId)) { "Unsafe document identity." }
        return File(File(rootDirectory, documentId), REVISIONS_DIRECTORY)
    }

    private fun revisionFiles(directory: File): List<File> = directory.listFiles()
        .orEmpty()
        .filter { it.isFile && REVISION_FILE.matches(it.name) }
        .sortedByDescending { it.name }

    private fun pruneOldRevisions(directory: File) {
        revisionFiles(directory)
            .drop(RETAINED_REVISIONS)
            .forEach { oldRevision ->
                check(oldRevision.delete()) { "Unable to prune an old recovery revision." }
            }
        directorySync(directory)
    }

    private fun pruneCorruptRevisions(directory: File) {
        directory.listFiles()
            .orEmpty()
            .filter { it.isFile && it.name.endsWith(CORRUPT_SUFFIX) }
            .sortedByDescending { it.lastModified() }
            .drop(RETAINED_CORRUPT_REVISIONS)
            .forEach { damaged ->
                check(damaged.delete()) { "Unable to prune a damaged note revision." }
            }
    }

    private object AndroidDirectorySync {
        fun sync(directory: File) {
            val descriptor = Os.open(
                directory.absolutePath,
                OsConstants.O_RDONLY,
                0,
            )
            try {
                Os.fsync(descriptor)
            } finally {
                Os.close(descriptor)
            }
        }
    }

    private fun revisionFileName(revision: Long): String =
        revision.toString().padStart(REVISION_DIGITS, '0') + SNAPSHOT_SUFFIX

    @Serializable
    private data class StoredDocumentEnvelope(
        val schemaVersion: Int = CURRENT_SCHEMA_VERSION,
        val document: NoteDocument,
    )

    private companion object {
        const val CURRENT_SCHEMA_VERSION = 4
        val SUPPORTED_SCHEMA_VERSIONS = 1..CURRENT_SCHEMA_VERSION
        const val MAX_SNAPSHOT_BYTES = 16 * 1024 * 1024
        const val RETAINED_REVISIONS = 3
        const val RETAINED_CORRUPT_REVISIONS = 1
        const val REVISION_DIGITS = 20
        const val REVISIONS_DIRECTORY = "revisions"
        const val TRASH_DIRECTORY = ".trash"
        const val SNAPSHOT_SUFFIX = ".json"
        const val CORRUPT_SUFFIX = ".corrupt"
        val SAFE_ID = Regex("[A-Za-z0-9_-]{1,64}")
        val REVISION_FILE = Regex("[0-9]{$REVISION_DIGITS}\\.json")
    }
}

internal class StorageCorruptionException(
    message: String,
    cause: Throwable? = null,
) : Exception(message, cause)

internal class UnsupportedStorageVersionException(message: String) : Exception(message)
