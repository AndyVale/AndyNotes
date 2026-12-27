package com.andyvale.notetaking.engine.ink

import com.andyvale.notetaking.core.document.*
import org.junit.Assert.*
import org.junit.Test

class ContinuousPageViewportTest {
    private fun page(id:String,w:Float=200f,h:Float=300f)=NotePage(id,w,h,PageBackground.Blank,listOf(NoteLayer("l$id",emptyList())))
    @Test fun visibleRangeStartsAtTheFirstIntersectingPageAfterADistantJump() {
        val viewport = ContinuousPageViewport(10f)
        viewport.update(List(500) { page("p$it") }, 220, 500)
        viewport.jump("p470")
        assertEquals(listOf("p470", "p471"), viewport.visible())
        viewport.scrollTo(1f)
        assertEquals(listOf("p498", "p499"), viewport.visible())
    }

    @Test fun scrollFractionFollowsPhysicalDistanceAcrossUnequalPages() {
        val v = ContinuousPageViewport(10f)
        v.update(listOf(page("short"), page("long", h = 900f)), 220, 300)
        v.scrollTo(.25f)
        assertEquals(-224f, v.viewTop("short"), .001f)
        assertEquals(1, v.previewIndex(.25f))
        assertEquals(.25f, checkNotNull(v.scrollFraction), .0001f)
        v.scrollTo(1f)
        assertEquals(290f, v.viewTop("long") + 900f, .001f)
        v.zoom(.1f, 0f, 0f, 0f, 0f)
        assertNull(v.scrollFraction)
    }

    @Test fun sharedPhysicalScalePreservesMixedSizesAndGapHitTesting() {
        val v=ContinuousPageViewport(10f);v.update(listOf(page("a"),page("b",100f,100f)),220,500)
        assertEquals(1.0,v.scale,0.0001)
        assertEquals(60f,v.viewLeft("b"),.001f)
        assertEquals(326f,v.viewTop("b"),.001f)
        assertEquals("a",v.hit(100f,100f))
        assertNull(v.hit(100f,320f));assertNull(v.hit(20f,350f))
        assertEquals(listOf("a","b"),v.visible())
    }
    @Test fun gapCenterRetainsPreviousOnExactTie() {
        val v=ContinuousPageViewport(10f);v.update(listOf(page("a"),page("b")),220,300)
        assertEquals("a",v.nearest(100f,318f,"a"))
        assertEquals("b",v.nearest(100f,318f,"b"))
        assertEquals("b",v.nearest(100f,400f,"a"))
    }
    @Test fun zoomKeepsFocusAndJumpKeepsZoomAndClampsEnds() {
        val v=ContinuousPageViewport(10f);v.update(List(10) { page("$it") },220,300)
        v.pan(0f,-100f)
        val before=(100-v.top)/v.scale
        v.zoom(2f,100f,100f,100f,100f)
        assertEquals(before,(100-v.top)/v.scale,.001)
        val scale=v.scale;v.jump("4")
        assertEquals(scale,v.scale,.001);assertEquals(10f,v.viewTop("4"),.001f)
        v.pan(0f,Float.MAX_VALUE);assertEquals(10f,v.viewTop("0"),.001f)
        v.pan(0f,-Float.MAX_VALUE);assertEquals(290f,v.viewTop("9")+300*scale.toFloat(),.001f)
    }
    @Test fun editsAndKeyboardHeightDoNotResetScaleOrJumpThePage() {
        val pages=List(5) { page("$it") };val v=ContinuousPageViewport(10f)
        v.update(pages,220,500);v.jump("2");v.zoom(1.5f,100f,100f,100f,100f)
        val scale=v.scale;val top=v.viewTop("2")
        v.update(pages,220,350)
        assertEquals(scale,v.scale,.001);assertEquals(top,v.viewTop("2"),.001f)
        val updated=pages.map { it.copy(layers=it.layers.toList()) }
        v.update(updated,220,350)
        assertEquals(scale,v.scale,.001);assertEquals(top,v.viewTop("2"),.001f)
    }
}
