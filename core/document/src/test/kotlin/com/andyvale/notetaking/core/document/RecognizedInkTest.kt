package com.andyvale.notetaking.core.document

import org.junit.Assert.*
import org.junit.Test

class RecognizedInkTest {
    private val source=DocumentElement.InkStroke("pen",InkBrush(InkBrushFamily.PRESSURE_PEN,0xff123456,1f,.01f),
        listOf(StrokeSample(0f,0f,0,.2f),StrokeSample(100f,2f,100,.8f)),4)
    private val geometry=ShapeGeometry(ShapeKind.LINE,listOf(NativePoint(0f,1f),NativePoint(100f,1f)))
    private val pattern=StrokePattern(LineStyle.DASHED,phasePoints=2f)
    private fun document(element:DocumentElement)=DocumentFactory.blankA4("doc","page","layer",0).let {
        it.copy(pages=listOf(it.pages.single().copy(layers=listOf(NoteLayer("layer",listOf(element))))))
    }
    @Test fun replacementKeepsIdentityPositionAndHistoryRestoresStoredSourceAndResult() {
        val blank=DocumentFactory.blankA4("doc","page","layer",0)
        val add=DocumentCommand.AddStroke("add","page","layer",source)
        val freehand=(blank.applyCommand(add,1) as CommandResult.Applied).document
        val result=source.recognized(geometry,StrokePattern())
        val recognize=DocumentCommand.RecognizeStroke("recognize","page",source,result)
        val recognized=(freehand.applyCommand(recognize,2) as CommandResult.Applied).document
        assertSame(result,recognized.pages.single().layers.single().elements.single())
        val history=DocumentHistory();history.record(add,blank,freehand);history.record(recognize,freehand,recognized)
        assertSame(source,history.peek(HistoryDirection.UNDO)!!.before.pages.single().layers.single().elements.single())
        history.commit(HistoryDirection.UNDO)
        assertTrue(history.peek(HistoryDirection.UNDO)!!.before.pages.single().layers.single().elements.isEmpty())
        assertSame(result,history.peek(HistoryDirection.REDO)!!.after.pages.single().layers.single().elements.single())
    }
    @Test fun delayedFitsKeepEachStrokesUndoPairTogetherAcrossLaterCaptures() {
        val blank=DocumentFactory.blankA4("doc","page","layer",0)
        val first=source;val second=source.copy(id="second",captureOrder=5)
        val addFirst=DocumentCommand.AddStroke("add-a","page","layer",first)
        val a=(blank.applyCommand(addFirst,1) as CommandResult.Applied).document
        val addSecond=DocumentCommand.AddStroke("add-b","page","layer",second)
        val ab=(a.applyCommand(addSecond,2) as CommandResult.Applied).document
        val fitFirst=DocumentCommand.RecognizeStroke("fit-a","page",first,first.recognized(geometry,StrokePattern()))
        val arb=(ab.applyCommand(fitFirst,3) as CommandResult.Applied).document
        val fitSecond=DocumentCommand.RecognizeStroke("fit-b","page",second,second.recognized(geometry,StrokePattern()))
        val arbr=(arb.applyCommand(fitSecond,4) as CommandResult.Applied).document
        val history=DocumentHistory();history.record(addFirst,blank,a);history.record(addSecond,a,ab)
        history.record(fitFirst,ab,arb);history.record(fitSecond,arb,arbr)
        val one=history.peek(HistoryDirection.UNDO)!!.before.pages.single().layers.single().elements
        assertSame(fitFirst.replacement,one[0]);assertSame(second,one[1]);history.commit(HistoryDirection.UNDO)
        val two=history.peek(HistoryDirection.UNDO)!!.before.pages.single().layers.single().elements
        assertEquals(listOf(fitFirst.replacement),two);history.commit(HistoryDirection.UNDO)
        assertEquals(listOf(first),history.peek(HistoryDirection.UNDO)!!.before.pages.single().layers.single().elements)
        history.commit(HistoryDirection.UNDO)
        assertTrue(history.peek(HistoryDirection.UNDO)!!.before.pages.single().layers.single().elements.isEmpty())
    }
    @Test fun inconsistentExplicitGeometryCannotBeSavedAsAValidShape() {
        val shape=source.recognized(geometry,StrokePattern())
        try {
            shape.copy(points=listOf(NativePoint(50f,50f),NativePoint(60f,60f))).requireValid()
            fail("A stale shape projection must be rejected")
        } catch(_:IllegalArgumentException) { }
    }
    @Test fun expiredCreationHistoryLeavesRecognitionOptional() {
        var doc=DocumentFactory.blankA4("doc","page","layer",0)
        val history=DocumentHistory()
        for(i in 0..100) {
            val value=if(i==0)source else source.copy(id="later-$i",captureOrder=4L+i)
            val command=DocumentCommand.AddStroke("add-$i","page","layer",value)
            val next=(doc.applyCommand(command,i+1L) as CommandResult.Applied).document
            history.record(command,doc,next);doc=next
        }
        assertFalse(history.canRecordRecognition(DocumentCommand.RecognizeStroke("expired","page",source,source.recognized(geometry,StrokePattern()))))
    }
    @Test fun staleSourcesAndWrongProvenanceCannotBeReplaced() {
        val original=source.patterned(pattern);val doc=document(original)
        val result=source.recognized(geometry,pattern)
        assertTrue(doc.applyCommand(DocumentCommand.RecognizeStroke("ok","page",original,result),1) is CommandResult.Applied)
        assertTrue(doc.applyCommand(DocumentCommand.RecognizeStroke("stale","page",original.copy(),result),1) is CommandResult.Rejected)
        assertTrue(doc.applyCommand(DocumentCommand.RecognizeStroke("wrong","page",original,result.copy(id="other")),1) is CommandResult.Rejected)
    }
    @Test fun transformsCopiesAndPartialErasureRetainOriginalObservedHistory() {
        val original=source.recognized(geometry,pattern)
        val transform=StrokeTransform(dx=10f,dy=20f,scale=2f,radians=.4f,mirrorX=true)
        val changed=transform.apply(original)
        assertEquals(source,changed.recognition!!.original)
        assertEquals(geometry.transformed(transform),changed.recognition.geometry)
        assertEquals(pattern.scaled(2f),changed.pattern)
        val copy=changed.withIdentity("copy",8) as DocumentElement.NativeStroke
        assertEquals(8L,copy.captureOrderOrNull);assertEquals(source,copy.recognition!!.original)
        val pieces=original.eraseNativePart(50f,1f,50f,1f,4f)
        assertEquals(2,pieces.size)
        pieces.forEach {
            assertEquals(source,it.recognition!!.original)
            assertEquals(ShapeKind.FRAGMENT,it.recognition.geometry.kind)
            assertEquals(it.points,it.recognition.geometry.anchors)
            assertEquals(LineStyle.DASHED,it.pattern.style)
        }
        assertNotEquals(pieces[0].pattern.phasePoints,pieces[1].pattern.phasePoints)
        assertTrue(pieces.flatMap { it.xoppStrokeProjection() }.all { it.pattern.style==LineStyle.CONTINUOUS })
    }
    @Test fun closedArrowStopsAtTheBaseAndKeepsItsTriangleAfterTransformAndProjection() {
        val tail=NativePoint(0f,40f)
        val tip=NativePoint(100f,40f)
        val a=NativePoint(70f,20f)
        val b=NativePoint(70f,60f)
        val base=NativePoint(70f,40f)
        val geometry=ShapeGeometry(ShapeKind.ARROW,listOf(tail,tip,a,b),closedArrowHead=true)
        val arrow=source.recognized(geometry,StrokePattern(),6)
        assertEquals(listOf(tail,base,a,tip,b,base),arrow.points)
        assertTrue(arrow.pathBreaks.isEmpty())
        val moved=StrokeTransform(dx=15f,dy=11f,scale=1.5f,radians=.7f,mirrorX=true).apply(arrow)
        assertTrue(checkNotNull(moved.recognition).geometry.closedArrowHead)
        assertEquals(moved.points[1],moved.points.last())
        assertEquals(moved.points,moved.xoppStrokeProjection().single().points)
        assertThrows(IllegalArgumentException::class.java) {
            geometry.copy(kind=ShapeKind.RECTANGLE).requireValid()
        }
    }

