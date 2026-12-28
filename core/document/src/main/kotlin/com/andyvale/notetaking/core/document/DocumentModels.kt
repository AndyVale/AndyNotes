package com.andyvale.notetaking.core.document

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** Physical document dimensions are stored in points, where 72 points equal one inch. */
object PaperSizes {
    const val A4_WIDTH_POINTS: Float = 595.2756f
    const val A4_HEIGHT_POINTS: Float = 841.8898f
}

@Serializable
data class NoteDocument(
    val id: String,
    val title: String,
    val revision: Long,
    val createdAtEpochMillis: Long,
    val updatedAtEpochMillis: Long,
    val pages: List<NotePage>,
    val newPagePreset: PaperSettings? = null,
    val importedSource: ImportedSource? = null,
    val importedCompanion:ImportedSource? = null,
    val importWarnings:List<String> = emptyList(),
)

@Serializable
data class NotePage(
    val id: String,
    val widthPoints: Float,
    val heightPoints: Float,
    val background: PageBackground,
    val layers: List<NoteLayer>,
    /** Metadata only. Never render, edit or persist until the page record is verified. */
    @kotlinx.serialization.Transient val pendingContent: Boolean = false,
) {
    /** Derived storage identity. Deliberately excluded from equality, serialization and copy(). */
    @kotlinx.serialization.Transient @Volatile
    var verifiedRecord:String?=null
        private set

    fun markVerifiedRecord(sha256:String) {
        require(!pendingContent && sha256.length==64)
        verifiedRecord=sha256
    }
}

@Serializable
sealed interface PageBackground {
    @Serializable
    @SerialName("xopp_paper")
    data class XoppPaper(val colorArgb: Long, val style: XoppPaperStyle) : PageBackground
    @Serializable
    @SerialName("pdf")
    data class Pdf(val asset: PdfAssetReference, val pageIndex: Int, val geometry: PdfPageGeometry) : PageBackground

    @Serializable
    @SerialName("blank")
    data object Blank : PageBackground

    @Serializable
    @SerialName("ruled")
    data class Ruled(
        val spacingPoints: Float = DEFAULT_SPACING_POINTS,
        val lineColorArgb: Long = DEFAULT_LINE_COLOR_ARGB,
    ) : PageBackground

    @Serializable
    @SerialName("square_grid")
    data class SquareGrid(
        val spacingPoints: Float = DEFAULT_SPACING_POINTS,
        val lineColorArgb: Long = DEFAULT_LINE_COLOR_ARGB,
    ) : PageBackground

    companion object {
        const val DEFAULT_SPACING_POINTS: Float = 24f
        const val DEFAULT_LINE_COLOR_ARGB: Long = 0xFFD7DEE8
    }
}

@Serializable
data class NoteLayer(
    val id: String,
    val elements: List<DocumentElement>,
    val name: String? = null,
)

@Serializable
sealed interface DocumentElement {
    val id: String

    /** Physical vector geometry; optional observed input remains separate from imported data. */
    @Serializable
    @SerialName("native_stroke")
    data class NativeStroke(
        override val id: String,
        val points: List<NativePoint>,
        val baseWidth: Float,
        val segmentWidths: List<Float>,
        val colorArgb: Long,
        val highlighter: Boolean,
        val pattern: StrokePattern = StrokePattern(),
        /** Observed input for captured ink/shape geometry; absent for imported physical geometry. */
        val sourceInk: InkStroke? = null,
        /** Explicit fitted geometry and immutable capture provenance; absent for imported vectors. */
        val recognition: RecognizedInk? = null,
        /** A break before these point indices starts a new path without painting the connecting segment. */
        val pathBreaks: List<Int> = emptyList(),
    ) : DocumentElement {
        @kotlinx.serialization.Transient
        @Volatile internal var geometryValidated: Boolean = false
    }

