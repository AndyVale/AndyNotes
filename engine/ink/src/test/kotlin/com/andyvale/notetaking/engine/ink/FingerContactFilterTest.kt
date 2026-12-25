package com.andyvale.notetaking.engine.ink

import android.content.Context
import android.view.InputDevice
import android.view.MotionEvent
import android.view.ViewConfiguration
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class FingerContactFilterTest {
    private var taps = 0
    private val tapDetector = SingleFingerTapDetector(
        ViewConfiguration.get(ApplicationProvider.getApplicationContext<Context>()), onTap = { _, _ -> taps++ })
    private var undos = 0
    private val actions = mutableListOf<Int>()
    private val ids = mutableListOf<List<Int>>()
    private val cancellations = mutableListOf<Boolean>()
    private val detector = TwoFingerUndoDetector(
        ViewConfiguration.get(ApplicationProvider.getApplicationContext<Context>()),
        { _, _ -> true }, { undos++; true },
    )
    private var profile: PalmSizeProfile? = null
    private val filter = FingerContactFilter(
        onEvent = { e, allowUndo ->
            if (allowUndo) tapDetector.onTouchEvent(e) else tapDetector.reset()
            actions += e.actionMasked
            ids += (0 until e.pointerCount).map(e::getPointerId)
            if (allowUndo) detector.onTouchEvent(e) else detector.reset()
        },
        onCancel = { _, rollback -> cancellations += rollback; detector.reset(); tapDetector.reset() },
        profileForDevice = { profile },
    )
    private val palm = Contact(7, major = 60f)
    private val first = Contact(11)
    private val second = Contact(3, x = 140f)

    @Test fun palmHeldAfterWriting_allowsRepeatedUndoWithFreshFingers() {
        suppressPalmWithPen()
        chord(100)
        chord(260)
        chord(420)
        chord(580)
        assertEquals(3, undos)
        assertFalse(ids.flatten().contains(palm.id))
        assertTrue(ids.contains(listOf(second.id, first.id))) // Pointer indexes can reorder.
        assertEquals(4, actions.count { it == MotionEvent.ACTION_DOWN })
        assertEquals(4, actions.count { it == MotionEvent.ACTION_UP })
    }

    @Test fun measuredPalmWithoutPen_doesNotCountAsThirdFinger() {
        profile = PalmSizeProfile.fromMeasurements(12f, 50f)
        send(0, MotionEvent.ACTION_DOWN, palm)
        chord(100); chord(260)
        assertEquals(1, undos)
        assertFalse(ids.flatten().contains(palm.id))
    }

    @Test fun separatePenStream_doesNotReleaseSuppressedFingerWithSameId() {
        val resting = palm.copy(id = 1)
        val pen = Contact(1, tool = MotionEvent.TOOL_TYPE_STYLUS)
        send(0, MotionEvent.ACTION_DOWN, resting)
        send(10, MotionEvent.ACTION_DOWN, pen, deviceId = 20)
        send(20, MotionEvent.ACTION_UP, pen, deviceId = 20)
        actions.clear(); ids.clear(); cancellations.clear()
        send(100, MotionEvent.ACTION_POINTER_DOWN, resting, first, actionId = first.id)
        send(110, MotionEvent.ACTION_POINTER_DOWN, resting, first, second, actionId = second.id)
        assertEquals(listOf(first.id, second.id), ids.last())
        assertFalse(ids.flatten().contains(resting.id))
    }

    @Test fun noMeasuredProfile_doesNotGuessWhichOfThreeContactsIsPalm() {
        send(0, MotionEvent.ACTION_DOWN, palm)
        chord(100); chord(260)
        assertEquals(0, undos)
        assertTrue(ids.flatten().contains(palm.id))
    }

    @Test fun canceledExcludedPalm_doesNotResetUnrelatedDoubleTap() {
        suppressPalmWithPen()
        chord(100)
        send(260, MotionEvent.ACTION_POINTER_DOWN, palm, first, actionId = first.id)
        send(270, MotionEvent.ACTION_POINTER_UP, palm, first, actionId = palm.id,
            flags = MotionEvent.FLAG_CANCELED)
        send(280, MotionEvent.ACTION_POINTER_DOWN, first, second, actionId = second.id)
        send(310, MotionEvent.ACTION_POINTER_UP, first, second, actionId = second.id)
        send(320, MotionEvent.ACTION_UP, first)
        assertEquals(1, undos)
        assertTrue(cancellations.isEmpty())
    }

    @Test fun lateCancellation_rollsBackAndRebasesSurvivingNavigationButRejectsTap() {
        send(0, MotionEvent.ACTION_DOWN, first)
        send(10, MotionEvent.ACTION_POINTER_DOWN, first, second, actionId = second.id)
        send(20, MotionEvent.ACTION_POINTER_DOWN, first, second, palm, actionId = palm.id)
        send(30, MotionEvent.ACTION_POINTER_UP, second, palm, first,
            actionId = palm.id, flags = MotionEvent.FLAG_CANCELED)
        assertEquals(listOf(true), cancellations)
        assertEquals(listOf(second.id, first.id), ids.last())
        send(50, MotionEvent.ACTION_POINTER_UP, first, second, actionId = second.id)
        send(60, MotionEvent.ACTION_UP, first)
        send(150, MotionEvent.ACTION_DOWN, first)
        send(160, MotionEvent.ACTION_POINTER_DOWN, first, second, actionId = second.id)
        send(180, MotionEvent.ACTION_POINTER_UP, first, second, actionId = second.id)
        send(190, MotionEvent.ACTION_UP, first)
        assertEquals(0, undos)
    }

    @Test fun palmGrowingDuringGesture_causesOneRollbackAndStaysExcludedUntilLift() {
        profile = PalmSizeProfile.fromMeasurements(12f, 50f)
        send(0, MotionEvent.ACTION_DOWN, palm.copy(major = 10f))
        send(10, MotionEvent.ACTION_POINTER_DOWN, palm.copy(major = 10f), first, actionId = first.id)
        send(20, MotionEvent.ACTION_MOVE, palm, first)
        send(30, MotionEvent.ACTION_MOVE, palm.copy(major = 1f), first)
        assertEquals(listOf(true), cancellations)
        assertEquals(listOf(first.id), ids.last())
        send(40, MotionEvent.ACTION_POINTER_UP, palm, first, actionId = first.id)
        chord(100); chord(260)
        assertEquals(1, undos)
    }

    @Test fun wholeStreamCancellation_discardsPendingTapAndRecovers() {
        suppressPalmWithPen()
        chord(100)
        send(180, MotionEvent.ACTION_CANCEL, palm)
        send(200, MotionEvent.ACTION_DOWN, palm)
        // Without pen context, this contact is now unknown: do not silently exclude it.
        chord(260); chord(420)
        assertEquals(0, undos)
        assertEquals(listOf(true), cancellations)
    }

    @Test fun lifecycleReset_quarantinesHeldContactsUntilTheirPhysicalUp() {
        send(0, MotionEvent.ACTION_DOWN, palm)
        filter.reset(); detector.reset()
        chord(100); chord(260)
        assertEquals(1, undos)
        send(330, MotionEvent.ACTION_UP, palm)
        send(400, MotionEvent.ACTION_DOWN, palm)
        assertEquals(listOf(palm.id), ids.last())
    }

    @Test fun projectionPreservesHistoricalMovement_soReturningToStartCannotUndo() {
        var historySize = -1
        var historicalX = 0f
        val historyFilter = FingerContactFilter(onEvent = { e, _ ->
            if (e.actionMasked == MotionEvent.ACTION_MOVE) {
                historySize = e.historySize
                historicalX = e.getHistoricalX(0, 0)
            }
        }, onCancel = { _, _ -> })
        val down = event(0, MotionEvent.ACTION_DOWN, listOf(first))
        val move = event(10, MotionEvent.ACTION_MOVE, listOf(first.copy(x = 400f)))
        try {
            historyFilter.onTouchEvent(down, false)
            move.addBatch(20, arrayOf(coords(first)), 0)
            historyFilter.onTouchEvent(move, false)
        } finally { down.recycle(); move.recycle() }
        assertEquals(1, historySize)
        assertEquals(400f, historicalX, 0f)
    }

    @Test fun zeroOverlappingOrNonfiniteSizesCannotProduceProfile() {
        assertNull(PalmSizeProfile.fromMeasurements(0f, 10f))
        assertNull(PalmSizeProfile.fromMeasurements(15f, 12f))
        assertNull(PalmSizeProfile.fromMeasurements(10f, 11f))
        assertNull(PalmSizeProfile.fromMeasurements(Float.NaN, 50f))
        assertNull(PalmSizeProfile.fromMeasurements(10f, Float.POSITIVE_INFINITY))
        assertTrue(PalmSizeProfile.fromMeasurements(10f, 30f) != null)
    }

    @Test fun singleTapDismissesOnlyAfterReleaseWhileHeldPalmNeverDismisses() {
        suppressPalmWithPen()
        send(100, MotionEvent.ACTION_POINTER_DOWN, palm, first, actionId = first.id)
        assertEquals(0, taps)
        send(150, MotionEvent.ACTION_POINTER_UP, first, palm, actionId = first.id)
        assertEquals(1, taps)
        send(200, MotionEvent.ACTION_UP, palm)
        assertEquals(1, taps)
    }

    @Test fun holdsMovementChordsAndLateCancellationNeverDismiss() {
        send(0, MotionEvent.ACTION_DOWN, first)
        send(600, MotionEvent.ACTION_UP, first)
        send(700, MotionEvent.ACTION_DOWN, first)
        send(720, MotionEvent.ACTION_MOVE, first.copy(x = 500f))
        send(740, MotionEvent.ACTION_UP, first)
        send(800, MotionEvent.ACTION_DOWN, first)
        send(820, MotionEvent.ACTION_POINTER_DOWN, second, first, actionId = second.id)
        send(840, MotionEvent.ACTION_POINTER_UP, first, second, actionId = second.id)
        send(860, MotionEvent.ACTION_UP, first)
        send(900, MotionEvent.ACTION_DOWN, first)
        send(920, MotionEvent.ACTION_UP, first, flags = MotionEvent.FLAG_CANCELED)
        send(1000, MotionEvent.ACTION_DOWN, first)
        send(1020, MotionEvent.ACTION_CANCEL, first)
        assertEquals(0, taps)
    }

    @Test fun measuredPalmAndGrowingContactNeverDismissButFreshFingerCan() {
        profile = PalmSizeProfile.fromMeasurements(12f, 50f)
        send(0, MotionEvent.ACTION_DOWN, palm)
        send(30, MotionEvent.ACTION_UP, palm)
        send(100, MotionEvent.ACTION_DOWN, first)
        send(120, MotionEvent.ACTION_MOVE, first.copy(major = 60f))
        send(140, MotionEvent.ACTION_UP, first)
        assertEquals(0, taps)
        send(200, MotionEvent.ACTION_DOWN, first)
        send(230, MotionEvent.ACTION_UP, first)
        assertEquals(1, taps)
    }

    @Test fun consumedToolbarContactsNeverDismissAndPenDownIsImmediate() {
        val observer = ToolMenuContactObserver(ApplicationProvider.getApplicationContext()) { taps++ }
        fun observe(time: Long, action: Int, eligible: Boolean, contact: Contact = first) {
            val e = event(time, action, listOf(contact))
            try { observer.onTouchEvent(e, eligible) } finally { e.recycle() }
        }
        observe(0, MotionEvent.ACTION_DOWN, false)
        observe(40, MotionEvent.ACTION_UP, true)
        observe(100, MotionEvent.ACTION_DOWN, true)
        observe(140, MotionEvent.ACTION_UP, false)
        assertEquals(0, taps)
        observe(200, MotionEvent.ACTION_DOWN, true)
        assertEquals(0, taps)
        observe(240, MotionEvent.ACTION_UP, true)
        assertEquals(1, taps)
        observe(300, MotionEvent.ACTION_DOWN, true, first.copy(tool = MotionEvent.TOOL_TYPE_STYLUS))
        assertEquals(2, taps)
        observer.reset()
    }

    private fun suppressPalmWithPen() {
        val pen = Contact(1, tool = MotionEvent.TOOL_TYPE_STYLUS)
        send(0, MotionEvent.ACTION_DOWN, palm, penActive = true)
        send(10, MotionEvent.ACTION_POINTER_DOWN, palm, pen, actionId = pen.id, penActive = true)
        send(20, MotionEvent.ACTION_POINTER_UP, palm, pen, actionId = pen.id, penActive = true)
    }

    private fun chord(time: Long) {
        send(time, MotionEvent.ACTION_POINTER_DOWN, palm, first, actionId = first.id)
        send(time + 10, MotionEvent.ACTION_POINTER_DOWN, second, palm, first, actionId = second.id)
        send(time + 40, MotionEvent.ACTION_POINTER_UP, palm, first, second, actionId = second.id)
        send(time + 50, MotionEvent.ACTION_POINTER_UP, palm, first, actionId = first.id)
    }

    private fun send(time: Long, action: Int, vararg contacts: Contact, actionId: Int = contacts[0].id,
        flags: Int = 0, penActive: Boolean = false, deviceId: Int = 0) {
        val e = event(time, action, contacts.toList(), actionId, flags, deviceId)
        try { filter.onTouchEvent(e, penActive) } finally { e.recycle() }
    }

    private fun event(time: Long, action: Int, contacts: List<Contact>, actionId: Int = contacts[0].id,
        flags: Int = 0, deviceId: Int = 0): MotionEvent {
        val index = if (action == MotionEvent.ACTION_POINTER_DOWN || action == MotionEvent.ACTION_POINTER_UP)
            contacts.indexOfFirst { it.id == actionId } else 0
        return MotionEvent.obtain(0, time, action or (index shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
            contacts.size, contacts.map { c -> MotionEvent.PointerProperties().apply { id = c.id; toolType = c.tool } }.toTypedArray(),
            contacts.map(::coords).toTypedArray(), 0, 0, 1f, 1f, deviceId, 0, InputDevice.SOURCE_TOUCHSCREEN, flags)
    }

    private fun coords(contact: Contact) = MotionEvent.PointerCoords().apply {
        x = contact.x; y = 100f; touchMajor = contact.major; touchMinor = contact.major
    }

    private data class Contact(val id: Int, val x: Float = 100f, val major: Float = 8f,
        val tool: Int = MotionEvent.TOOL_TYPE_FINGER)
}
