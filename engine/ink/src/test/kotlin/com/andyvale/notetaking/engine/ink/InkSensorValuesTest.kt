package com.andyvale.notetaking.engine.ink

import kotlin.math.PI
import org.junit.Assert.*
import org.junit.Test

class InkSensorValuesTest {
    @Test fun negativeAndBoundaryAnglesStayInTheNativeHalfOpenRange() {
        val turn=(2*PI).toFloat()
        for(value in listOf(-1000f,-turn,-PI.toFloat(),-(PI/2).toFloat(),-1f,-.000001f,0f,1f,PI.toFloat(),turn,1000f)) {
            val result=normalizedInkOrientation(value)
            assertTrue("$value -> $result",result>=0f && result<turn)
        }
        assertEquals((3*PI/2).toFloat(),normalizedInkOrientation(-(PI/2).toFloat()),.000001f)
        assertEquals(0f,normalizedInkOrientation(turn),0f)
        assertEquals(1.25f,normalizedInkOrientation(1.25f),0f)
    }
    @Test fun androidStylusDirectionsMatchThePinnedSdkAdapter() {
        assertEquals(0f,androidToInkOrientation(-(PI/2).toFloat()),.000001f)
        assertEquals((PI/2).toFloat(),androidToInkOrientation(0f),.000001f)
        assertEquals(PI.toFloat(),androidToInkOrientation((PI/2).toFloat()),.000001f)
        assertEquals((3*PI/2).toFloat(),androidToInkOrientation(-PI.toFloat()),.000001f)
    }
}
