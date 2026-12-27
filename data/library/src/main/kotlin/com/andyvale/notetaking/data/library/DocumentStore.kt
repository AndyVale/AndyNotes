package com.andyvale.notetaking.data.library

import com.andyvale.notetaking.core.document.NoteDocument
import com.andyvale.notetaking.core.document.NotePage
import com.andyvale.notetaking.core.document.DocumentSummary
import com.andyvale.notetaking.core.document.toSummary

internal data class StoreScan(
    val documents: List<NoteDocument>,
    val warnings: List<String>,
    val summaries: List<DocumentSummary> = documents.map { it.toSummary() },
)

internal class Opening(
    val initial: NoteDocument,
    val readPage: suspend (String) -> NotePage = { error("No pending pages") },
)

internal interface DocumentStore {
    suspend fun open(id:String):Opening? = load(id)?.let { Opening(it) }
    suspend fun discardInterruptedImports() {}
    suspend fun scan(): StoreScan
    suspend fun load(documentId: String): NoteDocument?
    suspend fun write(document: NoteDocument)
    suspend fun stageImport(document: NoteDocument) { write(document) }
    suspend fun publishImport(documentId: String) {}
    suspend fun discardImport(documentId: String) {}
    suspend fun delete(documentId: String)
}

/** One reader per session. Publish adjacent and requested pages promptly, batch distant ones. */
internal suspend fun Opening.verify(
    priority:()->String?,
    publish:(Map<String,NotePage>)->Unit,
):NoteDocument {
    val waiting=initial.pages.filter { it.pendingContent }.mapTo(linkedSetOf()) { it.id }
    val ids=hashSetOf<String>()
    fun register(page:NotePage) {
        page.layers.forEach { layer -> layer.elements.forEach { check(ids.add(it.id)) } }
    }
    initial.pages.filterNot { it.pendingContent }.forEach(::register)
    val loaded=mutableMapOf<String,NotePage>()
    val batch=mutableMapOf<String,NotePage>()
    var last=System.nanoTime()
    while(waiting.isNotEmpty()) {
        kotlinx.coroutines.yield()
        val requested=priority()?.takeIf { it in waiting }
        val id=requested ?: waiting.first()
        waiting.remove(id)
        val page=readPage(id)
        check(page.id==id && !page.pendingContent)
        register(page)
        loaded[id]=page
        batch[id]=page
        if(requested!=null || loaded.size<=2 || waiting.isEmpty() || System.nanoTime()-last>=100_000_000L) {
            publish(batch)
            batch.clear()
            last=System.nanoTime()
        }
    }
    return initial.copy(pages=initial.pages.map { loaded[it.id] ?: it })
}
