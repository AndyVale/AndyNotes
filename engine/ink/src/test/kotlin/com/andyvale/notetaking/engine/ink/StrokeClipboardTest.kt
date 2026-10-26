package com.andyvale.notetaking.engine.ink

import com.andyvale.notetaking.core.document.*
import org.junit.Assert.*
import org.junit.Test

class StrokeClipboardTest {
    @Test fun snapshotOwnsFrozenCollectionsAndKeepsAllMetadata() {
        val samples=mutableListOf(StrokeSample(3f,4f,10,0.6f,0.2f,0.3f,true))
        val source=DocumentElement.InkStroke("source",InkBrush(InkBrushFamily.PRESSURE_PEN,0xFF123456,2f,0.1f),samples,7)
        val sources=mutableListOf(source)
        val clipboard=StrokeClipboard()
        clipboard.copy(sources,3f,4f)
        samples.clear();sources.clear()
        val snapshot=requireNotNull(clipboard.snapshot)
        assertEquals(1,snapshot.strokes.size)
        assertEquals(StrokeSample(3f,4f,10,0.6f,0.2f,0.3f,true),(snapshot.strokes.single() as DocumentElement.InkStroke).samples.single())
        try { (snapshot.strokes as MutableList).clear();fail("Snapshot must be immutable") } catch (_:UnsupportedOperationException) {}
        clipboard.clear();assertNull(clipboard.snapshot)
    }
}
