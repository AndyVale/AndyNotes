package com.andyvale.notetaking.engine.ink

import android.content.Context
import android.content.pm.ApplicationInfo
import android.util.Log
import android.view.MotionEvent

/** Opt-in debug metadata only: never logs coordinates, strokes, document identities, or paths. */
internal class TouchContactDiagnostics(context: Context) {
    private val debug = context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0
    private var lastMove = 0L

    fun record(event: MotionEvent) {
        if (!debug || !Log.isLoggable(TAG, Log.DEBUG)) return
        if (event.actionMasked == MotionEvent.ACTION_MOVE && event.eventTime - lastMove < 50L) return
        lastMove = event.eventTime
        val contacts = buildString {
            for (i in 0 until event.pointerCount) {
                append(" id=${event.getPointerId(i)} tool=${event.getToolType(i)}")
                append(" major=${event.getTouchMajor(i)} minor=${event.getTouchMinor(i)} pressure=${event.getPressure(i)}")
            }
        }
        Log.d(TAG, "action=${event.actionMasked} index=${event.actionIndex} flags=${event.flags}" +
            " elapsed=${event.eventTime - event.downTime}$contacts")
    }

    private companion object { const val TAG = "NoteTouch" }
}
