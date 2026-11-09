package com.andyvale.notetaking.data.library

import com.andyvale.notetaking.core.document.LineStyle
import java.io.File
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.rules.TemporaryFolder
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35])
class LineStylePreferencesTest {
    @get:Rule val temporary=TemporaryFolder()
    @Test fun legacyColorsDefaultToContinuousAndNewStyleSurvivesReopen()=runTest {
        val file=File(temporary.root,"colors.json").apply { writeText("""{"version":2,"selected":-16777216,"favorites":[],"recent":[]}""") }
        val first=FileEditorPreferencesRepository(file,this);advanceUntilIdle()
        assertEquals(LineStyle.CONTINUOUS,first.penColors.value.lineStyle)
        val colors=first.penColors.value.colors
        first.selectLineStyle(LineStyle.DOTTED);advanceUntilIdle()
        val reopened=FileEditorPreferencesRepository(file,this);advanceUntilIdle()
        assertEquals(LineStyle.DOTTED,reopened.penColors.value.lineStyle)
        assertEquals(colors,reopened.penColors.value.colors)
        assertFalse(reopened.penColors.value.saveFailed)
    }
}
