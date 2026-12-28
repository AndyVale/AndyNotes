package com.andyvale.notetaking.core.document

import kotlin.math.cos
import kotlin.math.sin

/** A scale/rotation/reflection in physical document points about an explicit anchor.
 * Input metadata, identities and stacking order are preserved; only position and brush
 * dimensions are baked. The round pressure-pen tip is independent of sample orientation.
 */
data class StrokeTransform(
    val centerX: Float = 0f,
    val centerY: Float = 0f,
    val scale: Float = 1f,
    val radians: Float = 0f,
    val mirrorX: Boolean = false,
    val mirrorY: Boolean = false,
    val dx: Float = 0f,
    val dy: Float = 0f,
    // Axis stretch affects paths only; uniform scale also changes brush dimensions.
    val stretchX: Float = 1f,
    val stretchY: Float = 1f,
) {
    init {
        require(listOf(centerX,centerY,scale,radians,dx,dy,stretchX,stretchY).all { it.isFinite() })
        require(scale > 0f && stretchX != 0f && stretchY != 0f)
    }
    val a: Float get() = cos(radians)*scale*stretchX*(if(mirrorX) -1 else 1)
    val b: Float get() = -sin(radians)*scale*stretchY*(if(mirrorY) -1 else 1)
    val c: Float get() = sin(radians)*scale*stretchX*(if(mirrorX) -1 else 1)
    val d: Float get() = cos(radians)*scale*stretchY*(if(mirrorY) -1 else 1)
    val tx: Float get() = centerX+dx-a*centerX-b*centerY
    val ty: Float get() = centerY+dy-c*centerX-d*centerY

    val isTranslation: Boolean get() = scale == 1f && radians == 0f && !mirrorX && !mirrorY &&
        stretchX == 1f && stretchY == 1f

    fun apply(stroke: DocumentElement.InkStroke): DocumentElement.InkStroke {
        val a=this.a;val b=this.b;val c=this.c;val d=this.d;val tx=this.tx;val ty=this.ty
        if (isTranslation && tx.isFinite() && ty.isFinite()) {
            val previous = stroke.samples as? TranslatedSamples
            val x = (previous?.dx ?: 0f) + tx
            val y = (previous?.dy ?: 0f) + ty
            // Below half the spacing at Float.MAX_VALUE, adding a displacement
            // cannot overflow any finite input. Extreme transforms use full validation.
            val limit = Math.ulp(Float.MAX_VALUE) / 2f
            if (kotlin.math.abs(x) < limit && kotlin.math.abs(y) < limit) {
                val source = previous?.source ?: stroke.samples
                return stroke.copy(samples = TranslatedSamples(source, x, y)).also {
                    it.samplesValidated = stroke.samplesValidated
                }
            }
        }
        return stroke.copy(
            brush=stroke.brush.copy(sizePoints=stroke.brush.sizePoints*scale,epsilonPoints=stroke.brush.epsilonPoints*scale),
            samples=stroke.samples.map { it.copy(xPoints=a*it.xPoints+b*it.yPoints+tx,yPoints=c*it.xPoints+d*it.yPoints+ty) },
        )
    }
}

/** One immutable offset per moved stroke. Readers including the binary writer see final coordinates. */
private class TranslatedSamples(
    val source: List<StrokeSample>,
    val dx: Float,
    val dy: Float,
) : AbstractList<StrokeSample>(), RandomAccess {
    override val size get() = source.size
    override fun get(index: Int): StrokeSample = source[index].let {
        it.copy(xPoints = it.xPoints + dx, yPoints = it.yPoints + dy)
    }
}

/** History can reuse geometry only when both revisions share the exact same input and brush. */
fun DocumentElement.InkStroke.translationFrom(previous: DocumentElement.InkStroke): StrokeTransform? {
    if (id != previous.id || brush != previous.brush) return null
    val before = previous.samples as? TranslatedSamples
    val after = samples as? TranslatedSamples
    if ((before?.source ?: previous.samples) !== (after?.source ?: samples)) return null
    return StrokeTransform(dx = (after?.dx ?: 0f) - (before?.dx ?: 0f),
        dy = (after?.dy ?: 0f) - (before?.dy ?: 0f))
}
