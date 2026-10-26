package com.andyvale.notetaking.core.document

/** Text coordinates describe the layout's top-left, not its first baseline. */
fun DocumentElement.TextElement.requireValid(): DocumentElement.TextElement = apply {
    require(id.isNotBlank())
    if(!bodyValidated) { TextLimits.requireValid(text);bodyValidated=true }
    style.requireValid()
    require(xPoints.isFinite() && yPoints.isFinite())
    require(widthPoints.isFinite() && widthPoints > 0f && widthPoints <= TextLimits.MAX_EXTENT_POINTS)
    require(heightPoints.isFinite() && heightPoints > 0f && heightPoints <= TextLimits.MAX_EXTENT_POINTS)
    require(layoutVersion == 1) { "Unsupported text layout version." }
}

fun DocumentElement.requireValidElement(): DocumentElement = apply {
    when (this) {
        is DocumentElement.InkStroke -> requireValid()
        is DocumentElement.TextElement -> requireValid()
    }
}

fun DocumentElement.withIdentity(identity: String, captureOrder: Long): DocumentElement = when (this) {
    is DocumentElement.InkStroke -> copy(id = identity, captureOrder = captureOrder)
    is DocumentElement.TextElement -> copy(id = identity)
}

val DocumentElement.colorArgb: Long get() = when (this) {
    is DocumentElement.InkStroke -> brush.colorArgb
    is DocumentElement.TextElement -> style.colorArgb
}

fun DocumentElement.recolored(argb: Long): DocumentElement = when (this) {
    is DocumentElement.InkStroke -> copy(brush = brush.copy(colorArgb = argb))
    is DocumentElement.TextElement -> copy(style = style.copy(colorArgb = argb))
}

/** Compatible mixed selections can translate and positively scale only. */
fun StrokeTransform.applyElement(element: DocumentElement): DocumentElement = when (element) {
    is DocumentElement.InkStroke -> apply(element)
    is DocumentElement.TextElement -> {
        require(radians == 0f && !mirrorX && !mirrorY && stretchX == 1f && stretchY == 1f)
        element.copy(xPoints = a * element.xPoints + tx, yPoints = d * element.yPoints + ty,
            widthPoints = element.widthPoints * scale, heightPoints = element.heightPoints * scale,
            style = element.style.copy(sizePoints = element.style.sizePoints * scale)).requireValid()
    }
}
