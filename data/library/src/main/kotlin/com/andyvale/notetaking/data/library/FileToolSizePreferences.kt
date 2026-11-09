package com.andyvale.notetaking.data.library

import android.util.AtomicFile
import com.andyvale.notetaking.core.contracts.ToolSizePreferences
import com.andyvale.notetaking.core.contracts.ToolSizeState
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

/** Private per-note UI preferences, separate from both document records and global colors. */
internal class FileToolSizePreferences(private val directory: File, private val scope: CoroutineScope) {
    private val entries = ConcurrentHashMap<String, Entry>()

    fun state(documentId: String): StateFlow<ToolSizeState> = entry(documentId).state

    fun selectPenSize(documentId: String, value: Int) = entry(documentId).change { it.copy(pen = value) }

    fun selectEraserSize(documentId: String, value: Int, regular: Boolean) = entry(documentId).change {
        if (regular) it.copy(regularEraser = value) else it.copy(strokeEraser = value)
    }

    fun retry(documentId: String) = entry(documentId).persist()

    private fun entry(documentId: String): Entry {
        require(documentId.isNotBlank() && documentId.length <= 512)
        return entries.computeIfAbsent(documentId) {
            // Identities are keys, never paths. Hashing keeps imported IDs inside this directory.
            val key = MessageDigest.getInstance("SHA-256").digest(documentId.toByteArray(Charsets.UTF_8))
                .joinToString("") { byte -> "%02x".format(byte) }
            Entry(AtomicFile(File(directory, "$key.json")))
        }
    }

    private inner class Entry(private val file: AtomicFile) {
        private val writes = Mutex()
        private val mutable = MutableStateFlow(ToolSizeState(isLoading = true))
        val state = mutable.asStateFlow()

        init {
            // Application scope uses Dispatchers.IO and outlives individual editor screens.
            scope.launch {
                writes.withLock {
                    try {
                        val sizes = if (file.baseFile.exists() || File(file.baseFile.path + ".bak").exists()) {
                            val bytes = file.openRead().use { it.readNBytes(MAX_BYTES + 1) }
                            if (bytes.size > MAX_BYTES) throw IOException("Preferences too large")
                            val record = Json.decodeFromString<Record>(bytes.decodeToString())
                            require(record.version == 1)
                            ToolSizePreferences(record.pen, record.strokeEraser, record.regularEraser)
                        } else ToolSizePreferences()
                        mutable.value = ToolSizeState(sizes)
                    } catch (_: IOException) {
                        mutable.value = ToolSizeState(saveFailed = true)
                    } catch (_: SerializationException) {
                        mutable.value = ToolSizeState(saveFailed = true)
                    } catch (_: IllegalArgumentException) {
                        mutable.value = ToolSizeState(saveFailed = true)
                    }
                }
            }
        }

        fun change(update: (ToolSizePreferences) -> ToolSizePreferences) {
            if (mutable.value.isLoading) return
            mutable.update { it.copy(sizes = update(it.sizes)) }
            persist()
        }

        fun persist() {
            if (mutable.value.isLoading) return
            scope.launch {
                writes.withLock {
                    val sizes = mutable.value.sizes
                    try {
                        val bytes = Json.encodeToString(Record(version = 1, pen = sizes.pen,
                            strokeEraser = sizes.strokeEraser, regularEraser = sizes.regularEraser)).encodeToByteArray()
                        val output = file.startWrite()
                        try {
                            output.write(bytes)
                            file.finishWrite(output)
                        } catch (error: IOException) {
                            file.failWrite(output)
                            throw error
                        }
                        mutable.update { it.copy(saveFailed = false) }
                    } catch (_: IOException) {
                        mutable.update { it.copy(saveFailed = true) }
                    }
                }
            }
        }
    }

    @Serializable private data class Record(val version: Int, val pen: Int,
        val strokeEraser: Int, val regularEraser: Int)

    private companion object { const val MAX_BYTES = 1024 }
}
