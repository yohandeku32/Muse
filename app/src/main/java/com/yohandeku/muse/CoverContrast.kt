package com.yohandeku.muse

// Decide polarity from the whole cover, not the brightest or most saturated pixel.
internal fun isLightCover(pixels:IntArray):Boolean {
    var visible=0
    var white=0
    for(c in pixels) {
        if((c ushr 24)<128) continue
        visible++
        val r=c ushr 16 and 255
        val g=c ushr 8 and 255
        val b=c and 255
        if(2126*r+7152*g+722*b>=2040000 && maxOf(r,g,b)-minOf(r,g,b)<=52) white++
    }
    return visible>0 && white*100>=visible*58
}

internal fun toneChanged(r:Float,g:Float,b:Float,nr:Float,ng:Float,nb:Float):Boolean =
    maxOf(kotlin.math.abs(r-nr),kotlin.math.abs(g-ng),kotlin.math.abs(b-nb))>=.025f
