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
    /** Null geometry is accepted only for recovery of legacy unwrapped drafts. */
    val widthPoints: Float? = null,
    val minimumHeightPoints: Float? = null,
    val heightPoints: Float? = null,
    val backgroundArgb: Long = original?.backgroundArgb ?: 0x00000000,
    val contentType:TextContentType = original?.contentType ?: TextContentType.PLAIN,
    val rendererVersion:Int = original?.rendererVersion ?: 1,
    val fontSizes:List<TextSizeRange> = original?.fontSizes ?: emptyList(),
    val paintedBounds:TextPaintedBounds? = original?.paintedBounds,
    val formulaConversion:FormulaConversion? = null,

) {
    fun requireValid() = apply {
        require(documentId.matches(Regex("[A-Za-z0-9_-]{1,100}")))
        require(pageId.isNotBlank() && elementId.isNotBlank())
        require(text.length <= TextLimits.MAX_CHARACTERS && xPoints.isFinite() && yPoints.isFinite())
        require(selectionStart in 0..text.length && selectionEnd in 0..text.length)
        require((composingStart == -1 && composingEnd == -1) ||
            (composingStart in 0..text.length && composingEnd in composingStart..text.length))
        require(backgroundArgb in 0..0xFFFFFFFFL)
        val geometry=listOf(widthPoints,minimumHeightPoints,heightPoints)
        require(geometry.all { it==null } || geometry.all { it!=null && it.isFinite() && it>0f && it<=TextLimits.MAX_EXTENT_POINTS })
        if(heightPoints!=null && minimumHeightPoints!=null)require(heightPoints>=minimumHeightPoints)
        original?.let { require(it.id == elementId); it.requireValid() }
        formulaConversion?.let { require(original==null && it.elementId.isNotBlank() && it.sha256.matches(Regex("[a-f0-9]{64}"))) }
        require(rendererVersion==1) { "Unsupported text renderer version." }
        validateTextSizes(text,fontSizes);paintedBounds?.requireValid()
        style.requireValid()
    }
}
