package com.andyvale.notetaking.feature.editor

import android.graphics.Bitmap
import android.graphics.Color
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import androidx.test.core.app.ActivityScenario
import com.andyvale.notetaking.core.document.*
import com.andyvale.notetaking.engine.ink.InkTool
import java.io.ByteArrayOutputStream
import java.util.Base64
import org.junit.Assert.*
import org.junit.Test

/** Imported-model fixtures only, in the editor test package; no user library access. */
class ImportedLassoPreparationDeviceTest {
    private fun document(scroll:Boolean=false):NoteDocument {
        val bitmap=Bitmap.createBitmap(8,8,Bitmap.Config.ARGB_8888).apply { eraseColor(Color.BLUE) }
        val png=try { ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.PNG,100,it) }.toByteArray() } finally { bitmap.recycle() }
        val native=DocumentElement.NativeStroke("native",listOf(NativePoint(200f,240f),NativePoint(300f,250f),NativePoint(400f,240f)),3f,listOf(2f,5f),0xff193c90,false)
        val highlight=DocumentElement.NativeStroke("highlight",listOf(NativePoint(200f,260f),NativePoint(400f,260f)),12f,emptyList(),0x7fffff00,true)
        val image=DocumentElement.NativeGraphic("image",260f,200f,80f,100f,NativeGraphicKind.PNG_IMAGE,Base64.getEncoder().encodeToString(png),null)
        val text=DocumentElement.TextElement("text","Imported text",TextStyle(),260f,220f,80f,30f,1,nativeLayout=true)
        val page=NotePage("page",600f,if(scroll)300f else 500f,PageBackground.XoppPaper(0xffffffff,XoppPaperStyle.GRAPH),listOf(NoteLayer("layer",listOf(highlight,native,image,text))))
        val pages=if(scroll)listOf(page,page.copy(id="nearby",layers=listOf(NoteLayer("nearby-layer",emptyList())))) else listOf(page)
        return DocumentFactory.blankA4("imported-lasso","unused","unused-layer",0).copy(pages=pages)
    }
    private fun await(scenario:ActivityScenario<PreloadTestActivity>,predicate:(PdfEditorSurface)->Boolean) {
        val end=SystemClock.elapsedRealtime()+15000
        while(SystemClock.elapsedRealtime()<end) {
            var ready=false;scenario.onActivity { ready=predicate(it.surface) };if(ready)return
            SystemClock.sleep(25)
        }
        fail("Imported lasso publication timed out")
    }
    private fun send(view:View,action:Int,x:Float,y:Float,down:Long,time:Long,tool:Int) {
        val properties=arrayOf(MotionEvent.PointerProperties().apply { id=0;toolType=tool })
        val coords=arrayOf(MotionEvent.PointerCoords().apply { this.x=x;this.y=y;pressure=.7f;size=.01f })
        val event=MotionEvent.obtain(down,time,action,1,properties,coords,0,0,1f,1f,0,0,if(tool==MotionEvent.TOOL_TYPE_STYLUS)InputDevice.SOURCE_STYLUS else InputDevice.SOURCE_TOUCHSCREEN,0)
        try { view.dispatchTouchEvent(event) } finally { event.recycle() }
    }
    private fun drag(view:com.andyvale.notetaking.engine.ink.InkEditorView,tool:Int=MotionEvent.TOOL_TYPE_STYLUS) {
        val bounds=view.pageViewportBounds("page")
        val x=bounds?.centerX() ?: (view.width/2f);val y=bounds?.let { it.top+it.width()/600f*250f } ?: (view.height/2f);val t=SystemClock.uptimeMillis()-100
        send(view,MotionEvent.ACTION_DOWN,x,y,t,t,tool)
        send(view,MotionEvent.ACTION_MOVE,x+50,y+20,t,t+20,tool)
        send(view,MotionEvent.ACTION_UP,x+50,y+20,t,t+40,tool)
    }
    @Test fun regularEraserKeepsPageVisible() = erase(false, InkTool.REGULAR_ERASER)
    @Test fun regularEraserKeepsScrollPageVisible() = erase(true, InkTool.REGULAR_ERASER)
    @Test fun strokeEraserKeepsPageVisible() = erase(false, InkTool.STROKE_ERASER)
    @Test fun strokeEraserKeepsScrollPageVisible() = erase(true, InkTool.STROKE_ERASER)

    @Test fun mixedCutReusesMoreThan32PreparedFragments() = erase(false, InkTool.REGULAR_ERASER, 18)

    private fun erase(scroll: Boolean, tool: InkTool, inkCount: Int = 0) {
        val fixture = document(scroll)
        val first = fixture.pages.first()
        val layer = first.layers.single()
        val strokes = List(inkCount) { index ->
            val y = 250f + index * .1f
            DocumentElement.InkStroke("ink-$index", InkBrush(InkBrushFamily.PRESSURE_PEN, 0xff000000, 6f, .01f),
                listOf(StrokeSample(200f, y, 0, .5f), StrokeSample(400f, y, 100, .5f)), index.toLong())
        }
        val original = fixture.copy(pages = listOf(first.copy(layers = listOf(
            layer.copy(elements = layer.elements + strokes)))) + fixture.pages.drop(1))
        val page = original.pages.first()
        var published = false
        var missing = false
        var needsWork = false
        var count: Int? = null
        var pressurePieces = 0
        ActivityScenario.launch(PreloadTestActivity::class.java).use { scenario ->
            scenario.onActivity { it.surface.showDocument(page, emptySet(), original.pages, scroll, page.id, 0) }
            await(scenario) { it.ink.visibility == View.VISIBLE && !it.ink.needsPagePreparation(page) }
            scenario.onActivity { activity ->
                val surface = activity.surface
                val ink = surface.ink
                surface.onDisplayedPagesChanged = { if (page.id !in it) missing = true }
                ink.tool = tool
                ink.onElementsErased = { edit ->
                    val pieces = edit.replacements.mapValues { (id, parts) ->
                        parts.mapIndexed { i, part -> part.withIdentity("$id-$i", part.captureOrderOrNull ?: 0L) }
                    }
                    val command = DocumentCommand.EraseElementParts("cut", page.id, edit.expected, pieces)
                    val doc = (original.applyCommand(command, 1) as CommandResult.Applied).document
                    val next = doc.pages.first()
                    needsWork = ink.needsPagePreparation(next)
                    surface.showDocument(next, emptySet(), doc.pages, scroll, page.id, 0)
                    count = pieces["native"]?.size
                    pressurePieces = pieces.values.flatten().count { it is DocumentElement.InkStroke }
                    if (ink.visibility != View.VISIBLE) missing = true
                    published = true
                    true
                }
                drag(ink)
            }
            await(scenario) { published }
            assertEquals(if (tool == InkTool.REGULAR_ERASER) 2 else 0, count)
            assertEquals(inkCount * 2, pressurePieces)
            assertFalse("Editing page disappeared during erase publication", missing)
            assertFalse("Eraser geometry was already prepared", needsWork)
        }
    }

    @Test fun duplicateThenDragMovesOnlyCopiesInSingleMode()=duplicateThenDrag(false)
    @Test fun duplicateThenDragMovesOnlyCopiesInScrollMode()=duplicateThenDrag(true)

    private fun duplicateThenDrag(scroll:Boolean) {
        var doc=document(scroll)
        val originals=doc.pages.first().layers.single().elements
        var selection=originals.map { it.id }.toSet()
        var edits=0
        ActivityScenario.launch(PreloadTestActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                val surface=activity.surface
                val ink=surface.ink
                fun display() = surface.showDocument(doc.pages.first(),selection,doc.pages,scroll,"page",0)
                ink.tool=InkTool.LASSO
                ink.onSelectionChanged={ selection=it }
                ink.onElementSelectionEdit={ page,expected,replacements,insertions ->
                    val command=DocumentCommand.EditElements("edit-$edits",page,expected,replacements,insertions)
                    doc=(doc.applyCommand(command,edits+1L) as CommandResult.Applied).document
                    edits++
                    display()
                    true
                }
                display()
            }
            await(scenario) { it.ink.visibility==View.VISIBLE && !it.ink.needsPagePreparation(doc.pages.first()) }
            scenario.onActivity { activity ->
                val buttons=ArrayList<View>()
                val label=activity.getString(com.andyvale.notetaking.engine.ink.R.string.ink_selection_duplicate)
                activity.surface.ink.findViewsWithText(buttons,label,View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION)
                assertTrue(buttons.single().performClick())
            }
            await(scenario) { edits==1 }
            val copies=doc.pages.first().layers.single().elements.drop(originals.size)
            assertEquals(originals.size,copies.size)
            assertEquals(copies.map { it.id }.toSet(),selection)
            scenario.onActivity { drag(it.surface.ink,MotionEvent.TOOL_TYPE_FINGER) }
            await(scenario) { edits==2 }
            val moved=doc.pages.first().layers.single().elements
            assertEquals(originals,moved.take(originals.size))
            assertEquals(originals.size+copies.size,moved.size)
            copies.zip(moved.drop(originals.size)).forEach { (before,after) ->
                assertEquals(before.id,after.id)
                assertNotEquals(before,after)
            }
        }
    }

    @Test fun repeatedImportedMovesDoNotInvalidateTheWholePageInSingleMode()=moves(false)
    @Test fun repeatedImportedMovesDoNotInvalidateTheWholePageInScrollMode()=moves(true)
    @Test fun eligibleFingerMovesUseTheSamePreparedPublication()=moves(false,MotionEvent.TOOL_TYPE_FINGER)
    @Test fun unchangedSourcePublicationCannotDiscardAnAcceptedMovesHandoff()=moves(false,republishOld=true)
    @Test fun importedMovesKeepTheExistingPdfBackgroundReady() {
        val renders=java.util.concurrent.atomic.AtomicInteger()
        PreloadTestActivity.provider=object:com.andyvale.notetaking.engine.pdf.PdfPageProvider {
            override suspend fun render(background:PageBackground.Pdf):Bitmap {
                renders.incrementAndGet()
                return Bitmap.createBitmap(600,500,Bitmap.Config.ARGB_8888).apply { eraseColor(Color.WHITE) }
            }
            override suspend fun text(background:PageBackground.Pdf)=com.andyvale.notetaking.core.contracts.PdfTextPage(emptyList())
        }
        try { moves(false,withPdf=true);assertEquals("Moving native objects must not rerender the PDF",1,renders.get()) }
        finally { PreloadTestActivity.provider=null }
    }
    private fun moves(scroll:Boolean,tool:Int=MotionEvent.TOOL_TYPE_STYLUS,republishOld:Boolean=false,withPdf:Boolean=false) {
        var doc=document(scroll)
        if(withPdf) {
            val box=PdfBox(0.0,0.0,600.0,500.0)
            val geometry=PdfPageGeometry(box,box,0,1.0,600.0,500.0,PdfTransform(1.0,0.0,0.0,-1.0,0.0,500.0))
            doc=doc.copy(pages=listOf(doc.pages.first().copy(background=PageBackground.Pdf(PdfAssetReference(doc.id,"asset","0".repeat(64)),0,geometry))))
        }
        val original=doc;var edits=0;var unprepared=0;var hidden=0
        val ids=doc.pages.first().layers.single().elements.mapTo(linkedSetOf()) { it.id }
        ActivityScenario.launch(PreloadTestActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                val surface=activity.surface
                surface.ink.onElementSelectionEdit={ page,expected,replacements,insertions ->
                    val old=doc.pages.first()
                    val result=doc.applyCommand(DocumentCommand.EditElements("move-$edits",page,expected,replacements,insertions),edits+1L)
                    assertTrue(result is CommandResult.Applied)
                    doc=(result as CommandResult.Applied).document
                    val next=doc.pages.first()
                    if(republishOld) {
                        val previous=old.copy()
                        surface.showDocument(previous,ids,listOf(previous),scroll,previous.id,0)
                    }
                    if(surface.ink.needsPagePreparation(next))unprepared++
                    surface.showDocument(next,ids,doc.pages,scroll,next.id,0)
                    if(surface.ink.visibility!=View.VISIBLE)hidden++
                    edits++;true
                }
                val page=doc.pages.first()
                surface.showDocument(page,ids,doc.pages,scroll,page.id,0)
            }
            await(scenario) { it.ink.visibility==View.VISIBLE && !it.ink.needsPagePreparation(doc.pages.first()) && (!scroll || it.preloadSnapshot.cachedPages>=2) }
            repeat(3) { index ->
                scenario.onActivity { it.surface.ink.tool=InkTool.LASSO;it.surface.ink.setSelectedStrokeIds(ids);drag(it.surface.ink,tool) }
                await(scenario) { edits==index+1 }
            }
            scenario.onActivity {
                assertEquals("Worker-prepared edits must not trigger whole-page preparation",0,unprepared)
                assertEquals("Publishing a move must never hide the canvas",0,hidden)
                assertFalse(it.surface.ink.needsPagePreparation(doc.pages.first()))
                assertEquals(ids,doc.pages.first().layers.single().elements.mapTo(linkedSetOf()) { e -> e.id })
                val before=original.pages.first().layers.single().elements.filterIsInstance<DocumentElement.NativeStroke>()
                val after=doc.pages.first().layers.single().elements.filterIsInstance<DocumentElement.NativeStroke>()
                before.zip(after).forEach { (a,b) ->
                    assertEquals(a.segmentWidths,b.segmentWidths);assertEquals(a.baseWidth,b.baseWidth,0f)
                    assertEquals(a.colorArgb,b.colorArgb);assertEquals(a.highlighter,b.highlighter)
                    assertNotEquals(a.points,b.points)
                }
                val oldImage=original.pages.first().layers.single().elements.filterIsInstance<DocumentElement.NativeGraphic>().single()
                val newImage=doc.pages.first().layers.single().elements.filterIsInstance<DocumentElement.NativeGraphic>().single()
                assertEquals(oldImage,newImage.copy(xPoints=oldImage.xPoints,yPoints=oldImage.yPoints))
                val oldText=original.pages.first().layers.single().elements.filterIsInstance<DocumentElement.TextElement>().single()
                val newText=doc.pages.first().layers.single().elements.filterIsInstance<DocumentElement.TextElement>().single()
                assertEquals(oldText,newText.copy(xPoints=oldText.xPoints,yPoints=oldText.yPoints))
            }
        }
    }
    @Test fun rejectedMoveRetainsTheDisplayedSourceAndDiscardsUnpublishedGeometry() {
        val doc=document();var candidate:NotePage?=null;var attempted=false
        val page=doc.pages.first();val ids=page.layers.single().elements.mapTo(linkedSetOf()) { it.id }
        ActivityScenario.launch(PreloadTestActivity::class.java).use { scenario ->
            scenario.onActivity {
                val surface=it.surface
                surface.ink.onElementSelectionEdit={ _,_,replacements,_ ->
                    candidate=page.copy(layers=listOf(page.layers.single().copy(elements=page.layers.single().elements.map { e -> replacements[e.id] ?: e })))
                    attempted=true;false
                }
                surface.showDocument(page,ids,doc.pages,false,page.id,0)
            }
            await(scenario) { it.ink.visibility==View.VISIBLE && !it.ink.needsPagePreparation(page) }
            scenario.onActivity { it.surface.ink.tool=InkTool.LASSO;it.surface.ink.setSelectedStrokeIds(ids);drag(it.surface.ink) }
            await(scenario) { attempted }
            scenario.onActivity {
                assertFalse(it.surface.ink.needsPagePreparation(page))
                assertTrue("Rejected handles must not make unpublished data ready",it.surface.ink.needsPagePreparation(checkNotNull(candidate)))
                assertEquals(View.VISIBLE,it.surface.ink.visibility)
            }
        }
    }
}
