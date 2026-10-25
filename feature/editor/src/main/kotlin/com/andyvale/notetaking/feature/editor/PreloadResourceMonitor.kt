package com.andyvale.notetaking.feature.editor

import android.app.ActivityManager
import android.content.BroadcastReceiver
import android.content.ComponentCallbacks2
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.os.BatteryManager
import android.os.PowerManager

/** Event-driven resource signals; no timers, wake locks, permissions or exported receiver. */
@Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
internal class PreloadResourceMonitor(context: Context, private val changed: (PreloadResources) -> Unit) : ComponentCallbacks2 {
    private val app = context.applicationContext
    private val activity = app.getSystemService(ActivityManager::class.java)
    private val power = app.getSystemService(PowerManager::class.java)
    private var registered = false
    private var pressure = 1.0
    private var lastGrowth = 0L
    private val receiver = object : BroadcastReceiver() { override fun onReceive(context: Context?, intent: Intent?) { refresh() } }
    private val thermal = PowerManager.OnThermalStatusChangedListener { refresh() }
    fun start() {
        if (registered) return
        registered = true
        app.registerComponentCallbacks(this)
        app.registerReceiver(receiver, IntentFilter().apply {
            addAction(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED); addAction(Intent.ACTION_BATTERY_CHANGED)
        }, Context.RECEIVER_NOT_EXPORTED)
        power.addThermalStatusListener(app.mainExecutor, thermal)
        refresh(recover = true)
    }
    fun stop() {
        if (!registered) return
        registered = false
        app.unregisterComponentCallbacks(this); app.unregisterReceiver(receiver); power.removeThermalStatusListener(thermal)
    }
    fun significantGrowth(bytes: Long) {
        if (bytes - lastGrowth >= 4L * 1024 * 1024) { lastGrowth = bytes; refresh() }
    }
    fun refresh(recover: Boolean = false) {
        if (!registered) return
        val info = ActivityManager.MemoryInfo().also(activity::getMemoryInfo)
        if (recover && !info.lowMemory && info.availMem > info.threshold * 2) pressure = 1.0
        val battery = app.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = battery?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = battery?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val charging = (battery?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0
        val lowBattery = !charging && level >= 0 && scale > 0 && level * 100 / scale < 20
        val budget = PagePreloadPolicy.memoryBudget(activity.memoryClass, activity.isLowRamDevice,
            (info.availMem - info.threshold).coerceAtLeast(0))
        val adjusted=(budget*pressure).toLong()
        changed(PreloadResources(adjusted, if (lowBattery) 500.0 else if(charging)4000.0 else 2000.0,
            !info.lowMemory && !power.isPowerSaveMode && power.currentThermalStatus < PowerManager.THERMAL_STATUS_MODERATE,
            minOf(4L*1024*1024,adjusted/10)))
    }
    override fun onTrimMemory(level: Int) {
        if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL && level != ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN) pressure = 0.0
        else if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) pressure = minOf(pressure, .5)
        refresh()
    }
    override fun onLowMemory() { pressure = 0.0; refresh() }
    override fun onConfigurationChanged(newConfig: Configuration) = Unit
}
