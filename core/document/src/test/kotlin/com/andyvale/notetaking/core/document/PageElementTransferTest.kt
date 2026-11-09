package com.andyvale.notetaking.core.document

import org.junit.Assert.*
import org.junit.Test

class PageElementTransferTest {
    private val ink=testStroke("ink",0)
    private val text=DocumentElement.TextElement("text","hello",TextStyle(),20f,30f,100f,40f)
    private val first=DocumentFactory.blankA4("doc","a","la",0).pages.single().copy(
        layers=listOf(NoteLayer("lower",listOf(ink)),NoteLayer("upper",listOf(text))))
    private val existing=testStroke("existing",8)
    private val second=first.copy(id="b",widthPoints=300f,heightPoints=400f,
        layers=listOf(NoteLayer("lb",listOf(existing))))
    private val document=DocumentFactory.blankA4("doc","a","la",0).copy(pages=listOf(first,second))
    private fun command()=DocumentCommand.MoveElementsToPage("move",first,second,mapOf(ink.id to ink,text.id to text),-12f,90f)

    @Test fun mixedGroupMovesAtomicallyAndRetainsMetadataSizeAndVisualOrder() {
        val after=(document.applyCommand(command(),1) as CommandResult.Applied).document
        assertEquals(1L,after.revision)
        assertTrue(after.pages[0].layers.all { it.elements.isEmpty() })
        assertEquals(listOf("lower","upper"),after.pages[0].layers.map { it.id })
        val moved=after.pages[1].layers.single().elements
        assertEquals(listOf("existing","ink","text"),moved.map { it.id })
        val stroke=moved[1] as DocumentElement.InkStroke
        assertEquals(9L,stroke.captureOrder)
        assertEquals(ink.brush,stroke.brush)
        assertEquals(ink.samples.map { it.copy(xPoints=it.xPoints-12,yPoints=it.yPoints+90) },stroke.samples)
        assertEquals(text.copy(xPoints=8f,yPoints=120f),moved[2])
        assertEquals(first,document.pages[0])
    }
    @Test fun historyTracksBothPagesAsOneEntry() {
        val command=command()
        val after=(document.applyCommand(command,1) as CommandResult.Applied).document
        val history=DocumentHistory();history.record(command,document,after)
        val undo=checkNotNull(history.peek(HistoryDirection.UNDO))
        assertEquals(setOf("a","b"),undo.summary.scope.pageIds)
        assertEquals(document,undo.before);assertEquals(after,undo.after)
        history.commit(HistoryDirection.UNDO)
        assertNull(history.peek(HistoryDirection.UNDO))
        assertEquals(after,history.peek(HistoryDirection.REDO)?.after)
    }
    @Test fun staleSourceDestinationAndInvalidMovementsRejectEverything() {
        val changedSource=document.copy(pages=listOf(first.copy(layers=emptyList()),second))
        val changedTarget=document.copy(pages=listOf(first,second.copy(heightPoints=500f)))
        assertTrue(changedSource.applyCommand(command(),1) is CommandResult.Rejected)
        assertTrue(changedTarget.applyCommand(command(),1) is CommandResult.Rejected)
        assertTrue(document.applyCommand(command().copy(expected=mapOf("missing" to ink)),1) is CommandResult.Rejected)
        assertTrue(document.applyCommand(command().copy(dxPoints=Float.NaN),1) is CommandResult.Rejected)
        assertTrue(document.applyCommand(command().copy(destinationPage=first),1) is CommandResult.Rejected)
        assertEquals(listOf(first,second),document.pages)
    }
}
