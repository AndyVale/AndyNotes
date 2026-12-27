package com.andyvale.notetaking.feature.editor

import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import com.andyvale.notetaking.core.document.*
import com.andyvale.notetaking.engine.ink.InkTool
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Disposable fixtures in the editor test package, never the user's library. */
class ContinuousPagesDeviceTest {
    private fun page(i:Int)=NotePage("p$i",600f,300f,PageBackground.Blank,listOf(NoteLayer("l$i",emptyList())))
    private fun await(scenario:ActivityScenario<PreloadTestActivity>,predicate:(PdfEditorSurface)->Boolean) {
        val end=SystemClock.elapsedRealtime()+12000
        while(SystemClock.elapsedRealtime()<end) {
            var done=false;scenario.onActivity { done=predicate(it.surface) };if(done)return
            SystemClock.sleep(25)
        }
        fail("Continuous-page condition timed out")
    }
    private fun input(view:android.view.View,action:Int,x:Float,y:Float,down:Long,time:Long,tool:Int=MotionEvent.TOOL_TYPE_STYLUS) {
        val properties=arrayOf(MotionEvent.PointerProperties().apply { id=0;toolType=tool })
        val coords=arrayOf(MotionEvent.PointerCoords().apply { this.x=x;this.y=y;pressure=.7f;size=.01f })
        val event=MotionEvent.obtain(down,time,action,1,properties,coords,0,0,1f,1f,0,0,
            if(tool==MotionEvent.TOOL_TYPE_STYLUS)InputDevice.SOURCE_STYLUS else InputDevice.SOURCE_TOUCHSCREEN,0)
        try { view.dispatchTouchEvent(event) } finally { event.recycle() }
    }
    @Test fun writeOnVerifiedPreviewBeforeGeometryAndThroughPublication() {
        PreloadTestActivity.provider=null
        val old=List(500) { n ->
            DocumentElement.InkStroke("old$n",InkBrush(InkBrushFamily.PRESSURE_PEN,0xff193c90,1.5f,.1f),
                listOf(StrokeSample(10f+n,30f,0,.7f),StrokeSample(10f+n,40f,20,.7f)),n.toLong())
        }
        val base=page(1).copy(layers=listOf(NoteLayer("l1",old))).apply { markVerifiedRecord("7".repeat(64)) }
        val files=PagePreviewFiles(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir)
        kotlinx.coroutines.runBlocking {
            files.store(base,checkNotNull(com.andyvale.notetaking.engine.ink.handwritingPreview(base,null)))
        }
        for(mode in listOf("single","scroll","neighbor")) {
            val scroll=mode!="single"
            val neighbor=page(0).copy(heightPoints=64f)
            var owner=if(mode=="neighbor")neighbor.id else base.id
            var displayed=emptySet<String>()
            var current=base
            val gate=kotlinx.coroutines.CompletableDeferred<Unit>()
            val captures=mutableListOf<String>()
            fun bind(surface:PdfEditorSurface) {
                val pages=if(mode=="neighbor")listOf(neighbor,current) else listOf(current)
                surface.showDocument(pages.first { it.id==owner },emptySet(),pages,scroll,pages.first().id,0)
            }
            fun contact(surface:PdfEditorSurface,action:Int,time:Long) {
                val x=surface.width/2f
                val y=if(scroll)checkNotNull(surface.ink.pageViewportBounds(base.id)).centerY() else surface.height/2f
                input(surface,action,x+action*15f,y,time,SystemClock.uptimeMillis())
            }
            ActivityScenario.launch(PreloadTestActivity::class.java).use { scenario ->
                scenario.onActivity { activity ->
                    val surface=activity.surface
                    surface.applyResourceStateForTesting(PreloadResources(96L*1024*1024))
                    surface.beforePagePreparation={ if(it.id==base.id)gate.await() }
                    surface.onEditingPageChanged={ owner=it }
                    surface.onDisplayedPagesChanged={ displayed=it }
                    surface.ink.onStrokeCompleted={ capture ->
                        assertEquals(base.id,capture.pageId)
                        val id="new${captures.size}"
                        captures+=id
                        val stroke=DocumentElement.InkStroke(id,capture.brush,capture.samples,500L+captures.size)
                        current=current.copy(layers=listOf(NoteLayer("l1",current.layers.single().elements+stroke)))
                        bind(surface)
                        true
                    }
                    bind(surface)
                }
                try {
                    await(scenario) { base.id in it.previewIds && !it.isLayoutRequested }
                    scenario.onActivity {
                        val t=SystemClock.uptimeMillis()
                        contact(it.surface,MotionEvent.ACTION_DOWN,t)
                        contact(it.surface,MotionEvent.ACTION_MOVE,t)
                        contact(it.surface,MotionEvent.ACTION_UP,t)
                    }
                    await(scenario) { captures.size==1 && base.id in it.previewIds && base.id in displayed }
                    scenario.onActivity {
                        current=base
                        bind(it.surface)
                        assertFalse(base.id in displayed)
                        val t=SystemClock.uptimeMillis()
                        contact(it.surface,MotionEvent.ACTION_DOWN,t)
                        contact(it.surface,MotionEvent.ACTION_MOVE,t)
                        contact(it.surface,MotionEvent.ACTION_UP,t)
                    }
                    await(scenario) { captures.size==2 && base.id in it.previewIds && base.id in displayed }
                    val t=SystemClock.uptimeMillis()
                    scenario.onActivity { contact(it.surface,MotionEvent.ACTION_DOWN,t) }
                    gate.complete(Unit)
                    await(scenario) { it.previewIds.isEmpty() && it.ink.onIsPageReady(base.id) }
                    scenario.onActivity {
                        contact(it.surface,MotionEvent.ACTION_MOVE,t)
                        contact(it.surface,MotionEvent.ACTION_UP,t)
                    }
                    await(scenario) { captures.size==3 && it.ink.onIsPageReady(base.id) }
                    scenario.onActivity {
                        assertEquals(502,current.layers.single().elements.size)
                        assertEquals(listOf("new1","new2"),current.layers.single().elements.takeLast(2).map { element -> element.id })
                        current=base
                        bind(it.surface)
                    }
                    await(scenario) { it.ink.onIsPageReady(base.id) && it.previewIds.isEmpty() }
                } finally { gate.complete(Unit) }
            }
        }
    }

