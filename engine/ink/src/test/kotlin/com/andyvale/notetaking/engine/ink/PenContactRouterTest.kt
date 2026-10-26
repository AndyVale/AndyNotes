package com.andyvale.notetaking.engine.ink

import android.view.MotionEvent
import com.andyvale.notetaking.core.document.LassoSettings
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class) @Config(sdk=[35])
class PenContactRouterTest {
    private fun config(tool:InkTool)=PenInputConfiguration(tool,LassoSettings(),null,10f,10f,true,false)
    @Test fun contactSplitsPreserveBoundaryOrderPressureAndIdentityWithoutAConnector() {
        var current=config(InkTool.PEN)
        val calls=mutableListOf<Triple<Int,InkTool,Boolean>>()
        val router=PenContactRouter({current}) { e,c,continuation ->
            assertEquals(7,e.getPointerId(0));assertEquals(.7f,e.pressure,0f)
            calls+=Triple(e.actionMasked,c.tool,continuation);true
        }
        send(router,MotionEvent.ACTION_DOWN)
        current=config(InkTool.STROKE_ERASER);send(router,MotionEvent.ACTION_MOVE)
        current=config(InkTool.PEN);router.changed(300)
        send(router,MotionEvent.ACTION_UP)
        assertEquals(listOf(0,2,1,0,1,0,1),calls.map { it.first })
        assertEquals(listOf(InkTool.PEN,InkTool.PEN,InkTool.PEN,InkTool.STROKE_ERASER,InkTool.STROKE_ERASER,InkTool.PEN,InkTool.PEN),calls.map { it.second })
        assertEquals(2,calls.count { it.third })
    }
    @Test fun releasingLassoFinishesSelectionAndConsumesTheContactUntilLift() {
        var current=config(InkTool.LASSO);val calls=mutableListOf<Int>()
        val router=PenContactRouter({current}) { e,_,_ -> calls+=e.actionMasked;true }
        send(router,0);current=config(InkTool.PEN);router.changed(120)
        send(router,2);send(router,1)
        assertEquals(listOf(0,1),calls)
        send(router,0);assertEquals(listOf(0,1,0),calls)
        router.reset()
    }
    @Test fun aDisabledButtonDoesNotSplitOrdinaryInk() {
        var current=config(InkTool.PEN).copy(shortcut=false,nativeEraser=true)
        val calls=mutableListOf<Int>()
        val router=PenContactRouter({current}) { e,_,_ -> calls+=e.actionMasked;true }
        send(router,0);current=current.copy(nativeEraser=false);send(router,2);send(router,1)
        assertEquals(listOf(0,2,1),calls)
    }

    @Test fun leavingWritingCancelsPlacementAndConsumesUntilLift() {
        var current=config(InkTool.WRITING)
        val calls=mutableListOf<Pair<Int,InkTool>>()
        val router=PenContactRouter({current}) { e,c,_ -> calls+=e.actionMasked to c.tool;true }
        send(router,MotionEvent.ACTION_DOWN)
        current=config(InkTool.PEN);router.changed(120)
        send(router,MotionEvent.ACTION_MOVE);send(router,MotionEvent.ACTION_UP)
        assertEquals(listOf(MotionEvent.ACTION_DOWN to InkTool.WRITING, MotionEvent.ACTION_CANCEL to InkTool.WRITING),calls)
        send(router,MotionEvent.ACTION_DOWN)
        assertEquals(MotionEvent.ACTION_DOWN to InkTool.PEN,calls.last())
        router.reset()
    }

    private fun send(router:PenContactRouter,action:Int) {
        val p=arrayOf(MotionEvent.PointerProperties().apply { id=7;toolType=MotionEvent.TOOL_TYPE_STYLUS })
        val c=arrayOf(MotionEvent.PointerCoords().apply { x=30f;y=40f;pressure=.7f })
        val e=MotionEvent.obtain(0,100,action,1,p,c,0,0,1f,1f,3,0,0,0)
        try { router.touch(e) } finally { e.recycle() }
    }
}
