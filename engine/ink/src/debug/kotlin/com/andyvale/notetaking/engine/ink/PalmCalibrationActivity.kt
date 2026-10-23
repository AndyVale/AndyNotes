package com.andyvale.notetaking.engine.ink

import android.app.Activity
import android.graphics.Color
import android.os.Bundle
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.edit

/** Temporary, opt-in hardware calibration on a blank surface; absent from release builds. */
class PalmCalibrationActivity : Activity() {
    private var recordingPalms = false
    private var descriptor: String? = null
    private val peaks = mutableMapOf<Int, Float>()
    private val fingers = mutableListOf<Float>()
    private val palms = mutableListOf<Float>()
    private lateinit var status: TextView
    private lateinit var diagnostics: TouchContactDiagnostics

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        descriptor = savedInstanceState?.getString("device")
        recordingPalms = savedInstanceState?.getBoolean("palmsMode") ?: false
        savedInstanceState?.getFloatArray("fingers")?.let { fingers.addAll(it.toList()) }
        savedInstanceState?.getFloatArray("palms")?.let { palms.addAll(it.toList()) }
        diagnostics = TouchContactDiagnostics(this)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setOnApplyWindowInsetsListener { view, insets ->
                val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
                insets
            }
        }
        fun text(resource: Int) = TextView(this).also { it.setText(resource); root.addView(it) }
        text(R.string.palm_calibration_title)
        text(R.string.palm_calibration_instructions)
        val modes = LinearLayout(this)
        fun button(parent: LinearLayout, label: Int, action: () -> Unit) {
            parent.addView(Button(this).apply {
                setText(label)
                setOnClickListener {
                    if (peaks.isNotEmpty()) message(R.string.palm_calibration_lift) else action()
                }
            }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        }
        button(modes, R.string.palm_calibration_fingers) { recordingPalms = false; refresh() }
        button(modes, R.string.palm_calibration_palms) { recordingPalms = true; refresh() }
        root.addView(modes)
        val controls = LinearLayout(this)
        button(controls, R.string.palm_calibration_save) { save() }
        button(controls, R.string.palm_calibration_clear) {
            getSharedPreferences(PalmSizeProfiles.PREFERENCES, MODE_PRIVATE).edit { clear() }
            fingers.clear(); palms.clear(); descriptor = null
            message(R.string.palm_calibration_cleared)
            refresh()
        }
        root.addView(controls)
        status = text(R.string.palm_calibration_title)
        root.addView(object : View(this) {
            init {
                setBackgroundColor(Color.LTGRAY)
                contentDescription = getString(R.string.palm_calibration_area)
            }
            override fun onTouchEvent(event: MotionEvent): Boolean {
                diagnostics.record(event)
                record(event)
                if (event.actionMasked == MotionEvent.ACTION_UP && event.flags and MotionEvent.FLAG_CANCELED == 0) {
                    performClick()
                }
                return true
            }
            override fun performClick(): Boolean {
                super.performClick()
                return true
            }
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(root)
        val lightBars = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
            WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
        window.insetsController?.setSystemBarsAppearance(lightBars, lightBars)
        refresh()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString("device", descriptor)
        outState.putBoolean("palmsMode", recordingPalms)
        outState.putFloatArray("fingers", fingers.toFloatArray())
        outState.putFloatArray("palms", palms.toFloatArray())
    }

    private fun record(event: MotionEvent) {
        val hasFinger = (0 until event.pointerCount).any { event.getToolType(it) == MotionEvent.TOOL_TYPE_FINGER }
        if (!hasFinger && (event.actionMasked != MotionEvent.ACTION_CANCEL || peaks.isEmpty())) return
        val incoming = event.device?.descriptor ?: return
        if (descriptor != null && descriptor != incoming) {
            message(R.string.palm_calibration_same_device)
            return
        }
        descriptor = incoming
        if (event.actionMasked == MotionEvent.ACTION_DOWN) peaks.clear()
        for (i in 0 until event.pointerCount) {
            if (event.getToolType(i) != MotionEvent.TOOL_TYPE_FINGER) continue
            val id = event.getPointerId(i)
            var peak = maxOf(peaks[id] ?: 0f, event.getTouchMajor(i))
            for (h in 0 until event.historySize) peak = maxOf(peak, event.getHistoricalTouchMajor(i, h))
            peaks[id] = peak
        }
        fun finish(id: Int) {
            val peak = peaks.remove(id) ?: return
            val samples = if (recordingPalms) palms else fingers
            if (peak.isFinite() && peak > 0f && samples.size < 256) samples.add(peak)
        }
        when (event.actionMasked) {
            MotionEvent.ACTION_POINTER_UP, MotionEvent.ACTION_UP -> {
                finish(event.getPointerId(event.actionIndex))
                refresh()
            }
            MotionEvent.ACTION_CANCEL -> {
                peaks.keys.toList().forEach(::finish)
                refresh()
            }
        }
    }

    private fun save() {
        val profile = PalmSizeProfile.fromMeasurements(fingers.maxOrNull() ?: 0f, palms.minOrNull() ?: 0f)
        val device = descriptor
        if (profile == null || device == null || fingers.size < 5 || palms.size < 5) {
            message(R.string.palm_calibration_invalid)
            return
        }
        getSharedPreferences(PalmSizeProfiles.PREFERENCES, MODE_PRIVATE).edit {
            putFloat("finger:$device", profile.largestFinger)
            putFloat("palm:$device", profile.smallestPalm)
        }
        message(R.string.palm_calibration_saved)
    }

    private fun refresh() {
        status.text = getString(R.string.palm_calibration_status,
            getString(if (recordingPalms) R.string.palm_calibration_palms else R.string.palm_calibration_fingers),
            fingers.size, palms.size, fingers.maxOrNull() ?: 0f, palms.minOrNull() ?: 0f)
    }

    private fun message(resource: Int) = Toast.makeText(this, resource, Toast.LENGTH_LONG).show()
}
