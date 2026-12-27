package com.andyvale.notetaking.data.library

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.test.platform.app.InstrumentationRegistry
import com.andyvale.notetaking.core.document.*
import com.andyvale.notetaking.engine.ink.InkEditorView
import com.andyvale.notetaking.engine.ink.prepareInkPage
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Test

class StrokeRecordDeviceTest {
    @Test fun firstPageBeforeRemainingRecords():Unit=runBlocking {
        val dir=File(context.cacheDir,"opening-cost").apply { deleteRecursively();mkdirs() }
        val template=DocumentFactory.blankA4("test","p","l",0)
        val store=FileDocumentStore(dir,Dispatchers.IO)
        val pages=List(100) { p ->
            template.pages.single().copy(id="p$p",layers=listOf(NoteLayer("l$p",List(500) { j ->
                DocumentElement.InkStroke("stroke-$p-$j",brush,samples,j.toLong())
            })))
        }
        try {
            store.write(template.copy(pages=pages))
            repeat(3) {
                val start=System.nanoTime()
                val opening=checkNotNull(store.open("test"))
                val first=System.nanoTime()
                check(opening.initial.pages.first()==pages.first())
                check(opening.initial.pages.drop(1).all { it.pendingContent })
                var requested:String?=null
                val complete=opening.verify({ "p99" }) { if(requested==null)requested=it.keys.first() }
                val end=System.nanoTime()
                check(requested=="p99")
                check(complete.pages.last()==pages.last())
                reg.sendStatus(2,android.os.Bundle().apply {
                    putString("opening","first us=${(first-start)/1000} total us=${(end-start)/1000}")
                })
            }
        } finally { dir.deleteRecursively() }
    }
    private val reg=InstrumentationRegistry.getInstrumentation()
    private val context=reg.targetContext.also { check(it.packageName.endsWith(".test")) }
    private val brush=InkBrush(InkBrushFamily.PRESSURE_PEN,0xff123456,2f,.1f)
    private val samples=List(64) { j -> StrokeSample(j*.4f,30f+10f*kotlin.math.sin(j*.15f),j*5L,.5f,.2f,.1f) }

    private suspend fun pixels(page:NotePage,size:Int):Bitmap {
        val prepared=prepareInkPage(page)
        val image=Bitmap.createBitmap(size,size,Bitmap.Config.ARGB_8888)
        reg.runOnMainSync {
            val display=checkNotNull(context.getSystemService(android.hardware.display.DisplayManager::class.java).getDisplay(0))
            val view=InkEditorView(context.createDisplayContext(display))
            val spec=View.MeasureSpec.makeMeasureSpec(size,View.MeasureSpec.EXACTLY)
            view.measure(spec,spec);view.layout(0,0,size,size)
            view.publishPreparedPage(page,prepared,emptySet())
            view.draw(Canvas(image))
        }
        return image
    }

