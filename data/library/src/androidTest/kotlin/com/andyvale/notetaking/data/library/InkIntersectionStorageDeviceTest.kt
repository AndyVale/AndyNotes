package com.andyvale.notetaking.data.library

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.view.View
import androidx.test.platform.app.InstrumentationRegistry
import com.andyvale.notetaking.core.document.*
import com.andyvale.notetaking.engine.ink.InkEditorView
import com.andyvale.notetaking.engine.ink.prepareInkPage
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin

/** Actual schema-5 save/reopen in the separate library test package, never the user library. */
class InkIntersectionStorageDeviceTest {
    private fun isBlue(bitmap:Bitmap,x:Int,y:Int):Boolean {
        val c=bitmap.getPixel(x,y);return Color.alpha(c)==255 && Color.red(c)<60 && Color.green(c)<100 && Color.blue(c)>100
    }
    @Test fun durableSelfCrossingsKeepSourceSamplesAndFilledIntersections():Unit = runBlocking {
        val instrumentation=InstrumentationRegistry.getInstrumentation()
        val context=instrumentation.targetContext
        check(context.packageName.endsWith(".test"))
        val root=File(context.cacheDir,"intersection-storage").apply { deleteRecursively();mkdirs() }
        val blank=DocumentFactory.blankA4("intersection","page","layer",0)
        val stroke=DocumentElement.InkStroke("figure-eight",InkBrush(InkBrushFamily.PRESSURE_PEN,0xff193c90,20f,.1f),
            List(161) { i -> val t=i*2*PI/160;StrokeSample((110+70*sin(t)).toFloat(),(110+65*sin(2*t)).toFloat(),i*8L,.8f,.1f,.2f) },0)
        val original=blank.copy(pages=listOf(blank.pages.single().copy(widthPoints=220f,heightPoints=220f,
            layers=listOf(NoteLayer("layer",listOf(stroke))))))
        FileDocumentStore(root,Dispatchers.IO).write(original)
        val reopened=checkNotNull(FileDocumentStore(root,Dispatchers.IO).load(original.id))
        assertTrue("Every source field must survive actual compact storage",original==reopened)
        assertTrue((reopened.pages.single().layers.single().elements.single() as DocumentElement.InkStroke).samples is PackedStrokeSamples)
        val prepared=prepareInkPage(reopened.pages.single())
        val sdk=Bitmap.createBitmap(440,440,Bitmap.Config.ARGB_8888)
        val actual=Bitmap.createBitmap(440,440,Bitmap.Config.ARGB_8888)
        instrumentation.runOnMainSync {
            val display=checkNotNull(context.getSystemService(android.hardware.display.DisplayManager::class.java).getDisplay(android.view.Display.DEFAULT_DISPLAY))
            val view=InkEditorView(context.createDisplayContext(display))
            view.measure(View.MeasureSpec.makeMeasureSpec(440,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(440,View.MeasureSpec.EXACTLY))
            view.layout(0,0,440,440)
            view.setPage(original.pages.single());view.draw(Canvas(sdk))
            view.setPage(DocumentFactory.blankA4("other","other","other-layer",0).pages.single())
            view.publishPreparedPage(reopened.pages.single(),prepared,emptySet());view.draw(Canvas(actual))
        }
        try {
            assertTrue("SDK crossing must be filled",isBlue(sdk,220,220))
            assertTrue("Reopened crossing must stay filled",isBlue(actual,220,220))
            var interior=0;var missing=0
            for(y in 2 until 438)for(x in 2 until 438) {
                if(isBlue(sdk,x,y) && (-1..1).all { dy -> (-1..1).all { dx -> isBlue(sdk,x+dx,y+dy) } }) {
                    interior++;if(!isBlue(actual,x,y))missing++
                }
            }
            assertTrue(interior>100)
            assertEquals("Saving/reopening must not create white gaps",0,missing)
            File(context.filesDir,"reopened-intersection.png").outputStream().use { actual.compress(Bitmap.CompressFormat.PNG,100,it) }
        } finally { sdk.recycle();actual.recycle() }
    }
}
