package com.andyvale.notetaking.data.library

import com.andyvale.notetaking.core.contracts.*
import com.andyvale.notetaking.core.document.*
import java.io.File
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
class FileTextDraftRepositoryTest {
    @get:Rule val temporary=TemporaryFolder()
    private fun draft(text:String)=TextDraft("doc","page","text",text,TextStyle(),1f,2f,selectionStart=1,selectionEnd=2)
    @Test fun latestDraftSurvivesReopeningAndClearCannotBeUndoneByAnEarlierQueuedWrite()=runTest {
        val root=temporary.newFolder();val repo=FileTextDraftRepository(root,backgroundScope)
        repeat(50) { repo.save(draft("Draft $it")) };runCurrent();advanceTimeBy(201);runCurrent()
        val reopened=FileTextDraftRepository(root,backgroundScope)
        assertEquals(draft("Draft 49"),(reopened.read("doc") as DraftReadResult.Ready).draft)
        repo.save(draft("stale"));repo.clear("doc");runCurrent();advanceTimeBy(201);runCurrent()
        assertNull((FileTextDraftRepository(root,backgroundScope).read("doc") as DraftReadResult.Ready).draft)
    }
    @Test fun failureIsVisibleAndRetryPreservesTheDraftWithoutChangingTheNote()=runTest {
        val root=temporary.newFile();val repo=FileTextDraftRepository(root,backgroundScope)
        repo.save(draft("recover"));runCurrent();advanceTimeBy(201);runCurrent()
        assertTrue(repo.writes.value.getValue("doc").failed)
        assertTrue(root.delete());assertTrue(root.mkdir());repo.retry("doc");runCurrent();advanceTimeBy(201);runCurrent()
        assertFalse(repo.writes.value.getValue("doc").failed)
        assertEquals(draft("recover"),(FileTextDraftRepository(root,backgroundScope).read("doc") as DraftReadResult.Ready).draft)
    }
    @Test fun corruptRecoveryIsNotOverwrittenByOpeningTheNote()=runTest {
        val root=temporary.newFolder();val file=File(root,"doc.json").apply { writeText("broken") }
        assertEquals(DraftReadResult.Failed,FileTextDraftRepository(root,backgroundScope).read("doc"))
        assertEquals("broken",file.readText())
    }
    @Test fun versionTwoFrameDraftsRoundTripAndLegacyDraftsRemainReadable()=runTest {
        val root=temporary.newFolder();val repo=FileTextDraftRepository(root,backgroundScope)
        val value=draft("Wrapped recovery").copy(widthPoints=80f,minimumHeightPoints=30f,heightPoints=60f,backgroundArgb=0x80ffff00)
        repo.save(value);runCurrent();advanceTimeBy(201);runCurrent()
        assertTrue(File(root,"doc.json").readText().contains("\"version\":5"))
        assertEquals(value,(FileTextDraftRepository(root,backgroundScope).read("doc") as DraftReadResult.Ready).draft)
        File(root,"doc.json").writeText("{\"version\":2,\"draft\":"+kotlinx.serialization.json.Json.encodeToString(value)+"}")
        assertEquals(value,(FileTextDraftRepository(root,backgroundScope).read("doc") as DraftReadResult.Ready).draft)
        val legacy=draft("Legacy recovery")
        File(root,"doc.json").writeText("{\"version\":1,\"draft\":"+kotlinx.serialization.json.Json.encodeToString(legacy)+"}")
        assertEquals(legacy,(FileTextDraftRepository(root,backgroundScope).read("doc") as DraftReadResult.Ready).draft)
    }
    @Test fun richRecoveryRetainsExactSourceRangesGeometryAndComposition()=runTest {
        val root=temporary.newFolder();val repo=FileTextDraftRepository(root,backgroundScope)
        val value=draft("**Selected** source & \nnew line").copy(contentType=TextContentType.MARKDOWN,
            fontSizes=listOf(TextSizeRange(2,10,31.25f)),widthPoints=100f,minimumHeightPoints=30f,heightPoints=60f,
            composingStart=2,composingEnd=10,paintedBounds=TextPaintedBounds(-5f,0f,800f,60f))
        repo.save(value);runCurrent();advanceTimeBy(201);runCurrent()
        assertEquals(value,(FileTextDraftRepository(root,backgroundScope).read("doc") as DraftReadResult.Ready).draft)
        assertTrue(File(root,"doc.json").readText().contains("\"version\":5"))
    }
    @Test fun deletingNoteRemovesPrivateDraftAndRejectsLateEditorWrites()=runTest {
        val root=temporary.newFolder();val repo=FileTextDraftRepository(root,backgroundScope)
        repo.save(draft("Recoverable"));runCurrent();advanceTimeBy(201);runCurrent()
        assertTrue(File(root,"doc.json").exists())
        repo.save(draft("Queued"));repo.deleteDocument("doc")
        repo.save(draft("Late from removed screen"));runCurrent();advanceTimeBy(201);runCurrent()
        assertFalse(File(root,"doc.json").exists())
        assertNull((FileTextDraftRepository(root,backgroundScope).read("doc") as DraftReadResult.Ready).draft)
    }
}
