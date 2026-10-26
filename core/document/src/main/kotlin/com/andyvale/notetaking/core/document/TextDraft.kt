package com.andyvale.notetaking.core.document

import kotlinx.serialization.Serializable

/** A draft is recovery data, never an applied document revision. */
@Serializable
data class TextDraft(
    val documentId: String,
    val pageId: String,
    val elementId: String,
    val text: String,
    val style: TextStyle,
    val xPoints: Float,
    val yPoints: Float,
    val original: DocumentElement.TextElement? = null,
    val selectionStart: Int = text.length,
    val selectionEnd: Int = selectionStart,
    val composingStart: Int = -1,
    val composingEnd: Int = -1,
) {
    fun requireValid() = apply {
        require(documentId.matches(Regex("[A-Za-z0-9_-]{1,100}")))
        require(pageId.isNotBlank() && elementId.isNotBlank())
        require(text.length <= TextLimits.MAX_CHARACTERS && xPoints.isFinite() && yPoints.isFinite())
        require(selectionStart in 0..text.length && selectionEnd in 0..text.length)
        require((composingStart == -1 && composingEnd == -1) ||
            (composingStart in 0..text.length && composingEnd in composingStart..text.length))
        original?.let { require(it.id == elementId); it.requireValid() }
        style.requireValid()
    }
}
