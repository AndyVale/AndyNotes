package com.andyvale.notetaking.engine.ink

import android.os.Trace
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import com.andyvale.notetaking.core.document.*
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

/** Synthetic cold-page comparison; timings are observations, never portable test thresholds. */
class PageLoadPerformanceTest {
    @Test fun bulkGeometryMovesOffMainBeforePagePublication() {
        val instrumentation=InstrumentationRegistry.getInstrumentation()
        val output=File(instrumentation.targetContext.filesDir,"page-load-measurements.jsonl")
        output.delete()
        for(prepared in listOf(false,true,false,true)) {
            val blank=DocumentFactory.blankA4("load","page","layer",0).pages.single()
            val strokes=List(1500) { i -> DocumentElement.InkStroke("stroke-$i",InkBrush(InkBrushFamily.PRESSURE_PEN,0xff123456,1.5f,0.1f),
                List(67) { j -> StrokeSample(15f+i%35*16f+j*.12f,20f+i/35*12f+(j%3)*.1f,j.toLong(),.5f) },i.toLong()) }
            val page=blank.copy(layers=listOf(NoteLayer("layer",strokes)))
            val start=System.nanoTime()
            val meshes=if(prepared)runBlocking { prepareInkPage(page) } else null
            val ready=CountDownLatch(1);var mainMillis=0.0
            ActivityScenario.launch(InkTestActivity::class.java).use { scenario ->
                instrumentation.waitForIdleSync()
                scenario.onActivity { activity ->
                    Trace.beginSection(if(prepared) "Ink.loadPreparedMain" else "Ink.loadSynchronousMain")
                    val before=System.nanoTime()
                    if(meshes==null)activity.inkView.setPage(page) else activity.inkView.publishPreparedPage(page,meshes,emptySet())
                    mainMillis=(System.nanoTime()-before)/1000000.0
                    Trace.endSection()
                    activity.inkView.viewTreeObserver.registerFrameCommitCallback { ready.countDown() }
                    activity.inkView.invalidate()
                }
                assertTrue("Prepared page frame must commit",ready.await(30,TimeUnit.SECONDS))
                output.appendText("{\"prepared\":$prepared,\"mainPublishMillis\":$mainMillis,\"firstFrameWallMillis\":"+(System.nanoTime()-start)/1000000.0+"}\n")
            }
        }
    }
}
