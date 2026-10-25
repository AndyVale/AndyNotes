package com.andyvale.notetaking.engine.ink

import androidx.test.core.app.ActivityScenario
import com.andyvale.notetaking.core.document.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class PageRenderCacheDeviceTest {
    private fun page(id:String,count:Int=1):NotePage = DocumentFactory.blankA4("cache",id,"layer-$id",0).pages.single().let { blank ->
        blank.copy(layers=listOf(NoteLayer("layer-$id",List(count) { i ->
            DocumentElement.InkStroke("$id-$i",InkBrush(InkBrushFamily.PRESSURE_PEN,0xff123456,2f,.1f),
                listOf(StrokeSample(40f+i,40f,0,.3f),StrokeSample(60f+i,60f,20,.8f)),i.toLong())
        })))
    }
    @Test fun returnReusesGeometryButSameIdentityEditsAndUndoRefreshIt():Unit = runBlocking {
        val a=page("a",40);val b=page("b")
        val ready=prepareInkPage(a)
        ActivityScenario.launch(InkTestActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                val view=activity.inkView
                view.setPageCacheWindow(setOf(a.id,b.id))
                view.publishPreparedPage(a,ready,emptySet())
                view.setPage(b)
                assertFalse(view.needsPagePreparation(a))
                assertSame(ready.strokes.getValue("a-0").second,view.preparationSnapshot(a).strokes.getValue("a-0").second)
                view.setPage(a)
                val original=a.layers.single().elements.first() as DocumentElement.InkStroke
                val replacement=original.copy(brush=original.brush.copy(colorArgb=0xff654321))
                val changed=a.copy(layers=listOf(a.layers.single().copy(elements=listOf(replacement)+a.layers.single().elements.drop(1))))
                view.setPage(b)
                assertFalse(view.preparationSnapshot(changed).strokes.containsKey(original.id))
                view.setPage(changed)
                assertNotSame(ready.strokes.getValue(original.id).second,view.preparationSnapshot(changed).strokes.getValue(original.id).second)
                view.setPage(a) // Same-page Undo must restore the old brush, not reuse the replacement.
                assertEquals(original.brush.colorArgb.toInt(),view.preparationSnapshot(a).strokes.getValue(original.id).second.brush.colorIntArgb)
            }
        }
    }
    @Test fun editorWindowOwnsRetentionAndEvictsExcludedPages() {
        val pages=(0..3).map { page("page-$it") }
        ActivityScenario.launch(InkTestActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                activity.inkView.setPageCacheWindow(pages.map { it.id }.toSet())
                pages.forEach(activity.inkView::setPage)
                activity.inkView.setPageCacheWindow(pages.drop(1).map { it.id }.toSet())
                assertTrue(activity.inkView.preparationSnapshot(pages[0]).strokes.isEmpty())
                assertEquals(1,activity.inkView.preparationSnapshot(pages[1]).strokes.size)
                assertEquals(1,activity.inkView.preparationSnapshot(pages[2]).strokes.size)
            }
        }
    }
    @Test fun preparationRetainsLayerOrderAndTranslucentFallback() = runBlocking {
        val first=page("order",40)
        val alpha=(first.layers.single().elements.first() as DocumentElement.InkStroke).copy(id="alpha",brush=InkBrush(InkBrushFamily.PRESSURE_PEN,0x80123456,2f,.1f))
        val source=first.copy(layers=first.layers+NoteLayer("top",listOf(alpha)))
        val ready=prepareInkPage(source)
        assertEquals(source.layers.flatMap { it.elements }.map { it.id },ready.strokes.keys.toList())
        assertEquals(40,ready.outlines.size)
        assertFalse(ready.outlines.containsKey("alpha"))
        assertSame(ready.strokes.getValue("order-0").second,prepareInkPage(source,ready).strokes.getValue("order-0").second)
    }
}
