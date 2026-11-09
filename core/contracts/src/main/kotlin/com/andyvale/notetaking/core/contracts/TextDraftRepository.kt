package com.andyvale.notetaking.core.contracts

import com.andyvale.notetaking.core.document.TextDraft
import com.andyvale.notetaking.core.document.*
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

data class TextMeasurement(val widthPoints: Float, val heightPoints: Float,val paintedBounds:TextPaintedBounds?=null)
fun interface TextMeasurer {
    suspend fun measureNative(text:String,style:TextStyle):TextMeasurement = measure(text,style,null)
    suspend fun measure(text: String, style: TextStyle, widthPoints: Float?): TextMeasurement
    suspend fun measureContent(text:String,style:TextStyle,widthPoints:Float?,type:TextContentType,sizes:List<TextSizeRange>):TextMeasurement {
        require(type==TextContentType.PLAIN && sizes.isEmpty()) { "Formatted text layout is unavailable." }
        return measure(text,style,widthPoints)
    }
    suspend fun atomicRanges(text:String,type:TextContentType):List<TextSourceRange> {
        require(type==TextContentType.PLAIN) { "Formatted text layout is unavailable." };return emptyList()
    }
}
