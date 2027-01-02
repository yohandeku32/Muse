package com.yohandeku.muse
import org.junit.Test
import org.junit.Assert.*

class ReflectionTest {
    @Test fun uniformFrameStaysUniform() {
        val data=artworkSample(IntArray(1024){0x112233},1f,2f)
        assertTrue(data.all { it==0x112233 })
    }
    @Test fun mirrorsOnlyVerticalAxisAndPreservesAmbient() {
        val pixels=IntArray(1024) { (it/32 shl 16) or (it%32) }
        val data=artworkSample(pixels,1f,1f)
        assertArrayEquals(ambientZones(pixels,1f,1f),data.copyOf(16))
        assertTrue(data[16] shr 16 > data.last() shr 16)
        assertTrue((data[16] and 255)<(data[31] and 255))
        assertTrue((artworkSample(pixels,2f,1f)[16] and 255)>6)
    }
}