    /** A placement shares its immutable source when copied or moved. */
    @Serializable
    @SerialName("native_graphic")
    data class NativeGraphic(
        override val id: String,
        val xPoints: Float,
        val yPoints: Float,
        val widthPoints: Float,
        val heightPoints: Float,
        val kind: NativeGraphicKind,
        @SerialName("encodedAsset") val asset: GraphicAsset,
        val source: String? = null,
        val rectangle:NativeRectangleStyle? = null,
    ) : DocumentElement {
        constructor(
            id: String, xPoints: Float, yPoints: Float, widthPoints: Float, heightPoints: Float,
            kind: NativeGraphicKind, encodedAsset: String, source: String? = null,
            rectangle: NativeRectangleStyle? = null,
        ) : this(id, xPoints, yPoints, widthPoints, heightPoints, kind,
            GraphicAsset.fromBase64(encodedAsset), source, rectangle)
    }

    /** Source text plus measured layout bounds; no platform layout/renderer objects are stored. */
    @Serializable
    @SerialName("text")
    data class TextElement(
        override val id: String,
        val text: String,
        val style: TextStyle,
        val xPoints: Float,
        val yPoints: Float,
        val widthPoints: Float,
        val heightPoints: Float,
        val layoutVersion: Int = 1,
        /** Minimum user-requested frame height; automatic wrapping may grow beyond it. */
        val minimumHeightPoints: Float = heightPoints,
        val backgroundArgb: Long = 0x00000000,
        val contentType: TextContentType = TextContentType.PLAIN,
        val rendererVersion: Int = 1,
        val fontSizes: List<TextSizeRange> = emptyList(),
        val paintedBounds: TextPaintedBounds? = null,
        /** Native unwrapped text uses its matching desktop font shaping policy. */
        val nativeLayout: Boolean = false,

    ) : DocumentElement {
        // Strings are immutable; unchanged boxes must not rescan all characters
        // when a later pen command validates the document. Copies validate anew.
        @kotlinx.serialization.Transient
        @Volatile internal var bodyValidated: Boolean = false
    }

    @Serializable
    @SerialName("ink_stroke")
    data class InkStroke(
        override val id: String,
        val brush: InkBrush,
        val samples: List<StrokeSample>,
        val captureOrder: Long,
    ) : DocumentElement {
        @kotlinx.serialization.Transient
        @Volatile internal var samplesValidated: Boolean = false
    }
}

@Serializable
data class InkBrush(
    val family: InkBrushFamily,
    val colorArgb: Long,
    val sizePoints: Float,
    val epsilonPoints: Float,
)

@Serializable
enum class InkBrushFamily {
    PRESSURE_PEN,
}

@Serializable
data class StrokeSample(
    val xPoints: Float,
    val yPoints: Float,
    val elapsedTimeMillis: Long,
    val pressure: Float? = null,
    val tiltRadians: Float? = null,
    val orientationRadians: Float? = null,
    /** True for geometric cut boundaries; these are not observed pen input. */
    val isInterpolated: Boolean = false,
)

data class DocumentSummary(
    val id: String,
    val title: String,
    val durableRevision: Long,
    val updatedAtEpochMillis: Long,
)

fun NoteDocument.toSummary(): DocumentSummary = DocumentSummary(
    id = id,
    title = title,
    durableRevision = revision,
    updatedAtEpochMillis = updatedAtEpochMillis,
)

fun NoteDocument.requireValid(): NoteDocument = apply {
    importedSource?.let {
        require(it.assetId.matches(Regex("[A-Za-z0-9_-]{1,100}")))
        require(it.sha256.matches(Regex("[a-f0-9]{64}")))
        require(it.mappingVersion == 1)
    }
    require(importWarnings.size<=10 && importWarnings.all { it.length<=1024 })
    importedCompanion?.let { require(it.assetId.matches(Regex("[A-Za-z0-9_-]{1,100}")) && it.sha256.matches(Regex("[a-f0-9]{64}")) && it.mappingVersion==1) }
    require(id.isNotBlank()) { "Document identity must not be blank." }
    require(normalizeLibraryName(title) == title) { "Document title is invalid." }
    require(revision >= 0) { "Document revision must not be negative." }
    require(createdAtEpochMillis >= 0) { "Document creation time must not be negative." }
    require(updatedAtEpochMillis >= createdAtEpochMillis) {
        "Document update time must not precede its creation time."
    }
    require(pages.isNotEmpty()) { "A document must contain at least one page." }
    newPagePreset?.requireValid()

    val pageIds = HashSet<String>()
    val layerIds = HashSet<String>()
    val elementIds = HashSet<String>()
    pages.forEach { page ->
        require(page.id.isNotBlank()) { "Page identity must not be blank." }
        require(pageIds.add(page.id)) { "Page identities must be unique." }
        require(page.widthPoints.isFinite() && page.widthPoints > 0f)
        require(page.heightPoints.isFinite() && page.heightPoints > 0f)
        page.background.requireValid()
        (page.background as? PageBackground.Pdf)?.let { pdf ->
            require(page.widthPoints == pdf.geometry.widthPoints.toFloat() &&
                page.heightPoints == pdf.geometry.heightPoints.toFloat()) { "PDF page dimensions must match the original geometry." }
        }
        require(page.layers.isNotEmpty()) { "Every page must contain an editable layer." }
        page.layers.forEach { layer ->
            require((layer.name?.length ?: 0)<=1024)
            require(layer.id.isNotBlank()) { "Layer identity must not be blank." }
            require(layerIds.add(layer.id)) { "Layer identities must be unique." }
            layer.elements.forEach { element ->
                require(elementIds.add(element.id)) { "Element identities must be unique." }
                when (element) {
                    is DocumentElement.NativeGraphic -> element.requireValid()
                    is DocumentElement.NativeStroke -> element.requireValid()
                    is DocumentElement.InkStroke -> element.requireValid()
                    is DocumentElement.TextElement -> element.requireValid()
                }
            }
        }
    }
}

