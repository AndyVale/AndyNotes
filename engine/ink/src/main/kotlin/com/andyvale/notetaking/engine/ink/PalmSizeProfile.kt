package com.andyvale.notetaking.engine.ink

import android.content.Context
import android.view.InputDevice
import android.view.MotionEvent

/** Device-specific touch-major measurements in the units reported by MotionEvent, not document points. */
internal class PalmSizeProfile private constructor(val largestFinger: Float, val smallestPalm: Float) {
    fun rejects(event: MotionEvent, index: Int): Boolean {
        // Sizes outside the measured finger range are either palms or ambiguous. Both
        // are excluded: interpolation across the gap would silently admit uncertain input.
        fun uncertainOrPalm(size: Float) = !size.isFinite() || size <= 0f || size > largestFinger
        if (uncertainOrPalm(event.getTouchMajor(index))) return true
        for (h in 0 until event.historySize) {
            if (uncertainOrPalm(event.getHistoricalTouchMajor(index, h))) return true
        }
        return false
    }

    companion object {
        /** Require a separation margin; overlapping or missing measurements are not a classifier. */
        fun fromMeasurements(largestFinger: Float, smallestPalm: Float): PalmSizeProfile? =
            if (largestFinger.isFinite() && smallestPalm.isFinite() && largestFinger > 0f &&
                smallestPalm > largestFinger * 1.2f
            ) PalmSizeProfile(largestFinger, smallestPalm) else null
    }
}

/** Loaded once when a surface opens; no preferences or disk reads occur in the motion path. */
internal class PalmSizeProfiles(context: Context) {
    private val measurements = context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE).all

    fun forDevice(id: Int): PalmSizeProfile? {
        val descriptor = InputDevice.getDevice(id)?.descriptor ?: return null
        return PalmSizeProfile.fromMeasurements(
            measurements["finger:$descriptor"] as? Float ?: return null,
            measurements["palm:$descriptor"] as? Float ?: return null,
        )
    }

    companion object {
        const val PREFERENCES = "palm_size_profiles_v1"
    }
}
