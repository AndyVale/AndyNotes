package com.andyvale.notetaking.data.library

import com.andyvale.notetaking.core.document.NoteDocument

internal data class StoreScan(
    val documents: List<NoteDocument>,
    val warnings: List<String>,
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
