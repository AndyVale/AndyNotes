package com.andyvale.notetaking.data.library

import android.system.Os
import android.system.OsConstants
import com.andyvale.notetaking.core.document.NoteDocument
import com.andyvale.notetaking.core.document.NotePage
import com.andyvale.notetaking.core.document.NoteLayer
import com.andyvale.notetaking.core.document.toSummary
import java.lang.ref.WeakReference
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
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.decodeFromStream
import com.andyvale.notetaking.core.document.DocumentSummary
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
        val documents = mutableListOf<DocumentSummary>()
        val warnings = mutableListOf<String>()
        rootDirectory.listFiles()
            .orEmpty()
            .filter { it.isDirectory && SAFE_ID.matches(it.name) }
            .forEach { directory ->
                runCatching { loadSummaryBlocking(directory.name) }
                    .onSuccess { document -> if (document != null) documents += document }
                    .onFailure { warnings += "A stored note could not be read." }
            }
        StoreScan(documents=emptyList(),warnings=warnings,
            summaries=documents.sortedByDescending { it.updatedAtEpochMillis })
    }

    override suspend fun load(documentId: String): NoteDocument? = withContext(ioDispatcher) {
        loadBlocking(documentId)
    }

    override suspend fun open(id:String):Opening? = withContext(ioDispatcher) {
        var opening:Opening?=null
        val document=loadBlocking(id) { opening=it } ?: return@withContext null
        opening ?: Opening(document)
    }

    private data class LegacyRead(val file:File,val bytes:Long,val modified:Long,val schema:Int,val document:WeakReference<NoteDocument>)
    @Volatile private var legacyRead:LegacyRead?=null
    private fun fileDigest(file:File):String {
        val digest=java.security.MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered().use { input ->
            val buffer=ByteArray(65536)
            while(true) { val count=input.read(buffer);if(count<0)break;digest.update(buffer,0,count) }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private data class CachedPage(val layers:WeakReference<List<NoteLayer>>,val blob:PageBlob?)
    // Bound weak reuse metadata by pages, so opening a few small notes cannot
    // displace a dense document. One maximum-size document fits in the budget.
    private val pageCache = LinkedHashMap<String, Map<String, CachedPage>>(8, 0.75f, true)
    private var cachedPages = 0

    private fun rememberPages(id: String, records: Map<String, CachedPage>) = synchronized(pageCache) {
        cachedPages -= pageCache.put(id, records)?.size ?: 0
        cachedPages += records.size
        val oldest = pageCache.entries.iterator()
        while (cachedPages > MAX_PAGES) {
            cachedPages -= oldest.next().value.size
            oldest.remove()
        }
    }

    override suspend fun write(document: NoteDocument): Unit = withContext(ioDispatcher) {
        check(document.pages.none { it.pendingContent })
        val metadata=metadata(document).requireValid()
        check(document.pages.size<=MAX_PAGES) { "The note exceeds the supported page count." }
        val elementIds=HashSet<String>()
        document.pages.forEach { p -> p.layers.forEach { l -> l.elements.forEach { check(elementIds.add(it.id)) { "Duplicate stroke identity." } } } }
        val directory=revisionsDirectory(document.id).apply { check(mkdirs() || isDirectory) }
        val blobs=File(directory.parentFile,"pages").apply { check(mkdirs() || isDirectory) }
        val previous=synchronized(pageCache) { pageCache[document.id] }.orEmpty()
        val references=linkedMapOf<String,PageBlob?>()
        document.pages.forEach { page ->
            val cached=previous[page.id]
            references[page.id]=when {
                cached!=null && cached.layers.get()===page.layers &&
                    (cached.blob==null || File(blobs,cached.blob.sha256+".page").let { it.isFile && it.length()==cached.blob.bytes }) -> cached.blob
                page.layers.all { it.elements.isEmpty() } -> null
                else -> {
                    val pending=File(blobs,".${UUID.randomUUID()}.tmp")
                    try {
                        val blob=PageBinaryCodec.write(pending,page.layers)
                        val target=File(blobs,blob.sha256+".page")
                        if(target.exists())PageBinaryCodec.verify(target,blob)
                        else { check(pending.renameTo(target));PageBinaryCodec.verify(target,blob) }
                        blob
                    } finally { pending.delete() }
                }
            }
        }
        directorySync(blobs)
        directorySync(checkNotNull(directory.parentFile))
        directorySync(rootDirectory)
        val envelope=StoredDocumentEnvelope(document=metadata,pageBlobs=references)
        val encoded=json.encodeToString(StoredDocumentEnvelope.serializer(),envelope).encodeToByteArray()
        check(encoded.size<=MAX_MANIFEST_BYTES) { "The note metadata exceeds the supported size." }
        val target=File(directory,revisionFileName(document.revision))
        if(target.exists()) {
            try {
                val cached=legacyRead?.takeIf { it.file==target && it.bytes==target.length() && it.modified==target.lastModified() && it.document.get()===document }
                val existing=if(cached==null)readEnvelope(target) else StoredDocumentEnvelope(cached.schema,document)

                val same=if(existing.schemaVersion==CURRENT_SCHEMA_VERSION) existing==envelope
                    else if(existing.schemaVersion>=5) readSnapshot(target)==document else existing.document==document
                check(same) { "A different note revision already uses this identity." }
                directorySync(directory)
                if(existing.schemaVersion==CURRENT_SCHEMA_VERSION)return@withContext
                // A verified old snapshot remains available until the new manifest is durable.
                val backup=File(directory,target.name.removeSuffix(".json")+".legacy.json")
                val expected=fileDigest(target)
                if(!backup.exists() || fileDigest(backup)!=expected) {
                    val staged=File(directory,".${UUID.randomUUID()}.legacy.tmp")
                    try {
                        FileOutputStream(staged).use { output -> target.inputStream().use { it.copyTo(output) };output.fd.sync() }
                        check(fileDigest(staged)==expected) { "Legacy recovery verification failed." }
                        try { Files.move(staged.toPath(),backup.toPath(),StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING) }
                        catch(_:AtomicMoveNotSupportedException) { check(staged.renameTo(backup)) }
                        directorySync(directory)
                    } finally { staged.delete() }
                }
            } catch(_:StorageCorruptionException) {
                check(target.renameTo(File(directory,".${target.name}.${UUID.randomUUID()}.corrupt")))
                directorySync(directory);pruneCorruptRevisions(directory)
            }
        }
        val temporary=File(directory,".${target.name}.${UUID.randomUUID()}.tmp")
        try {
            FileOutputStream(temporary).use { it.write(encoded);it.fd.sync() }
            try { Files.move(temporary.toPath(),target.toPath(),StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING) }
            catch(_:AtomicMoveNotSupportedException) { check(temporary.renameTo(target)) }
            directorySync(directory)
            check(readEnvelope(target)==envelope) { "Saved note verification failed." }
            rememberPages(document.id, document.pages.associate {
                it.id to CachedPage(WeakReference(it.layers), references[it.id])
            })
            document.pages.forEach { page -> references[page.id]?.let { page.markVerifiedRecord(it.sha256) } }
            pruneOldRevisions(directory)
            prunePageBlobs(directory)
        } finally { temporary.delete() }
    }

    private fun metadata(document:NoteDocument)=document.copy(pages=document.pages.map { page ->
        page.copy(layers=page.layers.map { it.copy(elements=emptyList()) })
    })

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

    private fun loadBlocking(documentId: String,stage:((Opening)->Unit)?=null): NoteDocument? {
        val directory = revisionsDirectory(documentId)
        if (!directory.exists()) return null
        val candidates = revisionFiles(directory)
        if (candidates.isEmpty()) return null
        var lastFailure: Throwable? = null
        candidates.forEach { candidate ->
            try {
                return readSnapshot(candidate,stage)
            } catch (failure: StorageCorruptionException) {
                lastFailure = failure
            }
        }
        throw StorageCorruptionException("No valid saved revision remains.", lastFailure)
    }

    private fun storageVersion(file:File):Int {
        val prefix=file.inputStream().use { it.readNBytes(1024).toString(Charsets.UTF_8) }
        return Regex("\"schemaVersion\"\\s*:\\s*(\\d+)").find(prefix)?.groupValues?.get(1)?.toIntOrNull()
            ?: (json.parseToJsonElement(file.readText()) as? JsonObject)?.get("schemaVersion")?.jsonPrimitive?.intOrNull
            ?: throw StorageCorruptionException("Saved note schema is missing.")
    }

    @Serializable private data class SummaryDocument(val id:String,val title:String,val revision:Long,val updatedAtEpochMillis:Long)
    @Serializable private data class SummaryEnvelope(val schemaVersion:Int,val document:SummaryDocument)
    @OptIn(ExperimentalSerializationApi::class)
    private fun loadSummaryBlocking(documentId:String):DocumentSummary? {
        val files=revisionFiles(revisionsDirectory(documentId))
        if(files.isEmpty())return null
        files.forEach { file ->
            try {
                val version=storageVersion(file)
                if(version !in SUPPORTED_SCHEMA_VERSIONS)throw UnsupportedStorageVersionException("This note requires a newer storage version.")
                check(file.length() in 1..MAX_LEGACY_BYTES)
                val summary=file.inputStream().buffered().use { json.decodeFromStream(SummaryEnvelope.serializer(),it) }.document
                check(summary.id==documentId && summary.revision>=0 && summary.title.isNotBlank())
                return DocumentSummary(summary.id,summary.title,summary.revision,summary.updatedAtEpochMillis)
            } catch(e:UnsupportedStorageVersionException) { throw e }
            catch(_:Exception) { /* An earlier retained revision may still be readable. */ }
        }
        throw StorageCorruptionException("No readable note summary remains.")
    }

    private fun readEnvelope(file:File):StoredDocumentEnvelope {
        if(file.length() !in 1..MAX_LEGACY_BYTES)throw StorageCorruptionException("Saved note size is invalid.")
        try {
            val version=storageVersion(file)
            if(version !in SUPPORTED_SCHEMA_VERSIONS)throw UnsupportedStorageVersionException("This note was written by an unsupported storage version.")
            if(version>=5 && file.length()>MAX_MANIFEST_BYTES)throw StorageCorruptionException("Saved note metadata is too large.")
            return json.decodeFromString(StoredDocumentEnvelope.serializer(),file.readText())
        } catch(e:UnsupportedStorageVersionException) { throw e }
        catch(e:StorageCorruptionException) { throw e }
        catch(e:Exception) { throw StorageCorruptionException("Saved note data is invalid.",e) }
    }

    private fun readSnapshot(file:File,stage:((Opening)->Unit)?=null):NoteDocument {
        val envelope=readEnvelope(file)
        try {
            val document=envelope.document
            if(envelope.schemaVersion<5) {
                document.requireValid()
                legacyRead=LegacyRead(file,file.length(),file.lastModified(),envelope.schemaVersion,WeakReference(document))
                return document
            }
            document.requireValid()
            check(envelope.pageBlobs.keys==document.pages.map { it.id }.toSet())
            val directory=File(checkNotNull(checkNotNull(file.parentFile).parentFile),"pages")
            envelope.pageBlobs.values.filterNotNull().forEach { blob ->
                check(blob.sha256.matches(Regex("[a-f0-9]{64}")) && blob.bytes in 12..PageBinaryCodec.MAX_PAGE_BYTES)
                check(File(directory,blob.sha256+".page").let { it.isFile && it.length()==blob.bytes })
            }
            fun verified(page:NotePage):NotePage {
                val blob=envelope.pageBlobs[page.id] ?: return page
                val layers=PageBinaryCodec.read(File(directory,blob.sha256+".page"),blob)
                check(layers.map { it.id }==page.layers.map { it.id })
                return page.copy(layers=layers).also { it.markVerifiedRecord(blob.sha256) }
            }
            if(stage!=null && document.pages.drop(1).any { envelope.pageBlobs[it.id]!=null }) {
                val pages=document.pages.associateBy { it.id }
                val initial=document.copy(pages=document.pages.mapIndexed { index,page ->
                    if(index==0) verified(page) else page.copy(pendingContent=envelope.pageBlobs[page.id]!=null)
                }).requireValid()
                val cached=initial.pages.filterNot { it.pendingContent }.associate {
                    it.id to CachedPage(WeakReference(it.layers),envelope.pageBlobs[it.id])
                }.toMutableMap()
                stage(Opening(initial) { id ->
                    withContext(ioDispatcher) {
                        val page=verified(pages.getValue(id))
                        cached[id]=CachedPage(WeakReference(page.layers),envelope.pageBlobs[id])
                        if(cached.size==pages.size) rememberPages(initial.id, cached.toMap())
                        page
                    }
                })
                return initial
            }
            val loaded=document.copy(pages=document.pages.map(::verified)).requireValid()
            rememberPages(loaded.id, loaded.pages.associate {
                it.id to CachedPage(WeakReference(it.layers),envelope.pageBlobs[it.id])
            })
            return loaded
        } catch(e:UnsupportedStorageVersionException) { throw e }
        catch(e:Exception) { throw StorageCorruptionException("Saved page data is invalid.",e) }
    }

    private fun prunePageBlobs(directory:File) {
        val retained=HashSet<String>()
        // Preserve dependencies of all retained valid revisions; uncertainty forbids reclamation.
        try { revisionFiles(directory).forEach { file ->
            if(storageVersion(file)>=5)readEnvelope(file).pageBlobs.values.filterNotNull().forEach { retained+=it.sha256+".page" }
        } } catch(_:Exception) { return }
        File(directory.parentFile,"pages").listFiles().orEmpty().filter { it.name.endsWith(".page") && it.name !in retained }
            .forEach { check(it.delete()) { "Unable to prune unused page recovery data." } }
    }

    private fun revisionsDirectory(documentId: String): File {
        require(SAFE_ID.matches(documentId)) { "Unsafe document identity." }
        return File(File(rootDirectory, documentId), REVISIONS_DIRECTORY)
    }

    private fun revisionFiles(directory: File): List<File> = directory.listFiles()
        .orEmpty()
        .filter { it.isFile && REVISION_FILE.matches(it.name) }
        .sortedWith(compareByDescending<File> { it.name.take(REVISION_DIGITS) }.thenBy { it.name.contains(".legacy.") })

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
        val pageBlobs: Map<String,PageBlob?> = emptyMap(),
    )

    private companion object {
        const val MAX_PAGES = 10_000
        const val CURRENT_SCHEMA_VERSION = 15
        val SUPPORTED_SCHEMA_VERSIONS = 1..CURRENT_SCHEMA_VERSION
        const val MAX_MANIFEST_BYTES = 16 * 1024 * 1024
        const val MAX_LEGACY_BYTES = 128L * 1024 * 1024
        const val RETAINED_REVISIONS = 3
        const val RETAINED_CORRUPT_REVISIONS = 1
        const val REVISION_DIGITS = 20
        const val REVISIONS_DIRECTORY = "revisions"
        const val TRASH_DIRECTORY = ".trash"
        const val SNAPSHOT_SUFFIX = ".json"
        const val CORRUPT_SUFFIX = ".corrupt"
        val SAFE_ID = Regex("[A-Za-z0-9_-]{1,64}")
        val REVISION_FILE = Regex("[0-9]{$REVISION_DIGITS}(?:\\.legacy)?\\.json")
    }
}

internal class StorageCorruptionException(
    message: String,
    cause: Throwable? = null,
) : Exception(message, cause)

internal class UnsupportedStorageVersionException(message: String) : Exception(message)
