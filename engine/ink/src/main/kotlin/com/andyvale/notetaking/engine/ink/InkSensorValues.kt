package com.andyvale.notetaking.engine.ink

import kotlin.math.PI

/** Ink requires [0, 2π). Wrapping at the adapter also keeps legacy saved raw angles renderable. */
internal fun normalizedInkOrientation(value:Float):Float {
    val turn=(2*PI).toFloat()
    val wrapped=((value.toDouble()%turn+turn)%turn).toFloat()
    // A value immediately below the upper limit can round up when narrowed to Float.
    return if(wrapped>=turn)0f else wrapped
}

/** Same stylus-axis convention conversion as the pinned Ink 1.0 MotionEvent adapter. */
internal fun androidToInkOrientation(value:Float):Float = normalizedInkOrientation(value+2.5f*PI.toFloat())
