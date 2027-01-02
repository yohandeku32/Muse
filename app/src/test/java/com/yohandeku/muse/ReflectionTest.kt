package com.yohandeku.muse

import org.junit.Test
import org.junit.Assert.assertEquals

class ReflectionTest {
    @Test fun respectsCompactLayout() {
        assertEquals(48f,mirrorDepth(300f,48f,290f),0f)
    }
    @Test fun neverDrawBeyondCoverOrScreen() {
        assertEquals(0f,mirrorDepth(-1f,450f,290f),0f)
        assertEquals(92f,mirrorDepth(92f,450f,290f),0f)
        assertEquals(110f,mirrorDepth(340f,110f,290f),0f)
        assertEquals(290f,mirrorDepth(340f,450f,290f),0f)
    }
}
