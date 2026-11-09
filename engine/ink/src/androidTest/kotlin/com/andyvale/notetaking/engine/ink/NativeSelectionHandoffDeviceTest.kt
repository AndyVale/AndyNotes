package com.andyvale.notetaking.engine.ink

import android.graphics.RectF
import androidx.test.core.app.ApplicationProvider
import com.andyvale.notetaking.core.document.*
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Test

class NativeSelectionHandoffDeviceTest {
    private val source=DocumentElement.NativeStroke("native",listOf(NativePoint(100f,100f),NativePoint(200f,130f),NativePoint(300f,100f)),3f,listOf(2f,7f),0x7fffff00,true)
    private fun edit(operation:(LassoWorker,(SelectionEdit)->Unit,()->Unit)->Unit):SelectionEdit {
        val worker=LassoWorker(ApplicationProvider.getApplicationContext())
        try {
            val done=CountDownLatch(1);var result:SelectionEdit?=null;var failed=false
            operation(worker,{ result=it;done.countDown() },{ failed=true;done.countDown() })
            assertTrue(done.await(10,TimeUnit.SECONDS));assertFalse(failed)
            return checkNotNull(result)
        } finally { worker.close() }
    }
    @Test fun transformedOutlineIsPreparedOnceWithoutMutatingTheDisplayedGeometry() {
        val original=NativeStrokeGeometry.prepare(source);val originalBounds=RectF(original.bounds)
        val transform=StrokeTransform(scale=1.5f,dx=20f,dy=30f)
        val result=edit { worker,complete,failed -> worker.transform("page",listOf(SelectionStroke(source,native=original)),transform,complete,failed) }
        val moved=result.replacements.getValue(source.id) as DocumentElement.NativeStroke
        val ready=result.nativeStrokes.getValue(source.id)
        assertSame(moved,ready.source)
        assertEquals(source.segmentWidths.map { it*1.5f },moved.segmentWidths)
        assertEquals(source.colorArgb,moved.colorArgb);assertTrue(moved.highlighter)
        assertEquals(originalBounds,original.bounds)
        assertNotSame(original.path,ready.path)
        val rebuilt=NativeStrokeGeometry.prepare(moved).bounds
        assertEquals(rebuilt.left,ready.bounds.left,.01f);assertEquals(rebuilt.top,ready.bounds.top,.01f)
        assertEquals(rebuilt.right,ready.bounds.right,.01f);assertEquals(rebuilt.bottom,ready.bounds.bottom,.01f)
    }
    @Test fun recolorAndInsertionCarryGeometryForTheirExactPublishedSources() {
        val original=NativeStrokeGeometry.prepare(source)
        val colored=edit { worker,complete,failed -> worker.recolor("page",listOf(SelectionStroke(source,native=original)),0xffabcdef.toInt(),complete,failed) }
        val replacement=colored.replacements.getValue(source.id) as DocumentElement.NativeStroke
        assertEquals(0x7fabcdefL,replacement.colorArgb)
        assertSame(replacement,colored.nativeStrokes.getValue(source.id).source)
        assertSame(original.path,colored.nativeStrokes.getValue(source.id).path)
        val copy=source.copy(id="copy")
        val inserted=edit { worker,complete,failed -> worker.insert("page",emptyMap(),mapOf("layer" to listOf(copy)),15f,20f,complete,failed) }
        val added=inserted.insertions.getValue("layer").single() as DocumentElement.NativeStroke
        assertSame(added,inserted.nativeStrokes.getValue(added.id).source)
        assertEquals(copy.segmentWidths,added.segmentWidths)
        assertEquals(copy.points.first().x+15,added.points.first().x,0f)
    }
    @Test fun failedNativePreparationReportsFailureAndAllowsTheNextEdit() {
        val fail=java.util.concurrent.atomic.AtomicBoolean(true)
        val worker=LassoWorker(ApplicationProvider.getApplicationContext(),prepareNative={
            if(fail.get())throw OutOfMemoryError("Synthetic allocation failure")
            NativeStrokeGeometry.prepare(it)
        })
        try {
            val geometry=NativeStrokeGeometry.prepare(source)
            val selected=listOf(SelectionStroke(source,native=geometry))
            val first=CountDownLatch(1);var unexpected=false
            worker.transform("page",selected,StrokeTransform(dx=10f),{unexpected=true;first.countDown()},{first.countDown()})
            assertTrue(first.await(10,TimeUnit.SECONDS));assertFalse(unexpected)
            fail.set(false)
            val next=CountDownLatch(1);var accepted=false
            worker.transform("page",selected,StrokeTransform(dx=10f),{accepted=true;next.countDown()},{next.countDown()})
            assertTrue(next.await(10,TimeUnit.SECONDS));assertTrue(accepted)
            assertSame(source,geometry.source)
        } finally { worker.close() }
    }
}