    private fun pair(view:android.view.View,action:Int,x:Float,y:Float,spread:Float,down:Long,time:Long) {
        val properties=Array(2) { i -> MotionEvent.PointerProperties().apply { id=i;toolType=MotionEvent.TOOL_TYPE_FINGER } }
        val coords=Array(2) { i -> MotionEvent.PointerCoords().apply { this.x=x+(if(i==0)-spread else spread);this.y=y;pressure=.5f;size=.01f } }
        val event=MotionEvent.obtain(down,time,action,2,properties,coords,0,0,1f,1f,0,0,InputDevice.SOURCE_TOUCHSCREEN,0)
        try { view.dispatchTouchEvent(event) } finally { event.recycle() }
    }
    private fun pan(view:android.view.View,dy:Float) {
        val x=view.width/2f;val y=view.height/2f;val t=SystemClock.uptimeMillis()-500
        input(view,MotionEvent.ACTION_DOWN,x-40,y,t,t,MotionEvent.TOOL_TYPE_FINGER)
        pair(view,MotionEvent.ACTION_POINTER_DOWN or (1 shl 8),x,y,40f,t,t+10)
        for(i in 1..4)pair(view,MotionEvent.ACTION_MOVE,x,y+dy*i/4,40f,t,t+10+i*20)
        pair(view,MotionEvent.ACTION_POINTER_UP or (1 shl 8),x,y+dy,40f,t,t+110)
        input(view,MotionEvent.ACTION_UP,x-40,y+dy,t,t+130,MotionEvent.TOOL_TYPE_FINGER)
    }
    private fun pinch(view: android.view.View) {
        val x=view.width/2f;val y=view.height/2f;val t=SystemClock.uptimeMillis()-200
        input(view,MotionEvent.ACTION_DOWN,x-100,y,t,t,MotionEvent.TOOL_TYPE_FINGER)
        pair(view,MotionEvent.ACTION_POINTER_DOWN or (1 shl 8),x,y,100f,t,t+10)
        for(i in 1..5)pair(view,MotionEvent.ACTION_MOVE,x,y,100f+80*i,t,t+10+i*20)
        pair(view,MotionEvent.ACTION_POINTER_UP or (1 shl 8),x,y,500f,t,t+130)
        input(view,MotionEvent.ACTION_UP,x-500,y,t,t+150,MotionEvent.TOOL_TYPE_FINGER)
    }

    // AndroidView can deliver the first update before layout. A test that binds an
    // already measured activity surface misses this ordering.
    private fun PreloadTestActivity.bindBeforeLayout(bind: (PdfEditorSurface) -> Unit) {
        surface = PdfEditorSurface(this, PreloadTestActivity.provider)
        setContentView(surface)
        assertEquals(0, surface.ink.width)
        bind(surface)
    }

    @Test fun firstStrokeAfterPanKeepsScrollPosition() = firstStrokes(scroll = true)
    @Test fun firstStrokeAfterPanKeepsSinglePagePosition() = firstStrokes(scroll = false)

    private fun firstStrokes(scroll: Boolean) {
        var paper = page(0).copy(heightPoints = 1200f)
        val starts = mutableListOf<StrokeSample>()
        fun show(surface: PdfEditorSurface) =
            surface.showDocument(paper, emptySet(), listOf(paper), scroll, paper.id, 0)
        fun draw(surface: PdfEditorSurface) {
            val view = surface.ink
            val x = view.width / 2f
            val y = view.height / 2f
            val time = SystemClock.uptimeMillis() - 70
            input(view, MotionEvent.ACTION_DOWN, x, y, time, time)
            input(view, MotionEvent.ACTION_MOVE, x + 20, y, time, time + 20)
            input(view, MotionEvent.ACTION_UP, x + 40, y, time, time + 40)
        }
        ActivityScenario.launch(PreloadTestActivity::class.java).use { scenario ->
            scenario.onActivity { it.bindBeforeLayout(::show) }
            await(scenario) { it.ink.width > 0 && it.ink.editingPageId == paper.id }
            var top = 0f
            var zoomedWidth = 0f
            scenario.onActivity { activity ->
                val surface = activity.surface
                val view = surface.ink
                pinch(view)
                pan(view, -view.height * .25f)
                if (scroll) {
                    val bounds = checkNotNull(view.pageViewportBounds(paper.id))
                    top = bounds.top
                    zoomedWidth = bounds.width()
                    assertTrue(top < -100 && zoomedWidth > view.width)
                }
                view.onStrokeCompleted = { capture ->
                    assertEquals(paper.id, capture.pageId)
                    starts += capture.samples.first()
                    val stroke = DocumentElement.InkStroke("stroke-${starts.size}", capture.brush,
                        capture.samples, starts.size.toLong())
                    val layer = paper.layers.single()
                    paper = paper.copy(layers = listOf(layer.copy(elements = layer.elements + stroke)))
                    show(surface)
                    true
                }
                draw(surface)
            }
            await(scenario) { starts.size == 1 }
            scenario.onActivity {
                if (scroll) {
                    val after = checkNotNull(it.surface.ink.pageViewportBounds(paper.id))
                    assertEquals("Zoom changed", zoomedWidth, after.width(), .01f)
                    assertEquals("First stroke moved the page", top, after.top, .01f)
                }
                draw(it.surface)
            }
            await(scenario) { starts.size == 2 }
            assertEquals(starts.first().xPoints, starts.last().xPoints, .01f)
            assertEquals(starts.first().yPoints, starts.last().yPoints, .01f)
        }
    }

