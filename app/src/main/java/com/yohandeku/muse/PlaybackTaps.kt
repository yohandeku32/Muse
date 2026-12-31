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

// Send the leading command immediately, then wait for a quiet interval.
internal class PlaybackTaps {
    private var nextAllowed=0L
    var pending=false
        private set
    var target=false
        private set
    fun tap(now:Long,requested:Boolean):Long {
        val burst=pending || now<nextAllowed
        target=if(pending) !target else !requested
        pending=true
        return if(burst) 125L else 0L
    }
    fun consume(now:Long):Boolean {
        pending=false
        nextAllowed=now+125L
        return target
    }
    fun reset() {
        pending=false
        nextAllowed=0L
    }
}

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
