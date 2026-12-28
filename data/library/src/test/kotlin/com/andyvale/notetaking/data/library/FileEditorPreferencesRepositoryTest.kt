package com.andyvale.notetaking.data.library

import com.andyvale.notetaking.core.contracts.DrawingColorTarget
import com.andyvale.notetaking.core.contracts.PenColorPreferences
import java.io.File
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class FileEditorPreferencesRepositoryTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test fun highlighterSharesRecentsAndPinsWithoutChangingSavedPenColor() = runTest {
        val file = File(temporary.root, "palette.json")
        val first = FileEditorPreferencesRepository(file, this)
        advanceUntilIdle()
        val pen = 0xFF123456.toInt()
        val custom = 0xFFABCDEF.toInt()
        first.selectPenColor(pen)
        first.selectPenColor(custom, DrawingColorTarget.HIGHLIGHTER)
        assertEquals(custom, first.penColors.value.colors.recent.first())
        first.toggleFavoriteColor(custom)
        advanceUntilIdle()
        val reopened = FileEditorPreferencesRepository(file, this)
        advanceUntilIdle()
        val state = reopened.penColors.value
        assertEquals(pen, state.colors.selectedArgb)
        assertEquals(0x7FABCDEF, state.writing.highlighterArgb)
        assertTrue(custom in state.colors.favorites)
        assertFalse(custom in state.colors.recent)
    }

    @Test fun missingPreferencesPersistTheInitialPinsAndUnpinAllNeverReseeds() = runTest {
        val file=File(temporary.root,"fresh.json")
        val first=FileEditorPreferencesRepository(file,this);advanceUntilIdle()
        assertEquals(PenColorPreferences.INITIAL_FAVORITES,first.penColors.value.colors.favorites)
        assertFalse(first.penColors.value.colors.recent.any { it in first.penColors.value.colors.favorites })
        assertTrue(file.readText().contains("\"version\":6"))
        first.penColors.value.colors.favorites.forEach(first::toggleFavoriteColor)
        advanceUntilIdle()
        val reopened=FileEditorPreferencesRepository(file,this);advanceUntilIdle()
        assertTrue(reopened.penColors.value.colors.favorites.isEmpty())
        assertFalse(reopened.penColors.value.saveFailed)
    }

    @Test fun selectedRecentAndPinnedColorsSurviveReopening() = runTest {
        val file = File(temporary.root, "colors.json")
        val first = FileEditorPreferencesRepository(file, this)
        advanceUntilIdle()
        first.selectPenColor(0xFF123456.toInt())
        first.toggleFavoriteColor(0xFF123456.toInt())
        first.selectPenColor(0xFFABCDEF.toInt())
        advanceUntilIdle()
        val reopened = FileEditorPreferencesRepository(file, this)
        advanceUntilIdle()
        assertEquals(first.penColors.value.colors, reopened.penColors.value.colors)
        assertFalse(reopened.penColors.value.saveFailed)
        assertEquals(PenColorPreferences.INITIAL_FAVORITES + 0xFF123456.toInt(), reopened.penColors.value.colors.favorites)
    }

    @Test fun failedWriteKeepsUsableSelectionAndCanRetry() = runTest {
        val parent = temporary.newFile("blocked")
        val repository = FileEditorPreferencesRepository(File(parent, "colors.json"), this)
        advanceUntilIdle()
        repository.selectPenColor(0xFF123456.toInt())
        advanceUntilIdle()
        assertTrue(repository.penColors.value.saveFailed)
        assertEquals(0xFF123456.toInt(), repository.penColors.value.colors.selectedArgb)
        assertTrue(parent.delete()); assertTrue(parent.mkdir())
        repository.retrySave()
        advanceUntilIdle()
        assertFalse(repository.penColors.value.saveFailed)
        val reopened = FileEditorPreferencesRepository(File(parent, "colors.json"), this)
        advanceUntilIdle()
        assertEquals(0xFF123456.toInt(), reopened.penColors.value.colors.selectedArgb)
    }

    @Test fun corruptRecordShowsFailureInsteadOfSilentlyClaimingSavedChoices() = runTest {
        val file = temporary.newFile("colors.json").apply { writeText("invalid record") }
        val repository = FileEditorPreferencesRepository(file, this)
        advanceUntilIdle()
        assertFalse(repository.penColors.value.isLoading)
        assertTrue(repository.penColors.value.saveFailed)
        assertEquals("invalid record", file.readText())
    }
}
