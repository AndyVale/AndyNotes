package com.andyvale.notetaking.core.contracts

/** Explicitly granted document-provider tokens. One project plus required dependencies, or one PDF. */
interface FileImport {
    suspend fun importFiles(sourceTokens: List<String>, parentFolderId: String?, progress: (PdfProgress) -> Unit): PdfImportOutcome
}
