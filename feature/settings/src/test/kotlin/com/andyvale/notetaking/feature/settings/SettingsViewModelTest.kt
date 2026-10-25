package com.andyvale.notetaking.feature.settings

import com.andyvale.notetaking.core.contracts.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.After
import org.junit.Before
import org.junit.Test
import kotlinx.coroutines.ExperimentalCoroutinesApi

@OptIn(ExperimentalCoroutinesApi::class)
class SettingsViewModelTest {
    private val dispatcher=StandardTestDispatcher()
    @Before fun before() { Dispatchers.setMain(dispatcher) }
    @After fun after() { Dispatchers.resetMain() }
    private class Preferences:PenShortcutPreferencesRepository {
        override val state=MutableStateFlow(PenShortcutPreferences(isLoading=false))
        override fun save(profile:PenDeviceProfile) { state.value=state.value.copy(profiles=listOf(profile)) }
        override fun retrySave()=Unit
    }
    private class Catalog:PenDeviceCatalog {
        override val devices=MutableStateFlow<List<DetectedPenDevice>>(emptyList())
        override fun observe(report:PenButtonReport)=Unit
        override fun start()=Unit
        override fun stop()=Unit
    }
    @Test fun identificationRequiresDistinctPressReleaseAndExplicitSave() {
        val prefs=Preferences();val vm=SettingsViewModel(prefs,Catalog())
        vm.identify("device","Pen")
        fun report(vararg signals:String)=vm.observe(PenButtonReport("device","Pen",signals.toSet()))
        report("button:32");assertNull(vm.identification.value?.lower)
        vm.observe(PenButtonReport("device","Pen",emptySet(),canceled=true));assertNull(vm.identification.value?.lower)
        report("button:32")
        report();assertEquals("button:32",vm.identification.value?.lower)
        report("button:32");report();assertFalse(vm.identification.value!!.complete)
        report("button:64");report();assertTrue(vm.identification.value!!.complete)
        assertTrue(prefs.state.value.profiles.isEmpty())
        vm.saveIdentification()
        val buttons=prefs.state.value.profiles.single().buttons
        assertEquals(listOf(PenButtonAction.CURRENT_ERASER,PenButtonAction.LASSO),buttons.map { it.action })
        assertTrue(buttons.all { it.mode==PenButtonMode.HOLD && it.scope==PenButtonScope.PEN_ONLY })
    }
    @Test fun cancelWrongDeviceAndOneButtonPensDoNotInventAnUpperButton() {
        val prefs=Preferences();val vm=SettingsViewModel(prefs,Catalog())
        vm.identify("device","Pen");vm.observe(PenButtonReport("other","Other",setOf("button:32")))
        assertTrue(vm.identification.value!!.wrongDevice)
        vm.cancelIdentification();assertTrue(prefs.state.value.profiles.isEmpty())
        vm.identify("device","Pen");vm.observe(PenButtonReport("device","Pen",setOf("button:64")))
        vm.observe(PenButtonReport("device","Pen",emptySet()));vm.oneButtonOnly();vm.saveIdentification()
        assertEquals(listOf("button:64"),prefs.state.value.profiles.single().buttons.map { it.signal })
    }
}
