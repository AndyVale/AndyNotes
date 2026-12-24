package com.andyvale.notetaking.core.contracts

import com.andyvale.notetaking.core.document.NoteDocument
import com.andyvale.notetaking.core.document.PdfAssetReference
import java.io.FileInputStream
import java.io.InputStream

/** Open leases pin readable bytes even if the owning note is concurrently deleted. */
interface AssetStore {
    /** Immutable recovery original, owned before an imported note can be published. */
    suspend fun putOriginal(documentId: String, source: com.andyvale.notetaking.core.document.ImportedSource, input: InputStream) {
        throw UnsupportedOperationException("Original import storage is unavailable.")
    }
    suspend fun openOriginal(documentId: String, source: com.andyvale.notetaking.core.document.ImportedSource): FileInputStream {
        throw UnsupportedOperationException("Original import storage is unavailable.")
    }
    suspend fun putPdf(reference: PdfAssetReference, input: InputStream)
    suspend fun openPdf(reference: PdfAssetReference): FileInputStream
    suspend fun deleteDocumentAssets(documentId: String)
    /** Startup recovery only; retain assets belonging to imports active in this process. */
    suspend fun discardUnpublishedAssets(documentIds: Set<String>) {}
}

data class PdfProgress(val message: String, val fraction: Float? = null, val canCancel: Boolean = true)
sealed interface PdfImportOutcome {
    data class Imported(val documentId: String) : PdfImportOutcome
    data class Failed(val message: String) : PdfImportOutcome
}
sealed interface PdfExportOutcome {
    data object Exported : PdfExportOutcome
    data class Failed(val message: String) : PdfExportOutcome
}
/** Viewing output bakes static appearances; annotation output retains PDF annotation layers.
 * Handwriting is a vector Stamp group per page, not individual editable PDF Ink strokes.
 */
enum class PdfExportMode { VIEWING_PRINTING, WITH_ANNOTATIONS }

/** Tokens are user-selected document-provider URIs, interpreted only by the Android adapter. */
interface PdfTransfer {
    suspend fun importPdf(sourceToken: String, parentFolderId: String?, progress: (PdfProgress) -> Unit): PdfImportOutcome
    /** A destination token authorizes writing only. The caller retains ownership of the document. */
    suspend fun exportPdf(documentId: String, destinationToken: String, mode: PdfExportMode = PdfExportMode.VIEWING_PRINTING, progress: (PdfProgress) -> Unit): PdfExportOutcome
}

/** Derived, page-local text, never canonical document content or a recognition result. */
data class PdfGlyph(val codePoint: Int, val left: Float, val top: Float, val right: Float, val bottom: Float)
data class PdfTextPage(val glyphs: List<PdfGlyph>)

/** Closing releases pinned original bytes; the immutable revision survives later edits. */
class PdfExportSnapshot(val document: NoteDocument, val assets: Map<PdfAssetReference,FileInputStream>) : java.io.Closeable {
    override fun close() { assets.values.forEach { it.close() } }
}
