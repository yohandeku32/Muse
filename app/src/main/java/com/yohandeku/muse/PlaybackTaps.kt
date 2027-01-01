package com.yohandeku.muse

import androidx.media3.common.Player
import androidx.media3.common.PlaybackException

internal fun retryOutput(code:Int,requested:Boolean,alreadyRetried:Boolean):Boolean =
    requested && !alreadyRetried && when(code) {
        PlaybackException.ERROR_CODE_AUDIO_TRACK_INIT_FAILED,
        PlaybackException.ERROR_CODE_AUDIO_TRACK_WRITE_FAILED,
        PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
        PlaybackException.ERROR_CODE_DECODING_RESOURCES_RECLAIMED,
        PlaybackException.ERROR_CODE_DECODING_FAILED -> true
        else -> false
    }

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

// The first tap is immediate. Further taps share a fixed deadline so a
// continuous burst cannot postpone playback indefinitely.
internal class PlaybackTaps {
    private var nextAllowed=0L
    var pending=false
        private set
    var target=false
        private set
    fun tap(now:Long,requested:Boolean):Long {
        target=if(pending || now<nextAllowed) !target else !requested
        pending=true
        return (nextAllowed-now).coerceAtLeast(0L)
    }
    fun consume(now:Long):Boolean {
        pending=false
        nextAllowed=now+80L
        return target
    }
    fun reset() {
        pending=false
        nextAllowed=0L
    }
}

internal fun panelVelocity(speedDp:Float,travelDp:Float):Float =
    (-speedDp/travelDp.coerceAtLeast(1f)).coerceIn(-5f,5f)

internal fun settleOpen(position:Float,speedDp:Float):Boolean =
    if(kotlin.math.abs(speedDp)>320f) speedDp<0f else position>=.5f

internal fun queueVisibility(progress:Float):Float {
    val t=((progress-.22f)/.5f).coerceIn(0f,1f)
    return t*t*(3f-2f*t)
}

internal fun skipTarget(current:Int,step:Int,count:Int,loop:Boolean):Int {
    val to=current+step
    return when {
        to in 0 until count -> to
        step>0 && loop && count>0 -> 0
        else -> -1
    }
}
