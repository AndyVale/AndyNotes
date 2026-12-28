package com.andyvale.notetaking.core.document

import org.junit.Assert.*
import org.junit.Test

class NativeElementEditingTest {
    private val stroke=DocumentElement.NativeStroke("stroke",listOf(NativePoint(0f,0f),NativePoint(10f,0f),NativePoint(20f,0f)),2.75f,listOf(2f,4f),0xff123456L,false)
    private val formula=DocumentElement.NativeGraphic("formula",20f,30f,40f,25f,NativeGraphicKind.PDF_FORMULA,"JVBERi0=","\\frac{1}{2}")
    private fun document(elements:List<DocumentElement>)=DocumentFactory.blankA4("doc","page","layer",0).let { d -> d.copy(pages=listOf(d.pages.single().copy(layers=listOf(NoteLayer("layer",elements,"Native layer"))))).requireValid() }
    @Test fun nativeCutsRetainTheirPhysicalSegmentWidthsAndMissesRetainTheirSource() {
        assertSame(stroke,stroke.eraseNativePart(50f,50f,50f,50f,1f).single())
        val fragments=stroke.eraseNativePart(10f,0f,10f,0f,1f)
        assertEquals(2,fragments.size)
        assertEquals(8f,fragments.first().points.last().x,.001f)
        assertEquals(13f,fragments.last().points.first().x,.001f)
        assertEquals(listOf(2f),fragments.first().segmentWidths)
        assertEquals(listOf(4f),fragments.last().segmentWidths)
        assertTrue(fragments.all { it.baseWidth==2.75f })
    }
    @Test fun mixedFragmentReplacementRetainsVisualPositionAndRejectsStaleSources() {
        val before=document(listOf(formula,stroke))
        val fragments=stroke.eraseNativePart(10f,0f,10f,0f,1f).mapIndexed { i,s -> s.copy(id="fragment-$i") }
        val command=DocumentCommand.EraseElementParts("erase","page",mapOf(stroke.id to stroke),mapOf(stroke.id to fragments))
        val after=(before.applyCommand(command,1) as CommandResult.Applied).document
        assertEquals(listOf("formula","fragment-0","fragment-1"),after.pages.single().layers.single().elements.map { it.id })
        assertEquals(1,after.revision)
        assertTrue(after.applyCommand(command,2) is CommandResult.Rejected)
        val history=DocumentHistory();history.record(command,before,after)
        assertEquals(before,history.peek(HistoryDirection.UNDO)?.before)
    }
    @Test fun explicitFormulaConversionReplacesInPlaceAndKeepsOneHistoryStep() {
        val before=document(listOf(stroke,formula,stroke.copy(id="above")))
        val text=DocumentElement.TextElement("app-math","\$\$\\frac{1}{2}\$\$",TextStyle(),20f,30f,144f,36f,2,contentType=TextContentType.MARKDOWN)
        val command=DocumentCommand.ConvertFormula("convert","page",formula,text)
        val after=(before.applyCommand(command,1) as CommandResult.Applied).document
        assertEquals(listOf("stroke","app-math","above"),after.pages.single().layers.single().elements.map { it.id })
        val history=DocumentHistory();history.record(command,before,after)
        assertEquals(setOf("page"),history.peek(HistoryDirection.UNDO)?.summary?.scope?.pageIds)
        assertEquals(formula,history.peek(HistoryDirection.UNDO)?.before?.pages?.single()?.layers?.single()?.elements?.get(1))
        assertTrue(after.applyCommand(command,2) is CommandResult.Rejected)
    }
    @Test fun changedNativeSourceGeometryOrCacheInvalidatesConversionFingerprint() {
        val fingerprint=formula.conversionFingerprint()
        for(changed in listOf(formula.copy(source="x"),formula.copy(xPoints=21f),formula.copy(asset=GraphicAsset.fromBase64("QQ=="))))
            assertNotEquals(fingerprint,changed.conversionFingerprint())
    }
    @Test fun conversionDraftStoresOnlyAReferenceAndRetainsCursorComposition() {
        val draft=TextDraft("doc","page","new","\$\$x^2\$\$",TextStyle(),20f,30f,selectionStart=2,selectionEnd=5,composingStart=2,composingEnd=5,
            widthPoints=144f,minimumHeightPoints=36f,heightPoints=36f,contentType=TextContentType.MARKDOWN,formulaConversion=FormulaConversion(formula.id,formula.conversionFingerprint())).requireValid()
        assertEquals(2,draft.selectionStart);assertEquals(5,draft.composingEnd)
        assertNull(draft.original)
        assertEquals(formula.id,draft.formulaConversion?.elementId)
    }
}
