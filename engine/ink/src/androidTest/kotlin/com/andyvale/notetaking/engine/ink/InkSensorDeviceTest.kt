package com.andyvale.notetaking.engine.ink

import com.andyvale.notetaking.core.document.*
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.PI

class InkSensorDeviceTest {
    @Test fun legacyNegativeOrientationAndRawSensorRangesRenderWithoutChangingSource() {
        val original=listOf(
            StrokeSample(10f,20f,0,1.2f,2f,-(PI/2).toFloat()),
            StrokeSample(30f,25f,20,.5f,-.1f,-1f),
            StrokeSample(50f,30f,40,.5f,.1f,(2*PI).toFloat()),
        )
        val source=DocumentElement.InkStroke("legacy",InkBrush(InkBrushFamily.PRESSURE_PEN,0xff000000,1f,.01f),original,0)
        val rendered=source.toSdkStroke()
        assertEquals(original,source.samples)
        assertEquals(1f,rendered.inputs[0].pressure,0f)
        assertEquals((PI/2).toFloat(),rendered.inputs[0].tiltRadians,0f)
        assertEquals((3*PI/2).toFloat(),rendered.inputs[0].orientationRadians,.000001f)
        assertEquals(0f,rendered.inputs[1].tiltRadians,0f)
        assertTrue(rendered.inputs[1].orientationRadians>=0f)
        assertEquals(0f,rendered.inputs[2].orientationRadians,0f)
        val unknown=source.copy(samples=original.map { it.copy(pressure=null,tiltRadians=null,orientationRadians=null) }).toSdkStroke()
        assertFalse(unknown.inputs[0].hasOrientation)
        assertFalse(unknown.inputs[0].hasPressure)
        assertFalse(unknown.inputs[0].hasTilt)
    }
}
