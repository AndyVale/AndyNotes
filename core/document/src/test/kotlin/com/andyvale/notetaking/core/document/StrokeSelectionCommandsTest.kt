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
