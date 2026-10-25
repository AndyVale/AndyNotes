package com.andyvale.notetaking.engine.ink

import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import com.andyvale.notetaking.core.document.*
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

/** Populated pages, same real window; elapsed time includes preparation through frame commit. */
class PageSwitchPerformanceTest {
    @Test fun densePageReturnIncludesFirstDisplayedFrame() {
        val instrumentation=InstrumentationRegistry.getInstrumentation()
        val output=File(instrumentation.targetContext.filesDir,"page-switch-measurements.jsonl")
        output.writeText("")
        fun page(id:String,count:Int):NotePage {
            val blank=DocumentFactory.blankA4("switch",id,"layer-$id",0).pages.single()
            return blank.copy(layers=listOf(NoteLayer("layer-$id",List(count) { i ->
                DocumentElement.InkStroke("$id-stroke-$i",InkBrush(InkBrushFamily.PRESSURE_PEN,0xff123456,1.5f,0.1f),
                    List(67) { j -> StrokeSample(15f+i%35*16f+j*.12f,20f+i/35*12f+j%3*.1f,j.toLong(),.5f) },i.toLong())
            })))
        }
        val dense=page("dense",1500);val small=page("small",50)
        ActivityScenario.launch(InkTestActivity::class.java).use { scenario ->
            instrumentation.waitForIdleSync()
            scenario.onActivity { it.inkView.setPageCacheWindow(setOf(dense.id,small.id)) }
            listOf(dense,small,dense,small,dense).forEachIndexed { index,page ->
                val start=System.nanoTime()
                var reuse:PreparedInkPage?=null;var needs=false
                scenario.onActivity { activity -> needs=activity.inkView.needsPagePreparation(page);reuse=activity.inkView.preparationSnapshot(page) }
                if(index>=2)assertFalse("Returning to a retained page must reuse geometry",needs)
                val prepared=if(needs)runBlocking { prepareInkPage(page,reuse) } else null
                val ready=CountDownLatch(1)
                scenario.onActivity { activity ->
                    if(prepared!=null)activity.inkView.publishPreparedPage(page,prepared,emptySet()) else activity.inkView.setPage(page)
                    activity.inkView.viewTreeObserver.registerFrameCommitCallback { ready.countDown() }
                    activity.inkView.invalidate()
                }
                assertTrue("Page frame must commit",ready.await(30,TimeUnit.SECONDS))
                val record="{\"switch\":$index,\"strokes\":"+page.layers.single().elements.size+",\"prepared\":$needs,\"frameMillis\":"+(System.nanoTime()-start)/1000000.0+"}"
                output.appendText(record+"\n")
                // Release test APKs disallow run-as; export synthetic timing only via the runner.
                instrumentation.sendStatus(2,android.os.Bundle().apply { putString("pageSwitchMetrics",record) })
            }
        }
    }
}
