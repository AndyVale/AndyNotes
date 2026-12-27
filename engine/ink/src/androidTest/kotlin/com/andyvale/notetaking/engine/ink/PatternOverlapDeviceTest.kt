package com.andyvale.notetaking.engine.ink

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.pdf.PdfDocument
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.test.core.app.ApplicationProvider
import com.andyvale.notetaking.core.document.*
import org.junit.Assert.*
import org.junit.Test
import java.io.File

/** Painted overlap must be the union of visible marks, regardless of contour direction/fill rule. */
class PatternOverlapDeviceTest {
    @Test fun variableWidthsMatchIndependentRoundCapsInBothDirections() {
        for(style in LineStyle.entries) for(scale in listOf(1f,.25f)) {
            val thick=stroke(style,true)
            val source=thick.copy(
                segmentWidths=thick.segmentWidths.map { it*scale })
            val reference=bitmap { canvas ->
                val paint=android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                    strokeCap=android.graphics.Paint.Cap.ROUND
                }
                for(mark in source.visibleMarks())for(i in 0 until mark.points.lastIndex) {
                    paint.strokeWidth=mark.segmentWidths[i]
                    val a=mark.points[i];val b=mark.points[i+1]
                    canvas.drawLine(a.x,a.y,b.x,b.y,paint)
                }
            }
            val actual=bitmap { NativeStrokeGeometry.prepare(source).draw(it) }
            try {
                // Independent drawLine calls rasterize edges separately. At a crossing
                // four axial probes can straddle a diagonal gap, so inspect the full block.
                val width=actual.width
                val ref=IntArray(width*actual.height)
                val result=IntArray(ref.size)
                reference.getPixels(ref,0,width,0,0,width,actual.height)
                actual.getPixels(result,0,width,0,0,width,actual.height)
                for(y in 2 until actual.height-2)for(x in 2 until width-2) {
                    val i=y*width+x
                    if(ref[i]==result[i])continue
                    val interior=if(ref[i]==Color.BLACK)ref else if(result[i]==Color.BLACK)result else continue
                    if((-2..2).all { dy -> (-2..2).all { dx -> interior[i+dy*width+dx]==Color.BLACK } })
                        assertTrue("$style $scale at $x,$y",Color.red(ref[i])<=20 && Color.red(result[i])<=20)
                }
            } finally { reference.recycle();actual.recycle() }
        }
    }

    @Test fun measureDenseStrokePreparation()=kotlinx.coroutines.runBlocking {
        val brush=InkBrush(InkBrushFamily.PRESSURE_PEN,0xff123456,2f,.1f)
        val samples=List(64) { j -> StrokeSample(j*.4f,30f+10f*kotlin.math.sin(j*.15f),j*5L,.5f,.2f,.1f) }
        val template=DocumentFactory.blankA4("test","p","l",0).pages.single()
        for(style in LineStyle.entries) {
            val page=template.copy(layers=listOf(NoteLayer("l",List(250) { j ->
                val ink=DocumentElement.InkStroke("stroke-$j",brush,samples,j.toLong())
                if(style==LineStyle.CONTINUOUS)ink.vectorStroke(StrokePattern(),StrokeTip.PRESSURE_HIGHLIGHTER)
                else ink.patterned(StrokePattern(style))
            })))
            prepareInkPage(page)
            val times=List(3) {
                val start=System.nanoTime()
                check(prepareInkPage(page).nativeStrokes.size==250)
                (System.nanoTime()-start)/1000
            }
            androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().sendStatus(2,
                android.os.Bundle().apply { putString("preparation","$style microseconds $times") })
        }
    }
    private val context=ApplicationProvider.getApplicationContext<android.content.Context>()
    private fun stroke(style:LineStyle,variable:Boolean):DocumentElement.NativeStroke {
        val vertices=listOf(NativePoint(12f,12f),NativePoint(68f,68f),NativePoint(12f,68f),NativePoint(68f,12f),NativePoint(12f,12f),NativePoint(68f,68f))
        val points=vertices.zipWithNext().flatMap { (a,b)->List(41) { i -> val t=i/41f;NativePoint(a.x+(b.x-a.x)*t,a.y+(b.y-a.y)*t) } }+vertices.last()
        return DocumentElement.NativeStroke("overlap",points,10f,if(variable)List(points.size-1) { i -> if(i%3==0)6f else 10f } else emptyList(),0xff000000,false,StrokePattern(style))
    }
    private fun bitmap(draw:(Canvas)->Unit)=Bitmap.createBitmap(800,800,Bitmap.Config.ARGB_8888).apply {
        eraseColor(Color.WHITE);val canvas=Canvas(this);canvas.scale(10f,10f);draw(canvas)
    }
    private fun noInteriorHoles(expected:Bitmap,actual:Bitmap,label:String) {
        var holes=0;var checked=0
        val width=expected.width;val reference=IntArray(width*expected.height);val rendered=IntArray(reference.size)
        expected.getPixels(reference,0,width,0,0,width,expected.height)
        actual.getPixels(rendered,0,width,0,0,width,actual.height)
        for(y in 2 until expected.height-2)for(x in 2 until width-2) {
            val i=y*width+x
            if(reference[i]==Color.BLACK && reference[i-2]==Color.BLACK && reference[i+2]==Color.BLACK && reference[i-2*width]==Color.BLACK && reference[i+2*width]==Color.BLACK) {
                checked++;if(Color.red(rendered[i])>20)holes++
            }
        }
        assertTrue("Fixture has no painted interior",checked>10000)
        assertEquals("$label lost painted overlap pixels",0,holes)
    }
    private fun expected(stroke:DocumentElement.NativeStroke)=bitmap { canvas -> stroke.visibleMarks().forEach { NativeStrokeGeometry.prepare(it).draw(canvas) } }
    private fun verify(variable:Boolean) {
        for(style in listOf(LineStyle.DASHED,LineStyle.DOTTED)) {
            val source=stroke(style,variable);val expected=expected(source)
            val actual=bitmap { NativeStrokeGeometry.prepare(source).draw(it) }
            try { noInteriorHoles(expected,actual,"$style pressure=$variable") } finally { expected.recycle();actual.recycle() }
        }
    }
    @Test fun fixedWidthPatternSelfIntersectionsStayPainted()=verify(false)
    @Test fun pressurePatternSelfIntersectionsAndOverlappingCapsStayPainted()=verify(true)
    @Test fun separateCrossingPatternedStrokesDoNotEraseEachOther() {
        for(style in listOf(LineStyle.DASHED,LineStyle.DOTTED)) {
            val first=stroke(style,true);val second=StrokeTransform(dx=4f,dy=0f).apply(first)
            val expected=bitmap { canvas -> listOf(first,second).forEach { s -> s.visibleMarks().forEach { NativeStrokeGeometry.prepare(it).draw(canvas) } } }
            val actual=bitmap { canvas -> listOf(first,second).forEach { NativeStrokeGeometry.prepare(it).draw(canvas) } }
            try { noInteriorHoles(expected,actual,"separate $style") } finally { expected.recycle();actual.recycle() }
        }
    }
    @Test fun patternedHighlighterSelfOverlapIsPaintedOnlyOnce() {
        for(style in listOf(LineStyle.DASHED,LineStyle.DOTTED)) {
            val source=stroke(style,true)
            val reference=expected(source)
            val highlighted=bitmap { NativeStrokeGeometry.prepare(source.copy(colorArgb=0x7f000000,highlighter=true)).draw(it) }
            try {
                val width=reference.width;val mask=IntArray(width*reference.height);val colors=IntArray(mask.size)
                reference.getPixels(mask,0,width,0,0,width,reference.height)
                highlighted.getPixels(colors,0,width,0,0,width,highlighted.height)
                var checked=0
                for(y in 2 until reference.height-2)for(x in 2 until width-2) {
                    val index=y*width+x
                    if(mask[index]==Color.BLACK && mask[index-2]==Color.BLACK && mask[index+2]==Color.BLACK && mask[index-2*width]==Color.BLACK && mask[index+2*width]==Color.BLACK) {
                        checked++;assertTrue("$style self-overlap must not darken or disappear",kotlin.math.abs(Color.red(colors[index])-128)<=2)
                    }
                }
                assertTrue(checked>10000)
            } finally { reference.recycle();highlighted.recycle() }
        }
    }
    @Test fun vectorPdfPatternUsesTheSameOpaqueOverlapAsTheCanvas() {
        for(style in listOf(LineStyle.DASHED,LineStyle.DOTTED)) {
            val source=stroke(style,true);val expected=expected(source)
            val file=File.createTempFile("pattern-overlap-",".pdf",context.cacheDir)
            try {
                val pdf=PdfDocument()
                try {
                    val page=pdf.startPage(PdfDocument.PageInfo.Builder(80,80,1).create())
                    NativeStrokeGeometry.prepare(source).draw(page.canvas);pdf.finishPage(page)
                    file.outputStream().use(pdf::writeTo)
                } finally { pdf.close() }
                ParcelFileDescriptor.open(file,ParcelFileDescriptor.MODE_READ_ONLY).use { descriptor -> PdfRenderer(descriptor).use { renderer -> renderer.openPage(0).use { page ->
                    val actual=Bitmap.createBitmap(800,800,Bitmap.Config.ARGB_8888)
                    try { actual.eraseColor(Color.WHITE);page.render(actual,null,null,PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);noInteriorHoles(expected,actual,"PDF $style") }
                    finally { actual.recycle() }
                } } }
            } finally { expected.recycle();file.delete() }
        }
    }
}
