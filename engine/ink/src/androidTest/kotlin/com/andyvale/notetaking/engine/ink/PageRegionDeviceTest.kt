package com.andyvale.notetaking.engine.ink

import android.graphics.RectF
import com.andyvale.notetaking.core.document.*
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Test

class PageRegionDeviceTest {
    @Test fun queriesPreservePageOrderAndIncludeEdgeContacts() {
        val boxes=List(500) { i ->
            val x=(i*71%100).toFloat()-20
            val y=(i*37%75).toFloat()
            RectF(x,y,x+i%9,y+i%5)
        }
        val index=PageRegionIndex(boxes.indices.toList()) { boxes[it] }
        for(i in 0..100) {
            val area=RectF(i-5f,i/2f,i+3f,i/2f+1)
            assertEquals(boxes.indices.filter {
                val b=boxes[it]
                b.left<=area.right && b.top<=area.bottom && b.right>=area.left && b.bottom>=area.top
            },index.query(area))
        }
    }

    @Test fun sweepAtWideSegmentEdgeStillFindsItsSource() {
        val source=DocumentElement.NativeStroke("wide",listOf(NativePoint(10f,40f),NativePoint(90f,40f)),
            1f,listOf(20f),0xff000000,false)
        val index=PageRegionIndex(listOf(source)) { it.eraserBounds() }
        assertEquals(listOf(source),index.query(RectF(20f,50f,30f,52f)))
        assertTrue(index.query(RectF(20f,51f,30f,52f)).isEmpty())
    }

    @Test fun indexedNativeCutsMatchFullScanForBothErasers() {
        val sources=List(1000) { i ->
            val x=10f+i%25*22f
            val y=12f+i/25*18f
            DocumentElement.NativeStroke("s$i",listOf(NativePoint(x,y),NativePoint(x+16,y)),
                1f,listOf(if(i%3==0) 10f else 2f),0xff000000,false)
        }
        val page=DocumentFactory.blankA4("test","p","l",0).pages.single()
            .copy(layers=listOf(NoteLayer("l",sources)))
        val sweeps=listOf(EraserSweep(239f,236f,172f,133f),EraserSweep(183f,133f,183f,250f))
        val worker=EraserWorker()
        try {
            for(regular in listOf(true,false)) {
                val expected=mutableMapOf<String,List<DocumentElement.NativeStroke>>()
                for(sweep in sweeps)for(source in sources) {
                    val before=expected[source.id] ?: listOf(source)
                    val after=before.flatMap { it.eraseNativePart(sweep.x,sweep.y,sweep.endX,sweep.endY,2f) }
                    if(before!=after)expected[source.id]=if(regular)after else emptyList()
                }
                assertTrue(expected.size in 1..50)
                val done=CountDownLatch(1)
                var result:EraserPreview?=null
                worker.begin(page,regular,2f,{}) { result=it;done.countDown() }.apply {
                    add(sweeps)
                    finish()
                }
                assertTrue(done.await(10,TimeUnit.SECONDS))
                assertEquals(expected,checkNotNull(result).nativeReplacements)
            }
        } finally { worker.close() }
    }
}
