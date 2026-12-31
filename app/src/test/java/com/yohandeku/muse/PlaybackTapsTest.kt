package com.yohandeku.muse

import androidx.media3.common.Player
import org.junit.Assert.*
import org.junit.Test

class PlaybackTapsTest {
    @Test fun bufferingCanPauseAndResumeWithoutPreparing() {
        assertEquals(PlaybackAction.PAUSE,playbackAction(Player.STATE_BUFFERING,true,false))
        assertEquals(PlaybackAction.PLAY,playbackAction(Player.STATE_BUFFERING,false,true))
        assertEquals(PlaybackAction.NONE,playbackAction(Player.STATE_BUFFERING,true,true))
    }
    @Test fun rapidBurstsPreserveLastIntent() {
        for(start in listOf(true,false)) for(n in 1..101) {
            val taps=PlaybackTaps()
            assertEquals(0L,taps.tap(1000L,start))
            val first=taps.consume(1000L)
            assertEquals(!start,first)
            for(i in 1 until n) {
                val time=1000L+i/2
                assertEquals(1090L-time,taps.tap(time,first))
            }
            val end=if(taps.pending) taps.consume(1090L) else first
            assertEquals(if(n%2==0) start else !start,end)
            assertEquals(0L,taps.tap(1200L,end))
            assertEquals(!end,taps.consume(1200L))
        }
    }
    @Test fun trackChangeClearsDelayedIntent() {
        val taps=PlaybackTaps()
        taps.tap(0,false)
        taps.consume(0)
        taps.tap(20,true)
        taps.reset()
        assertFalse(taps.pending)
        assertEquals(0L,taps.tap(21,false))
        assertTrue(taps.consume(21))
    }
    @Test fun recoverFromIdleOrEnd() {
        assertEquals(PlaybackAction.PREPARE,playbackAction(Player.STATE_IDLE,true,true))
        assertEquals(PlaybackAction.RESTART,playbackAction(Player.STATE_ENDED,true,true))
        assertEquals(PlaybackAction.PLAY,playbackAction(Player.STATE_READY,false,true))
    }
}
