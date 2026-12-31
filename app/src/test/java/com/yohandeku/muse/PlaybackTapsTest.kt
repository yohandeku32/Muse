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
                assertEquals(125L,taps.tap(time,first))
            }
            val end=if(taps.pending) taps.consume(1180L) else first
            assertEquals(if(n%2==0) start else !start,end)
            assertEquals(0L,taps.tap(1400L,end))
            assertEquals(!end,taps.consume(1400L))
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

    @Test fun draggingBackHidesRowsBeforeClosed() {
        for(i in 0..22) assertEquals(0f,queueVisibility(i/100f),.0001f)
        for(i in 1..100) assertTrue(queueVisibility(i/100f)>=queueVisibility((i-1)/100f))
        assertEquals(1f,queueVisibility(1f),.0001f)
        assertFalse(settleOpen(.8f,450f))
        assertTrue(settleOpen(.1f,-450f))
        assertFalse(settleOpen(.2f,-5f))
        assertTrue(settleOpen(.9f,5f))
    }
    @Test fun repeatedTapsAcrossOldDeadlineKeepLatestIntent() {
        val taps=PlaybackTaps()
        taps.tap(0L,false)
        assertTrue(taps.consume(0L))
        for(time in listOf(60L,150L,240L)) assertEquals(125L,taps.tap(time,true))
        assertFalse(taps.consume(365L))
    }

    @Test fun skipsAccumulateAndRespectBounds() {
        var i=0
        repeat(23) { i=skipTarget(i,1,5,true) }
        assertEquals(3,i)
        assertEquals(2,skipTarget(i,-1,5,false))
        assertEquals(-1,skipTarget(4,1,5,false))
        assertEquals(-1,skipTarget(0,-1,5,true))
    }
}
