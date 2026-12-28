package com.andyvale.notetaking.engine.ink

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import com.andyvale.notetaking.core.document.*
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.*
import org.junit.Assert.*
import org.junit.Test

/** Synthetic notes in the engine test package. Never opens production or imported documents. */
class StrokeResolutionDeviceTest {
    @Test fun newCaptureRetainsFineToleranceAndAllBatchedPressureSamples() {
        val result=AtomicReference<CapturedStroke>();val done=CountDownLatch(1)
        ActivityScenario.launch(InkTestActivity::class.java).use { scenario ->
            val layout=CountDownLatch(1)
            scenario.onActivity { activity ->
                val view=activity.inkView
                if(view.width>0)layout.countDown() else view.addOnLayoutChangeListener { _,_,_,_,_,_,_,_,_ -> layout.countDown() }
            }
            assertTrue(layout.await(5,TimeUnit.SECONDS))
            scenario.onActivity { activity ->
                val view=activity.inkView
                view.setPage(DocumentFactory.blankA4("resolution","page","layer",0).pages.single())
                view.onStrokeCompleted={ result.set(it);done.countDown();true }
                val down=SystemClock.uptimeMillis()-100
                val x=view.width/2f;val y=view.height/2f
                val properties=arrayOf(MotionEvent.PointerProperties().apply { id=0;toolType=MotionEvent.TOOL_TYPE_STYLUS })
                fun coords(dx:Float,p:Float)=arrayOf(MotionEvent.PointerCoords().apply { this.x=x+dx;this.y=y;pressure=p;size=.01f })
                fun event(action:Int,time:Long,dx:Float,p:Float)=MotionEvent.obtain(down,down+time,action,1,properties,coords(dx,p),0,0,1f,1f,0,0,InputDevice.SOURCE_STYLUS,0)
                event(MotionEvent.ACTION_DOWN,0,0f,.2f).let { try { view.dispatchTouchEvent(it) } finally { it.recycle() } }
                event(MotionEvent.ACTION_MOVE,10,10f,.35f).let {
                    try {
                        it.addBatch(down+20,coords(20f,.55f),0)
                        it.addBatch(down+30,coords(30f,.85f),0)
                        view.dispatchTouchEvent(it)
                    } finally { it.recycle() }
                }
                event(MotionEvent.ACTION_UP,40,40f,.9f).let { try { view.dispatchTouchEvent(it) } finally { it.recycle() } }
            }
            assertTrue(done.await(10,TimeUnit.SECONDS))
            val captured=checkNotNull(result.get())
            assertEquals(.01f,captured.brush.epsilonPoints,0f)
            assertEquals("page",captured.pageId)
            for(p in listOf(.2f,.35f,.55f,.85f,.9f))assertTrue("Missing batched pressure $p",captured.samples.any { it.pressure==p })
            assertTrue(captured.samples.zipWithNext().all { (a,b)->a.elapsedTimeMillis<=b.elapsedTimeMillis })
        }
    }

    @Test fun finerGeometryReducesCurveErrorAndKeepsStoredAndExportTolerances() {
        val samples=List(161) { i ->
            val angle=i*2*PI/160
            StrokeSample((5+3*cos(angle)).toFloat(),(5+3*sin(angle)).toFloat(),i*5L,.7f)
        }
        fun source(epsilon:Float)=DocumentElement.InkStroke("curve",InkBrush(InkBrushFamily.PRESSURE_PEN,0xff193c90,.6f,epsilon),samples,0)
        fun contours(epsilon:Float)=prepareInkVectorOutlines(listOf(source(epsilon))).flatMap { it.contours }
        val old=contours(.1f);val fine=contours(.01f);val reference=contours(.001f)
        fun error(candidate:List<List<InkOutlinePoint>>):Double {
            var squared=0.0;var count=0
            for(outline in reference)for(p in outline) {
                var nearest=Double.POSITIVE_INFINITY
                for(c in candidate)for(i in c.indices) {
                    val a=c[i];val b=c[(i+1)%c.size]
                    val dx=(b.x-a.x).toDouble();val dy=(b.y-a.y).toDouble()
                    val length=dx*dx+dy*dy
                    val t=if(length==0.0)0.0 else (((p.x-a.x)*dx+(p.y-a.y)*dy)/length).coerceIn(0.0,1.0)
                    nearest=min(nearest,(p.x-a.x-t*dx).pow(2)+(p.y-a.y-t*dy).pow(2))
                }
                squared+=nearest;count++
            }
            return sqrt(squared/count)
        }
        val oldError=error(old);val fineError=error(fine)
        val oldVertices=old.sumOf { it.size };val fineVertices=fine.sumOf { it.size }
        assertTrue("Expected finer outline: $oldVertices -> $fineVertices",fineVertices>oldVertices)
        assertTrue("Expected reduced RMS curve error: $oldError -> $fineError",fineError<oldError*.6)
        for(epsilon in listOf(.1f,.01f)) {
            val restored=source(epsilon).toSdkStroke().toCapturedStroke()
            assertEquals(epsilon,restored.brush.epsilonPoints,0f)
            assertEquals(samples,restored.samples)
        }
        val directory=File(InstrumentationRegistry.getInstrumentation().targetContext.filesDir,"stroke-resolution").apply { mkdirs() }
        File(directory,"geometry.txt").writeText("oldVertices=$oldVertices\nfineVertices=$fineVertices\noldRmsPoints=$oldError\nfineRmsPoints=$fineError\n")
        // Same physical curve at 60 pixels/point: compare tessellation, not different input samples.
        val bitmap=Bitmap.createBitmap(1800,650,Bitmap.Config.ARGB_8888)
        try {
            val canvas=Canvas(bitmap);canvas.drawColor(Color.WHITE)
            val paint=Paint(Paint.ANTI_ALIAS_FLAG).apply { color=0xff193c90.toInt() }
            for((index,entry) in listOf("Previous: 0.1 pt" to old,"New: 0.01 pt" to fine,"Reference: 0.001 pt" to reference).withIndex()) {
                paint.textSize=24f;canvas.drawText(entry.first,index*600f+30f,40f,paint)
                val save=canvas.save();canvas.translate(index*600f,80f);canvas.scale(60f,60f)
                val path=Path()
                for(outline in entry.second) {
                    path.moveTo(outline.first().x,outline.first().y)
                    outline.drop(1).forEach { path.lineTo(it.x,it.y) };path.close()
                }
                canvas.drawPath(path,paint);canvas.restoreToCount(save)
            }
            File(directory,"comparison.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG,100,it) }
        } finally { bitmap.recycle() }
    }
}
