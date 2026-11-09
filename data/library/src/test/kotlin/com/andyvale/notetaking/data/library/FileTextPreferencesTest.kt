package com.andyvale.notetaking.data.library

import com.andyvale.notetaking.core.document.TextContentType
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class) @Config(sdk=[35])
class FileTextPreferencesTest {
    @get:Rule val temporary=TemporaryFolder()
    @Test fun defaultIsPlainAndChoiceSurvivesReopeningIndependently()=runTest {
        val file=temporary.newFolder().resolve("format")
        val repo=FileTextPreferences(file,backgroundScope);runCurrent()
        assertEquals(TextContentType.PLAIN,repo.state.value.type)
        repo.setType(TextContentType.MARKDOWN);runCurrent()
        val reopened=FileTextPreferences(file,backgroundScope);runCurrent()
        assertEquals(TextContentType.MARKDOWN,reopened.state.value.type)
        assertFalse(reopened.state.value.saveFailed)
    }
    @Test fun failedWriteRetainsChoiceAndRetryPersistsIt()=runTest {
        val parent=temporary.newFile();val file=parent.resolve("format")
        val repo=FileTextPreferences(file,backgroundScope);runCurrent()
        repo.setType(TextContentType.MARKDOWN);runCurrent()
        assertTrue(repo.state.value.saveFailed);assertEquals(TextContentType.MARKDOWN,repo.state.value.type)
        assertTrue(parent.delete());assertTrue(parent.mkdir());repo.retry();runCurrent()
        assertFalse(repo.state.value.saveFailed)
        val reopened=FileTextPreferences(file,backgroundScope);runCurrent()
        assertEquals(TextContentType.MARKDOWN,reopened.state.value.type)
    }
}
