package com.andyvale.notetaking.feature.editor

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ScrollSpeedTest {
    @Test fun slowTraversalStaysLiveUntilAcceleration() {
        val speed = ScrollSpeed(0, 0f, 200)
        for (i in 1..100) assertFalse(speed.defer(i * 100L, i / 100f))
        assertTrue(speed.defer(10030, .94f))
        assertTrue(speed.defer(10060, .939f))
        assertFalse(speed.defer(10140, .936f))
        assertTrue(speed.defer(10170, .8f))
    }

    @Test fun quickSmallChangeStaysLive() {
        assertFalse(ScrollSpeed(0, 0f, 10).defer(16, .01f))
    }
}
