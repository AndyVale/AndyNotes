package com.andyvale.notetaking.core.document

import kotlinx.serialization.Serializable

/** Tested native closed rectangle: RGB pen outline and independently specified fill opacity. */
@Serializable data class NativeRectangleStyle(val colorArgb:Long,val fillOpacity:Int,val strokeWidthPoints:Float=0f) {
    fun requireValid() = apply {
        require(colorArgb in 0xff000000L..0xffffffffL)
        require(fillOpacity in 0..255)
        require(strokeWidthPoints.isFinite() && strokeWidthPoints in 0f..100000f)
    }
}
