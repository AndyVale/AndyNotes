package com.andyvale.notetaking.core.document

import org.junit.Assert.*
import org.junit.Test

class TextElementsTest {
    private val text=DocumentElement.TextElement("text","Café\nαβ",TextStyle(),10f,20f,60f,28f)
    private val ink=DocumentElement.InkStroke("ink",InkBrush(InkBrushFamily.PRESSURE_PEN,0xff000000,2f,.1f),listOf(StrokeSample(30f,40f,0)),0)
    private fun document()=DocumentFactory.blankA4("doc","page","layer",0).let {
        it.copy(pages=listOf(it.pages.single().copy(layers=listOf(NoteLayer("layer",listOf(ink,text))))))
    }
    @Test fun mixedEditsAreAtomicRetainLayerOrderAndRejectStaleSources() {
        val before=document();val moved=StrokeTransform(dx=5f,dy=-2f).applyElement(text)
        val command=DocumentCommand.EditElements("move","page",mapOf("text" to text,"ink" to ink),mapOf("text" to moved,"ink" to null))
        val after=(before.applyCommand(command,1) as CommandResult.Applied).document
        assertEquals(1,after.revision);assertEquals(listOf(moved),after.pages.single().layers.single().elements)
        assertTrue(after.applyCommand(command.copy(commandId="stale"),2) is CommandResult.Rejected)
        val history=DocumentHistory();history.record(command,before,after)
        assertEquals(before,history.peek(HistoryDirection.UNDO)?.before)
        assertEquals(setOf("page"),history.peek(HistoryDirection.UNDO)?.summary?.scope?.pageIds)
    }
    @Test fun textScalesAboutFixedAnchorWithoutInventingStrokeSamples() {
        val scaled=StrokeTransform(100f,100f,2f).applyElement(text) as DocumentElement.TextElement
        assertEquals(-80f,scaled.xPoints,0f);assertEquals(-60f,scaled.yPoints,0f)
        assertEquals(24f,scaled.style.sizePoints,0f);assertEquals(text.text,scaled.text)
        assertEquals(120f,scaled.widthPoints,0f)
        assertTrue(runCatching { StrokeTransform(radians=1f).applyElement(text) }.isFailure)
        assertTrue(runCatching { StrokeTransform(mirrorX=true).applyElement(text) }.isFailure)
        assertTrue(runCatching { StrokeTransform(stretchX=2f).applyElement(text) }.isFailure)
    }
    @Test fun strokeEraserCannotDeleteTextEvenWithAnErroneousId() {
        val before=document()
        assertTrue(before.applyCommand(DocumentCommand.EraseStrokes("erase","page","layer",setOf(text.id)),1) is CommandResult.Rejected)
        val after=(before.applyCommand(DocumentCommand.EraseStrokes("erase","page","layer",setOf(ink.id,text.id)),1) as CommandResult.Applied).document
        assertEquals(listOf(text),after.pages.single().layers.single().elements)
    }
    @Test fun invalidReplacementsDoNotPartiallyDeleteTheSelection() {
        val invalid=text.copy(style=TextStyle(sizePoints=Float.NaN))
        val command=DocumentCommand.EditElements("bad","page",mapOf(text.id to text,ink.id to ink),mapOf(text.id to invalid,ink.id to null))
        assertTrue(document().applyCommand(command,1) is CommandResult.Rejected)
    }
    @Test fun copiedTextMustValidateItsNewBodyAndRefuseMalformedUnicode() {
        text.requireValid()
        assertTrue(runCatching { text.copy(text="\uD800").requireValid() }.isFailure)
        assertTrue(runCatching { text.copy(text="\uDC00").requireValid() }.isFailure)
        assertEquals("Supplementary 𝛼",text.copy(text="Supplementary 𝛼").requireValid().text)
    }
}
