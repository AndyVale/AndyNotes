package com.andyvale.notetaking.feature.editor

import android.os.SystemClock
import android.view.View
import androidx.test.core.app.ActivityScenario
import com.andyvale.notetaking.core.contracts.ShapeRecognizer
import com.andyvale.notetaking.core.document.*
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class MagicRecognitionDeviceTest {
    private val source=DocumentElement.InkStroke("capture",InkBrush(InkBrushFamily.PRESSURE_PEN,0xff123456,1f,.01f),
        List(30) { StrokeSample(40f+it*4,100f+it%2,it*10L,.5f) },0)
    private val geometry=ShapeGeometry(ShapeKind.LINE,listOf(NativePoint(40f,100f),NativePoint(156f,100f)))
    @Test fun workerPreparedReplacementKeepsCanvasReadyAndEditable() = checkReplacement(StrokeTip.PRESSURE)
    @Test fun fixedWidthMagicPreservesNominalWidth() = checkReplacement(StrokeTip.FIXED)

    @Test fun magicHighlightKeepsTranslucencyAndPressureWidth() = checkReplacement(StrokeTip.PRESSURE_HIGHLIGHTER)

    private fun checkReplacement(tip: StrokeTip) {
        val blank=DocumentFactory.blankA4("doc","page","layer",0)
        val pattern = if (tip.highlights) StrokePattern() else StrokePattern(LineStyle.DOTTED)
        val expectedSource=source.vectorStroke(pattern,tip)
        var document=(blank.applyCommand(DocumentCommand.EditElements("add","page",emptyMap(),emptyMap(),mapOf("layer" to listOf(expectedSource))),1) as CommandResult.Applied).document
        val scope=CoroutineScope(SupervisorJob()+Dispatchers.Main.immediate)
        var worker:MagicRecognitionWorker?=null
        val started=CountDownLatch(1);val release=CountDownLatch(1);val fitted=CountDownLatch(1);var published=false
        ActivityScenario.launch(PreloadTestActivity::class.java).use { scenario ->
            try {
                scenario.onActivity { it.surface.showPage(document.pages.single(),emptySet()) }
                await(scenario) { it.ink.width>0 && it.ink.visibility==View.VISIBLE }
                scenario.onActivity { activity ->
                    worker=MagicRecognitionWorker(scope,ShapeRecognizer {
                        started.countDown();check(release.await(10,TimeUnit.SECONDS));fitted.countDown();geometry
                    }) { page,expected,replacement,prepared ->
                        assertSame(expectedSource,expected)
                        val result=document.applyCommand(DocumentCommand.RecognizeStroke("recognize",page,expected,replacement),2)
                        assertTrue(result is CommandResult.Applied);document=(result as CommandResult.Applied).document
                        activity.surface.ink.stageRecognizedGeometry(listOf(prepared))
                        assertFalse("Worker geometry must be available before command publication",activity.surface.ink.needsPagePreparation(document.pages.single()))
                        activity.surface.showPage(document.pages.single(),emptySet())
                        assertEquals(View.VISIBLE,activity.surface.ink.visibility)
                        published=true
                    }
                    worker!!.setInputActive(true)
                    worker!!.enqueue("page",expectedSource,source,pattern)
                }
                assertTrue(started.await(10,TimeUnit.SECONDS))
                scenario.onActivity { assertFalse(published);assertEquals(View.VISIBLE,it.surface.ink.visibility) }
                release.countDown();assertTrue(fitted.await(10,TimeUnit.SECONDS))
                scenario.onActivity { assertFalse("Recognition must not interrupt live contact",published);worker!!.setInputActive(false) }
                await(scenario) { published }
                scenario.onActivity {
                    val saved=document.pages.single().layers.single().elements.single() as DocumentElement.NativeStroke
                    assertEquals(if (tip == StrokeTip.FIXED) 1f else pressurePenWidth(1f,.5f),saved.baseWidth,.0001f)
                    assertSame(source,saved.recognition!!.original)
                    assertEquals(pattern,saved.pattern)
                    assertEquals(tip.highlights,saved.highlighter)
                    assertEquals(expectedSource.colorArgb,saved.colorArgb)
                    assertEquals("capture",saved.id)
                    assertEquals("page",it.surface.ink.editingPageId)
                }
            } finally { release.countDown();scenario.onActivity { worker?.close();scope.cancel() } }
        }
    }
    @Test fun editingTheSourceInvalidatesAnInFlightResult()=stale(0)
    @Test fun deletingTheSourceInvalidatesAnInFlightResult()=stale(3)
    @Test fun undoThenRedoOfTheSameObjectCannotReviveAnOldJob()=stale(1)
    @Test fun closingTheSessionRejectsLateResults()=stale(2)
    @Test fun uncertainAndFailingRecognitionPreserveFreehand() {
        val scope=CoroutineScope(SupervisorJob()+Dispatchers.Main.immediate)
        ActivityScenario.launch(PreloadTestActivity::class.java).use { scenario ->
            var worker:MagicRecognitionWorker?=null;var published=0;val attempted=CountDownLatch(2)
            try {
                scenario.onActivity {
                    worker=MagicRecognitionWorker(scope,ShapeRecognizer { value ->
                        attempted.countDown();if(value.id=="failure")throw IllegalArgumentException("Synthetic failure") else null
                    }) { _,_,_,_ -> published++ }
                    worker!!.enqueue("page",source,source,StrokePattern())
                    val failure=source.copy(id="failure")
                    worker!!.enqueue("page",failure,failure,StrokePattern())
                }
                assertTrue(attempted.await(10,TimeUnit.SECONDS))
                await(scenario) { worker?.processing==false }
                assertEquals(0,published)
            } finally { scenario.onActivity { worker?.close();scope.cancel() } }
        }
    }
    @Test fun burstQueueIsBoundedAndOverflowKeepsTheCommittedSource() {
        val scope=CoroutineScope(SupervisorJob()+Dispatchers.Main.immediate)
        ActivityScenario.launch(PreloadTestActivity::class.java).use { scenario ->
            var worker:MagicRecognitionWorker?=null
            try {
                scenario.onActivity {
                    worker=MagicRecognitionWorker(scope,ShapeRecognizer { geometry }) { _,_,_,_ -> fail("Busy input must defer publication") }
                    worker!!.setInputActive(true)
                    val accepted=(0 until 100).count { index ->
                        val value=source.copy(id="source-$index")
                        worker!!.enqueue("page",value,value,StrokePattern())
                    }
                    assertTrue("At most eight waiting candidates and one worker",accepted in 8..9)
                    val oversized=source.copy(samples=List(100001) { source.samples.first() })
                    assertFalse(worker!!.enqueue("page",oversized,oversized,StrokePattern()))
                }
            } finally { scenario.onActivity { worker?.close();scope.cancel() } }
        }
    }
    private fun stale(action:Int) {
        val started=CountDownLatch(1);val release=CountDownLatch(1);val finished=CountDownLatch(1)
        val scope=CoroutineScope(SupervisorJob()+Dispatchers.Main.immediate)
        ActivityScenario.launch(PreloadTestActivity::class.java).use { scenario ->
            var worker:MagicRecognitionWorker?=null;var published=0
            try {
                scenario.onActivity {
                    worker=MagicRecognitionWorker(scope,ShapeRecognizer {
                        started.countDown();check(release.await(10,TimeUnit.SECONDS));finished.countDown();geometry
                    }) { _,_,_,_ -> published++ }
                    worker!!.enqueue("page",source,source,StrokePattern())
                }
                assertTrue(started.await(10,TimeUnit.SECONDS))
                scenario.onActivity {
                    when(action) {
                        0 -> worker!!.retain(DocumentFactory.blankA4("doc","page","layer",0).let { doc ->
                            doc.copy(pages=listOf(doc.pages.single().copy(layers=listOf(NoteLayer("layer",listOf(source.copy(brush=source.brush.copy(sizePoints=3f))))))))
                        })
                        1 -> {
                            worker!!.invalidate()
                            worker!!.retain(DocumentFactory.blankA4("doc","page","layer",0).let { doc ->
                                doc.copy(pages=listOf(doc.pages.single().copy(layers=listOf(NoteLayer("layer",listOf(source))))))
                            })
                        }
                        3 -> worker!!.retain(DocumentFactory.blankA4("doc","page","layer",0))
                        else -> worker!!.close()
                    }
                }
                release.countDown();assertTrue(finished.await(10,TimeUnit.SECONDS))
                await(scenario) { worker?.processing==false }
                scenario.onActivity { assertEquals(0,published) }
            } finally { release.countDown();scenario.onActivity { worker?.close();scope.cancel() } }
        }
    }
    private fun await(scenario:ActivityScenario<PreloadTestActivity>,predicate:(PdfEditorSurface)->Boolean) {
        val deadline=SystemClock.elapsedRealtime()+15000
        while(SystemClock.elapsedRealtime()<deadline) {
            var done=false;scenario.onActivity { done=predicate(it.surface) };if(done)return
            SystemClock.sleep(25)
        }
        fail("Magic recognition condition timed out")
    }
}
