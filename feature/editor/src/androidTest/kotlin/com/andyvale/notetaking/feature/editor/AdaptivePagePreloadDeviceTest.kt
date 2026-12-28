package com.andyvale.notetaking.feature.editor

import android.graphics.Bitmap
import android.graphics.Color
import android.os.Debug
import android.os.SystemClock
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import com.andyvale.notetaking.core.contracts.*
import com.andyvale.notetaking.core.document.*
import com.andyvale.notetaking.engine.pdf.PdfPageProvider
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.delay
import org.junit.Assert.*
import org.junit.Test

/** Only synthetic pages in a separate test APK; no production repository or assets. */
class AdaptivePagePreloadDeviceTest {
    // Each fake renderer produces different pixels. Keep persisted previews
    // from another test or run from bypassing the provider under test.
    private fun freshPdfAsset() = PdfAssetReference("fixture", java.util.UUID.randomUUID().toString(), "0".repeat(64))

    @Test fun pendingPageShowsAnIndigoRingAndExposesLoadingState() {
        PreloadTestActivity.provider=null
        val first=page(0).copy(heightPoints=120f)
        val pending=page(1).copy(heightPoints=120f,pendingContent=true)
        ActivityScenario.launch(PreloadTestActivity::class.java).use { scenario ->
            scenario.onActivity {
                it.surface.showDocument(first,emptySet(),listOf(first,pending),true,first.id,0)
            }
            await(scenario) { it.ink.stateDescription!=null && it.ink.width>0 }
            scenario.onActivity {
                val surface=it.surface
                val image=Bitmap.createBitmap(surface.width,surface.height,Bitmap.Config.ARGB_8888)
                surface.draw(android.graphics.Canvas(image))
                val pixels=IntArray(image.width*image.height)
                image.getPixels(pixels,0,image.width,0,0,image.width,image.height)
                image.recycle()
                assertTrue(pixels.count { color -> color==0xff3f51b5.toInt() }>10)
                val ready=pending.copy(pendingContent=false)
                surface.showDocument(first,emptySet(),listOf(first,ready),true,first.id,0)
            }
            await(scenario) { it.ink.stateDescription==null }
        }
    }

    @Test fun queuedVisiblePagesPreviewWhileAnotherPageIsBlocked() {
        PreloadTestActivity.provider=null
        val pages=List(3) { page(it,if(it==0)0 else 500).copy(heightPoints=160f) }
        val gate=kotlinx.coroutines.CompletableDeferred<Unit>()
        var displayed=emptySet<String>()
        ActivityScenario.launch(PreloadTestActivity::class.java).use { scenario ->
            scenario.onActivity {
                it.surface.applyResourceStateForTesting(PreloadResources(96L*1024*1024))
                it.surface.beforePagePreparation={ page -> if(page!==pages.first())gate.await() }
                it.surface.onDisplayedPagesChanged={ ids -> displayed=ids }
                it.surface.showDocument(pages.first(),emptySet(),pages,true,pages.first().id,0)
            }
            try {
                await(scenario,3500) { surface ->
                    pages.drop(1).all { it.id in surface.previewIds && it.id !in displayed }
                }
            } finally { gate.complete(Unit) }
            await(scenario) { pages.all { it.id in displayed } }
        }
    }

    @Test fun translationUndoAndRedoReuseTheDisplayedInkImmediately() {
        PreloadTestActivity.provider = null
        val original = page(1, 1000)
        val shift = com.andyvale.notetaking.core.document.StrokeTransform(dy = 100f)
        val moved = original.copy(layers = original.layers.map { layer ->
            layer.copy(elements = layer.elements.map { shift.apply(it as DocumentElement.InkStroke) })
        })
        for (scroll in listOf(false, true)) {
            ActivityScenario.launch(PreloadTestActivity::class.java).use { scenario ->
                var displayed = emptySet<String>()
                scenario.onActivity {
                    it.surface.onDisplayedPagesChanged = { ids -> displayed = ids }
                    it.surface.showDocument(moved, emptySet(), listOf(moved), scroll, moved.id, 0)
                }
                await(scenario) { moved.id in displayed }
                scenario.onActivity {
                    val surface = it.surface
                    for (target in listOf(original, moved)) {
                        assertFalse(surface.ink.needsPagePreparation(target))
                        surface.showDocument(target, emptySet(), listOf(target), scroll, target.id, 0)
                        assertFalse(surface.ink.pagePublicationPending)
                        assertTrue(surface.ink.isShown)
                    }
                }
            }
        }
    }

