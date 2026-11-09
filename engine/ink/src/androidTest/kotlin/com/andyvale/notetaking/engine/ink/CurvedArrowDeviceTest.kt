package com.andyvale.notetaking.engine.ink

import androidx.test.core.app.ApplicationProvider
import com.andyvale.notetaking.core.document.*
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class CurvedArrowDeviceTest {
    private val context=ApplicationProvider.getApplicationContext<android.content.Context>()
    @Test fun curvedPatternGeometrySupportsLassoTransformsAndBothErasers() {
        val geometry=ShapeGeometry(ShapeKind.ARROW,listOf(NativePoint(10f,100f),NativePoint(190f,100f),NativePoint(180f,70f),NativePoint(158f,100f)),
            listOf(CubicBezier(NativePoint(10f,100f),NativePoint(60f,10f),NativePoint(140f,10f),NativePoint(190f,100f))))
        val source=DocumentElement.InkStroke("curve",InkBrush(InkBrushFamily.PRESSURE_PEN,0xff000000,.5f,.01f),
            listOf(StrokeSample(10f,100f,0,.5f),StrokeSample(190f,100f,100,.5f)),0)
        for(style in LineStyle.entries) {
            val arrow=source.recognized(geometry,StrokePattern(style,phasePoints=1.25f),2)
            val prepared=NativeStrokeGeometry.prepare(arrow)
            val mark=arrow.visibleMarks().let { it[it.size/2] };val point=mark.points[mark.points.size/2]
            val lasso=LassoWorker(context)
            try {
                val done=CountDownLatch(1);var selected:Set<String>?=null
                lasso.select(listOf(SelectionStroke(arrow,native=prepared)),
                    listOf(LassoPoint(point.x-2,point.y-2),LassoPoint(point.x+2,point.y-2),LassoPoint(point.x+2,point.y+2),LassoPoint(point.x-2,point.y+2)),
                    LassoInclusion.INCLUSIVE,false,{selected=it;done.countDown()},{done.countDown()})
                assertTrue(done.await(10,TimeUnit.SECONDS));assertEquals(setOf(arrow.id),selected)
            } finally { lasso.close() }
            val transformed=StrokeTransform(dx=10f,dy=20f,scale=1.4f,radians=.3f).apply(arrow)
            NativeStrokeGeometry.prepare(transformed)
            assertEquals(source,transformed.recognition!!.original)
            val page=DocumentFactory.blankA4("doc","page","layer",0).pages.single().copy(layers=listOf(NoteLayer("layer",listOf(arrow))))
            for(partial in listOf(false,true)) {
                val eraser=EraserWorker()
                try {
                    val done=CountDownLatch(1);var preview:EraserPreview?=null
                    val gesture=eraser.begin(page,partial,1f,{}, { preview=it;done.countDown() })
                    gesture.add(listOf(EraserSweep(point.x,point.y,point.x,point.y)));gesture.finish()
                    assertTrue(done.await(10,TimeUnit.SECONDS))
                    val pieces=checkNotNull(preview).nativeReplacements.getValue(arrow.id)
                    if(!partial)assertTrue(pieces.isEmpty()) else {
                        assertTrue(pieces.size>=2)
                        pieces.forEach { piece -> assertEquals(source,piece.recognition!!.original);assertEquals(ShapeKind.FRAGMENT,piece.recognition!!.geometry.kind);NativeStrokeGeometry.prepare(piece) }
                    }
                } finally { eraser.close() }
            }
        }
    }
}
