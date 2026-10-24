package com.andyvale.notetaking.core.document

import kotlinx.serialization.Serializable

/** Original PDF bytes are immutable; these are identities, never external paths. */
@Serializable
data class PdfAssetReference(val documentId: String, val assetId: String, val sha256: String)
@Serializable
data class PdfBox(val left: Double, val bottom: Double, val right: Double, val top: Double)
/** PDF default units to rotated, top-left physical document points. */
@Serializable
data class PdfTransform(val a: Double, val b: Double, val c: Double, val d: Double, val e: Double, val f: Double)
@Serializable
data class PdfPageGeometry(
    val mediaBox: PdfBox, val cropBox: PdfBox, val rotation: Int, val userUnit: Double,
    val widthPoints: Double, val heightPoints: Double, val pdfToDocument: PdfTransform,
) {
    fun requireValid() = apply {
        require(rotation in listOf(0,90,180,270))
        require(userUnit.isFinite() && userUnit > 0)
        require(widthPoints.isFinite() && widthPoints in 0.0001..14400.0)
        require(heightPoints.isFinite() && heightPoints in 0.0001..14400.0)
        listOf(mediaBox,cropBox).forEach { box ->
            require(listOf(box.left,box.bottom,box.right,box.top).all { it.isFinite() })
            require(box.right > box.left && box.top > box.bottom)
        }
        require(listOf(pdfToDocument.a,pdfToDocument.b,pdfToDocument.c,pdfToDocument.d,pdfToDocument.e,pdfToDocument.f).all { it.isFinite() })
    }
}
