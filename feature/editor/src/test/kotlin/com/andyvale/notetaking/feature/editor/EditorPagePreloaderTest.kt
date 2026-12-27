package com.andyvale.notetaking.feature.editor

import com.andyvale.notetaking.core.document.*
import com.andyvale.notetaking.engine.ink.PreparedInkPage
import kotlinx.coroutines.*
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class EditorPagePreloaderTest {
    private fun page(i:Int)=DocumentFactory.blankA4("test","page-$i","layer-$i",0).pages.single()
    private fun entry(page:NotePage)=PreparedEditorPage(page,PreparedInkPage.empty())
    private class Harness(val scope:TestScope,count:Int=10,var delayMillis:Long=20) {
        val pages=List(count) { i -> DocumentFactory.blankA4("test","page-$i","layer-$i",0).pages.single() }
        val calls=mutableListOf<NotePage>()
        var allowed=emptySet<String>()
        val cache=EditorPagePreloader(scope,
            prepare={ page,_ -> calls+=page;delay(delayMillis);PreparedEditorPage(page,PreparedInkPage.empty()) },
            prepareText={ null }, nowMillis={ scope.testScheduler.currentTime },windowChanged={ allowed=it })
        init { cache.setResources(PreloadResources(2L*1024*1024));cache.updateDocument(pages,pages.first().id);cache.currentReady(PreparedEditorPage(pages.first(),PreparedInkPage.empty())) }
    }
    @Test fun remoteRevisitsSurviveNearbyPreloadingAndOnlyFocusCountsAsUse() = runTest {
        val h = Harness(this, 100, 1)
        h.cache.setResources(PreloadResources(5L * 8192))
        advanceUntilIdle()
        fun visit(index: Int) {
            val page = h.pages[index]
            h.cache.updateDocument(h.pages, page.id)
            h.cache.currentReady(h.cache.ready(page) ?: entry(page))
        }
        visit(49)
        advanceUntilIdle()
        repeat(3) {
            for (index in listOf(0, 49)) {
                assertNotNull(h.cache.ready(h.pages[index]))
                visit(index)
                advanceUntilIdle()
                assertNotNull(h.cache.ready(h.pages[index + 1]))
                assertTrue(h.cache.snapshot.retainedBytes <= h.cache.snapshot.budgetBytes)
            }
        }
        visit(20)
        repeat(20) { h.cache.updateDocument(h.pages, h.pages[20].id) }
        visit(70)
        advanceUntilIdle()
        assertNull(h.cache.ready(h.pages[20]))
        assertNotNull(h.cache.ready(h.pages[49]))
        assertNotNull(h.cache.ready(h.pages[0]))
        assertNotNull(h.cache.ready(h.pages[69]))
        assertNotNull(h.cache.ready(h.pages[71]))
        h.cache.setResources(PreloadResources(8192))
        assertEquals(setOf(h.pages[70].id), h.allowed)
        h.cache.close()
    }

    @Test fun agingKeepsTheLastVisitedPageAcrossAJump() = runTest {
        val h = Harness(this, 100, 1)
        h.cache.setResources(PreloadResources(3L * 8192))
        for (index in 1..30) {
            val page = h.pages[index]
            h.cache.updateDocument(h.pages, page.id)
            h.cache.currentReady(entry(page))
        }
        h.cache.updateDocument(h.pages, h.pages[80].id)
        h.cache.currentReady(entry(h.pages[80]))
        advanceUntilIdle()
        assertNotNull(h.cache.ready(h.pages[30]))
        assertNotNull(h.cache.ready(h.pages[81]))
        h.cache.close()
    }

    @Test fun uncachedScrollDestinationResumesPreloadingWhileEditingOwnerStaysBehind() = runTest {
        val h = Harness(this)
        val destination = h.pages[6]
        h.cache.updateDocument(h.pages, destination.id)
        h.cache.setDemand(setOf(destination.id), h.pages.first().id)
        h.cache.foregroundReady(entry(destination))
        advanceUntilIdle()
        assertTrue(h.pages[7] in h.calls)
        h.cache.close()
    }

    @Test fun visiblePagesAndOffscreenEditingOwnerShareOneBudgetAndEvictSpeculationFirst()=runTest {
        val h=Harness(this,300,1)
        h.cache.setResources(PreloadResources(64*1024));advanceUntilIdle()
        val visible=h.pages.subList(100,103)
        h.cache.setDemand(visible.mapTo(hashSetOf()) { it.id },h.pages[0].id)
        h.cache.updateDocument(h.pages,visible[1].id)
        visible.forEach { h.cache.foregroundReady(entry(it)) }
        h.cache.currentReady(entry(visible[1]));advanceUntilIdle()
        assertTrue(h.allowed.containsAll(visible.map { it.id }+h.pages[0].id))
        assertNotNull(h.cache.ready(h.pages[0]))
        assertTrue(h.cache.snapshot.cachedPages<20)
        assertTrue(h.cache.snapshot.retainedBytes<=h.cache.snapshot.budgetBytes)
        h.cache.setResources(PreloadResources(1))
        assertEquals((visible.map { it.id }+h.pages[0].id).toSet(),h.allowed)
        h.cache.setForeground(false)
        assertEquals(1,h.cache.snapshot.cachedPages)
        h.cache.close()
    }
    @Test fun idleStartsProgressiveLoadingAndCanReachMoreThanOneHundredPages() = runTest {
        val h=Harness(this,125,1)
        advanceTimeBy(299);runCurrent();assertTrue(h.calls.isEmpty())
        advanceUntilIdle()
        assertEquals(125,h.cache.snapshot.cachedPages)
        assertEquals(h.pages.drop(1),h.calls)
        assertTrue(h.cache.snapshot.retainedBytes<=h.cache.snapshot.budgetBytes)
        h.cache.close()
    }
    @Test fun writingPausesSpeculationAndCompletedWorkSurvives() = runTest {
        val h=Harness(this,10,100)
        advanceTimeBy(400);runCurrent() // First neighbour finished; second is now in flight.
        val ready=h.cache.snapshot.cachedPages
        h.cache.setBusy(true);runCurrent()
        val calls=h.calls.size
        advanceTimeBy(1000);runCurrent()
        assertEquals(calls,h.calls.size)
        assertEquals(ready,h.cache.snapshot.cachedPages)
        h.cache.setBusy(false);advanceUntilIdle()
        assertEquals(10,h.cache.snapshot.cachedPages)
        h.cache.close()
    }
    @Test fun focusingAnAlreadyPublishedDestinationResumesNeighbourPreparation() = runTest {
        val h=Harness(this,3)
        h.cache.setBusy(true)
        val destination=h.pages[1]
        h.cache.setDemand(setOf(h.pages[0].id,destination.id),destination.id)
        h.cache.beginForegroundLoad()
        h.cache.foregroundReady(entry(destination))
        // In a scroll stack the viewport can report the new focus a frame
        // after both pages have already been published.
        h.cache.updateDocument(h.pages,destination.id)
        h.cache.setBusy(false)
        advanceUntilIdle()
        assertNotNull(h.cache.ready(h.pages[2]))
        h.cache.close()
    }
    @Test fun cancelledSpeculationDoesNotCancelTheVisiblePageWaitingForIt() = runTest {
        val h=Harness(this,3,200)
        advanceTimeBy(350)
        val target=h.calls.single()
        val visible=async { h.cache.awaitInFlight(target) }
        runCurrent()
        assertFalse(visible.isCompleted)
        h.cache.setBusy(true)
        runCurrent()
        assertNull(visible.await())
        h.cache.close()
    }
    @Test fun focusChangeKeepsAVisibleNeighbourAlreadyBeingPrepared() = runTest {
        val h = Harness(this, 5, 100)
        advanceTimeBy(420)
        runCurrent()
        val focus = h.pages[1]
        val neighbour = h.pages[2]
        assertNotNull(h.cache.ready(focus))
        assertEquals(neighbour, h.calls.last())
        h.cache.updateDocument(h.pages, focus.id, setOf(focus.id, neighbour.id), h.pages.first().id)
        val adopted = h.cache.awaitInFlight(neighbour)
        assertSame(neighbour, adopted?.source)
        assertEquals(1, h.calls.count { it.id == neighbour.id })
        h.cache.close()
    }

    @Test fun foregroundNavigationAdoptsTheMatchingInFlightPreparation() = runTest {
        val h=Harness(this,4,100)
        advanceTimeBy(310);runCurrent()
        val target=h.pages[1]
        h.cache.updateDocument(h.pages,target.id);h.cache.beginForegroundLoad()
        val requested=async { h.cache.awaitInFlight(target) }
        h.cache.setBusy(true)
        advanceTimeBy(100);runCurrent()
        val result=checkNotNull(requested.await())
        h.cache.currentReady(result)
        assertEquals(1,h.calls.count { it.id==target.id })
        assertSame(target,result.source)
        h.cache.close()
    }
    @Test fun workAllowanceIsNotResetByEveryWritingPause() = runTest {
        val h=Harness(this,20,20)
        h.cache.setResources(PreloadResources(2L*1024*1024,25.0))
        advanceUntilIdle()
        assertEquals(2,h.calls.size)
        h.cache.setBusy(true);h.cache.setBusy(false);advanceUntilIdle()
        assertEquals(2,h.calls.size)
        assertTrue(h.cache.snapshot.speculativeMillis>=40.0)
        h.cache.close()
    }
    @Test fun recenteringEvictsFarPagesAndPinsTheRequestedPageUnderPressure() = runTest {
        val h=Harness(this,10,1)
        h.cache.setResources(PreloadResources(5L*8192))
        advanceUntilIdle();assertEquals(5,h.cache.snapshot.cachedPages)
        val next=h.pages[2]
        h.cache.updateDocument(h.pages,next.id);h.cache.currentReady(checkNotNull(h.cache.ready(next)))
        advanceUntilIdle()
        assertTrue(h.allowed.containsAll(h.pages.take(5).map { it.id }))
        h.cache.setResources(PreloadResources(1))
        assertEquals(setOf(next.id),h.allowed)
        assertEquals(1,h.cache.snapshot.cachedPages)
        assertNotNull(h.cache.ready(next))
        h.cache.close()
    }
    @Test fun memoryAndBackgroundTransitionsReleaseInactiveResources() = runTest {
        val h=Harness(this,30,1);advanceUntilIdle()
        assertEquals(30,h.cache.snapshot.cachedPages)
        h.cache.setForeground(false);runCurrent()
        assertEquals(1,h.cache.snapshot.cachedPages)
        val calls=h.calls.size;advanceTimeBy(10000);runCurrent();assertEquals(calls,h.calls.size)
        h.cache.setForeground(true);advanceUntilIdle();assertEquals(30,h.cache.snapshot.cachedPages)
        h.cache.close();assertEquals(0,h.cache.snapshot.cachedPages);assertTrue(h.allowed.isEmpty())
    }
    @Test fun powerSavingStopsWorkWithoutDiscardingUsefulReadyPages() = runTest {
        val h=Harness(this,30,1);advanceUntilIdle()
        val calls=h.calls.size
        h.cache.setResources(PreloadResources(2L*1024*1024,speculationAllowed=false))
        advanceTimeBy(10000);runCurrent()
        assertEquals(30,h.cache.snapshot.cachedPages);assertEquals(calls,h.calls.size)
        h.cache.close()
    }
    @Test fun failedPdfTextDoesNotDiscardThePreparedBackgroundOrRetryForever() = runTest {
        val asset=PdfAssetReference("test","asset","0".repeat(64))
        val geometry=PdfPageGeometry(PdfBox(0.0,0.0,100.0,100.0),PdfBox(0.0,0.0,100.0,100.0),0,1.0,100.0,100.0,PdfTransform(1.0,0.0,0.0,-1.0,0.0,100.0))
        val pages=listOf(page(0),page(1).copy(background=PageBackground.Pdf(asset,0,geometry)))
        var texts=0
        val cache=EditorPagePreloader(this,prepare={ p,_ -> delay(1);entry(p) },prepareText={ texts++;throw java.io.IOException("synthetic failure") },nowMillis={ testScheduler.currentTime },windowChanged={})
        cache.setResources(PreloadResources(64L*1024*1024));cache.updateDocument(pages,pages[0].id);cache.currentReady(entry(pages[0]))
        advanceUntilIdle()
        assertEquals(1,texts);assertNotNull(cache.ready(pages[1]));assertEquals(2,cache.snapshot.cachedPages)
        cache.close()
    }
    @Test fun lateUncancellableResultCannotReplaceEditedPage() = runTest {
        val pages=listOf(page(0),page(1));var calls=0
        val cache=EditorPagePreloader(this,prepare={ p,_ ->
            calls++;withContext(NonCancellable) { delay(100) };entry(p)
        },prepareText={ null },nowMillis={ testScheduler.currentTime },windowChanged={})
        cache.setResources(PreloadResources(100000));cache.updateDocument(pages,pages[0].id);cache.currentReady(entry(pages[0]))
        advanceTimeBy(310);runCurrent()
        cache.setBusy(true)
        assertNull("A canceled native job must not be adopted by a foreground request",cache.awaitInFlight(pages[1]))
        val replacement=pages[1].copy(layers=listOf(pages[1].layers.single().copy()))
        cache.updateDocument(listOf(pages[0],replacement),pages[0].id)
        advanceTimeBy(100);runCurrent()
        assertNull(cache.ready(pages[1]));assertNull(cache.ready(replacement))
        cache.setBusy(false);advanceUntilIdle()
        assertNotNull(cache.ready(replacement));assertNull(cache.ready(pages[1]));assertEquals(2,calls)
        cache.close()
    }
    @Test fun editedInactiveSourcesInvalidateRendererResourcesAndCloseRejectsLateUpdates() = runTest {
        val pages=listOf(page(0),page(1))
        val invalidated=mutableSetOf<String>()
        val cache=EditorPagePreloader(this,prepare={ p,_ -> entry(p) },prepareText={ null },
            nowMillis={ testScheduler.currentTime },windowChanged={},sourceChanged={ invalidated+=it })
        cache.setResources(PreloadResources(100000));cache.updateDocument(pages,pages[0].id)
        cache.currentReady(entry(pages[0]));advanceUntilIdle()
        cache.setBusy(true)
        val edited=pages[1].copy(layers=listOf(pages[1].layers.single().copy()))
        cache.updateDocument(listOf(pages[0],edited),pages[0].id)
        assertEquals(setOf(edited.id),invalidated)
        assertNull(cache.ready(edited))
        cache.close();cache.currentReady(entry(pages[0]));cache.setBusy(false)
        cache.updateDocument(pages,pages[0].id);advanceUntilIdle()
        assertEquals(0,cache.snapshot.cachedPages)
    }
}