    @Test fun navigationBeforeLayoutPositionsTheLatestTargetOnce() {
        val pages = List(12, ::page)
        ActivityScenario.launch(PreloadTestActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                activity.bindBeforeLayout { surface ->
                    surface.showDocument(pages[1], emptySet(), pages, true, "p1", 0)
                    surface.showDocument(pages[4], emptySet(), pages, true, "p4", 1)
                }
            }
            await(scenario) { it.ink.width > 0 && it.ink.editingPageId == "p4" }
            scenario.onActivity {
                val view = it.surface.ink
                val top = checkNotNull(view.pageViewportBounds("p4")).top
                assertTrue("Requested page top was $top", top in 0f..100f)
                pan(view, -150f)
                val panned = checkNotNull(view.pageViewportBounds("p4"))
                assertTrue(panned.top < top)
                it.surface.showDocument(pages[4], emptySet(), pages, true, "p4", 1)
                assertEquals(panned, view.pageViewportBounds("p4"))
                it.surface.showDocument(pages[5], emptySet(), pages, true, "p5", 2)
                assertEquals(top, checkNotNull(view.pageViewportBounds("p5")).top, .01f)
            }
        }
    }

    @Test fun sharedTwoFingerNavigationUpdatesTheCounterAndPinchPreservesPageSizes() {
        val pages=List(12,::page);var selected:String?=null;var changes=0
        ActivityScenario.launch(PreloadTestActivity::class.java).use { scenario ->
            scenario.onActivity {
                it.surface.onViewportPageChanged={ id -> selected=id;changes++ }
                it.surface.showDocument(pages[0],emptySet(),pages,true,"p0",0)
            }
            await(scenario) { it.preloadSnapshot.cachedPages>=3 }
            scenario.onActivity { pan(it.surface.ink,-it.surface.ink.height*.6f) }
            await(scenario) { selected!=null && selected!="p0" }
            var oldWidth=0f
            scenario.onActivity {
                val view=it.surface.ink
                assertEquals("p0",view.editingPageId)
                val selectedBounds=checkNotNull(view.pageViewportBounds(checkNotNull(selected)))
                assertTrue(selectedBounds.bottom>=view.height/2 && selectedBounds.top<=view.height/2)
                oldWidth=selectedBounds.width()
                pinch(view)
                assertTrue("Pinch changes stack width from $oldWidth to ${view.pageViewportBounds("p0")?.width()}",checkNotNull(view.pageViewportBounds("p0")).width()>oldWidth*1.5f)
            }
            InstrumentationRegistry.getInstrumentation().waitForIdleSync()
            val before=changes;SystemClock.sleep(250)
            scenario.onActivity { assertEquals("Idle viewports do not publish every frame",before,changes) }
        }
    }
    @Test fun scrollingRetainsTextDraftAndFailedApplyBlocksOtherPageEdits() {
        val pages=List(10,::page);var applyRequests=0;var allowApply=false;var captured:String?=null
        val draft=TextDraft("fixture","p0","draft","keep me",TextStyle(),100f,100f,widthPoints=200f,minimumHeightPoints=40f,heightPoints=40f)
        ActivityScenario.launch(PreloadTestActivity::class.java).use { scenario ->
            scenario.onActivity {
                val surface=it.surface
                surface.beforeEditingPage={ action -> applyRequests++;if(allowApply)action() }
                surface.ink.onStrokeCompleted={capture -> captured=capture.pageId;true}
                surface.showDocument(pages[0],emptySet(),pages,true,"p0",0)
            }
            await(scenario) { it.preloadSnapshot.cachedPages>=5 }
            scenario.onActivity {
                it.surface.ink.textDraft=draft
                pan(it.surface.ink,-it.surface.ink.height*.5f)
                assertEquals(draft,it.surface.ink.textDraft)
                assertEquals("p0",it.surface.ink.editingPageId)
                val target=checkNotNull(it.surface.ink.pageViewportBounds("p1"))
                val y=target.centerY().coerceIn(100f,it.surface.ink.height-100f)
                val t=SystemClock.uptimeMillis()-200
                input(it.surface.ink,MotionEvent.ACTION_DOWN,target.centerX(),y,t,t)
                input(it.surface.ink,MotionEvent.ACTION_UP,target.centerX(),y,t,t+30)
                assertEquals(1,applyRequests);assertNull(captured);assertEquals(draft,it.surface.ink.textDraft)
                allowApply=true
                input(it.surface.ink,MotionEvent.ACTION_DOWN,target.centerX(),y,t+100,t+100)
                input(it.surface.ink,MotionEvent.ACTION_MOVE,target.centerX()+20,y,t+100,t+120)
                input(it.surface.ink,MotionEvent.ACTION_UP,target.centerX()+30,y,t+100,t+140)
            }
            await(scenario) { captured!=null }
            scenario.onActivity { assertNull(it.surface.ink.textDraft);assertEquals("p1",captured);assertEquals(2,applyRequests) }
        }
    }
    @Test fun longStackRetainsABoundedWindowAndReleasesOnDetach() {
        val pages=List(300,::page)
        ActivityScenario.launch(PreloadTestActivity::class.java).use { scenario ->
            scenario.onActivity {
                it.surface.applyResourceStateForTesting(PreloadResources(64*1024))
                it.surface.showDocument(pages[0],emptySet(),pages,true,"p0",0)
            }
            await(scenario) { it.preloadSnapshot.cachedPages>=2 }
            scenario.onActivity { it.surface.showDocument(pages[200],emptySet(),pages,true,"p200",1) }
            await(scenario) { it.ink.editingPageId=="p200" && it.preloadSnapshot.cachedPages>=2 }
            scenario.onActivity {
                assertTrue(it.surface.preloadSnapshot.cachedPages<20)
                assertTrue(it.surface.preloadSnapshot.retainedBytes<=it.surface.preloadSnapshot.budgetBytes)
                val parent=it.surface.parent as android.view.ViewGroup
                parent.removeView(it.surface)
                assertEquals(0,it.surface.preloadSnapshot.cachedPages)
            }
        }
    }
    @Test fun holdingALassoGroupAtTheEdgeReachesADistantPageAndCommitsOnce() {
        val stroke=DocumentElement.InkStroke("edge-ink",InkBrush(InkBrushFamily.PRESSURE_PEN,0xff193c90,2f,.1f),
            listOf(StrokeSample(120f,120f,0,.7f),StrokeSample(220f,120f,20,.8f)),0)
        var pages=List(20,::page).mapIndexed { i,p -> if(i==0)p.copy(layers=listOf(NoteLayer("l0",listOf(stroke)))) else p }
        var transfers=0;var destinationId:String?=null
        var down=0L
        ActivityScenario.launch(PreloadTestActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                val surface=activity.surface
                surface.ink.onMoveSelectionToPage={ source,destination,translation ->
                    val doc=DocumentFactory.blankA4("fixture","unused","unused-layer",0).copy(pages=pages)
                    val result=doc.applyCommand(DocumentCommand.MoveElementsToPage("edge-move",source,destination,
                        translation.expected,translation.dx,translation.dy,translation),1)
                    assertTrue(result is CommandResult.Applied)
                    pages=(result as CommandResult.Applied).document.pages
                    transfers++;destinationId=destination.id
                    surface.showDocument(pages.first { it.id==destination.id },translation.expected.keys,pages,true,destination.id,0)
                    true
                }
                surface.showDocument(pages[0],setOf("edge-ink"),pages,true,"p0",0)
            }
            await(scenario) { it.preloadSnapshot.cachedPages>=3 }
            scenario.onActivity {
                val view=it.surface.ink;view.tool=InkTool.LASSO;view.setSelectedStrokeIds(setOf("edge-ink"))
                val first=checkNotNull(view.pageViewportBounds("p0"));val scale=first.width()/600
                val x=first.left+170*scale;val y=first.top+120*scale
                down=SystemClock.uptimeMillis()-100
                input(view,MotionEvent.ACTION_DOWN,x,y,down,down)
                input(view,MotionEvent.ACTION_MOVE,x,view.height-2f,down,down+30)
            }
            await(scenario) { surface -> surface.ink.pageViewportBounds("p5")?.centerY()?.let { it in 100f..surface.ink.height-100f }==true }
            scenario.onActivity {
                val view=it.surface.ink;val target=checkNotNull(view.pageViewportBounds("p5"))
                val time=SystemClock.uptimeMillis()-30
                input(view,MotionEvent.ACTION_MOVE,target.centerX(),target.centerY(),down,time)
                input(view,MotionEvent.ACTION_UP,target.centerX(),target.centerY(),down,time+20)
            }
            await(scenario) { transfers==1 }
            scenario.onActivity {
                assertEquals("p5",destinationId);assertEquals(1,transfers)
                assertTrue(pages[0].layers.single().elements.isEmpty())
                assertEquals("edge-ink",pages[5].layers.single().elements.single().id)
            }
        }
    }
    @Test fun mixedPdfPagesRenderTogetherAndReusePreparedBackgrounds() {
        var renders=0
        val geometry=PdfPageGeometry(PdfBox(0.0,0.0,600.0,300.0),PdfBox(0.0,0.0,600.0,300.0),0,1.0,600.0,300.0,
            PdfTransform(1.0,0.0,0.0,-1.0,0.0,300.0))
        val pdf=page(1).copy(background=PageBackground.Pdf(PdfAssetReference("fixture","asset","0".repeat(64)),0,geometry))
        val ink=DocumentElement.InkStroke("visual-ink",InkBrush(InkBrushFamily.PRESSURE_PEN,0xff193c90,4f,.1f),
            listOf(StrokeSample(100f,100f,0,.7f),StrokeSample(300f,180f,100,.8f)),0)
        val paper=page(0).copy(layers=listOf(NoteLayer("l0",listOf(ink))))
        val pages=listOf(paper,pdf,page(2),page(3))
        val provider=object:com.andyvale.notetaking.engine.pdf.PdfPageProvider {
            override suspend fun render(background:PageBackground.Pdf):android.graphics.Bitmap {
                renders++;return android.graphics.Bitmap.createBitmap(600,300,android.graphics.Bitmap.Config.ARGB_8888).apply { eraseColor(android.graphics.Color.YELLOW) }
            }
            override suspend fun text(background:PageBackground.Pdf)=com.andyvale.notetaking.core.contracts.PdfTextPage(emptyList())
        }
        PreloadTestActivity.provider=provider
        try {
            var displayed=emptySet<String>()
            ActivityScenario.launch(PreloadTestActivity::class.java).use { scenario ->
                scenario.onActivity { it.surface.onDisplayedPagesChanged={displayed=it};it.surface.showDocument(pages[0],emptySet(),pages,true,"p0",0) }
                await(scenario) { displayed.containsAll(listOf("p0","p1")) && it.preloadSnapshot.cachedPages==4 }
                scenario.onActivity {
                    it.surface.showDocument(pages[1],emptySet(),pages,true,"p1",1)
                    it.surface.showDocument(pages[0],emptySet(),pages,true,"p0",2)
                    assertEquals(1,renders)
                }
                InstrumentationRegistry.getInstrumentation().waitForIdleSync()
                val frame=CountDownLatch(1)
                scenario.onActivity { it.surface.viewTreeObserver.registerFrameCommitCallback { frame.countDown() };it.surface.invalidate() }
                assertTrue(frame.await(5,TimeUnit.SECONDS))
                val instrumentation=InstrumentationRegistry.getInstrumentation()
                val screenshot=checkNotNull(instrumentation.uiAutomation.takeScreenshot())
                var sampleX=0;var sampleY=0;var details=""
                scenario.onActivity {
                    val view=it.surface.ink
                    val location=IntArray(2);view.getLocationOnScreen(location)
                    val bounds=checkNotNull(view.pageViewportBounds("p1"))
                    assertTrue(bounds.intersect(0f,0f,view.width.toFloat(),view.height.toFloat()))
                    sampleX=location[0]+bounds.centerX().toInt();sampleY=location[1]+bounds.centerY().toInt()
                    details="bounds=$bounds view=${view.width}x${view.height} children="+(0 until view.childCount).joinToString { i -> view.getChildAt(i).let { child -> "${child.javaClass.simpleName}:${child.width}x${child.height}:${child.visibility}" } }
                }
                java.io.File(instrumentation.targetContext.filesDir,"continuous-pages.png").outputStream().use {
                    assertTrue(screenshot.compress(android.graphics.Bitmap.CompressFormat.PNG,100,it))
                }
                assertEquals("The neighbouring PDF is visibly rendered: $details",android.graphics.Color.YELLOW,screenshot.getPixel(sampleX,sampleY))
            }
        } finally { PreloadTestActivity.provider=null }
    }
    @Test fun failedPdfPreparationBlocksEditsAndPenRetryCanRecoverTheActivePage() =
        retryFailedPdf(firstPage = false)

    @Test fun failedInitialPdfCanRetryWithoutAnotherDocumentUpdate() =
        retryFailedPdf(firstPage = true)

    private fun retryFailedPdf(firstPage: Boolean) {
        var failRender=true;var requests=0;var captured:String?=null;var displayed=emptySet<String>()
        val geometry=PdfPageGeometry(PdfBox(0.0,0.0,600.0,300.0),PdfBox(0.0,0.0,600.0,300.0),0,1.0,600.0,300.0,
            PdfTransform(1.0,0.0,0.0,-1.0,0.0,300.0))
        val pdf=page(1).copy(background=PageBackground.Pdf(PdfAssetReference("fixture","asset","0".repeat(64)),0,geometry))
        val pages=listOf(page(0),pdf,page(2))
        PreloadTestActivity.provider=object:com.andyvale.notetaking.engine.pdf.PdfPageProvider {
            override suspend fun render(background:PageBackground.Pdf):android.graphics.Bitmap {
                requests++
                if(failRender)throw java.io.IOException("synthetic unavailable background")
                return android.graphics.Bitmap.createBitmap(600,300,android.graphics.Bitmap.Config.ARGB_8888)
            }
            override suspend fun text(background:PageBackground.Pdf)=com.andyvale.notetaking.core.contracts.PdfTextPage(emptyList())
        }
        try {
            ActivityScenario.launch(PreloadTestActivity::class.java).use { scenario ->
                fun configure(surface: PdfEditorSurface) {
                    surface.applyResourceStateForTesting(PreloadResources(16*1024*1024,speculationAllowed=false))
                    surface.onDisplayedPagesChanged={displayed=it}
                    surface.ink.onStrokeCompleted={stroke -> captured=stroke.pageId;true}
                    if (firstPage) surface.showDocument(pdf, emptySet(), listOf(pdf), true, pdf.id, 0)
                    else surface.showDocument(pages[0],emptySet(),pages,true,"p0",0)
                }
                if (firstPage) {
                    scenario.onActivity { it.bindBeforeLayout(::configure) }
                    await(scenario) { requests > 0 && it.ink.width > 0 }
                    InstrumentationRegistry.getInstrumentation().waitForIdleSync()
                } else {
                    scenario.onActivity { configure(it.surface) }
                    await(scenario) { requests>0 && "p0" in displayed }
                    scenario.onActivity { it.surface.showDocument(pdf,emptySet(),pages,true,"p1",1) }
                    await(scenario) { requests>1 }
                }
                scenario.onActivity {
                    val view=it.surface.ink;val box=checkNotNull(view.pageViewportBounds("p1"))
                    val x=box.centerX();val y=minOf(box.centerY(),view.height/2f);val t=SystemClock.uptimeMillis()-200
                    input(view,MotionEvent.ACTION_DOWN,x,y,t,t);input(view,MotionEvent.ACTION_UP,x,y,t,t+20)
                    assertNull(captured)
                    failRender=false
                    input(view,MotionEvent.ACTION_DOWN,x,y,t+50,t+50);input(view,MotionEvent.ACTION_UP,x,y,t+50,t+70)
                }
                await(scenario) { "p1" in displayed && it.ink.editingPageId=="p1" }
                scenario.onActivity {
                    val view=it.surface.ink;val box=checkNotNull(view.pageViewportBounds("p1"))
                    val t=SystemClock.uptimeMillis()-100
                    input(view,MotionEvent.ACTION_DOWN,box.centerX()-20,box.centerY(),t,t)
                    input(view,MotionEvent.ACTION_MOVE,box.centerX(),box.centerY(),t,t+20)
                    input(view,MotionEvent.ACTION_UP,box.centerX()+20,box.centerY(),t,t+40)
                }
                await(scenario) { captured!=null }
                assertEquals("p1",captured)
            }
        } finally { PreloadTestActivity.provider=null }
    }
    @Test fun twoPagesAreDisplayedAndWritingOnTheSecondKeepsItsIdentity() {
        val pages=List(8,::page);var displayed=emptySet<String>()
        val capture=CountDownLatch(1)
        PreloadTestActivity.provider=null
        ActivityScenario.launch(PreloadTestActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                activity.surface.onDisplayedPagesChanged={displayed=it}
                activity.surface.showDocument(pages[0],emptySet(),pages,true,"p0",0)
            }
            await(scenario) { displayed.containsAll(listOf("p0","p1")) }
            scenario.onActivity {
                val view=it.surface.ink
                val target=checkNotNull(view.pageViewportBounds("p1"))
                view.onStrokeCompleted={ stroke -> assertEquals("p1",stroke.pageId);capture.countDown();true }
                val time=SystemClock.uptimeMillis()-100
                input(view,MotionEvent.ACTION_DOWN,target.centerX()-20,target.centerY(),time,time)
                input(view,MotionEvent.ACTION_MOVE,target.centerX(),target.centerY(),time,time+20)
                input(view,MotionEvent.ACTION_UP,target.centerX()+20,target.centerY(),time,time+40)
            }
            assertTrue("A visible neighbouring page accepts stylus input",capture.await(5,TimeUnit.SECONDS))
            scenario.onActivity {
                val before=checkNotNull(it.surface.ink.pageViewportBounds("p1"))
                it.surface.showDocument(pages[1],emptySet(),pages,true,"p1",1)
                val after=checkNotNull(it.surface.ink.pageViewportBounds("p1"))
                assertEquals(before.width(),after.width(),.01f)
                assertTrue(after.top<before.top)
            }
        }
    }
    private fun twoFingerTap(view:android.view.View,x:Float,y:Float,t:Long) {
        input(view,MotionEvent.ACTION_DOWN,x-30,y,t,t,MotionEvent.TOOL_TYPE_FINGER)
        pair(view,MotionEvent.ACTION_POINTER_DOWN or (1 shl 8),x,y,30f,t,t+20)
        pair(view,MotionEvent.ACTION_POINTER_UP or (1 shl 8),x,y,30f,t,t+50)
        input(view,MotionEvent.ACTION_UP,x-30,y,t,t+70,MotionEvent.TOOL_TYPE_FINGER)
    }

    @Test fun undoAcceptsPageGapsAndMarginsButRejectsPointsAboveTheCanvas() {
        ActivityScenario.launch(PreloadTestActivity::class.java).use { scenario ->
            val pages=List(2,::page)
            var undos=0
            scenario.onActivity {
                it.surface.ink.onUndo={ undos++;true }
                it.surface.showDocument(pages.first(),emptySet(),pages,true,"p0",0)
            }
            await(scenario) { it.ink.isLaidOut && it.ink.pageViewportBounds("p1")!=null }
            scenario.onActivity {
                val v=it.surface.ink
                val first=checkNotNull(v.pageViewportBounds("p0"))
                val second=checkNotNull(v.pageViewportBounds("p1"))
                val gap=(first.bottom+second.top)/2
                assertTrue(gap in 1f..v.height.toFloat() && gap>first.bottom && gap<second.top)
                val time=SystemClock.uptimeMillis()
                fun doubleTap(y:Float,t:Long) {
                    twoFingerTap(v,v.width/2f,y,t)
                    twoFingerTap(v,v.width/2f,y,t+160)
                }
                doubleTap(-5f,time)
                assertEquals(0,undos)
                doubleTap(gap,time+1000)
                assertEquals(1,undos)
                it.surface.showDocument(pages.first(),emptySet(),pages,false,"p0",1)
                doubleTap(2f,time+2000)
                assertEquals(2,undos)
                doubleTap(-5f,time+3000)
                assertEquals(2,undos)
            }
        }
    }

    @Test fun lassoDragTransfersTheGroupToANeighbourAndGapDropCancels() {
        val stroke=DocumentElement.InkStroke("ink",InkBrush(InkBrushFamily.PRESSURE_PEN,0xff193c90,2f,.1f),
            listOf(StrokeSample(250f,200f,0,.7f),StrokeSample(350f,200f,20,.8f)),0)
        var pages=List(3,::page).toMutableList().also { it[0]=it[0].copy(layers=listOf(NoteLayer("l0",listOf(stroke)))) }.toList()
        var transferred=0
        var undos=0
        val tapTime=SystemClock.uptimeMillis()
        var tapY=0f
        var displayed=emptySet<String>()
        val duringMove=mutableListOf<Set<String>>()
        ActivityScenario.launch(PreloadTestActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                val surface=activity.surface
                surface.onDisplayedPagesChanged={ pagesOnScreen ->
                    displayed=pagesOnScreen
                    if(transferred>0)duringMove+=pagesOnScreen
                }
                surface.showDocument(pages[0],setOf("ink"),pages,true,"p0",0)
                surface.ink.onMoveSelectionToPage={source,destination,translation ->
                    val expected=translation.expected;val dx=translation.dx;val dy=translation.dy
                    val doc=DocumentFactory.blankA4("fixture","unused","unused-layer",0).copy(pages=pages)
                    val result=doc.applyCommand(DocumentCommand.MoveElementsToPage("move",source,destination,expected,dx,dy,translation),1)
                    assertTrue(result is CommandResult.Applied)
                    pages=(result as CommandResult.Applied).document.pages;transferred++
                    // Make preparation observable across a frame even for a single short stroke.
                    surface.beforePagePreparation={ kotlinx.coroutines.delay(100) }
                    surface.showDocument(pages.first { it.id==destination.id },expected.keys,pages,true,destination.id,0)
                    true
                }
            }
            await(scenario) { displayed.containsAll(listOf("p0","p1")) }
            scenario.onActivity { activity ->
                val view=activity.surface.ink
                view.tool=InkTool.LASSO;view.setSelectedStrokeIds(setOf("ink"))
                val first=checkNotNull(view.pageViewportBounds("p0"));val second=checkNotNull(view.pageViewportBounds("p1"))
                val scale=first.width()/600
                val x=first.left+300*scale;val y=first.top+200*scale
                val gap=(first.bottom+second.top)/2
                var time=SystemClock.uptimeMillis()-200
                input(view,MotionEvent.ACTION_DOWN,x,y,time,time)
                input(view,MotionEvent.ACTION_MOVE,x,gap,time,time+20)
                input(view,MotionEvent.ACTION_UP,x,gap,time,time+40)
                assertEquals(0,transferred)
                view.setSelectedStrokeIds(setOf("ink"));time+=100
                val targetY=second.top+120*scale
                input(view,MotionEvent.ACTION_DOWN,x,y,time,time)
                input(view,MotionEvent.ACTION_MOVE,x,targetY,time,time+20)
                input(view,MotionEvent.ACTION_UP,x,targetY,time,time+40)
                // First chord before the transfer worker returns to the main thread.
                view.onUndo={ undos++;true }
                tapY=first.centerY()
                twoFingerTap(view,view.width*.65f,tapY,tapTime)
                assertEquals(0,undos)
            }
            await(scenario) { transferred==1 && it.ink.editingPageId=="p1" && displayed.containsAll(listOf("p0","p1")) }
            assertTrue("Visible pages during transfer: $duringMove",duringMove.all { it.containsAll(listOf("p0","p1")) })
            scenario.onActivity {
                val view=it.surface.ink
                twoFingerTap(view,view.width*.65f,tapY,tapTime+170)
                assertEquals("The first chord must survive transfer preparation",1,undos)
                assertEquals(1,transferred)
                assertTrue(pages[0].layers.single().elements.isEmpty())
                val moved=pages[1].layers.single().elements.single() as DocumentElement.InkStroke
                assertEquals(120f,moved.samples.first().yPoints,.01f)
                assertEquals("ink",moved.id)
                assertEquals(setOf("ink"),it.surface.ink.let { v ->
                    // The destination page is published with the original selected identities.
                    pages.first { p -> p.id==v.editingPageId }.layers.flatMap { l -> l.elements }.mapTo(hashSetOf()) { e -> e.id }
                })
                // Tapping back on the source can change editing pages before
                // the pen is dispatched. That tap must not add another edit.
                view.tool=InkTool.PEN
                view.penMode=PenMode.MAGIC
                view.setSelectedStrokeIds(setOf("ink"))
                var captures=0
                view.onStrokeCompleted={ captures++;false }
                val time=SystemClock.uptimeMillis()
                input(view,MotionEvent.ACTION_DOWN,view.width/2f,tapY,time,time)
                input(view,MotionEvent.ACTION_UP,view.width/2f,tapY,time,time+30)
                assertEquals("p0",view.editingPageId)
                assertEquals(0,captures)
            }
        }
    }
    @Test fun doubleTapOnEmptyPaperCanStraddleTheCrossPagePublication() {
        val stroke=DocumentElement.InkStroke("transfer",InkBrush(InkBrushFamily.PRESSURE_PEN,0xff193c90,2f,.1f),
            listOf(StrokeSample(120f,120f,0,.7f),StrokeSample(220f,120f,20,.8f)),0)
        fun withInk(i:Int)=page(i).copy(layers=listOf(NoteLayer("l$i",listOf(stroke))))
        val before=listOf(withInk(0),page(1))
        val after=listOf(page(0),withInk(1))
        val release=kotlinx.coroutines.CompletableDeferred<Unit>()
        var displayed=emptySet<String>()
        var undos=0
        val time=SystemClock.uptimeMillis()
        fun tap(surface:PdfEditorSurface,t:Long) {
            val view=surface.ink
            val target=checkNotNull(view.pageViewportBounds("p0"))
            val x=target.centerX()
            val y=target.centerY()
            input(view,MotionEvent.ACTION_DOWN,x-30,y,t,t,MotionEvent.TOOL_TYPE_FINGER)
            pair(view,MotionEvent.ACTION_POINTER_DOWN or (1 shl 8),x,y,30f,t,t+20)
            pair(view,MotionEvent.ACTION_POINTER_UP or (1 shl 8),x,y,30f,t,t+50)
            input(view,MotionEvent.ACTION_UP,x-30,y,t,t+70,MotionEvent.TOOL_TYPE_FINGER)
        }
        ActivityScenario.launch(PreloadTestActivity::class.java).use { scenario ->
            scenario.onActivity {
                val surface=it.surface
                surface.onDisplayedPagesChanged={ ids -> displayed=ids }
                surface.ink.onUndo={ undos++;true }
                surface.showDocument(before.first(),emptySet(),before,true,"p0",0)
            }
            await(scenario) { displayed.size==2 }
            scenario.onActivity {
                val surface=it.surface
                surface.beforePagePreparation={ release.await() }
                surface.showDocument(after.last(),emptySet(),after,true,"p1",0)
                assertTrue(surface.ink.pagePublicationPending)
                tap(surface,time)
                assertEquals(0,undos)
                release.complete(Unit)
            }
            await(scenario) { !it.ink.pagePublicationPending && it.ink.editingPageId=="p1" }
            scenario.onActivity {
                tap(it.surface,time+160)
                assertEquals(1,undos)
            }
        }
    }

    @Test fun slowTransferRejectsStaleContactsAndSurvivesARepeatedSaveUpdate() =
        delayedTransfer(undo=false,fail=false)

    @Test fun undoSupersedesAPartlyPreparedTransfer() = delayedTransfer(undo=true,fail=false)

    @Test fun failedTransferPreparationReleasesTheInputGateAndFallsBackToTheActivePage() =
        delayedTransfer(undo=false,fail=true)

    private fun delayedTransfer(undo:Boolean,fail:Boolean) {
        val stroke=DocumentElement.InkStroke("transfer",InkBrush(InkBrushFamily.PRESSURE_PEN,0xff193c90,2f,.1f),
            listOf(StrokeSample(120f,120f,0,.7f),StrokeSample(220f,120f,20,.8f)),0)
        fun withInk(i:Int)=page(i).copy(layers=listOf(NoteLayer("l$i",listOf(stroke))))
        val before=listOf(withInk(0),page(1))
        val after=listOf(page(0),withInk(1))
        val pair=setOf("p0","p1")
        var displayed=emptySet<String>()
        val entered=CountDownLatch(1)
        val release=kotlinx.coroutines.CompletableDeferred<Unit>()
        var attempts=0
        val captures=mutableListOf<String?>()
        var down=0L
        fun contact(surface:PdfEditorSurface,action:Int) {
            val view=surface.ink
            val target=checkNotNull(view.pageViewportBounds("p1"))
            if(action==MotionEvent.ACTION_DOWN)down=SystemClock.uptimeMillis()-100
            val step=when(action) { MotionEvent.ACTION_DOWN -> 0;MotionEvent.ACTION_MOVE -> 1;else -> 2 }
            input(view,action,target.centerX()-20+step*20,target.centerY(),down,down+step*20)
        }
        ActivityScenario.launch(PreloadTestActivity::class.java).use { scenario ->
            scenario.onActivity {
                val surface=it.surface
                surface.applyResourceStateForTesting(PreloadResources(16*1024*1024,speculationAllowed=false))
                surface.onDisplayedPagesChanged={ ids -> displayed=ids }
                surface.ink.onStrokeCompleted={ capture -> captures+=capture.pageId;true }
                surface.showDocument(before.first(),emptySet(),before,true,"p0",0)
            }
            await(scenario) { displayed==pair }
            scenario.onActivity {
                val surface=it.surface
                surface.beforePagePreparation={ page ->
                    if(page===after.last() && ++attempts==1) {
                        entered.countDown()
                        release.await()
                        if(fail)throw java.io.IOException("synthetic transfer failure")
                    }
                }
                surface.showDocument(after.last(),emptySet(),after,true,"p1",0)
            }
            assertTrue(entered.await(5,TimeUnit.SECONDS))
            scenario.onActivity {
                val surface=it.surface
                surface.showDocument(after.last(),emptySet(),after,true,"p1",0)
                assertEquals(pair,displayed)
                assertTrue(surface.ink.pagePublicationPending)
                contact(surface,MotionEvent.ACTION_DOWN)
                if(undo)surface.showDocument(before.first(),emptySet(),before,true,"p0",0)
                release.complete(Unit)
            }
            val expected=if(undo)"p0" else "p1"
            await(scenario) { !it.ink.pagePublicationPending && it.ink.editingPageId==expected && displayed==pair }
            scenario.onActivity {
                val surface=it.surface
                contact(surface,MotionEvent.ACTION_MOVE)
                contact(surface,MotionEvent.ACTION_UP)
                assertTrue(captures.isEmpty())
                assertEquals(expected,surface.ink.editingPageId)
                contact(surface,MotionEvent.ACTION_DOWN)
                contact(surface,MotionEvent.ACTION_MOVE)
                contact(surface,MotionEvent.ACTION_UP)
            }
            await(scenario) { captures.isNotEmpty() }
            assertEquals(listOf("p1"),captures)
        }
    }
    @Test fun singleFingerCannotScrollAndExplicitNavigationDoesNotChangeZoom() {
        val pages=List(5,::page)
        ActivityScenario.launch(PreloadTestActivity::class.java).use { scenario ->
            scenario.onActivity { it.surface.showDocument(pages[0],emptySet(),pages,true,"p0",0) }
            await(scenario) { it.ink.pageViewportBounds("p1")!=null && it.preloadSnapshot.cachedPages>=2 }
            scenario.onActivity {
                val view=it.surface.ink;val before=checkNotNull(view.pageViewportBounds("p0"))
                val time=SystemClock.uptimeMillis()-100
                input(view,MotionEvent.ACTION_DOWN,view.width/2f,view.height/2f,time,time,MotionEvent.TOOL_TYPE_FINGER)
                input(view,MotionEvent.ACTION_MOVE,view.width/2f,view.height/2f-150,time,time+30,MotionEvent.TOOL_TYPE_FINGER)
                input(view,MotionEvent.ACTION_UP,view.width/2f,view.height/2f-150,time,time+60,MotionEvent.TOOL_TYPE_FINGER)
                assertEquals(before,view.pageViewportBounds("p0"))
                it.surface.showDocument(pages[2],emptySet(),pages,true,"p2",1)
                val target=checkNotNull(view.pageViewportBounds("p2"))
                assertEquals(before.width(),target.width(),.01f)
                assertTrue(target.top>=0 && target.top<100)
            }
        }
    }
}
