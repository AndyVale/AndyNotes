package com.andyvale.notetaking.core.document

import kotlinx.serialization.Serializable

/** The supported unconfigured Xournal++ 1.3.8 paper styles. */
@Serializable enum class XoppPaperStyle { PLAIN, LINED, RULED, GRAPH, DOTTED }
