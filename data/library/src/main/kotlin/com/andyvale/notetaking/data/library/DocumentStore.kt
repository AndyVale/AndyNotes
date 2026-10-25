package com.andyvale.notetaking.data.library

import com.andyvale.notetaking.core.document.NoteDocument
import com.andyvale.notetaking.core.document.DocumentSummary
import com.andyvale.notetaking.core.document.toSummary

internal data class StoreScan(
    val documents: List<NoteDocument>,
    val warnings: List<String>,
    val summaries: List<DocumentSummary> = documents.map { it.toSummary() },
)

internal interface DocumentStore {
    suspend fun discardInterruptedImports() {}
    suspend fun scan(): StoreScan
    suspend fun load(documentId: String): NoteDocument?
    suspend fun write(document: NoteDocument)
    suspend fun stageImport(document: NoteDocument) { write(document) }
    suspend fun publishImport(documentId: String) {}
    suspend fun discardImport(documentId: String) {}
    suspend fun delete(documentId: String)
}
