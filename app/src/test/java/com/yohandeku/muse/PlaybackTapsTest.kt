package com.yohandeku.muse

import androidx.media3.common.Player
import androidx.media3.common.PlaybackException
import org.junit.Assert.*
import org.junit.Test

class PlaybackTapsTest {
    @Test fun mediaStoreRetryOnlyForMissingFiles() {
        var attempts=0
        fun retry():Long { attempts++; return 123L }
        assertEquals(5L,openLocalAudio({5L},::retry))
        assertEquals(123L,openLocalAudio({ throw java.io.IOException(java.io.FileNotFoundException()) },::retry))
        for(failure in listOf(java.io.IOException("other"),java.io.IOException(SecurityException()))) {
            assertSame(failure,runCatching { openLocalAudio({throw failure},::retry) }.exceptionOrNull())
        }
        assertEquals(1,attempts)
    }

    @Test fun unresolvedMediaStoreRowPreservesOriginalError() {
        val failure=java.io.FileNotFoundException()
        assertSame(failure,runCatching { openLocalAudio({throw failure},{null}) }.exceptionOrNull())
        var attempts=0
        val result=runCatching { openLocalAudio({throw failure},{ attempts++; throw failure }) }
        assertSame(failure,result.exceptionOrNull())
        assertEquals(1,attempts)
    }

    @Test fun transientOutputErrorsRetryOnceOnlyWhileRequested() {
        for(code in listOf(PlaybackException.ERROR_CODE_DECODING_RESOURCES_RECLAIMED,
            PlaybackException.ERROR_CODE_AUDIO_TRACK_INIT_FAILED,
            PlaybackException.ERROR_CODE_AUDIO_TRACK_WRITE_FAILED,
            PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
            PlaybackException.ERROR_CODE_DECODING_FAILED)) {
            assertTrue(retryOutput(code,true,false))
            assertFalse(retryOutput(code,false,false))
            assertFalse(retryOutput(code,true,true))
        }
        assertFalse(retryOutput(PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND,true,false))
        assertFalse(retryOutput(PlaybackException.ERROR_CODE_IO_NO_PERMISSION,true,false))
    }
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
                assertEquals(1080L-time,taps.tap(time,first))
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
    @Test fun continuousTapsNeverExtendDeadlineOrTrustStaleCallbacks() {
        val taps=PlaybackTaps()
        taps.tap(0L,false)
        assertTrue(taps.consume(0L))
        assertEquals(60L,taps.tap(20L,false))
        assertFalse(taps.target)
        assertEquals(30L,taps.tap(50L,false))
        assertTrue(taps.target)
        assertEquals(1L,taps.tap(79L,true))
        assertFalse(taps.consume(80L))
        assertEquals(70L,taps.tap(90L,true))
        assertTrue(taps.consume(160L))
        assertEquals(0L,taps.tap(250L,true))
        assertFalse(taps.consume(250L))
    }

    @Test fun burstsAcrossMultipleWindowsEndOnTheLastTap() {
        for(start in listOf(false,true)) for(n in 1..100) {
            val taps=PlaybackTaps()
            var current=start
            var deadline=0L
            repeat(n) { i ->
                val now=i*13L
                if(taps.pending && now>=deadline) current=taps.consume(deadline)
                val wait=taps.tap(now,current)
                deadline=now+wait
                assertTrue(wait in 0L..80L)
                if(wait==0L) current=taps.consume(now)
            }
            if(taps.pending) current=taps.consume(deadline)
            assertEquals(if(n%2==0) start else !start,current)
        }
    }

    @Test fun releaseVelocityUsesPanelTravelAndStaysBounded() {
        assertEquals(2f,panelVelocity(-800f,400f),.001f)
        assertEquals(-5f,panelVelocity(8000f,100f),.001f)
        assertEquals(0f,panelVelocity(0f,0f),.001f)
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
