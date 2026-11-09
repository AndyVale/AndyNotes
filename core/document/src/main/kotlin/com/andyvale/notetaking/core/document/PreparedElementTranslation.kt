package com.andyvale.notetaking.core.document

/** Worker-produced translation. Construction validates every sample before command submission. */
class PreparedElementTranslation private constructor(
    val expected: Map<String,DocumentElement>,
    val dx:Float,
    val dy:Float,
    val elements:Map<String,DocumentElement>,
) {
    companion object {
        fun prepare(expected:Map<String,DocumentElement>,dx:Float,dy:Float):PreparedElementTranslation {
            val transform=StrokeTransform(dx=dx,dy=dy)
            val sources=expected.toMap()
            val moved=sources.mapValues { (_,element) -> transform.applyElement(element).requireValidElement() }
            return PreparedElementTranslation(sources,dx,dy,moved)
        }
    }
}