fun PageBackground.requireValid(): PageBackground = apply {
    when (this) {
        is PageBackground.Pdf -> {
            require(pageIndex >= 0)
            require(asset.documentId.matches(Regex("[A-Za-z0-9_-]{1,100}")))
            require(asset.assetId.matches(Regex("[A-Za-z0-9_-]{1,100}")))
            require(asset.sha256.matches(Regex("[a-f0-9]{64}")))
            geometry.requireValid()
        }
        PageBackground.Blank -> Unit
        is PageBackground.XoppPaper -> require(colorArgb in 0..0xFFFFFFFFL)
        is PageBackground.Ruled -> require(spacingPoints.isFinite() && spacingPoints > 0f) {
            "Ruled-paper spacing must be positive."
        }
        is PageBackground.SquareGrid -> require(spacingPoints.isFinite() && spacingPoints > 0f) {
            "Grid spacing must be positive."
        }
    }
}

fun NotePage.hasEditableContent(): Boolean = layers.any { it.elements.isNotEmpty() }

fun DocumentElement.InkStroke.requireValid(): DocumentElement.InkStroke = apply {
    require(id.isNotBlank()) { "Stroke identity must not be blank." }
    require(samples.isNotEmpty()) { "A stroke must contain at least one observed sample." }
    require(captureOrder >= 0) { "Capture order must not be negative." }
    require(brush.sizePoints.isFinite() && brush.sizePoints > 0f)
    require(brush.epsilonPoints.isFinite() && brush.epsilonPoints >= 0f)
    if(!samplesValidated) {
    if(samples is PackedStrokeSamples) samples.requireValid() else samples.forEach { sample ->
        require(sample.xPoints.isFinite() && sample.yPoints.isFinite())
        require(sample.elapsedTimeMillis >= 0)
        require(sample.pressure == null || (sample.pressure.isFinite() && sample.pressure >= 0f))
        require(sample.tiltRadians == null || sample.tiltRadians.isFinite())
        require(sample.orientationRadians == null || sample.orientationRadians.isFinite())
    }
    samplesValidated=true
    }
}

object DocumentFactory {
    const val DEFAULT_TITLE = "Untitled note"

    fun blankA4(
        documentId: String,
        pageId: String,
        layerId: String,
        createdAtEpochMillis: Long,
        title: String = DEFAULT_TITLE,
    ): NoteDocument = NoteDocument(
        id = documentId,
        title = title,
        revision = 0,
        createdAtEpochMillis = createdAtEpochMillis,
        updatedAtEpochMillis = createdAtEpochMillis,
        pages = listOf(
            NotePage(
                id = pageId,
                widthPoints = PaperSizes.A4_WIDTH_POINTS,
                heightPoints = PaperSizes.A4_HEIGHT_POINTS,
                background = PageBackground.Blank,
                layers = listOf(
                    NoteLayer(
                        id = layerId,
                        elements = emptyList(),
                    ),
                ),
            ),
        ),
    ).requireValid()
}
