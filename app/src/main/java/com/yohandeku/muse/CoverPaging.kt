package com.yohandeku.muse

internal fun acceptCoverSwipe(origin:Int, active:Int, destination:Int, count:Int, cancelled:Boolean) =
    !cancelled && origin==active && destination in 0 until count && destination!=active

internal fun needsCenter(active:Int, page:Int, offset:Float) =
    active!=page || kotlin.math.abs(offset)>.0001f
