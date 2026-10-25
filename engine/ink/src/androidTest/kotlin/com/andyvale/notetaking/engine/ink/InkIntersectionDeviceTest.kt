package com.andyvale.notetaking.engine.ink

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import androidx.ink.rendering.android.canvas.CanvasStrokeRenderer
import androidx.test.platform.app.InstrumentationRegistry
import com.andyvale.notetaking.core.document.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** Interior pixels at intersections must agree, not just a broad silhouette tolerance. */
class InkIntersectionDeviceTest {
    @Test fun separateStrokeCrossingsKeepLayerOrderAndTranslucentAppearance():Unit = runBlocking {
        val instrumentation=InstrumentationRegistry.getInstrumentation()
        for(alpha in listOf(255,128)) {
            val blue=InkBrush(InkBrushFamily.PRESSURE_PEN,0xff193c90,20f,.1f)
            val red=blue.copy(colorArgb=(alpha.toLong() shl 24) or 0x00cc2200)
            val sources=listOf(
                DocumentElement.InkStroke("bottom",blue,listOf(StrokeSample(30f,110f,0,.8f),StrokeSample(190f,110f,100,.8f)),0),
                DocumentElement.InkStroke("top",red,listOf(StrokeSample(110f,30f,0,.8f),StrokeSample(110f,190f,100,.8f)),1),
            )
            val blank=DocumentFactory.blankA4("fixture","page","layer",0).pages.single()
            val prepared=prepareInkPage(blank.copy(layers=sources.map { NoteLayer(it.id,listOf(it)) }))
            val reference=Bitmap.createBitmap(440,440,Bitmap.Config.ARGB_8888)
            val actual=Bitmap.createBitmap(440,440,Bitmap.Config.ARGB_8888)
            instrumentation.runOnMainSync {
                val transform=Matrix().apply { setScale(2f,2f) }
                val sdkCanvas=Canvas(reference).apply { drawColor(Color.WHITE);concat(transform) }
                val pathCanvas=Canvas(actual).apply { drawColor(Color.WHITE);concat(transform) }
                val renderer=CanvasStrokeRenderer.create()
                sources.forEach { source ->
                    val sdk=prepared.strokes.getValue(source.id).second
                    renderer.draw(sdkCanvas,sdk,transform)
                    val path=prepared.outlines[source.id]
                    if(path==null)renderer.draw(pathCanvas,sdk,transform)
                    else pathCanvas.drawPath(path,Paint(Paint.ANTI_ALIAS_FLAG).apply { color=source.brush.colorArgb.toInt() })
                }
            }
            try {
                val expected=reference.getPixel(220,220);val observed=actual.getPixel(220,220)
                assertTrue("Crossings must remain ink, not white",Color.green(observed)<150)
                for(channel in listOf(Color::red,Color::green,Color::blue))assertTrue(kotlin.math.abs(channel(expected)-channel(observed))<=1)
                if(alpha==128)assertFalse(prepared.outlines.containsKey("top"))
            } finally { reference.recycle();actual.recycle() }
        }
    }

    @Test fun selfCrossingsAndRetracedLettersRetainSdkFilledInteriors() = runBlocking {
        val brush=InkBrush(InkBrushFamily.PRESSURE_PEN,0xff193c90,20f,.1f)
        fun stroke(id:String,points:List<Pair<Float,Float>>) = DocumentElement.InkStroke(id,brush,
            points.mapIndexed { i,p -> StrokeSample(p.first,p.second,i*8L,.8f) },0)
        val cases=listOf(
            stroke("figure-eight",List(161) { i -> val t=i*2*PI/160; (110+70*sin(t)).toFloat() to (110+65*sin(2*t)).toFloat() }),
            stroke("e",listOf(180f to 110f,40f to 110f)+List(101) { i ->
                val t=PI+i*1.8*PI/100;(110+70*cos(t)).toFloat() to (110+65*sin(t)).toFloat()
            }),
            stroke("closed-loop",List(161) { i -> val t=i*2*PI/160;(110+65*cos(t)).toFloat() to (110+65*sin(t)).toFloat() }),
            stroke("retraced",listOf(30f to 110f,190f to 110f,30f to 110f,190f to 110f)),
        )
        for(source in cases) {
            val blank=DocumentFactory.blankA4("fixture","page","layer",0).pages.single()
            val page=blank.copy(layers=listOf(NoteLayer("layer",listOf(source))))
            val prepared=prepareInkPage(page)
            val sdk=prepared.strokes.getValue(source.id).second
            val outline=checkNotNull(prepared.outlines[source.id])
            val reference=Bitmap.createBitmap(440,440,Bitmap.Config.ARGB_8888)
            val actual=Bitmap.createBitmap(440,440,Bitmap.Config.ARGB_8888)
            InstrumentationRegistry.getInstrumentation().runOnMainSync {
                val transform=Matrix().apply { setScale(2f,2f) }
                Canvas(reference).apply { drawColor(Color.WHITE);concat(transform) }.let { CanvasStrokeRenderer.create().draw(it,sdk,transform) }
                Canvas(actual).apply { drawColor(Color.WHITE);concat(transform);drawPath(outline,Paint(Paint.ANTI_ALIAS_FLAG).apply { color=source.brush.colorArgb.toInt() }) }
            }
            try {
                val context=InstrumentationRegistry.getInstrumentation().targetContext
                for((name,bitmap) in listOf("sdk" to reference,"outline" to actual)) File(context.filesDir,"intersection-${source.id}-$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG,100,it) }
                fun blue(bitmap:Bitmap,x:Int,y:Int):Boolean {
                    val c=bitmap.getPixel(x,y);return Color.red(c)<60 && Color.green(c)<100 && Color.blue(c)>100
                }
                var interior=0;var gaps=0
                for(y in 2 until 438)for(x in 2 until 438) {
                    if(blue(reference,x,y) && (-1..1).all { dy -> (-1..1).all { dx -> blue(reference,x+dx,y+dy) } }) {
                        interior++;if(!blue(actual,x,y))gaps++
                    }
                }
                if(source.id=="closed-loop") {
                    assertTrue("A genuine enclosed counter stays empty in the reference",Color.red(reference.getPixel(220,220))>245)
                    assertTrue("Fixing crossings must not fill genuine enclosed counters",Color.red(actual.getPixel(220,220))>245)
                }
                assertTrue("${source.id} must have a substantial filled interior",interior>100)
                assertEquals("${source.id}: white gaps inside SDK ink",0,gaps)
            } finally { reference.recycle();actual.recycle() }
        }
    }
}
