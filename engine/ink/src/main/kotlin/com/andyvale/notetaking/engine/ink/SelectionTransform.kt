package com.andyvale.notetaking.engine.ink

import android.graphics.Matrix
import com.andyvale.notetaking.core.document.StrokeTransform

/** Cached previews use these coefficients; path-only side stretches use worker-built meshes. */
internal fun StrokeTransform.toMatrix() = Matrix().apply {
    setValues(floatArrayOf(a,b,tx,c,d,ty,0f,0f,1f))
}
