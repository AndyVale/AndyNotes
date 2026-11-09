package com.andyvale.notetaking.data.library

import android.content.Context
import android.util.AtomicFile
import com.andyvale.notetaking.core.contracts.*
import com.andyvale.notetaking.core.document.TextDraft
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Conflates keystrokes per document; one application-owned worker publishes AtomicFiles. */
internal class FileTextDraftRepository(private val root: File, scope: CoroutineScope) : TextDraftRepository {
    @Inject constructor(@ApplicationContext context: Context, @ApplicationScope scope: CoroutineScope) :
        this(File(context.filesDir, "text-drafts-v1"), scope)
    private val latest = mutableMapOf<String, Pending>()
    private val lock = Any()
    private var serial = 0L
    private val deletedDocuments = mutableSetOf<String>()
    private val signal = Channel<Unit>(Channel.CONFLATED)
    private val io = Mutex()
    private val mutable = MutableStateFlow<Map<String, DraftWriteState>>(emptyMap())
    override val writes = mutable.asStateFlow()
    private data class Pending(val token: Long, val value: TextDraft?)
    @Serializable private data class Record(val version: Int = 1, val draft: TextDraft)
    init { scope.launch { for (ignored in signal) {
        // A short bounded debounce avoids writing once per key, without depending on screen lifetime.
        delay(200)
        val batch = synchronized(lock) { latest.filterKeys { mutable.value[it]?.pending == true } }
        batch.forEach { (id, pending) ->
            val success = io.withLock {
                if(synchronized(lock) { latest[id]?.token != pending.token })return@withLock true
                try {
                    val file = file(id)
                    if (pending.value == null) { file.delete(); check(!file.baseFile.exists() && !File(file.baseFile.path + ".bak").exists()) }
                    else {
                        val bytes = Json.encodeToString(Record(version=5,draft = pending.value)).encodeToByteArray()
                        check(bytes.size <= MAX_BYTES); check(root.mkdirs() || root.isDirectory)
                        val output = file.startWrite()
                        try { output.write(bytes); file.finishWrite(output) }
                        catch (error: Exception) { file.failWrite(output); throw error }
                    }
                    true
                } catch (cancelled: CancellationException) { throw cancelled }
                catch (_: Exception) { false }
            }
            synchronized(lock) {
                if (latest[id]?.token == pending.token)
                    mutable.update { it + (id to DraftWriteState(failed = !success)) }
            }
        }
    } } }
    private fun file(id: String): AtomicFile {
        require(id.matches(Regex("[A-Za-z0-9_-]{1,100}")))
        return AtomicFile(File(root, "$id.json"))
    }
    override suspend fun read(documentId: String): DraftReadResult = withContext(Dispatchers.IO) {
        synchronized(lock) { latest[documentId] }?.let { return@withContext DraftReadResult.Ready(it.value) }
        io.withLock {
            try {
                val file = file(documentId)
                if (!file.baseFile.exists() && !File(file.baseFile.path + ".bak").exists()) return@withLock DraftReadResult.Ready(null)
                val bytes = file.openRead().use { it.readNBytes(MAX_BYTES + 1) }; check(bytes.size <= MAX_BYTES)
                val record = Json.decodeFromString<Record>(bytes.decodeToString()); check(record.version in 1..5)
                check(record.draft.documentId == documentId)
                DraftReadResult.Ready(record.draft.requireValid())
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { DraftReadResult.Failed }
        }
    }
    override fun save(draft: TextDraft) { draft.requireValid(); enqueue(draft.documentId, draft) }
    override fun clear(documentId: String) = enqueue(documentId, null)
    override suspend fun deleteDocument(documentId: String): Unit = withContext(Dispatchers.IO) {
        val pending=synchronized(lock) {
            deletedDocuments+=documentId
            Pending(++serial,null).also { latest[documentId]=it }
        }
        io.withLock {
            val file=file(documentId)
            file.delete()
            check(!file.baseFile.exists() && !File(file.baseFile.path+".bak").exists())
        }
        synchronized(lock) {
            if(latest[documentId]?.token==pending.token)mutable.update { it - documentId }
        }
    }
    override fun retry(documentId: String) {
        synchronized(lock) { if (documentId !in latest) return; mutable.update { it + (documentId to DraftWriteState(pending = true)) } }
        signal.trySend(Unit)
    }
    private fun enqueue(id: String, draft: TextDraft?) {
        require(id.matches(Regex("[A-Za-z0-9_-]{1,100}")))
        synchronized(lock) {
            if(id in deletedDocuments)return
            latest[id] = Pending(++serial, draft); mutable.update { it + (id to DraftWriteState(pending = true)) }
        }
        signal.trySend(Unit)
    }
    companion object { private const val MAX_BYTES = 2 * 1024 * 1024 }
}
