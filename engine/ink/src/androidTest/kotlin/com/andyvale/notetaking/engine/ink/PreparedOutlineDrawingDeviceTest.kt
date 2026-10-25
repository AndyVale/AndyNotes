package com.andyvale.notetaking.engine.ink

import android.graphics.Bitmap
import android.graphics.Color
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import com.andyvale.notetaking.core.document.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class PreparedOutlineDrawingDeviceTest {
    @Test fun preparedPressureOutlinesMatchSdkHardwareDrawingIncludingDotsAndCrossings() {
        val blank=DocumentFactory.blankA4("drawing","page","layer",0).pages.single()
        val brush=InkBrush(InkBrushFamily.PRESSURE_PEN,0xff193c90,8f,.1f)
        val strokes=(0..7).map { i ->
            val samples=if(i==0)listOf(StrokeSample(100f,80f,0,.7f),StrokeSample(100f,80f,30,.7f)) else List(60) { j ->
                StrokeSample(80f+j*5f,100f+i*55f+kotlin.math.sin(j*.3f)*20f,j*8L,.1f+j/70f)
            }
            DocumentElement.InkStroke("stroke-$i",brush.copy(colorArgb=if(i==7)0x80193c90 else brush.colorArgb),samples,i.toLong())
        } + DocumentElement.InkStroke("crossing",brush.copy(sizePoints=20f),List(161) { i ->
            val t=i*2*kotlin.math.PI/160
            StrokeSample((175+75*kotlin.math.sin(t)).toFloat(),(650+60*kotlin.math.sin(2*t)).toFloat(),i*8L,.8f)
        },9)
        val page=blank.copy(layers=listOf(NoteLayer("layer",strokes)))
        val copied=page.copy(layers=listOf(NoteLayer("layer",strokes.map { it.copy() })))
        val prepared=runBlocking { prepareInkPage(copied) }
        val instrumentation=InstrumentationRegistry.getInstrumentation()
        ActivityScenario.launch(InkTestActivity::class.java).use { scenario ->
            instrumentation.waitForIdleSync()
            fun capture(preparedVersion:Boolean):Bitmap {
                val frame=CountDownLatch(1)
                var left=0;var top=0;var width=0;var height=0
                scenario.onActivity { activity ->
                    val view=activity.inkView
                    if(preparedVersion)view.publishPreparedPage(copied,prepared,emptySet()) else view.setPage(page)
                    val location=IntArray(2);view.getLocationOnScreen(location)
                    left=location[0];top=location[1];width=view.width;height=view.height
                    view.viewTreeObserver.registerFrameCommitCallback { view.postOnAnimation { view.postOnAnimation { frame.countDown() } } };view.invalidate()
                }
                assertTrue(frame.await(10,TimeUnit.SECONDS))
                val screen=checkNotNull(instrumentation.uiAutomation.takeScreenshot())
                return try { Bitmap.createBitmap(screen,left,top,width,height).copy(Bitmap.Config.ARGB_8888,false) } finally { screen.recycle() }
            }
            val sdk=capture(false);val outline=capture(true)
            try {
                val directory=instrumentation.targetContext.filesDir
                java.io.File(directory,"sdk-drawing.png").outputStream().use { sdk.compress(Bitmap.CompressFormat.PNG,100,it) }
                java.io.File(directory,"outline-drawing.png").outputStream().use { outline.compress(Bitmap.CompressFormat.PNG,100,it) }
                fun ink(bitmap:Bitmap,x:Int,y:Int):Boolean {
                    val c=bitmap.getPixel(x,y)
                    return Color.blue(c)>Color.red(c)+20 && Color.blue(c)>Color.green(c)+20
                }
                var inkPixels=0;var unmatched=0
                for(y in 2 until sdk.height-2) for(x in 2 until sdk.width-2) {
                    val a=ink(sdk,x,y);val b=ink(outline,x,y)
                    if(a || b)inkPixels++
                    if(a!=b) {
                        val other=if(a)outline else sdk
                        var found=false
                        for(dy in -2..2)for(dx in -2..2)if(ink(other,x+dx,y+dy))found=true
                        if(!found)unmatched++
                    }
                }
                assertTrue("Must compare populated ink",inkPixels>1000)
                assertTrue("Ink support must agree within antialias edge tolerance: $unmatched / $inkPixels",unmatched.toDouble()/inkPixels<.005)
            } finally { sdk.recycle();outline.recycle() }
        }
    }
}