    @Test fun undoAndRedoKeepThePreviousFrameUntilLargeReplacementIsReady() {
        PreloadTestActivity.provider=null
        val original=page(1,64)
        val moved=original.copy(layers=original.layers.map { layer ->
            layer.copy(elements=layer.elements.map {
                val stroke=it as DocumentElement.InkStroke
                stroke.copy(samples=stroke.samples.map { sample -> sample.copy(yPoints=sample.yPoints+100f) })
            })
        })
        for(scroll in listOf(false,true)) {
            ActivityScenario.launch(PreloadTestActivity::class.java).use { scenario ->
                var displayed=emptySet<String>()
                scenario.onActivity {
                    it.surface.onDisplayedPagesChanged={ ids -> displayed=ids }
                    it.surface.showDocument(moved,emptySet(),listOf(moved),scroll,moved.id,0)
                }
                await(scenario) { moved.id in displayed }
                for(target in listOf(original,moved)) {
                    val gate=kotlinx.coroutines.CompletableDeferred<Unit>()
                    scenario.onActivity {
                        val surface=it.surface
                        surface.beforePagePreparation={ gate.await() }
                        repeat(2) { surface.showDocument(target,emptySet(),listOf(target),scroll,target.id,0) }
                        assertTrue(surface.ink.isShown)
                        assertTrue(surface.ink.pagePublicationPending)
                        assertTrue(target.id in displayed)
                        val image=Bitmap.createBitmap(surface.width,surface.height,Bitmap.Config.ARGB_8888)
                        surface.draw(android.graphics.Canvas(image))
                        val pixels=IntArray(image.width*image.height)
                        image.getPixels(pixels,0,image.width,0,0,image.width,image.height)
                        image.recycle()
                        assertTrue("Previous ink missing",pixels.any { c -> Color.blue(c)>Color.red(c)+20 })
                    }
                    gate.complete(Unit)
                    await(scenario) { !it.ink.pagePublicationPending && target.id in displayed }
                }
            }
        }
    }

    @Test fun diskHitDisplaysWhilePreparationIsBlockedInBothModes() {
        PreloadTestActivity.provider=null
        val target=page(1,500).apply { markVerifiedRecord("c".repeat(64)) }
        val cache=PagePreviewFiles(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir)
        kotlinx.coroutines.runBlocking {
            cache.store(target,checkNotNull(com.andyvale.notetaking.engine.ink.handwritingPreview(target,null)))
        }
        for(scroll in listOf(false,true)) {
            val gate=kotlinx.coroutines.CompletableDeferred<Unit>()
            var displayed=emptySet<String>()
            ActivityScenario.launch(PreloadTestActivity::class.java).use { scenario ->
                scenario.onActivity {
                    it.surface.applyResourceStateForTesting(PreloadResources(96L*1024*1024))
                    it.surface.beforePagePreparation={ gate.await() }
                    it.surface.onDisplayedPagesChanged={ ids -> displayed=ids }
                    it.surface.showDocument(target,emptySet(),listOf(target),scroll,target.id,0)
                }
                await(scenario) { target.id in it.previewIds }
                scenario.onActivity { assertTrue(displayed.isEmpty()) }
                gate.complete(Unit)
                await(scenario) { target.id in displayed && it.previewIds.isEmpty() }
            }
        }
    }

