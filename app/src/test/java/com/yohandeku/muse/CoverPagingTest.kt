package com.yohandeku.muse

import org.junit.Assert.*
import org.junit.Test

class CoverPagingTest {
    @Test fun interruptedAnimationOnCorrectPageStillNeedsCentering() {
        for(offset in listOf(-.5f,-.1f,.01f,.5f)) assertTrue(needsCenter(2,2,offset))
        assertFalse(needsCenter(2,2,0f))
        assertTrue(needsCenter(5,2,0f))
    }
    @Test fun staleSwipeCannotOverrideNewPlayback() {
        assertFalse(acceptCoverSwipe(1,3,2,6,false))
        assertFalse(acceptCoverSwipe(1,1,2,6,true))
        assertFalse(acceptCoverSwipe(1,1,2,2,false))
        assertFalse(acceptCoverSwipe(1,1,1,3,false))
        assertTrue(acceptCoverSwipe(1,1,2,3,false))
        assertTrue(acceptCoverSwipe(1,1,0,3,false))
    }
}
