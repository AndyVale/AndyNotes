package com.andyvale.notetaking.feature.editor

import com.andyvale.notetaking.core.contracts.ShapeRecognizer
import com.andyvale.notetaking.core.document.*
import com.andyvale.notetaking.engine.ink.NativeStrokeGeometry
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first

/** Eight queued immutable candidates, one CPU lane. Main owns validity and command publication. */
internal class MagicRecognitionWorker(
    scope: CoroutineScope,
    private val recognizer: ShapeRecognizer,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default.limitedParallelism(1),
    private val publish: (String, DocumentElement, DocumentElement.NativeStroke, NativeStrokeGeometry) -> Unit,
) {
    private class Candidate(val pageId:String,val expected:DocumentElement,val source:DocumentElement.InkStroke,val pattern:StrokePattern)
    private val inputActive=MutableStateFlow(false)
    fun setInputActive(active:Boolean) { inputActive.value=active }
    private val queue=Channel<Candidate>(8)
    private val pending=mutableMapOf<String,Candidate>()
    internal var processing=false
        private set
    private val job=scope.launch {
        for(candidate in queue) {
            val id=candidate.expected.id
            if(pending[id]!==candidate)continue
            processing=true
            try {
                val result=withContext(dispatcher) {
                    recognizer.recognize(candidate.source)?.let {
                        val shape = candidate.source.recognized(it, candidate.pattern, recognizer.version)
                        val original = candidate.expected as? DocumentElement.NativeStroke
                        val replacement = if (original == null) shape else shape.copy(
                            baseWidth = if (original.segmentWidths.isEmpty()) original.baseWidth else shape.baseWidth,
                            highlighter = original.highlighter,
                            colorArgb = original.colorArgb,
                        )
                        replacement to NativeStrokeGeometry.prepare(replacement)
                    }
                }
                if(result!=null && pending[id]===candidate)inputActive.first { !it }
                if(pending[id]===candidate && result!=null)publish(candidate.pageId,candidate.expected,result.first,result.second)
            } catch(cancelled:CancellationException) { throw cancelled }
            catch(_:Exception) { /* Recognition failure preserves the already committed freehand. */ }
            finally { processing=false;if(pending[id]===candidate)pending.remove(id) }
        }
    }
    fun enqueue(pageId:String,expected:DocumentElement,source:DocumentElement.InkStroke,pattern:StrokePattern):Boolean {
        if(source.samples.size>100000)return false
        val candidate=Candidate(pageId,expected,source,pattern)
        pending[expected.id]=candidate
        if(queue.trySend(candidate).isFailure) { pending.remove(expected.id);return false }
        return true
    }
    fun retain(document:NoteDocument) {
        pending.entries.removeAll { (_,candidate) -> document.pages.firstOrNull { it.id==candidate.pageId }
            ?.layers?.any { layer -> layer.elements.any { it===candidate.expected } }!=true }
    }
    fun invalidate() { pending.clear() }
    fun close() { invalidate();queue.close();job.cancel() }
}
