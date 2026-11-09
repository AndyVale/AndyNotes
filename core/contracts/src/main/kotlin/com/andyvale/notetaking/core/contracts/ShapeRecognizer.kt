package com.andyvale.notetaking.core.contracts

import com.andyvale.notetaking.core.document.DocumentElement
import com.andyvale.notetaking.core.document.ShapeGeometry

/** CPU-only, replaceable recognizer. Null means preserve freehand. Call on a bounded worker. */
fun interface ShapeRecognizer {
    /** Version of the fitting algorithm, independent from the stored geometry schema. */
    val version: Int get() = 1
    fun recognize(source: DocumentElement.InkStroke): ShapeGeometry?
}
