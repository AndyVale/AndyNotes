package com.andyvale.notetaking.data.library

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

    @Test fun olderEightRecentProfileLoadsFourWithoutDroppingPinnedColors() = runTest {
        val recent = (1..8).map { it or 0xFF000000.toInt() }
        val pinned = (20..31).map { it or 0xFF000000.toInt() }
        val file = temporary.newFile("colors.json").apply {
            writeText("""{"version":1,"selected":${recent.first()},"favorites":[${pinned.joinToString()}],"recent":[${recent.joinToString()}]}""")
        }
        val repository = FileEditorPreferencesRepository(file, this)
        advanceUntilIdle()
        assertEquals(recent.take(4), repository.penColors.value.colors.recent)
        assertEquals(pinned, repository.penColors.value.colors.favorites)
        assertFalse(repository.penColors.value.saveFailed)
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
        assertEquals(listOf(0xFF123456.toInt()), reopened.penColors.value.colors.favorites)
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
