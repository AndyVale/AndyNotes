package com.andyvale.notetaking.core.document

import kotlinx.serialization.Serializable

@Serializable
enum class TextFont { SANS, SERIF, MONO }

/** One uniform style per text box; sizes are physical points, independent of zoom. */
@Serializable
data class TextStyle(
    val font: TextFont = TextFont.SANS,
    val sizePoints: Float = 12f,
    val colorArgb: Long = 0xFF000000,
    val bold: Boolean = false,
    val italic: Boolean = false,
) {
    fun requireValid() = apply {
        require(sizePoints.isFinite() && sizePoints in 1f..512f) { "Text size must be between 1 and 512 pt." }
        require(colorArgb in 0..0xFFFFFFFFL) { "Invalid text color." }
    }
}

/** Bounds protect one layout operation, not the number of boxes/pages in a note. */
object TextLimits {
    const val MAX_CHARACTERS = 100_000
    const val MAX_LINES = 10_000
    const val MAX_EXTENT_POINTS = 1_000_000f
    fun requireValid(body: String) {
        require(body.isNotBlank()) { "Enter some text." }
        require(body.length <= MAX_CHARACTERS) { "A text box supports up to 100,000 characters." }
        require(body.count { it == '\n' } < MAX_LINES) { "A text box supports up to 10,000 lines." }
        require(!body.contains('\u0000')) { "Text contains an unsupported character." }
        var index=0
        while(index<body.length) {
            val char=body[index++]
            if(char.isHighSurrogate()) {
                require(index<body.length && body[index].isLowSurrogate()) { "Text contains an invalid Unicode sequence." }
                index++
            } else require(!char.isLowSurrogate()) { "Text contains an invalid Unicode sequence." }
        }
    }
}
