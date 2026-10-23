package com.andyvale.notetaking.core.document

import org.junit.Assert.*
import org.junit.Test
import kotlin.random.Random

class EraserSpatialIndexTest {
    private fun stroke(id: Int, samples: List<StrokeSample>) = DocumentElement.InkStroke("s$id",
        InkBrush(InkBrushFamily.PRESSURE_PEN, 0xFF000000, 2f, 0.1f), samples, id.toLong())
    @Test fun indexedBlocksMatchExhaustiveHitsIncludingSparseCrossingsAndDots() {
        val random = Random(142)
        val strokes = List(100) { n -> stroke(n, List(if (n == 0) 1 else 100) { j ->
            StrokeSample(random.nextFloat()*600, random.nextFloat()*800, j.toLong())
        }) }
        val index = EraserSpatialIndex(strokes)
        repeat(100) {
            val x = random.nextFloat()*600; val y = random.nextFloat()*800
            val ex = x+random.nextFloat()*50; val ey = y+random.nextFloat()*50
            val expected = strokes.filter { it.intersectsEraser(x,y,ex,ey,3f) }.map { it.id }.toSet()
            val actual = index.query(x,y,ex,ey,3f).filter { block ->
                block.stroke.copy(samples = block.stroke.samples.subList(block.firstSample, block.lastSample+1))
                    .intersectsEraser(x,y,ex,ey,3f)
            }.map { it.stroke.id }.toSet()
            assertEquals(expected, actual)
        }
    }
    @Test fun accumulatedCutMatchesReferenceAndPreservesSamplesAcrossBlockBoundaries() {
        val source = stroke(1, List(100) { StrokeSample(it.toFloat(), 0f, it.toLong(), pressure = 0.5f) })
        val index = EraserSpatialIndex(listOf(source))
        val cuts = StrokeCutAccumulator(source)
        for (x in listOf(32f,64f,32f,34f)) {
            index.query(x,-5f,x,5f,2f).forEach { cuts.cut(it,x,-5f,x,5f,2f) }
        }
        var reference = listOf(source)
        for (x in listOf(32f,64f,32f,34f)) reference = reference.flatMap { piece ->
            piece.erasePart(x,-5f,x,5f,2f).map { piece.copy(samples=it) }
        }
        assertEquals(reference.map { it.samples }, cuts.fragments().map { it.samples })
        assertSame(source.samples.first(), cuts.fragments().first().samples.first())
        assertSame(source.samples.last(), cuts.fragments().last().samples.last())
        val version = cuts.version
        index.query(32f,-5f,32f,5f,2f).forEach { cuts.cut(it,32f,-5f,32f,5f,2f) }
        assertEquals(version,cuts.version)
    }
    @Test fun singleSweepMatchesReferenceForRandomLongStrokesAndMisses() {
        val random = Random(17)
        repeat(40) { n ->
            val source=stroke(n,List(1000) { i -> StrokeSample(i.toFloat(), random.nextFloat()*10, i.toLong(), pressure=0.7f) })
            val index=EraserSpatialIndex(listOf(source)); val cuts=StrokeCutAccumulator(source)
            val x=random.nextFloat()*1200
            index.query(x,-5f,x,15f,3f).forEach { cuts.cut(it,x,-5f,x,15f,3f) }
            assertEquals(source.erasePart(x,-5f,x,15f,3f), cuts.fragments().map { it.samples })
        }
    }
    @Test fun localizedQueryExcludesUnrelatedStrokesAndRemovesDots() {
        val strokes=List(5000) { i -> stroke(i,listOf(StrokeSample(i*10f,0f,0))) }
        val index=EraserSpatialIndex(strokes)
        val blocks=index.query(0f,0f,0f,0f,2f)
        assertEquals(1,blocks.size)
        val cut=StrokeCutAccumulator(strokes.first())
        assertTrue(cut.cut(blocks.single(),0f,0f,0f,0f,2f))
        assertTrue(cut.fragments().isEmpty())
    }
}
