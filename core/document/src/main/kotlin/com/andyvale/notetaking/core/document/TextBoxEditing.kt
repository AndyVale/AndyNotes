package com.andyvale.notetaking.core.document


/** Font controls operate in physical points, independently of document zoom. */
fun TextStyle.stepFont(proportional: Boolean, increase: Boolean): TextStyle {
    val value=if(proportional) (kotlin.math.floor(sizePoints.toDouble()*(if(increase)1.05 else .95)*100.0+.5)/100.0).toFloat()
        else sizePoints+(if(increase)1f else -1f)
    return copy(sizePoints=value.coerceIn(1f,512f))
}

/** Overflow is retained in the document; finite-page export clips to the page. */
fun DocumentElement.TextElement.overflows(page: NotePage): Boolean =
    xPoints+minOf(0f,paintedBounds?.left ?: 0f)<0f || yPoints+minOf(0f,paintedBounds?.top ?: 0f)<0f ||
        xPoints+maxOf(widthPoints,paintedBounds?.right ?: widthPoints)>page.widthPoints ||
        yPoints+maxOf(heightPoints,paintedBounds?.bottom ?: heightPoints)>page.heightPoints

fun TextDraft.matchesOriginal(): Boolean = original?.let {
    text==it.text && style==it.style && contentType==it.contentType && rendererVersion==it.rendererVersion && fontSizes==it.fontSizes && xPoints==it.xPoints && yPoints==it.yPoints &&
        (widthPoints==null || widthPoints==it.widthPoints) &&
        (minimumHeightPoints==null || minimumHeightPoints==it.minimumHeightPoints) && backgroundArgb==it.backgroundArgb
} == true
