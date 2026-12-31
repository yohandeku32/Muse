package com.yohandeku.muse

import org.junit.Assert.*
import org.junit.Test

class CoverContrastTest {
    @Test fun blueFlowerOnWhiteStaysLight() {
        assertTrue(isLightCover(IntArray(100) { if(it<80) 0xffeef3fa.toInt() else 0xff0050bf.toInt() }))
    }
    @Test fun darkArtAndTransparentFramesAreNotWhite() {
        assertFalse(isLightCover(IntArray(100) { if(it<30) -1 else 0xff040404.toInt() }))
        assertFalse(isLightCover(IntArray(100)))
    }
    @Test fun ignoreSmallVideoJitter() {
        assertFalse(toneChanged(.3f,.4f,.2f,.31f,.39f,.22f))
        assertTrue(toneChanged(.3f,.4f,.2f,.42f,.39f,.22f))
    }

    @Test fun yellowArtworkKeepsBorderColorAroundCentralPhoto() {
        val yellow=0xffffe98a.toInt()
        val cover=IntArray(1600) {
            if(it%40 in 8..31 && it/40 in 8..31) 0xff271659.toInt() else yellow
        }
        assertFalse(isLightCover(cover))
        assertEquals(yellow,solidLightBackdrop(cover,40))
    }
    @Test fun lightColorsTolerateSmallCompressionNoise() {
        for(c in listOf(0xfff7adc4.toInt(),0xff98daff.toInt(),0xffabefbe.toInt())) {
            assertEquals(c,solidLightBackdrop(IntArray(1600) { if(it%4==0) c-4 else c },40))
        }
    }
    @Test fun darkMixedTransparentAndThinBordersStayOut() {
        assertNull(solidLightBackdrop(IntArray(1600) { 0xff281941.toInt() },40))
        assertNull(solidLightBackdrop(IntArray(1600),40))
        assertNull(solidLightBackdrop(IntArray(1600) { if(it%2==0) -1 else 0xffffce00.toInt() },40))
        assertNull(solidLightBackdrop(IntArray(1600) {
            if(it%40 in 4..35 && it/40 in 4..35) 0xff232323.toInt() else 0xffffda51.toInt()
        },40))
    }
}