    @Test fun savedPreviewRequiresMatchingContentAndDimensions() = kotlinx.coroutines.runBlocking {
        val dir=File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir,"test-${System.nanoTime()}")
        try {
            val original=page(1,500).apply { markVerifiedRecord("a".repeat(64)) }
            val image=Bitmap.createBitmap(32,32,Bitmap.Config.ARGB_8888).apply { eraseColor(Color.BLUE) }
            PagePreviewFiles(dir).store(original,image)
            val reopened=PagePreviewFiles(dir)
            val same=original.copy().apply { markVerifiedRecord("a".repeat(64)) }
            assertEquals(Color.BLUE,checkNotNull(reopened.read(same)).getPixel(10,10))
            assertNull(reopened.read(original.copy()))
            assertNull(reopened.read(original.copy(widthPoints=100f).apply { markVerifiedRecord("a".repeat(64)) }))
            assertNull(reopened.read(original.copy().apply { markVerifiedRecord("b".repeat(64)) }))
            dir.walk().single { it.extension=="png" }.writeText("broken")
            assertNull(reopened.read(original))
        } finally { dir.deleteRecursively() }
    }

    @Test fun denseInkAppearsBeforeEditableMeshesInBothModes() {
        PreloadTestActivity.provider=null
        for(scroll in listOf(false,true)) {
            val target=page(1,1800)
            var displayed=emptySet<String>()
            ActivityScenario.launch(PreloadTestActivity::class.java).use { scenario ->
                val start=SystemClock.elapsedRealtime()
                scenario.onActivity {
                    it.surface.applyResourceStateForTesting(PreloadResources(96L*1024*1024))
                    it.surface.onDisplayedPagesChanged={ ids -> displayed=ids }
                    it.surface.showDocument(target,emptySet(),listOf(target),scroll,target.id,0)
                }
                await(scenario) { target.id in it.previewIds }
                val preview=SystemClock.elapsedRealtime()-start
                scenario.onActivity {
                    val surface=it.surface
                    assertTrue(displayed.isEmpty())
                    val image=Bitmap.createBitmap(surface.width,surface.height,Bitmap.Config.ARGB_8888)
                    surface.draw(android.graphics.Canvas(image))
                    val pixels=IntArray(image.width*image.height)
                    image.getPixels(pixels,0,image.width,0,0,image.width,image.height)
                    assertTrue("No preview ink",pixels.count { c -> Color.blue(c)>Color.red(c)+20 }>100)
                    image.recycle()
                }
                await(scenario) { target.id in displayed && it.previewIds.isEmpty() }
                instrumentation.sendStatus(2,android.os.Bundle().apply {
                    putString("ink","scroll=$scroll preview=$preview editable=${SystemClock.elapsedRealtime()-start}")
                })
            }
        }
    }
    private val instrumentation=InstrumentationRegistry.getInstrumentation()
    private fun page(i:Int,count:Int=0):NotePage {
        val blank=DocumentFactory.blankA4("fixture","page-$i","layer-$i",0).pages.single()
        return blank.copy(layers=listOf(NoteLayer("layer-$i",List(count) { n ->
            DocumentElement.InkStroke("$i-stroke-$n",InkBrush(InkBrushFamily.PRESSURE_PEN,0xff193c90,1.5f,.1f),
                List(67) { p -> StrokeSample(15f+n%35*16+p*.12f,20f+n/35*12+p%3*.1f,p.toLong(),.5f) },n.toLong())
        })))
    }
    private fun PdfEditorSurface.surfaceReadyForTest()=ink.visibility==android.view.View.VISIBLE
    private fun await(scenario:ActivityScenario<PreloadTestActivity>,timeout:Long=12000,predicate:(PdfEditorSurface)->Boolean) {
        val end=SystemClock.elapsedRealtime()+timeout
        while(SystemClock.elapsedRealtime()<end) {
            var ready=false;scenario.onActivity { ready=predicate(it.surface) }
            if(ready)return
            SystemClock.sleep(20)
        }
        var detail=""
        scenario.onActivity { detail="${it.surface.preloadSnapshot}; inkVisibility=${it.surface.ink.visibility}; status=${(it.surface.getChildAt(1) as android.widget.TextView).text}" }
        fail("Preload condition timed out: $detail")
    }
    @Test fun historyVisibilityTracksDisplayedPagesRatherThanLoadingTargets() {
        val pages=List(2) { page(it,1500) }
        PreloadTestActivity.provider=null
        var visible=emptySet<String>()
        ActivityScenario.launch(PreloadTestActivity::class.java).use { scenario ->
            scenario.onActivity {
                it.surface.applyResourceStateForTesting(PreloadResources(1))
                it.surface.onDisplayedPagesChanged={ ids -> visible=ids }
                it.surface.showPage(pages[0],emptySet(),pages)
                assertTrue(visible.isEmpty())
            }
            await(scenario) { it.surfaceReadyForTest() }
            scenario.onActivity {
                assertEquals(setOf(pages[0].id),visible)
                it.surface.showPage(pages[1],emptySet(),pages)
                assertTrue("A loading page is not visible history scope",visible.isEmpty())
            }
            await(scenario) { it.surfaceReadyForTest() }
            scenario.onActivity {
                assertEquals(setOf(pages[1].id),visible)
                (it.surface.parent as android.view.ViewGroup).removeView(it.surface)
                assertTrue(visible.isEmpty())
            }
        }
    }

    @Test fun aHundredLightPagesFitAndMemoryPressureDropsInactivePages() {
        val pages=List(125) { page(it) }
        PreloadTestActivity.provider=null
        ActivityScenario.launch(PreloadTestActivity::class.java).use { scenario ->
            scenario.onActivity {
                it.surface.applyResourceStateForTesting(PreloadResources(16L*1024*1024))
                it.surface.showPage(pages[0],emptySet(),pages)
            }
            await(scenario) { it.preloadSnapshot.cachedPages==125 }
            scenario.onActivity {
                val snapshot=it.surface.preloadSnapshot
                assertTrue(snapshot.retainedBytes<=snapshot.budgetBytes)
                it.surface.applyResourceStateForTesting(PreloadResources(1))
                assertEquals(1,it.surface.preloadSnapshot.cachedPages)
            }
        }
    }
    @Test fun prefetchedDensePagesDisplayWithoutRebuildingAndReportRealFrames() {
        val pages=List(10) { page(it,1500) }
        PreloadTestActivity.provider=null
        val output=File(instrumentation.targetContext.filesDir,"adaptive-preload-measurements.jsonl")
        output.writeText("")
        val baselinePss=Debug.MemoryInfo().also(Debug::getMemoryInfo).totalPss
        ActivityScenario.launch(PreloadTestActivity::class.java).use { scenario ->
            val baselineFrame=CountDownLatch(1)
            scenario.onActivity {
                it.surface.setInputActiveForTesting(true)
                it.surface.showPage(pages[0],emptySet(),pages)
            }
            await(scenario,15000) { it.preloadSnapshot.cachedPages==1 && it.surfaceReadyForTest() }
            scenario.onActivity { activity ->
                activity.surface.viewTreeObserver.registerFrameCommitCallback { baselineFrame.countDown() }
                activity.surface.invalidate()
            }
            assertTrue(baselineFrame.await(10,TimeUnit.SECONDS))
            val firstPagePss=Debug.MemoryInfo().also(Debug::getMemoryInfo).totalPss
            scenario.onActivity { it.surface.setInputActiveForTesting(false) }
            await(scenario,15000) { it.preloadSnapshot.cachedPages>=1 && !it.preloadSnapshot.preparing }
            var before:PagePreloadSnapshot?=null
            scenario.onActivity { before=it.surface.preloadSnapshot }
            org.junit.Assume.assumeTrue("Device budget allows only the requested dense page",checkNotNull(before).cachedPages>=2)
            val latencies=mutableListOf<Double>()
            instrumentation.waitForIdleSync()
            repeat(40) { step ->
                val target=pages[if(step%2==0)1 else 0]
                val frame=CountDownLatch(1);val start=System.nanoTime()
                scenario.onActivity {
                    it.surface.showPage(target,emptySet(),pages)
                    it.surface.viewTreeObserver.registerFrameCommitCallback { frame.countDown() }
                    it.surface.invalidate()
                }
                assertTrue(frame.await(10,TimeUnit.SECONDS))
                latencies+=(System.nanoTime()-start)/1_000_000.0
            }
            val snapshot=checkNotNull(before)
            val p95=latencies.sorted()[kotlin.math.ceil(latencies.size*.95).toInt()-1]
            val cachedPss=Debug.MemoryInfo().also(Debug::getMemoryInfo).totalPss
            val row="{\"baselinePssKiB\":$baselinePss,\"firstPagePssKiB\":$firstPagePss,\"cachedPssKiB\":$cachedPss,\"pages\":10,\"strokesPerPage\":1500,\"cachedPages\":${snapshot.cachedPages},\"estimatedBytes\":${snapshot.retainedBytes},\"budgetBytes\":${snapshot.budgetBytes},\"speculativeMillis\":${snapshot.speculativeMillis},\"nativeHeapBytes\":${Debug.getNativeHeapAllocatedSize()},\"navigationMillis\":$latencies,\"p95Millis\":$p95}"
            output.appendText(row+"\n")
            instrumentation.sendStatus(2,android.os.Bundle().apply { putString("preloadMetrics",row) })
        }
    }
    @Test fun penContinuesWhenSpeculativeGeometryIsInterrupted() {
        val pages=listOf(page(0),page(1,1500))
        PreloadTestActivity.provider=null
        ActivityScenario.launch(PreloadTestActivity::class.java).use { scenario ->
            scenario.onActivity {
                it.surface.applyResourceStateForTesting(PreloadResources(96L*1024*1024))
                it.surface.showPage(pages[0],emptySet(),pages)
            }
            await(scenario) { it.preloadSnapshot.preparationInFlight }
            val finished=CountDownLatch(1)
            scenario.onActivity { activity ->
                val view=activity.surface.ink
                view.onStrokeCompleted={ capture -> assertEquals(pages[0].id,capture.pageId);finished.countDown();true }
                val time=SystemClock.uptimeMillis();val x=view.width/2f;val y=view.height/2f
                for((action,elapsed,dx) in listOf(Triple(android.view.MotionEvent.ACTION_DOWN,0L,-20f),Triple(android.view.MotionEvent.ACTION_MOVE,20L,0f),Triple(android.view.MotionEvent.ACTION_UP,40L,20f))) {
                    val properties=arrayOf(android.view.MotionEvent.PointerProperties().apply { id=0;toolType=android.view.MotionEvent.TOOL_TYPE_STYLUS })
                    val coords=arrayOf(android.view.MotionEvent.PointerCoords().apply { this.x=x+dx;this.y=y;pressure=.8f })
                    val input=android.view.MotionEvent.obtain(time,time+elapsed,action,1,properties,coords,0,0,1f,1f,0,0,android.view.InputDevice.SOURCE_STYLUS,0)
                    try { assertTrue(view.dispatchTouchEvent(input)) } finally { input.recycle() }
                }
            }
            assertTrue("Preloading must not swallow writing",finished.await(5,TimeUnit.SECONDS))
        }
    }

    @Test fun crowdedThreeHundredPageDocumentRecentersWithoutPreparingEveryPage() {
        // Share immutable synthetic source samples to isolate render-cache cost from
        // constructing 30 million JVM samples; each page still builds its own geometry.
        val source=page(0,1500)
        val pages=List(300) { i -> source.copy(id="dense-$i",layers=listOf(source.layers.single().copy(id="dense-layer-$i"))) }
        PreloadTestActivity.provider=null
        ActivityScenario.launch(PreloadTestActivity::class.java).use { scenario ->
            scenario.onActivity { it.surface.applyResourceStateForTesting(PreloadResources(32L*1024*1024,4000.0)) }
            for(index in listOf(0,150,299,0)) {
                scenario.onActivity { it.surface.showPage(pages[index],emptySet(),pages) }
                await(scenario,15000) { it.surfaceReadyForTest() && it.preloadSnapshot.cachedPages>=1 && !it.preloadSnapshot.preparing }
                scenario.onActivity {
                    val snapshot=it.surface.preloadSnapshot
                    assertTrue(snapshot.cachedPages<10)
                    assertTrue(snapshot.retainedBytes<=snapshot.budgetBytes)
                }
            }
        }
    }

    private class FakePdf(private val width: Int = 64, private val height: Int = 64):PdfPageProvider {
        val renders=mutableMapOf<Int,Int>();val texts=mutableMapOf<Int,Int>()
        override suspend fun render(background:PageBackground.Pdf):Bitmap {
            delay(30);renders[background.pageIndex]=(renders[background.pageIndex]?:0)+1
            return Bitmap.createBitmap(width,height,Bitmap.Config.ARGB_8888).apply { eraseColor(Color.WHITE) }
        }
        override suspend fun text(background:PageBackground.Pdf):PdfTextPage {
            delay(10);texts[background.pageIndex]=(texts[background.pageIndex]?:0)+1
            return PdfTextPage(emptyList())
        }
    }
    @Test fun detachReattachRestartsTheResourceOwnerAndReleasesInactivePages() {
        val pages=List(8) { page(it) }
        PreloadTestActivity.provider=null
        ActivityScenario.launch(PreloadTestActivity::class.java).use { scenario ->
            scenario.onActivity {
                it.surface.applyResourceStateForTesting(PreloadResources(16L*1024*1024))
                it.surface.showPage(pages[0],emptySet(),pages)
            }
            await(scenario) { it.preloadSnapshot.cachedPages==8 }
            scenario.onActivity {
                val parent=it.surface.parent as android.view.ViewGroup
                parent.removeView(it.surface)
                assertEquals(0,it.surface.preloadSnapshot.cachedPages)
                parent.addView(it.surface)
            }
            await(scenario) { it.preloadSnapshot.cachedPages==8 && it.surfaceReadyForTest() }
        }
    }
    @Test fun scrollbarBindsCachedPagesBeforeTheNextFrame() {
        val pages = List(12) { page(it) }
        val visible = mutableSetOf<String>()
        ActivityScenario.launch(PreloadTestActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                val surface = activity.surface
                surface.applyResourceStateForTesting(PreloadResources(64L * 1024 * 1024))
                surface.onDisplayedPagesChanged = { visible.clear(); visible.addAll(it) }
                surface.showDocument(pages.first(), emptySet(), pages, true, pages.first().id, 0)
            }
            await(scenario) { it.preloadSnapshot.cachedPages == pages.size && pages.first().id in visible }
            scenario.onActivity {
                val ink = it.surface.ink
                for (fraction in listOf(1f, 0.5f, 0f)) {
                    ink.scrollToFraction(fraction)
                    assertEquals(ink.visibleStackPages.toSet(), visible)
                }
            }
        }
    }

    @Test fun fastScrollDefersDetailAndCancelsObsoleteVisibleWork() {
        val box = PdfBox(0.0, 0.0, 595.0, 842.0)
        val geometry = PdfPageGeometry(box, box, 0, 1.0, 595.0, 842.0,
            PdfTransform(1.0, 0.0, 0.0, -1.0, 0.0, 842.0))
        val asset = freshPdfAsset()
        val pages = List(100) { page(it).copy(background = PageBackground.Pdf(asset, it, geometry)) }
        val blocked = kotlinx.coroutines.CompletableDeferred<Unit>()
        var middleStarted = false
        var middleCancelled = false
        var displayed = emptySet<String>()
        val events = mutableListOf<String>()
        PreloadTestActivity.provider = object : PdfPageProvider {
            override suspend fun preview(background: PageBackground.Pdf): Bitmap {
                if (background.pageIndex == pages.lastIndex) events += "preview"
                return Bitmap.createBitmap(362, 512, Bitmap.Config.ARGB_8888)
            }
            override suspend fun render(background: PageBackground.Pdf): Bitmap {
                if (background.pageIndex in 45..55) {
                    middleStarted = true
                    try { blocked.await() } finally { middleCancelled = !blocked.isCompleted }
                }
                if (background.pageIndex == pages.lastIndex) events += "full"
                return Bitmap.createBitmap(724, 1024, Bitmap.Config.ARGB_8888)
            }
            override suspend fun text(background: PageBackground.Pdf) = PdfTextPage(emptyList())
        }
        try {
            ActivityScenario.launch(PreloadTestActivity::class.java).use { scenario ->
                scenario.onActivity {
                    val surface = it.surface
                    surface.applyResourceStateForTesting(PreloadResources(64L * 1024 * 1024))
                    surface.setInputActiveForTesting(true)
                    surface.onDisplayedPagesChanged = { ids -> displayed = ids }
                    surface.showDocument(pages.first(), emptySet(), pages, true, pages.first().id, 0)
                }
                await(scenario) { pages.first().id in displayed }
                scenario.onActivity { it.surface.ink.scrollToFraction(.5f) }
                await(scenario) { middleStarted }
                scenario.onActivity { it.surface.ink.scrollToFraction(1f) }
                await(scenario) { pages.last().id in it.previewIds }
                scenario.onActivity {
                    assertTrue(middleCancelled)
                    assertEquals(listOf("preview"), events)
                }
                await(scenario) { pages.last().id in displayed }
                scenario.onActivity { assertEquals(listOf("preview", "full"), events) }
            }
        } finally {
            blocked.complete(Unit)
            PreloadTestActivity.provider = null
        }
    }

    @Test fun nearbyPreviewIsReadyBeforeNavigationAndPreviewFailureFallsBack() {
        val box = PdfBox(0.0, 0.0, 595.0, 842.0)
        val geometry = PdfPageGeometry(box, box, 0, 1.0, 595.0, 842.0,
            PdfTransform(1.0, 0.0, 0.0, -1.0, 0.0, 842.0))
        val asset = freshPdfAsset()
        val pages = List(12) { page(it).copy(background = PageBackground.Pdf(asset, it, geometry)) }
        val warmed = mutableListOf<Int>()
        var displayed = emptySet<String>()
        val allowFull = kotlinx.coroutines.CompletableDeferred<Unit>()
        PreloadTestActivity.provider = object : PdfPageProvider {
            override suspend fun preview(background: PageBackground.Pdf): Bitmap {
                if (background.pageIndex == 0) throw java.io.IOException("No preview")
                warmed += background.pageIndex
                return Bitmap.createBitmap(362, 512, Bitmap.Config.ARGB_8888)
            }
            override suspend fun render(background: PageBackground.Pdf): Bitmap {
                if (background.pageIndex == 3) allowFull.await()
                return Bitmap.createBitmap(1448, 2048, Bitmap.Config.ARGB_8888)
            }
            override suspend fun text(background: PageBackground.Pdf) = PdfTextPage(emptyList())
        }
        try {
            ActivityScenario.launch(PreloadTestActivity::class.java).use { scenario ->
                scenario.onActivity {
                    it.surface.applyResourceStateForTesting(PreloadResources(32L * 1024 * 1024))
                    it.surface.onDisplayedPagesChanged = { ids -> displayed = ids }
                    it.surface.showPage(pages.first(), emptySet(), pages)
                }
                await(scenario) { pages.first().id in displayed && 3 in warmed && !it.preloadSnapshot.preparing }
                scenario.onActivity {
                    it.surface.showPage(pages[3], emptySet(), pages)
                    assertTrue(pages[3].id in it.surface.previewIds)
                    assertEquals(1, warmed.count { index -> index == 3 })
                }
                allowFull.complete(Unit)
                await(scenario) { pages[3].id in displayed && it.previewIds.isEmpty() }
                scenario.onActivity {
                    val snapshot = it.surface.preloadSnapshot
                    assertTrue(snapshot.retainedBytes <= snapshot.budgetBytes)
                }
            }
        } finally { allowFull.complete(Unit); PreloadTestActivity.provider = null }
    }

    @Test fun progressiveBackgroundIsReadOnlyUntilFullPixelsReplaceItInBothModes() {
        val box = PdfBox(0.0, 0.0, 595.0, 842.0)
        val geometry = PdfPageGeometry(box, box, 0, 1.0, 595.0, 842.0,
            PdfTransform(1.0, 0.0, 0.0, -1.0, 0.0, 842.0))
        val asset = freshPdfAsset()
        val target = page(0).copy(background = PageBackground.Pdf(asset, 0, geometry))
        for (scroll in listOf(false, true)) {
            val allowFull = kotlinx.coroutines.CompletableDeferred<Unit>()
            var displayed = emptySet<String>()
            PreloadTestActivity.provider = object : PdfPageProvider {
                override suspend fun preview(background: PageBackground.Pdf) =
                    Bitmap.createBitmap(64, 96, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.RED) }
                override suspend fun render(background: PageBackground.Pdf): Bitmap {
                    allowFull.await()
                    return Bitmap.createBitmap(256, 384, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.GREEN) }
                }
                override suspend fun text(background: PageBackground.Pdf) = PdfTextPage(emptyList())
            }
            try {
                ActivityScenario.launch(PreloadTestActivity::class.java).use { scenario ->
                    fun checkPixels(expected: Int) {
                        scenario.onActivity {
                            val surface = it.surface
                            val sample = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
                            val canvas = android.graphics.Canvas(sample)
                            canvas.translate(-surface.width / 2f, -surface.height / 2f)
                            surface.draw(canvas)
                            assertEquals("scroll=$scroll", expected, sample.getPixel(0, 0))
                            assertTrue(surface.preloadSnapshot.retainedBytes <= surface.preloadSnapshot.budgetBytes)
                        }
                    }
                    scenario.onActivity {
                        // AndroidView may bind its first document before the view is attached.
                        val surface = PdfEditorSurface(it, PreloadTestActivity.provider)
                        it.surface = surface
                        surface.onDisplayedPagesChanged = { ids -> displayed = ids }
                        surface.showDocument(target, emptySet(), listOf(target), scroll, target.id, 0)
                        surface.applyResourceStateForTesting(PreloadResources(64L * 1024 * 1024))
                        it.setContentView(surface)
                    }
                    await(scenario) { target.id in it.previewIds && !it.isLayoutRequested }
                    checkPixels(Color.RED)
                    scenario.onActivity {
                        assertFalse(target.id in displayed)
                        assertFalse(it.surface.ink.onIsPageReady(target.id))
                    }
                    allowFull.complete(Unit)
                    await(scenario) { target.id in displayed && it.previewIds.isEmpty() && !it.isLayoutRequested }
                    checkPixels(Color.GREEN)
                }
            } finally { allowFull.complete(Unit); PreloadTestActivity.provider = null }
        }
    }

    @Test fun distantPdfRevisitsReuseFullSizeBackgroundsInBothModes() {
        val box = PdfBox(0.0, 0.0, 595.0, 842.0)
        val geometry = PdfPageGeometry(box, box, 0, 1.0, 595.0, 842.0,
            PdfTransform(1.0, 0.0, 0.0, -1.0, 0.0, 842.0))
        val asset = freshPdfAsset()
        val pages = List(100) { page(it).copy(background = PageBackground.Pdf(asset, it, geometry)) }
        for (scroll in listOf(false, true)) {
            val provider = FakePdf(1448, 2048)
            PreloadTestActivity.provider = provider
            try {
                ActivityScenario.launch(PreloadTestActivity::class.java).use { scenario ->
                    val budget = PreloadResources(64L * 1024 * 1024, admissionReserveBytes = 4L * 1024 * 1024)
                    scenario.onActivity { it.surface.applyResourceStateForTesting(budget) }
                    var navigation = 0L
                    for (index in listOf(0, 49, 0, 49, 0, 49)) {
                        val target = pages[index]
                        scenario.onActivity {
                            it.surface.showDocument(target, emptySet(), pages, scroll, target.id, ++navigation)
                        }
                        await(scenario) {
                            it.ink.editingPageId == target.id && it.surfaceReadyForTest() &&
                                provider.renders.containsKey(index + 1) && !it.preloadSnapshot.preparing
                        }
                        scenario.onActivity {
                            assertTrue(it.surface.preloadSnapshot.retainedBytes <= budget.budgetBytes)
                            assertEquals(1, provider.renders[index])
                        }
                    }
                    if (scroll) scenario.onActivity {
                        var displayed = emptySet<String>()
                        it.surface.onDisplayedPagesChanged = { ids -> displayed = ids }
                        it.surface.ink.scrollToFraction(0f)
                        assertTrue(pages.first().id in displayed)
                        assertEquals(1, provider.renders[0])
                    }
                }
            } finally { PreloadTestActivity.provider = null }
        }
    }

    @Test fun mixedPdfAndPaperReuseOneVisualAndTextCache() {
        val provider=FakePdf();PreloadTestActivity.provider=provider
        val geometry=PdfPageGeometry(PdfBox(0.0,0.0,595.0,842.0),PdfBox(0.0,0.0,595.0,842.0),0,1.0,595.0,842.0,PdfTransform(1.0,0.0,0.0,-1.0,0.0,842.0))
        val asset=freshPdfAsset()
        val pages=List(6) { i -> page(i).let { if(i%2==1)it.copy(background=PageBackground.Pdf(asset,i,geometry)) else it } }
        try {
            ActivityScenario.launch(PreloadTestActivity::class.java).use { scenario ->
                scenario.onActivity { it.surface.showPage(pages[0],emptySet(),pages) }
                await(scenario) { it.preloadSnapshot.cachedPages==6 && !it.preloadSnapshot.preparing }
                scenario.onActivity { it.surface.showPage(pages[3],emptySet(),pages) }
                await(scenario) { provider.texts[3]==1 }
                scenario.onActivity { it.surface.showPage(pages[0],emptySet(),pages);it.surface.showPage(pages[3],emptySet(),pages) }
                instrumentation.waitForIdleSync()
                assertEquals(1,provider.renders[3]);assertEquals(1,provider.texts[3])
            }
        } finally { PreloadTestActivity.provider=null }
    }
}
