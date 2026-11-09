package com.andyvale.notetaking.data.library

import com.andyvale.notetaking.core.document.*
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class PageTransferStorageTest {
    @get:Rule val temporary=TemporaryFolder()
    @Test fun transferReopensAsOneRevisionWithBothPagesAndOriginalElementIdentity()=runTest {
        val root=temporary.newFolder()
        val store=FileDocumentStore(root,StandardTestDispatcher(testScheduler),directorySync={})
        val stroke=DocumentElement.InkStroke("stroke",InkBrush(InkBrushFamily.PRESSURE_PEN,0xff193c90,2f,.1f),
            listOf(StrokeSample(10f,20f,0,.5f),StrokeSample(30f,40f,15,.8f)),0)
        val text=DocumentElement.TextElement("text","Keep source",TextStyle(),30f,45f,120f,40f)
        val blank=DocumentFactory.blankA4("fixture","a","la",0)
        val first=blank.pages.single().copy(layers=listOf(NoteLayer("la",listOf(stroke,text))))
        val second=first.copy(id="b",widthPoints=300f,heightPoints=400f,layers=listOf(NoteLayer("lb",emptyList())))
        val original=blank.copy(pages=listOf(first,second))
        store.write(original)
        val expected=mapOf(stroke.id to stroke,text.id to text)
        val prepared=PreparedElementTranslation.prepare(expected,5f,-10f)
        val command=DocumentCommand.MoveElementsToPage("move",first,second,expected,5f,-10f,prepared)
        val moved=(original.applyCommand(command,1) as CommandResult.Applied).document
        store.write(moved)
        val reopened=checkNotNull(FileDocumentStore(root,StandardTestDispatcher(testScheduler),directorySync={}).load("fixture"))
        assertEquals(moved,reopened)
        assertTrue(reopened.pages[0].layers.single().elements.isEmpty())
        assertEquals(listOf("stroke","text"),reopened.pages[1].layers.single().elements.map { it.id })
        assertEquals(1L,reopened.revision)
        root.resolve("fixture/revisions/00000000000000000001.json").writeText("{broken")
        val recovered=FileDocumentStore(root,StandardTestDispatcher(testScheduler),directorySync={}).load("fixture")
        assertEquals("Recovery restores both pages together",original,recovered)
    }
}
