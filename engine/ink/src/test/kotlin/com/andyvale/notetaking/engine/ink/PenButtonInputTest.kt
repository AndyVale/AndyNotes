package com.andyvale.notetaking.engine.ink

import android.view.MotionEvent
import android.view.KeyEvent
import com.andyvale.notetaking.core.contracts.PenButtonReport
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class) @Config(sdk=[35])
class PenButtonInputTest {
    @Test fun motionHoverAndKeyAliasesReportOnePhysicalPressAndRelease() {
        val reports=mutableListOf<PenButtonReport>()
        val input=PenButtonInput(device={PenDeviceIdentity("stable","Pen")},report={reports+=it})
        fun motion(mask:Int,action:Int=MotionEvent.ACTION_HOVER_MOVE) {
            val p=arrayOf(MotionEvent.PointerProperties().apply { id=2;toolType=MotionEvent.TOOL_TYPE_STYLUS })
            val c=arrayOf(MotionEvent.PointerCoords().apply { x=10f;y=20f })
            val e=MotionEvent.obtain(0,100,action,1,p,c,0,mask,1f,1f,3,0,0,0)
            try { input.motion(e) } finally { e.recycle() }
        }
        motion(32);motion(32)
        input.key(KeyEvent(0,100,KeyEvent.ACTION_DOWN,308,0,0,3,0))
        assertEquals(1,reports.count { it.held==setOf("button:32") })
        motion(0)
        input.key(KeyEvent(0,110,KeyEvent.ACTION_UP,308,0,0,3,0))
        assertEquals(3,reports.size) // Device discovery, one press, one release.
        motion(64);assertEquals(setOf("button:64"),reports.last().held)
        input.reset();assertTrue(reports.last().canceled)
    }
    @Test fun aHeldButtonMustActuallyReleaseAfterManualOverrideOrFocusLoss() {
        val router=PenShortcutRouter().apply { profiles=listOf(com.andyvale.notetaking.core.contracts.PenDeviceProfile("stable","Pen",listOf(
            com.andyvale.notetaking.core.contracts.PenButtonBinding("button:32","lower",com.andyvale.notetaking.core.contracts.PenButtonAction.CURRENT_ERASER)))) }
        val input=PenButtonInput(device={PenDeviceIdentity("stable","Pen")},report=router::buttons)
        fun motion(mask:Int) {
            val p=arrayOf(MotionEvent.PointerProperties().apply { toolType=MotionEvent.TOOL_TYPE_STYLUS })
            val e=MotionEvent.obtain(0,100,MotionEvent.ACTION_HOVER_MOVE,1,p,arrayOf(MotionEvent.PointerCoords()),0,mask,1f,1f,3,0,0,0)
            try { input.motion(e) } finally { e.recycle() }
        }
        motion(32);assertNotNull(router.effective)
        router.releaseHolds();input.reset();router.reset()
        motion(32);assertNull(router.effective)
        motion(0);motion(32);assertNotNull(router.effective)
    }

    @Test fun mouseButtonsDoNotBecomePenButtons() {
        val reports=mutableListOf<PenButtonReport>()
        val input=PenButtonInput(device={PenDeviceIdentity("mouse","Mouse")},report={reports+=it})
        val p=arrayOf(MotionEvent.PointerProperties().apply { toolType=MotionEvent.TOOL_TYPE_MOUSE })
        val e=MotionEvent.obtain(0,1,MotionEvent.ACTION_BUTTON_PRESS,1,p,arrayOf(MotionEvent.PointerCoords()),0,32,1f,1f,3,0,0,0)
        try { input.motion(e) } finally { e.recycle() }
        assertTrue(reports.isEmpty())
    }
}