    @Test fun aClosedHeadOnATightHookCannotSwallowTheCurve() {
        val tail=NativePoint(90f,200f)
        val tip=NativePoint(100f,0f)
        val curve=CubicBezier(tail,NativePoint(160f,150f),NativePoint(80f,0f),tip)
        val arrow=ShapeGeometry(ShapeKind.ARROW,listOf(tail,tip,NativePoint(70f,20f),NativePoint(70f,-20f)),
            listOf(curve),closedArrowHead=true)
        assertTrue(arrow.outline().any { it.x>110f })
    }

    @Test fun arrowBranchesArePaintedOnceAndCutsNeverBridgeTheOpenHead() {
        val arrow=source.recognized(ShapeGeometry(ShapeKind.ARROW,listOf(NativePoint(0f,40f),NativePoint(100f,40f),NativePoint(70f,10f),NativePoint(70f,70f))),StrokePattern(LineStyle.DOTTED))
        assertEquals(listOf(3),arrow.pathBreaks)
        val paths=arrow.vectorPaths()
        assertEquals(2,paths.size)
        val length=paths.sumOf { it.points.zipWithNext().sumOf { (a,b)->kotlin.math.hypot((b.x-a.x).toDouble(),(b.y-a.y).toDouble()) } }
        assertEquals(100+2*kotlin.math.hypot(30.0,30.0),length,.0001)
        assertEquals(paths.flatMap { it.visibleMarks() },arrow.visibleMarks())
        val pieces=arrow.eraseNativePart(50f,40f,50f,40f,3f)
        assertTrue(pieces.size>=3)
        assertTrue(pieces.all { it.pathBreaks.isEmpty() && it.recognition?.original==source })
        assertTrue(arrow.xoppStrokeProjection().all { it.pathBreaks.isEmpty() })
    }
    @Test fun crossPageMovementPreservesShapeGeometryAndProvenance() {
        val shape=source.recognized(geometry,pattern);val doc=document(shape)
        val first=doc.pages.single();val second=first.copy(id="next",layers=listOf(NoteLayer("next-layer",emptyList())))
        val result=doc.copy(pages=listOf(first,second)).applyCommand(DocumentCommand.MoveElementsToPage("move",first,second,mapOf(shape.id to shape),10f,20f),1) as CommandResult.Applied
        val moved=result.document.pages.last().layers.single().elements.single() as DocumentElement.NativeStroke
        assertEquals(source,moved.recognition!!.original)
        assertEquals(geometry.transformed(StrokeTransform(dx=10f,dy=20f)),moved.recognition.geometry)
        assertTrue(result.document.pages.first().layers.single().elements.isEmpty())
    }
}
