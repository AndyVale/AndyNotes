package com.andyvale.notetaking.data.transfer

import com.andyvale.notetaking.format.xopp.*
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
    @Test fun relocatedPdfReferencesMatchButChangedDependencyBytesDoNot() {
        val a=page.copy(background=XoppBackground.Pdf("background.pdf",false,2))
        val b=page.copy(background=XoppBackground.Pdf("bg.pdf",true,2))
        assertEquals(projectionFingerprint(a,"a".repeat(64)),projectionFingerprint(b,"a".repeat(64)))
        assertNotEquals(projectionFingerprint(a,"a".repeat(64)),projectionFingerprint(b,"b".repeat(64)))
    }
}
