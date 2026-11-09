package com.andyvale.notetaking.data.library

import com.andyvale.notetaking.core.contracts.ToolSizePreferences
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
class FileToolSizePreferencesTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test fun everyNewNoteStartsAtTenAndDifferentNotesSurviveRestartIndependently() = runTest {
        val directory = File(temporary.root, "sizes")
        val first = FileToolSizePreferences(directory, this)
        val a = first.state("a"); val b = first.state("b")
        advanceUntilIdle()
        assertEquals(ToolSizePreferences(10, 10, 10), a.value.sizes)
        assertEquals(a.value.sizes, b.value.sizes)
        first.selectPenSize("a", 0)
        first.selectEraserSize("a", 100, regular = false)
        first.selectEraserSize("a", 37, regular = true)
        first.selectPenSize("b", 72)
        first.selectEraserSize("b", 23, regular = false)
        first.selectEraserSize("b", 84, regular = true)
        advanceUntilIdle()
        val reopened = FileToolSizePreferences(directory, this)
        val reopenedA = reopened.state("a"); val reopenedB = reopened.state("b")
        val newNote = reopened.state("c")
        advanceUntilIdle()
        assertEquals(ToolSizePreferences(0, 100, 37), reopenedA.value.sizes)
        assertEquals(ToolSizePreferences(72, 23, 84), reopenedB.value.sizes)
        assertEquals(ToolSizePreferences(10, 10, 10), newNote.value.sizes)
        assertEquals(2, checkNotNull(directory.listFiles()).size)
    }

    @Test fun failureRetainsOnlyItsNotesChoicesAndRetryPersistsThem() = runTest {
        val directory = temporary.newFile("blocked")
        val first = FileToolSizePreferences(directory, this)
        val a = first.state("a"); val b = first.state("b")
        advanceUntilIdle()
        first.selectPenSize("a", 31)
        first.selectEraserSize("a", 45, regular = false)
        first.selectEraserSize("a", 67, regular = true)
        advanceUntilIdle()
        assertTrue(a.value.saveFailed)
        assertEquals(ToolSizePreferences(31, 45, 67), a.value.sizes)
        assertEquals(ToolSizePreferences(), b.value.sizes)
        assertTrue(directory.delete()); assertTrue(directory.mkdir())
        first.retry("a"); advanceUntilIdle()
        assertFalse(a.value.saveFailed)
        val reopened = FileToolSizePreferences(directory, this).state("a")
        advanceUntilIdle()
        assertEquals(a.value.sizes, reopened.value.sizes)
    }

    @Test fun corruptOrOversizedRecordDoesNotOverwriteDataOrAffectAnotherNote() = runTest {
        val directory = temporary.newFolder("corrupt")
        val initial = FileToolSizePreferences(directory, this)
        initial.state("a"); advanceUntilIdle()
        initial.selectPenSize("a", 31); advanceUntilIdle()
        val file = checkNotNull(directory.listFiles()).single()
        for (invalid in listOf("invalid", "x".repeat(1025),
            """{"version":1,"pen":101,"strokeEraser":10,"regularEraser":10}""",
            """{"version":2,"pen":10,"strokeEraser":10,"regularEraser":10}""")) {
            file.writeText(invalid)
            val repository = FileToolSizePreferences(directory, this)
            val a = repository.state("a"); val b = repository.state("b")
            advanceUntilIdle()
            assertTrue(a.value.saveFailed)
            assertFalse(b.value.saveFailed)
            assertEquals(ToolSizePreferences(), b.value.sizes)
            assertEquals(invalid, file.readText())
        }
    }

    @Test fun sizesAndGlobalColorsCannotOverwriteOneAnother() = runTest {
        val colors = File(temporary.root, "colors.json")
        val first = FileEditorPreferencesRepository(colors, this)
        val a = first.toolSizes("a"); val b = first.toolSizes("b")
        advanceUntilIdle()
        first.selectPenColor(0xFF123456.toInt())
        advanceUntilIdle()
        val savedColors = colors.readBytes()
        first.selectPenSize("a", 32)
        first.selectEraserSize("b", 48, regular = false)
        advanceUntilIdle()
        assertTrue(savedColors.contentEquals(colors.readBytes()))
        val reopened = FileEditorPreferencesRepository(colors, this)
        val reopenedA = reopened.toolSizes("a"); val reopenedB = reopened.toolSizes("b")
        advanceUntilIdle()
        assertEquals(a.value, reopenedA.value)
        assertEquals(b.value, reopenedB.value)
        assertEquals(first.penColors.value, reopened.penColors.value)
    }

    @Test fun untrustedDocumentIdentityIsNeverUsedAsAFilePath() = runTest {
        val directory = temporary.newFolder("safe")
        val repository = FileToolSizePreferences(directory, this)
        repository.state("../../other"); advanceUntilIdle()
        repository.selectPenSize("../../other", 35); advanceUntilIdle()
        val files = checkNotNull(directory.listFiles()).toList()
        assertEquals(1, files.size)
        assertTrue(files.single().name.matches(Regex("[a-f0-9]{64}\\.json")))
        assertEquals(directory.canonicalFile, files.single().canonicalFile.parentFile)
    }

    @Test fun pendingLoadCannotReplaceThePreviouslySavedSize() = runTest {
        val directory = temporary.newFolder("loading")
        val first = FileToolSizePreferences(directory, this)
        first.state("a"); advanceUntilIdle()
        first.selectPenSize("a", 39); advanceUntilIdle()
        val reopened = FileToolSizePreferences(directory, this)
        val state = reopened.state("a")
        assertTrue(state.value.isLoading)
        reopened.selectPenSize("a", 15)
        reopened.retry("a")
        advanceUntilIdle()
        assertFalse(state.value.isLoading)
        assertEquals(39, state.value.sizes.pen)
    }
}
