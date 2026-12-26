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
    @Test fun writingOptionsUpgradeWithoutChangingPenColorOrMode()=runTest {
        val file=temporary.newFile("tools.json").apply {
            writeText("""{"version":4,"selected":-16777216,"favorites":[],"recent":[],"penMode":"MAGIC"}""")
        }
        val first=FileEditorPreferencesRepository(file,this)
        advanceUntilIdle()
        val before=first.penColors.value
        assertFalse(before.writing.fixedWidth)
        val options=before.writing.copy(fixedWidth=true,highlighterSize=51,highlighterFixed=false,highlighterMode=com.andyvale.notetaking.core.document.PenMode.MAGIC,highlighterArgb=0x7F00FF80)
        first.selectWritingOptions(options)
        advanceUntilIdle()
        val reopened=FileEditorPreferencesRepository(file,this)
        advanceUntilIdle()
        assertEquals(before.copy(writing=options),reopened.penColors.value)
    }

    @Test fun legacyModeDefaultsToRegularAndMagicIsIndependentOfStyle()=runTest {
        val file=File(temporary.root,"magic.json").apply { writeText("""{"version":3,"selected":-16777216,"favorites":[],"recent":[],"lineStyle":"DOTTED"}""") }
        val first=FileEditorPreferencesRepository(file,this);advanceUntilIdle()
        assertEquals(com.andyvale.notetaking.core.document.PenMode.REGULAR,first.penColors.value.penMode)
        first.selectPenMode(com.andyvale.notetaking.core.document.PenMode.MAGIC);advanceUntilIdle()
        val reopened=FileEditorPreferencesRepository(file,this);advanceUntilIdle()
        assertEquals(com.andyvale.notetaking.core.document.PenMode.MAGIC,reopened.penColors.value.penMode)
        assertEquals(LineStyle.DOTTED,reopened.penColors.value.lineStyle)
        reopened.selectLineStyle(LineStyle.DASHED);advanceUntilIdle()
        assertEquals(com.andyvale.notetaking.core.document.PenMode.MAGIC,reopened.penColors.value.penMode)
    }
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
