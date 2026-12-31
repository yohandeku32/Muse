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
}
