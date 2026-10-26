package com.andyvale.notetaking.core.contracts

import com.andyvale.notetaking.core.document.TextDraft
import com.andyvale.notetaking.core.document.TextStyle
import kotlinx.coroutines.flow.StateFlow

data class DraftWriteState(val pending: Boolean = false, val failed: Boolean = false)
sealed interface DraftReadResult {
    data class Ready(val draft: TextDraft?) : DraftReadResult
    data object Failed : DraftReadResult
}

/** App-owned ordered writer survives screen destruction; drafts are not document autosave. */
interface TextDraftRepository {
    val writes: StateFlow<Map<String, DraftWriteState>>
    suspend fun read(documentId: String): DraftReadResult
    fun save(draft: TextDraft)
    fun clear(documentId: String)
    fun retry(documentId: String)
    /** Durable deletion; an earlier queued draft must not recreate a deleted note's private text. */
    suspend fun deleteDocument(documentId: String)
}

data class TextMeasurement(val widthPoints: Float, val heightPoints: Float)
fun interface TextMeasurer {
    suspend fun measure(text: String, style: TextStyle): TextMeasurement
}
