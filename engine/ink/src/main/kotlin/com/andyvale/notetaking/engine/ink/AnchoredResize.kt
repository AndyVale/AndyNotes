package com.andyvale.notetaking.engine.ink

import android.graphics.RectF
import com.andyvale.notetaking.core.document.LassoPoint
import com.andyvale.notetaking.core.document.StrokeTransform
import kotlin.math.abs

/** Immutable start geometry prevents handle drift, grab-offset jumps and anchor changes at flips. */
internal class AnchoredResize(val frame:RectF, val handle:SelectionAction, private val down:LassoPoint) {
    private val left=handle==SelectionAction.SCALE_TL || handle==SelectionAction.SCALE_BL || handle==SelectionAction.RESIZE_L
    private val top=handle==SelectionAction.SCALE_TL || handle==SelectionAction.SCALE_TR || handle==SelectionAction.RESIZE_T
    private val horizontal=handle==SelectionAction.RESIZE_L || handle==SelectionAction.RESIZE_R
    private val vertical=handle==SelectionAction.RESIZE_T || handle==SelectionAction.RESIZE_B
    val anchor=LassoPoint(if(vertical) frame.centerX() else if(left) frame.right else frame.left,
        if(horizontal) frame.centerY() else if(top) frame.bottom else frame.top)
    private val start=LassoPoint(if(vertical) frame.centerX() else if(left) frame.left else frame.right,
        if(horizontal) frame.centerY() else if(top) frame.top else frame.bottom)

    fun at(point:LassoPoint,allowFlip:Boolean=true):StrokeTransform {
        val vx=start.x-anchor.x;val vy=start.y-anchor.y
        val x=vx+point.x-down.x;val y=vy+point.y-down.y
        fun side(value: Float) = if (allowFlip) safe(value) else value.coerceIn(.001f, 100f)
        return when {
            horizontal -> StrokeTransform(anchor.x,anchor.y,stretchX=side(x/vx))
            vertical -> StrokeTransform(anchor.x,anchor.y,stretchY=side(y/vy))
            else -> {
                // Project onto the original diagonal to retain aspect ratio. Crossing the
                // fixed corner reverses both axes continuously instead of clamping there.
                val projected=(x*vx+y*vy)/(vx*vx+vy*vy)
                val factor=if(allowFlip)safe(projected) else projected.coerceIn(0.001f,100f)
                StrokeTransform(anchor.x,anchor.y,scale=abs(factor),mirrorX=factor<0f,mirrorY=factor<0f)
            }
        }
    }
    private fun safe(value:Float):Float = if(value<0f) -abs(value).coerceIn(0.001f,100f) else value.coerceIn(0.001f,100f)
}