    /** Run with phase=save then phase=open in separate instrumentations for a process boundary. */
    @Test fun projections():Unit=runBlocking {
        val phase=InstrumentationRegistry.getArguments().getString("phase")
        val dir=File(context.cacheDir,"stroke-projections")
        val blank=DocumentFactory.blankA4("doc","page","layer",0)
        val ink=DocumentElement.InkStroke("ink",brush,samples,0)
        val a=NativePoint(15f,80f);val b=NativePoint(180f,80f);val mid=NativePoint(80f,70f)
        val geometry=ShapeGeometry(ShapeKind.ARROW,listOf(a,b,NativePoint(160f,65f),NativePoint(160f,95f)),
            listOf(CubicBezier(a,NativePoint(30f,40f),NativePoint(50f,50f),mid),
                CubicBezier(mid,NativePoint(100f,110f),NativePoint(150f,80f),b)))
        val arrow=ink.copy(id="open").recognized(geometry,StrokePattern())
        val closed=StrokeTransform(dy=60f).apply(ink.copy(id="closed").recognized(geometry.copy(closedArrowHead=true),StrokePattern()))
        val marker=ink.copy(id="marker").vectorStroke(StrokePattern(),StrokeTip.PRESSURE_HIGHLIGHTER)
        val line=ink.copy(id="line").recognized(ShapeGeometry(ShapeKind.LINE,
            listOf(NativePoint(10f,180f),NativePoint(190f,180f))),StrokePattern(LineStyle.DASHED))
        val fragments=line.eraseNativePart(100f,180f,100f,180f,10f)
            .mapIndexed { i, part -> part.copy(id="fragment-$i") }
        check(fragments.size==2)
        val oval=ink.copy(id="oval").recognized(ShapeGeometry(ShapeKind.ELLIPSE,
            listOf(NativePoint(100f,28f),NativePoint(135f,28f),NativePoint(100f,40f))),StrokePattern())
        val page=blank.pages.single().copy(widthPoints=200f,heightPoints=200f,layers=listOf(
            NoteLayer("layer",listOf(ink,arrow,closed,oval)+fragments),NoteLayer("top",listOf(marker))))
        val doc=blank.copy(pages=listOf(page))
        if(phase!="open") {
            dir.deleteRecursively();dir.mkdirs()
            for(size in listOf(400,800)) {
                val bitmap=pixels(page,size)
                check((0 until size).any { y -> (0 until size).any { x -> bitmap.getPixel(x,y)==brush.colorArgb.toInt() } })
                File(dir,"$size.png").outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG,100,it)) }
            }
            FileDocumentStore(dir,Dispatchers.IO).write(doc)
        }
        if(phase!="save") {
            val loaded=checkNotNull(FileDocumentStore(dir,Dispatchers.IO).load(doc.id))
            check(loaded==doc)
            for(size in listOf(400,800)) {
                val expected=android.graphics.BitmapFactory.decodeFile(File(dir,"$size.png").path)
                check(expected.sameAs(pixels(loaded.pages.single(),size)))
            }
            dir.deleteRecursively()
        }
    }

    @Test fun measureRecords():Unit=runBlocking {
        val dir=File(context.cacheDir,"record-cost").apply { mkdirs() }
        val blank=DocumentFactory.blankA4("test","p","l",0)
        for(kind in listOf("warm","pen","fixed","high","line","pressureHigh","dash")) {
            val strokes=List(250) { j ->
                val ink=DocumentElement.InkStroke("stroke-0-$j",brush,samples,j.toLong())
                when(kind) {
                    "fixed" -> ink.vectorStroke(StrokePattern(),StrokeTip.FIXED)
                    "high" -> ink.vectorStroke(StrokePattern(),StrokeTip.HIGHLIGHTER)
                    "pressureHigh" -> ink.vectorStroke(StrokePattern(),StrokeTip.PRESSURE_HIGHLIGHTER)
                    "dash" -> ink.patterned(StrokePattern(LineStyle.DASHED))
                    "line" -> ink.recognized(ShapeGeometry(ShapeKind.LINE,listOf(samples.first(),samples.last()).map { NativePoint(it.xPoints,it.yPoints) }),StrokePattern())
                    else -> ink
                }
            }
            val layers=listOf(NoteLayer("l0",strokes))
            val doc=blank.copy(pages=listOf(blank.pages.single().copy(layers=layers)))
            val root=File(dir,kind)
            val store=FileDocumentStore(root,Dispatchers.IO)
            store.write(doc)
            val file=File(dir,"out")
            val times=List(3) {
                val start=System.nanoTime()
                val loaded=checkNotNull(store.load(doc.id))
                val middle=System.nanoTime()
                PageBinaryCodec.write(file,loaded.pages.single().layers)
                val end=System.nanoTime()
                check(doc==loaded)
                (middle-start)/1000 to (end-middle)/1000
            }
            reg.sendStatus(2,android.os.Bundle().apply { putString("storage","$kind bytes=${file.length()} load/write us=$times") })
        }
        dir.deleteRecursively()
    }
}
