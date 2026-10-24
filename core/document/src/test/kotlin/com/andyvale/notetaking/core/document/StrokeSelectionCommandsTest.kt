package com.andyvale.notetaking.core.document

import org.junit.Assert.*
import org.junit.Test

class StrokeSelectionCommandsTest {
    private val a=testStroke("a",0)
    private val b=testStroke("b",1)
    private val c=testStroke("c",2)
    private val document=DocumentFactory.blankA4("doc","page","layer",0).let { doc ->
        doc.copy(pages=listOf(doc.pages.single().copy(layers=listOf(NoteLayer("lower",listOf(a,b)),NoteLayer("upper",listOf(c))))))
    }
    @Test fun copiesAppendWithinSourceLayersWithFreshIdentityAndCaptureOrder() {
        val copyA=a.copy(id="copy-a",captureOrder=3)
        val copyC=c.copy(id="copy-c",captureOrder=4)
        val command=DocumentCommand.EditStrokes("duplicate","page",mapOf("a" to a,"c" to c),emptyMap(),
            mapOf("lower" to listOf(copyA),"upper" to listOf(copyC)))
        val after=(document.applyCommand(command,1) as CommandResult.Applied).document
        assertEquals(listOf(a,b,copyA),after.pages.single().layers[0].elements)
        assertEquals(listOf(c,copyC),after.pages.single().layers[1].elements)
        assertEquals(1L,after.revision)
        assertTrue(document.applyCommand(command.copy(expected=mapOf("a" to a.copy(brush=a.brush.copy(sizePoints=9f)))),1) is CommandResult.Rejected)
    }
    @Test fun insertionRejectsStaleLayersDuplicateIdsAndOldOrDuplicateCaptureOrderAtomically() {
        fun paste(layer:String,strokes:List<DocumentElement.InkStroke>)=document.applyCommand(
            DocumentCommand.EditStrokes("paste","page",emptyMap(),emptyMap(),mapOf(layer to strokes)),1)
        assertTrue(paste("missing",listOf(a.copy(id="copy",captureOrder=3))) is CommandResult.Rejected)
        assertTrue(paste("upper",listOf(a.copy(captureOrder=3))) is CommandResult.Rejected)
        assertTrue(paste("upper",listOf(a.copy(id="copy",captureOrder=0))) is CommandResult.Rejected)
        assertTrue(paste("upper",listOf(a.copy(id="copy",captureOrder=1))) is CommandResult.Rejected)
        assertTrue(paste("upper",listOf(a.copy(id="copy",captureOrder=3),b.copy(id="copy-2",captureOrder=3))) is CommandResult.Rejected)
        val after=(paste("upper",listOf(a.copy(id="copy",captureOrder=3))) as CommandResult.Applied).document
        assertEquals(4,after.pages.single().layers[0].elements.size+after.pages.single().layers[1].elements.size)
    }

    @Test fun moveAcrossLayersIsAtomicAndKeepsIdentitiesOrderAndInputMetadata() {
        val moved=listOf(a,c).associate { source -> source.id to source.copy(samples=source.samples.map { it.copy(xPoints=it.xPoints-1000) }) }
        val after=(document.applyCommand(DocumentCommand.EditStrokes("move","page",mapOf("a" to a,"c" to c),moved),1) as CommandResult.Applied).document
        assertEquals(1L,after.revision)
        assertEquals(listOf("a","b"),after.pages.single().layers[0].elements.map { it.id })
        assertEquals(listOf("c"),after.pages.single().layers[1].elements.map { it.id })
        assertEquals(b,after.pages.single().layers[0].elements[1])
        assertEquals(a.samples.first().pressure,moved.getValue("a").samples.first().pressure)
        assertEquals(-990f,moved.getValue("a").samples.first().xPoints)
    }
    @Test fun staleSourcesRejectEntireEditAndNoChangeRejects() {
        val wrong=a.copy(samples=listOf(StrokeSample(100f,100f,0)))
        assertTrue(document.applyCommand(DocumentCommand.EditStrokes("delete","page",mapOf("a" to wrong,"c" to c),mapOf("a" to null,"c" to null)),1) is CommandResult.Rejected)
        assertTrue(document.applyCommand(DocumentCommand.EditStrokes("same","page",mapOf("a" to a),mapOf("a" to a)),1) is CommandResult.Rejected)
        assertTrue(document.applyCommand(DocumentCommand.EditStrokes("identity","page",mapOf("a" to a),mapOf("a" to a.copy(id="other"))),1) is CommandResult.Rejected)
    }
    @Test fun deleteAcrossLayersRetainsEmptyLayersAndUnselectedInk() {
        val after=(document.applyCommand(DocumentCommand.EditStrokes("delete","page",mapOf("a" to a,"c" to c),mapOf("a" to null,"c" to null)),1) as CommandResult.Applied).document
        assertEquals(listOf(b),after.pages.single().layers[0].elements)
        assertTrue(after.pages.single().layers[1].elements.isEmpty())
        assertEquals(1L,after.revision)
    }
}
