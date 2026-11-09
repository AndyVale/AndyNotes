package com.andyvale.notetaking.core.document

import kotlinx.serialization.Serializable

/** Owned recovery original; no source URI or filesystem path grants are persisted. */
@Serializable
data class ImportedSource(val assetId: String, val sha256: String, val mappingVersion: Int = 1)
