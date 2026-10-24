package com.andyvale.notetaking.engine.ink

import android.graphics.RectF
import com.andyvale.notetaking.core.document.LassoPoint
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35])
class AnchoredResizeTest {
    private val frame=RectF(10f,20f,110f,70f)
    @Test fun allCornersKeepTheirOppositeCornerFixedIncludingAfterCrossing() {
        for(action in listOf(SelectionAction.SCALE_TL,SelectionAction.SCALE_TR,SelectionAction.SCALE_BL,SelectionAction.SCALE_BR)) {
            val left=action==SelectionAction.SCALE_TL || action==SelectionAction.SCALE_BL
            val top=action==SelectionAction.SCALE_TL || action==SelectionAction.SCALE_TR
            val x=if(left) frame.left else frame.right;val y=if(top) frame.top else frame.bottom
            // Deliberately press away from the dot center; the first movement must not jump.
            val down=LassoPoint(x+3,y+4);val resize=AnchoredResize(frame,action,down)
            for(ratio in listOf(0.5f,2f,-0.5f,-2f)) {
                val t=resize.at(LassoPoint(down.x+(x-resize.anchor.x)*(ratio-1),down.y+(y-resize.anchor.y)*(ratio-1)))
                val anchor=floatArrayOf(resize.anchor.x,resize.anchor.y);t.toMatrix().mapPoints(anchor)
                assertEquals(resize.anchor.x,anchor[0],0.0001f);assertEquals(resize.anchor.y,anchor[1],0.0001f)
                assertEquals(kotlin.math.abs(ratio),t.scale,0.0001f)
                assertEquals(ratio<0,t.mirrorX);assertEquals(ratio<0,t.mirrorY)
                val box=RectF(frame);t.toMatrix().mapRect(box)
                assertEquals(frame.width()*kotlin.math.abs(ratio),box.width(),0.001f)
                assertEquals(frame.height()*kotlin.math.abs(ratio),box.height(),0.001f)
            }
        }
    }
    @Test fun sidesKeepOppositeSideAndThicknessAndFlipOnlyDraggedAxis() {
        for(action in listOf(SelectionAction.RESIZE_L,SelectionAction.RESIZE_R,SelectionAction.RESIZE_T,SelectionAction.RESIZE_B)) {
            val horizontal=action==SelectionAction.RESIZE_L || action==SelectionAction.RESIZE_R
            val down=LassoPoint(0f,0f);val resize=AnchoredResize(frame,action,down)
            val delta=when(action) {
                SelectionAction.RESIZE_L -> LassoPoint(200f,90f)
                SelectionAction.RESIZE_R -> LassoPoint(-200f,90f)
                SelectionAction.RESIZE_T -> LassoPoint(90f,100f)
                else -> LassoPoint(90f,-100f)
            }
            val t=resize.at(delta)
            assertEquals(1f,t.scale)
            assertEquals(if(horizontal) -1f else 1f,t.stretchX,0.0001f)
            assertEquals(if(horizontal) 1f else -1f,t.stretchY,0.0001f)
            val anchor=floatArrayOf(resize.anchor.x,resize.anchor.y);t.toMatrix().mapPoints(anchor)
            assertEquals(resize.anchor.x,anchor[0],0.001f);assertEquals(resize.anchor.y,anchor[1],0.001f)
        }
    }
    @Test fun crossingTheAnchorNeverCreatesInvalidZeroWidthInk() {
        val resize=AnchoredResize(frame,SelectionAction.RESIZE_R,LassoPoint(110f,45f))
        assertTrue(resize.at(LassoPoint(10f,45f)).stretchX>0)
        assertTrue(resize.at(LassoPoint(9.99f,45f)).stretchX<0)
    }
}
