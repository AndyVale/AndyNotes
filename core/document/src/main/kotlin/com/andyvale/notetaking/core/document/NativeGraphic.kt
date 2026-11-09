package com.andyvale.notetaking.core.document

import kotlinx.serialization.Serializable

@Serializable enum class NativeGraphicKind { PNG_IMAGE, PDF_FORMULA }

/** Encoded bytes are source data. Decoding/validation/rendering belongs to background adapters. */
fun DocumentElement.NativeGraphic.requireValid(): DocumentElement.NativeGraphic = apply {
    require(id.isNotBlank())
    require(xPoints.isFinite() && yPoints.isFinite())
    require(widthPoints.isFinite() && widthPoints > 0 && widthPoints <= 100000)
    require(heightPoints.isFinite() && heightPoints > 0 && heightPoints <= 100000)
    require(encodedAsset.length in 1..16*1024*1024)
    if (kind == NativeGraphicKind.PDF_FORMULA) require(source != null && source.length <= 65536)
    else require(source == null)
}

fun StrokeTransform.apply(element: DocumentElement.NativeGraphic): DocumentElement.NativeGraphic {
    require(radians == 0f && !mirrorX && !mirrorY && stretchX == 1f && stretchY == 1f)
    return element.copy(xPoints = a*element.xPoints+tx, yPoints = d*element.yPoints+ty,
        widthPoints = element.widthPoints*scale, heightPoints = element.heightPoints*scale).requireValid()
}
