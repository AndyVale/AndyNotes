package com.andyvale.notetaking.data.library

import com.andyvale.notetaking.core.contracts.*
import java.io.File
import kotlinx.coroutines.test.*
import kotlinx.coroutines.ExperimentalCoroutinesApi
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class) @Config(sdk=[35])
class FilePenShortcutPreferencesTest {
    @get:Rule val temporary=TemporaryFolder()
    @Test fun assignmentsSurviveReopeningAndNeverSeedUnknownPens()=runTest {
        val file=File(temporary.root,"buttons.json")
        val prefs=FilePenShortcutPreferences(file,this);advanceUntilIdle()
        assertTrue(prefs.state.value.profiles.isEmpty());assertFalse(file.exists())
        val profile=PenDeviceProfile("stable","Pen",listOf(PenButtonBinding("button:64","upper",PenButtonAction.LASSO,PenButtonMode.TOGGLE,PenButtonScope.ALL_TOOLS)))
        prefs.save(profile);advanceUntilIdle()
        val reopened=FilePenShortcutPreferences(file,this);advanceUntilIdle()
        assertEquals(listOf(profile),reopened.state.value.profiles)
    }
    @Test fun corruptRecordsAreNotOverwrittenAndFailedWritesCanRetry()=runTest {
        val corrupt=temporary.newFile("corrupt").apply { writeText("broken") }
        val bad=FilePenShortcutPreferences(corrupt,this);advanceUntilIdle()
        assertTrue(bad.state.value.saveFailed);assertEquals("broken",corrupt.readText())
        val parent=temporary.newFile("blocked")
        val file=File(parent,"buttons.json");val prefs=FilePenShortcutPreferences(file,this);advanceUntilIdle()
        prefs.save(PenDeviceProfile("stable","Pen",emptyList()));advanceUntilIdle();assertTrue(prefs.state.value.saveFailed)
        assertTrue(parent.delete());assertTrue(parent.mkdir());prefs.retrySave();advanceUntilIdle()
        assertFalse(prefs.state.value.saveFailed)
    }
}
