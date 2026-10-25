package com.andyvale.notetaking.core.document

import java.nio.ByteBuffer
import org.junit.Assert.*
import org.junit.Test

class PackedStrokeSamplesTest {
    @Test fun keepsMissingValuesTimingInterpolationAndFloatBits() {
        val bytes=ByteBuffer.allocate(64)
        bytes.putFloat(-0.0f).putFloat(2.5f).putLong(7L).putFloat(0f).putFloat(0f).putFloat(1.25f).putInt(13)
        bytes.putFloat(3f).putFloat(-4f).putLong(9L).putFloat(.7f).putFloat(.2f).putFloat(0f).putInt(3)
        val packed=PackedStrokeSamples.fromImmutableBuffer(bytes,0,2)
        assertEquals(StrokeSample(-0.0f,2.5f,7,0f,null,1.25f,true),packed[0])
        assertEquals(StrokeSample(3f,-4f,9,.7f,.2f,null,false),packed[1])
        val encoded=java.io.ByteArrayOutputStream();packed.copyEncodedTo(encoded)
        assertArrayEquals(bytes.array(),encoded.toByteArray())
    }
    @Test fun rejectsInvalidBoundsFlagsAndNonFiniteInput() {
        val bytes=ByteBuffer.allocate(32)
        bytes.putFloat(0,Float.NaN)
        assertTrue(runCatching { PackedStrokeSamples.fromImmutableBuffer(bytes,0,1) }.isFailure)
        bytes.putFloat(0,0f);bytes.putInt(28,16)
        assertTrue(runCatching { PackedStrokeSamples.fromImmutableBuffer(bytes,0,1) }.isFailure)
        assertTrue(runCatching { PackedStrokeSamples.fromImmutableBuffer(bytes,0,2) }.isFailure)
    }
}
