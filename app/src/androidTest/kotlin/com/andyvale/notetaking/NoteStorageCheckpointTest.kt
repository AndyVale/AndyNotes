package com.andyvale.notetaking

import androidx.test.platform.app.InstrumentationRegistry
import com.andyvale.notetaking.core.contracts.*
import com.andyvale.notetaking.core.document.NoteDocument
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import java.io.File
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/** Manual, identity-specific checkpoint. Never discovers targets, edits ink or deletes data. */
@HiltAndroidTest
class NoteStorageCheckpointTest {
    @get:Rule val hilt=HiltAndroidRule(this)
    @javax.inject.Inject lateinit var repository:DocumentRepository
    @Before fun inject() { hilt.inject() }
    @Test fun verifyAndCheckpointExplicitlySuppliedDocument():Unit = runBlocking {
        val args=InstrumentationRegistry.getArguments()
        val id=args.getString("checkpointDocumentId")
        org.junit.Assume.assumeTrue("No explicit checkpoint target supplied",id!=null)
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        val fixture=File(context.cacheDir,"checkpoint-expected.json")
        org.junit.Assume.assumeTrue("No private recovery fixture supplied",fixture.isFile)
        val codec=Json { ignoreUnknownKeys=true }
        val tree=codec.parseToJsonElement(fixture.readText()).jsonObject
        val expected=codec.decodeFromJsonElement(NoteDocument.serializer(),checkNotNull(tree["document"]))
        val session=(repository.openDocument(checkNotNull(id)) as OpenDocumentOutcome.Opened).session
        val before=session.state.value.document
        assertTrue("The complete revision must match the captured recovery copy",expected==before)
        if(args.getString("writeCheckpoint")=="true") {
            session.retrySave()
            withTimeout(60000) { session.state.first { it.saveStatus!=SaveStatus.SAVING } }
            assertEquals(SaveStatus.SAVED,session.state.value.saveStatus)
        }
        assertEquals(before.revision,session.state.value.document.revision)
        assertTrue("Checkpoint must retain every document field",expected==session.state.value.document)
    }
}
