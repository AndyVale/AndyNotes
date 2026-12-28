package com.andyvale.notetaking.core.contracts

import com.andyvale.notetaking.core.document.GraphicAsset

/** The token is the temporary grant returned by the system picker. Never persist it. */
fun interface ImageImport {
    suspend fun read(token: String): ImageImportResult
}

sealed interface ImageImportResult {
    data class Ready(val asset: GraphicAsset) : ImageImportResult
    enum class Failure : ImageImportResult { TOO_LARGE, INVALID, UNAVAILABLE }
}
