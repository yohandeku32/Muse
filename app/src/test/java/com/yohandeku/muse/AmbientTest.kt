package com.yohandeku.muse

import org.junit.Assert.*
import org.junit.Test

class AmbientTest {
    @Test fun preservesIvory() {
        assertArrayEquals(IntArray(16){0xfff4c0},ambientZones(IntArray(1024){0xfff4c0},1f,1f))
    }
    @Test fun followsVisibleEdges() {
        val frame=IntArray(1024){when(it%32){in 0..7->0xff0000;in 24..31->255;else->0}}
        val zones=ambientZones(frame,1f,1f)
        assertTrue(zones[0]>0x900000)
        assertTrue(zones[15] in 145..255)
        assertArrayEquals(IntArray(16),ambientZones(frame,3f,1f))
    }
}
