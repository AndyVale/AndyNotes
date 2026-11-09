package com.andyvale.notetaking.engine.ink

import com.andyvale.notetaking.core.contracts.*
import com.andyvale.notetaking.core.document.*
import org.junit.Assert.*
import org.junit.Test

class PenShortcutRouterTest {
    private val lower=PenButtonBinding("button:32","lower",PenButtonAction.CURRENT_ERASER)
    private val upper=PenButtonBinding("button:64","upper",PenButtonAction.LASSO)
    private fun router(vararg bindings:PenButtonBinding)=PenShortcutRouter().apply { profiles=listOf(PenDeviceProfile("device","Pen",bindings.toList())) }
    private fun PenShortcutRouter.press(vararg signals:String)=buttons(PenButtonReport("device","Pen",signals.toSet()))
    @Test fun existingTextShortcutMapsToTheCombinedTool() {
        val binding=PenButtonBinding("button:128","text",PenButtonAction.TEXT,scope=PenButtonScope.ALL_TOOLS)
        val r=router(binding);r.press(binding.signal)
        assertEquals(InkTool.WRITING,r.effective?.tool)
    }
    @Test fun unconfiguredDevicesNeverAcquireAssumedShortcuts() {
        val r=router();r.press(lower.signal,upper.signal);assertNull(r.effective)
    }
    @Test fun holdsRestoreManualToolAndCurrentEraserWithoutChangingLassoPreferences() {
        val r=router(lower,upper);r.currentEraser=InkTool.REGULAR_ERASER
        r.press(lower.signal);assertEquals(InkTool.REGULAR_ERASER,r.effective?.tool)
        r.press(lower.signal,upper.signal)
        assertEquals(ShortcutTool(InkTool.LASSO,LassoSettings(LassoShape.FREEHAND)),r.effective)
        r.press(lower.signal);assertEquals(InkTool.REGULAR_ERASER,r.effective?.tool)
        r.press();assertNull(r.effective);assertEquals(InkTool.PEN,r.baseTool)
    }
    @Test fun perButtonScopeAndToggleReturnToTheManualTool() {
        val r=router(lower.copy(mode=PenButtonMode.TOGGLE),upper.copy(scope=PenButtonScope.ALL_TOOLS))
        r.baseTool=InkTool.TEXT;r.press(lower.signal);assertNull(r.effective)
        r.press(upper.signal);assertEquals(InkTool.LASSO,r.effective?.tool)
        r.press();r.baseTool=InkTool.PEN;r.press(lower.signal);r.press()
        assertEquals(InkTool.STROKE_ERASER,r.effective?.tool)
        r.press(lower.signal);assertNull(r.effective)
    }
    @Test fun toggleCanBeRestoredAcrossViewChangesButNotAcrossDeviceRemoval() {
        val r=router(upper.copy(mode=PenButtonMode.TOGGLE))
        r.press(upper.signal);r.press()
        val latch=requireNotNull(r.latch)
        val recreated=router(upper.copy(mode=PenButtonMode.TOGGLE))
        recreated.restoreLatch(latch)
        assertEquals(InkTool.LASSO,recreated.effective?.tool)
        assertTrue(recreated.disconnected(emptySet()));assertNull(recreated.latch)
    }

    @Test fun manualChoiceQuarantinesHeldButtonsAndChangedDeviceRestoresTheBase() {
        val r=router(lower);r.press(lower.signal);r.reset()
        r.press(lower.signal);assertNull(r.effective)
        r.press();r.press(lower.signal);assertNotNull(r.effective)
        r.buttons(PenButtonReport("other","Other pen",setOf(lower.signal)));assertNull(r.effective)
    }
}
