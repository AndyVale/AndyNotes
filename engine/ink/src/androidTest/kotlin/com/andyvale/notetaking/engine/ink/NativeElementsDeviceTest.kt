package com.andyvale.notetaking.engine.ink

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import androidx.test.core.app.ApplicationProvider
import com.andyvale.notetaking.core.document.*
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Test

/** Synthetic native geometry only; no production repository, notes or drafts are opened. */
class NativeElementsDeviceTest {
    private val context=ApplicationProvider.getApplicationContext<android.content.Context>()
    private fun stroke()=DocumentElement.NativeStroke("native",listOf(NativePoint(100f,100f),NativePoint(300f,100f)),20f,emptyList(),0xff193c90L,false)
    @Test fun nativeGeometryParticipatesInInclusiveExclusiveLassoAndWorkerTransforms() {
        val source=stroke();val geometry=NativeStrokeGeometry.prepare(source)
        val worker=LassoWorker(context)
        try {
            val entries=listOf(SelectionStroke(source,native=geometry))
            fun select(vertices:List<LassoPoint>,inclusion:LassoInclusion):Set<String> {
                val finished=CountDownLatch(1);var selected:Set<String>?=null;var failed=false
                worker.select(entries,vertices,inclusion,false,{ selected=it;finished.countDown() },{failed=true;finished.countDown()})
                assertTrue(finished.await(10,TimeUnit.SECONDS));assertFalse(failed);return checkNotNull(selected)
            }
            val half=listOf(LassoPoint(80f,80f),LassoPoint(210f,80f),LassoPoint(210f,120f),LassoPoint(80f,120f))
            val all=listOf(LassoPoint(80f,80f),LassoPoint(320f,80f),LassoPoint(320f,120f),LassoPoint(80f,120f))
            assertEquals(setOf(source.id),select(half,LassoInclusion.INCLUSIVE))
            assertTrue(select(half,LassoInclusion.EXCLUSIVE).isEmpty())
            assertEquals(setOf(source.id),select(all,LassoInclusion.EXCLUSIVE))
            val completed=CountDownLatch(1);var edit:SelectionEdit?=null
            worker.transform("page",entries,StrokeTransform(scale=2f,dx=5f),{edit=it;completed.countDown()},{completed.countDown()})
            assertTrue(completed.await(10,TimeUnit.SECONDS))
            val moved=checkNotNull(edit).replacements.getValue(source.id) as DocumentElement.NativeStroke
            assertEquals(40f,moved.baseWidth,0f);assertEquals(NativePoint(205f,200f),moved.points.first())
        } finally { worker.close() }
    }
    @Test fun nativeHighlighterSelfOverlapIsPaintedOnceAndCrossOverlapMultiplies() {
        val first=DocumentElement.NativeStroke("yellow",listOf(NativePoint(20f,100f),NativePoint(180f,100f),NativePoint(20f,100f)),24f,emptyList(),0x7fffff00L,true)
        val second=DocumentElement.NativeStroke("cyan",listOf(NativePoint(100f,20f),NativePoint(100f,180f)),24f,emptyList(),0x7f00aaffL,true)
        val bitmap=Bitmap.createBitmap(200,200,Bitmap.Config.ARGB_8888)
        try {
            bitmap.eraseColor(Color.WHITE);val canvas=Canvas(bitmap)
            NativeStrokeGeometry.prepare(first).draw(canvas)
            val self=bitmap.getPixel(50,100)
            assertEquals(255,Color.red(self));assertEquals(255,Color.green(self));assertTrue(kotlin.math.abs(Color.blue(self)-128)<=1)
            NativeStrokeGeometry.prepare(second).draw(canvas)
            val cross=bitmap.getPixel(100,100)
            assertTrue(kotlin.math.abs(Color.red(cross)-128)<=1)
            assertTrue(kotlin.math.abs(Color.green(cross)-213)<=1)
            assertTrue(kotlin.math.abs(Color.blue(cross)-128)<=1)
        } finally { bitmap.recycle() }
    }
}
