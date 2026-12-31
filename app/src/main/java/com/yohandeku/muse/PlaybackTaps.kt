package com.yohandeku.muse

import androidx.media3.common.Player

internal enum class PlaybackAction { PREPARE, RESTART, PLAY, PAUSE, NONE }

internal fun Player.wantsPlayback() = playWhenReady &&
    playbackState != Player.STATE_IDLE && playbackState != Player.STATE_ENDED

internal fun playbackAction(state:Int, requested:Boolean, target:Boolean) = when {
    !target -> if(requested) PlaybackAction.PAUSE else PlaybackAction.NONE
    state==Player.STATE_IDLE -> PlaybackAction.PREPARE
    state==Player.STATE_ENDED -> PlaybackAction.RESTART
    requested -> PlaybackAction.NONE
    else -> PlaybackAction.PLAY
}

// Main-thread only. The deadline stays fixed even if more taps arrive.
internal class PlaybackTaps {
    private var nextAllowed=0L
    var pending=false
        private set
    var target=false
        private set
    fun tap(now:Long,requested:Boolean):Long {
        target=if(pending) !target else !requested
        pending=true
        return (nextAllowed-now).coerceAtLeast(0L)
    }
    fun consume(now:Long):Boolean {
        pending=false
        nextAllowed=now+90L
        return target
    }
    fun reset() {
        pending=false
        nextAllowed=0L
    }
}
