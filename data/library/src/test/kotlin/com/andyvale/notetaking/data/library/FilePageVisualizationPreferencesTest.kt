package com.andyvale.notetaking.data.library

import com.andyvale.notetaking.core.contracts.PageVisualizationMode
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
class FilePageVisualizationPreferencesTest {
    @get:Rule val temporary=TemporaryFolder()
    @Test fun singleDefaultAndAppWideChoiceSurvivesRestart()=runTest {
        val file=temporary.newFolder().resolve("view")
        val repo=FilePageVisualizationPreferences(file,backgroundScope)
        assertTrue(repo.state.value.isLoading);runCurrent()
        assertEquals(PageVisualizationMode.SINGLE_PAGE,repo.state.value.mode)
        repo.select(PageVisualizationMode.SCROLL_PAGES);runCurrent()
        val reopened=FilePageVisualizationPreferences(file,backgroundScope);runCurrent()
        assertEquals(PageVisualizationMode.SCROLL_PAGES,reopened.state.value.mode)
        assertFalse(reopened.state.value.saveFailed)
        reopened.select(PageVisualizationMode.SINGLE_PAGE);runCurrent()
        val again=FilePageVisualizationPreferences(file,backgroundScope);runCurrent()
        assertEquals(PageVisualizationMode.SINGLE_PAGE,again.state.value.mode)
    }
    @Test fun writeFailureRetainsChoiceAndCanRetry()=runTest {
        val parent=temporary.newFile();val file=parent.resolve("view")
        val repo=FilePageVisualizationPreferences(file,backgroundScope);runCurrent()
        repo.select(PageVisualizationMode.SCROLL_PAGES);runCurrent()
        assertTrue(repo.state.value.saveFailed)
        assertEquals(PageVisualizationMode.SCROLL_PAGES,repo.state.value.mode)
        assertTrue(parent.delete());assertTrue(parent.mkdir());repo.retrySave();runCurrent()
        assertFalse(repo.state.value.saveFailed)
        val reopened=FilePageVisualizationPreferences(file,backgroundScope);runCurrent()
        assertEquals(PageVisualizationMode.SCROLL_PAGES,reopened.state.value.mode)
    }
    @Test fun invalidOrOversizeRecordShowsFailureAndKeepsSafeDefault()=runTest {
        for(value in listOf("2\nscroll\n","x".repeat(1024))) {
            val file=temporary.newFile();file.writeText(value)
            val repo=FilePageVisualizationPreferences(file,backgroundScope);runCurrent()
            assertTrue(repo.state.value.saveFailed);assertFalse(repo.state.value.isLoading)
            assertEquals(PageVisualizationMode.SINGLE_PAGE,repo.state.value.mode)
            assertEquals(value,file.readText())
        }
    }
}
