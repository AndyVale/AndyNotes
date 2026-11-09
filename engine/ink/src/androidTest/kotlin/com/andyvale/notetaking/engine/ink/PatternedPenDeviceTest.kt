package com.andyvale.notetaking.engine.ink

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import androidx.core.view.doOnLayout
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.andyvale.notetaking.core.document.*
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class PatternedPenDeviceTest {
    private val context=ApplicationProvider.getApplicationContext<android.content.Context>()
    @Test fun preparedPatternHasRealGapsAndLassoDoesNotSelectThroughThem() {
        val source=DocumentElement.NativeStroke("pen",listOf(NativePoint(0f,10f),NativePoint(30f,10f)),0.5f,emptyList(),0xff000000,false,StrokePattern(LineStyle.DASHED))
        val geometry=NativeStrokeGeometry.prepare(source)
        val bitmap=Bitmap.createBitmap(300,200,Bitmap.Config.ARGB_8888)
        try {
            bitmap.eraseColor(Color.WHITE);val canvas=Canvas(bitmap);canvas.scale(10f,10f);geometry.draw(canvas)
            assertEquals(Color.BLACK,bitmap.getPixel(30,100))
            assertEquals(Color.WHITE,bitmap.getPixel(75,100))
            val worker=LassoWorker(context)
            try {
                val done=CountDownLatch(1);var selected:Set<String>?=null
                worker.select(listOf(SelectionStroke(source,native=geometry)),
                    listOf(LassoPoint(7f,9f),LassoPoint(8f,9f),LassoPoint(8f,11f),LassoPoint(7f,11f)),
                    LassoInclusion.INCLUSIVE,false,{selected=it;done.countDown()},{done.countDown()})
                assertTrue(done.await(10,TimeUnit.SECONDS));assertEquals(emptySet<String>(),selected)
            } finally { worker.close() }
        } finally { bitmap.recycle() }
    }
    @Test fun nativeEraserWorkerHonorsGapsAndPreservesPhaseOnCuts() {
        val source=DocumentElement.NativeStroke("pen",listOf(NativePoint(0f,10f),NativePoint(30f,10f)),0.5f,emptyList(),0xff000000,false,StrokePattern(LineStyle.DASHED))
        val page=DocumentFactory.blankA4("doc","page","layer",0).pages.single().copy(layers=listOf(NoteLayer("layer",listOf(source))))
        fun erase(regular:Boolean,x:Float):EraserPreview {
            val worker=EraserWorker()
            try {
                val done=CountDownLatch(1);var result:EraserPreview?=null
                val gesture=worker.begin(page,regular,0.1f,{}, { result=it;done.countDown() })
                gesture.add(listOf(EraserSweep(x,10f,x,10f)));gesture.finish()
                assertTrue(done.await(10,TimeUnit.SECONDS));return checkNotNull(result)
            } finally { worker.close() }
        }
        assertTrue(erase(false,7.5f).nativeReplacements.isEmpty())
        assertTrue(erase(false,2f).nativeReplacements.getValue(source.id).isEmpty())
        val pieces=erase(true,2f).nativeReplacements.getValue(source.id)
        assertEquals(2,pieces.size)
        assertEquals(2.35f,pieces[1].pattern.phasePoints,0.0001f)
        assertEquals(6f,pieces[1].visibleMarks().first().points.last().x,0.0001f)
    }
    @Test fun aPatternedTapHasVisibleRoundGeometry() {
        val source=DocumentElement.InkStroke("tap",InkBrush(InkBrushFamily.PRESSURE_PEN,0xff000000,2f,0.01f),listOf(StrokeSample(10f,10f,0,1f)),0)
        val geometry=NativeStrokeGeometry.prepare(source.patterned(StrokePattern(LineStyle.DOTTED)))
        val image=Bitmap.createBitmap(30,30,Bitmap.Config.ARGB_8888)
        try { image.eraseColor(Color.WHITE);geometry.draw(Canvas(image));assertEquals(Color.BLACK,image.getPixel(10,10)) }
        finally { image.recycle() }
    }
    @Test fun liveCaptureFreezesStyleAndPreservesPressureAndHistoricalSamples() {
        ActivityScenario.launch(InkTestActivity::class.java).use { scenario ->
            awaitInkSurfaceLayout(scenario)
            scenario.onActivity { activity ->
                val view=activity.inkView
                view.setPage(DocumentFactory.blankA4("doc","page","layer",0).pages.single())
                view.lineStyle=LineStyle.DASHED
                var capture:CapturedStroke?=null
                view.onStrokeCompleted={capture=it;false}
                val now=SystemClock.uptimeMillis();val x=view.width/3f;val y=view.height/2f
                send(view,MotionEvent.ACTION_DOWN,now,now,x,y,0.1f)
                view.lineStyle=LineStyle.DOTTED
                send(view,MotionEvent.ACTION_MOVE,now,now+20,x+100,y,1f,withHistoricalSample=true)
                send(view,MotionEvent.ACTION_UP,now,now+40,x+200,y,0.3f)
                val result=checkNotNull(capture)
                assertEquals(LineStyle.DASHED,result.pattern.style)
                assertEquals("page",result.pageId)
                assertEquals(listOf(0.1f,1f,0.8f,0.3f),result.samples.map { it.pressure })
                assertEquals(listOf(0L,20L,25L,40L),result.samples.map { it.elapsedTimeMillis })
            }
        }
    }
    @Test fun canceledPatternedInputDoesNotCommit() {
        ActivityScenario.launch(InkTestActivity::class.java).use { scenario ->
            awaitInkSurfaceLayout(scenario)
            scenario.onActivity { activity ->
                val view=activity.inkView;view.setPage(DocumentFactory.blankA4("doc","page","layer",0).pages.single());view.lineStyle=LineStyle.DOTTED
                var commits=0;view.onStrokeCompleted={commits++;true}
                val now=SystemClock.uptimeMillis();val x=view.width/2f;val y=view.height/2f
                send(view,MotionEvent.ACTION_DOWN,now,now,x,y,0.5f)
                send(view,MotionEvent.ACTION_CANCEL,now,now+20,x+30,y,0.5f)
                assertEquals(0,commits)
            }
        }
    }
    private fun awaitInkSurfaceLayout(scenario:ActivityScenario<InkTestActivity>) {
        val ready=CountDownLatch(1)
        scenario.onActivity { activity -> activity.inkView.doOnLayout { ready.countDown() } }
        assertTrue(ready.await(10,TimeUnit.SECONDS))
    }
    private fun send(view:InkEditorView,action:Int,down:Long,time:Long,x:Float,y:Float,pressure:Float,withHistoricalSample:Boolean=false) {
        val properties=MotionEvent.PointerProperties().apply { id=1;toolType=MotionEvent.TOOL_TYPE_STYLUS }
        val coords=MotionEvent.PointerCoords().apply { this.x=x;this.y=y;this.pressure=pressure;size=0.01f }
        val event=MotionEvent.obtain(down,time,action,1,arrayOf(properties),arrayOf(coords),0,0,1f,1f,0,0,InputDevice.SOURCE_STYLUS,0)
        if(withHistoricalSample)event.addBatch(time+5,arrayOf(MotionEvent.PointerCoords().apply {
            this.x=x+50f;this.y=y;this.pressure=0.8f;size=0.01f
        }),0)
        try { view.dispatchTouchEvent(event) } finally { event.recycle() }
    }
}
