package com.andyvale.notetaking.format.xopp

/** External format values, in 72-points-per-inch document coordinates. No input history is inferred. */
data class XoppDocument(val pages: List<XoppPage>)
data class XoppPage(val width: Float, val height: Float, val background: XoppBackground, val layers: List<XoppLayer>)
sealed interface XoppBackground {
    data class Paper(val rgba: String, val style: String) : XoppBackground
    /** Filename is a dependency request, never filesystem authority. Later pages inherit the first request. */
    data class Pdf(val filename: String, val attached: Boolean, val page: Int) : XoppBackground
}
data class XoppLayer(val name: String?, val elements: List<XoppElement>)
data class XoppPoint(val x: Float, val y: Float)
data class XoppBounds(val left: Float, val top: Float, val right: Float, val bottom: Float)
sealed interface XoppElement {
    data class Rectangle(val bounds:XoppBounds,val rgba:String,val fillOpacity:Int,val strokeWidth:Float) : XoppElement
    data class Stroke(val highlighter: Boolean, val rgba: String, val baseWidth: Float,
        val segmentWidths: List<Float>, val points: List<XoppPoint>, val dashes: List<Float> = emptyList()) : XoppElement
    data class Text(val text: String, val font: String, val size: Float, val x: Float, val y: Float, val rgba: String) : XoppElement
    /** Cache bytes remain untrusted until validated by the asset adapter. */
    data class Image(val bounds: XoppBounds, val encoded: ByteArray) : XoppElement
    data class Formula(val source: String, val bounds: XoppBounds, val encoded: ByteArray) : XoppElement
}

/** Fixed aggregate budgets also cover discarded derived previews. Limits are checked before growth. */
data class XoppLimits(
    val compressedBytes: Long = 64L * 1024 * 1024,
    val decompressedBytes: Long = 128L * 1024 * 1024,
    val pages: Int = 3000,
    val layers: Int = 10000,
    val objects: Int = 100000,
    val samples: Int = 1000000,
    val objectCharacters: Int = 16 * 1024 * 1024,
    val decodedAssetBytes: Int = 12 * 1024 * 1024,
    val totalDecodedAssetBytes: Long = 48L * 1024 * 1024,
    val milliseconds: Long = 30000,
)
/** Messages are fixed descriptions, never source contents, dependency paths, or parser internals. */
class XoppRejected(val reason: Reason) : java.io.IOException(reason.description) {
    enum class Reason(val description: String) {
        FORMAT("Choose an ordinary gzip/XML Xournal++ file."),
        INVALID("The Xournal++ file is damaged or contains invalid geometry."),
        LIMIT("The Xournal++ file exceeds the supported resource limits."),
        UNSUPPORTED("The Xournal++ file contains unsupported objects or properties."),
        FONT("The Xournal++ file uses a font outside the bundled DejaVu families and styles."),
        REFERENCE("The Xournal++ file contains an unsafe or unsupported dependency reference."),
    }
}
