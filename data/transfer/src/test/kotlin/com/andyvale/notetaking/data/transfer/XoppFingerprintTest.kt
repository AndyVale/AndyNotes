package com.andyvale.notetaking.data.transfer

import com.andyvale.notetaking.format.xopp.*
import com.andyvale.notetaking.core.document.*
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class XoppFingerprintTest {
    private val first=XoppElement.Stroke(false,"#123456ff",2f,listOf(1f),listOf(XoppPoint(1f,2f),XoppPoint(3f,4f)),listOf(6f,3f))
    private val second=XoppElement.Text("Hello","DejaVu Sans",12f,1f,2f,"#000000ff")
    private val page=XoppPage(100f,200f,XoppBackground.Paper("#ffffffff","plain"),listOf(XoppLayer("Layer",listOf(first,second))))
    @Test fun contentGeometryWidthsStyleAndOrderingAreBoundToMetadata() {
        val original=projectionFingerprint(page,null)
        val changed=listOf(page.copy(width=101f),page.copy(layers=page.layers.reversed()+XoppLayer(null,emptyList())),
            page.copy(layers=listOf(XoppLayer("Layer",listOf(second,first)))),
            page.copy(layers=listOf(XoppLayer("Layer",listOf(first.copy(baseWidth=3f),second)))),
            page.copy(layers=listOf(XoppLayer("Layer",listOf(first.copy(dashes=listOf(.5f,3f)),second)))),
            page.copy(layers=listOf(XoppLayer("Layer",listOf(first,second.copy(text="Changed"))))))
        changed.forEach { assertNotEquals(original,projectionFingerprint(it,null)) }
        assertEquals(original,projectionFingerprint(page.copy(layers=listOf(XoppLayer("Layer",listOf(first.copy(rgba="#123456FF"),second)))),null))
    }
    @Test fun companionRetainsClosedHeadsAndReadsUnversionedRecordsAsVersionOne() {
        val untaggedCompanion=Json.decodeFromString<XoppCompanion>("""{"revision":7,"pages":[]}""")
        assertEquals(1,untaggedCompanion.version)
        val source=DocumentElement.InkStroke("pen",InkBrush(InkBrushFamily.PRESSURE_PEN,0xff123456,1f,.01f),
            listOf(StrokeSample(0f,20f,0,.2f),StrokeSample(100f,20f,100,.8f)),1)
        val geometry=ShapeGeometry(ShapeKind.ARROW,listOf(NativePoint(0f,20f),NativePoint(100f,20f),
            NativePoint(80f,10f),NativePoint(80f,30f)),closedArrowHead=true)
        val arrow=source.recognized(geometry,StrokePattern(),6)
        val page=DocumentFactory.blankA4("doc","page","layer",0).pages.single()
            .copy(layers=listOf(NoteLayer("layer",listOf(arrow))))
        val metadata=XoppCompanion(CURRENT_COMPANION_VERSION,7,listOf(CompanionPage("test",page)))
        assertEquals(metadata,Json.decodeFromString<XoppCompanion>(Json.encodeToString(metadata)))
    }

    @Test fun relocatedPdfReferencesMatchButChangedDependencyBytesDoNot() {
        val a=page.copy(background=XoppBackground.Pdf("background.pdf",false,2))
        val b=page.copy(background=XoppBackground.Pdf("bg.pdf",true,2))
        assertEquals(projectionFingerprint(a,"a".repeat(64)),projectionFingerprint(b,"a".repeat(64)))
        assertNotEquals(projectionFingerprint(a,"a".repeat(64)),projectionFingerprint(b,"b".repeat(64)))
    }
}
