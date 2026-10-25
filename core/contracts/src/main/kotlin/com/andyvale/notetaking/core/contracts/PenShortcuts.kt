package com.andyvale.notetaking.core.contracts

import com.andyvale.notetaking.core.document.LassoSettings
import com.andyvale.notetaking.core.document.LassoShape
import kotlinx.coroutines.flow.StateFlow

enum class PenButtonAction { NONE, PEN, CURRENT_ERASER, STROKE_ERASER, REGULAR_ERASER, LASSO, TEXT }
enum class PenButtonMode { HOLD, TOGGLE }
enum class PenButtonScope { PEN_ONLY, ALL_TOOLS }

/** Signal identities are adapter-defined stable channels, never a runtime Android device ID. */
data class PenButtonBinding(
    val signal: String,
    val label: String,
    val action: PenButtonAction = PenButtonAction.NONE,
    val mode: PenButtonMode = PenButtonMode.HOLD,
    val scope: PenButtonScope = PenButtonScope.PEN_ONLY,
    val lasso: LassoSettings = LassoSettings(shape = LassoShape.FREEHAND),
)
/** Editor-session latch only; never persisted as a held hardware state. */
data class PenButtonLatch(val descriptor:String,val signal:String)
data class PenDeviceProfile(val descriptor: String, val name: String, val buttons: List<PenButtonBinding>)
data class PenShortcutPreferences(val profiles: List<PenDeviceProfile> = emptyList(), val isLoading: Boolean = true, val saveFailed: Boolean = false)
data class DetectedPenDevice(val descriptor: String, val name: String, val advertisedSignals: Set<String> = emptySet(), val observedSignals: Set<String> = emptySet())
/** Button edges/device discovery only. No document coordinates or pressure samples cross this boundary. */
data class PenButtonReport(val descriptor: String, val name: String, val held: Set<String>, val canceled: Boolean = false)

interface PenShortcutPreferencesRepository {
    val state: StateFlow<PenShortcutPreferences>
    fun save(profile: PenDeviceProfile)
    fun retrySave()
}
interface PenDeviceCatalog {
    val devices: StateFlow<List<DetectedPenDevice>>
    fun observe(report: PenButtonReport)
    /** Paired with screen lifecycle; concurrent editor/settings users share one listener. */
    fun start()
    fun stop()
}
