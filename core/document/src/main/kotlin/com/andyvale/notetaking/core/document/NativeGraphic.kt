package com.andyvale.notetaking.core.document

import kotlinx.serialization.Serializable

@Serializable enum class NativeGraphicKind { PNG_IMAGE, PDF_FORMULA, FILLED_RECTANGLE, STILL_IMAGE;

    /** Imported PNGs retain their original explicit bounds. Device images fit inside a frame. */
    val isImage get() = this == PNG_IMAGE || this == STILL_IMAGE
}

val NoteDocument.containsDeviceImages: Boolean
    get() = pages.any { page -> page.layers.any { layer ->
        layer.elements.any { it is DocumentElement.NativeGraphic && it.kind == NativeGraphicKind.STILL_IMAGE }
    } }

/** Encoded bytes are source data. Decoding/validation/rendering belongs to background adapters. */
fun DocumentElement.NativeGraphic.requireValid(): DocumentElement.NativeGraphic = apply {
    require(id.isNotBlank())
    require(xPoints.isFinite() && yPoints.isFinite())
    require(widthPoints.isFinite() && widthPoints > 0 && widthPoints <= 100000)
    require(heightPoints.isFinite() && heightPoints > 0 && heightPoints <= 100000)
    if(kind==NativeGraphicKind.FILLED_RECTANGLE) {
        require(asset.size == 0 && source==null);requireNotNull(rectangle).requireValid()
    } else { require(rectangle==null);require(asset.size in 1..GraphicAsset.MAX_BYTES) }
    if (kind == NativeGraphicKind.PDF_FORMULA) require(source != null && source.length <= 65536)
    else require(source == null)
}

fun StrokeTransform.apply(element: DocumentElement.NativeGraphic): DocumentElement.NativeGraphic {
    require(radians == 0f && !mirrorX && !mirrorY)
    val reframe = stretchX != 1f || stretchY != 1f
    if (reframe) require(element.kind.isImage && stretchX > 0f && stretchY > 0f)
    return element.copy(xPoints = a*element.xPoints+tx, yPoints = d*element.yPoints+ty,
        kind = if (reframe) NativeGraphicKind.STILL_IMAGE else element.kind,
        widthPoints = element.widthPoints * a, heightPoints = element.heightPoints * d,
        rectangle = element.rectangle?.let { it.copy(strokeWidthPoints=it.strokeWidthPoints*scale) }).requireValid()
}
