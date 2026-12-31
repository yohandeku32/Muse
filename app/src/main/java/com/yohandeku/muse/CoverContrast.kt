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

// Sample the outer tenth of the cover so the central photo does not set the backdrop.
internal fun solidLightBackdrop(pixels:IntArray, side:Int):Int? {
    if(side<4 || pixels.size!=side*side) return null
    val band=maxOf(1,side/10)
    val channels=Array(3) { IntArray(256) }
    var edges=0
    var opaque=0
    fun edge(i:Int):Boolean {
        val x=i%side
        val y=i/side
        return x<band || y<band || x>=side-band || y>=side-band
    }
    for(i in pixels.indices) {
        if(!edge(i)) continue
        edges++
        val c=pixels[i]
        if(c ushr 24<128) continue
        opaque++
        for(j in 0..2) channels[j][(c ushr (16-8*j)) and 255]++
    }
    if(opaque*100<edges*75) return null
    fun median(hist:IntArray):Int {
        var sum=0
        for(i in hist.indices) {
            sum+=hist[i]
            if(sum*2>=opaque) return i
        }
        return 255
    }
    val r=median(channels[0])
    val g=median(channels[1])
    val b=median(channels[2])
    if(2126*r+7152*g+722*b<1500000) return null
    var matching=0
    var border=0
    for(i in pixels.indices) {
        val c=pixels[i]
        if(c ushr 24<128 ||
            kotlin.math.abs((c ushr 16 and 255)-r)>28 ||
            kotlin.math.abs((c ushr 8 and 255)-g)>28 ||
            kotlin.math.abs((c and 255)-b)>28) continue
        matching++
        if(edge(i)) border++
    }
    if(border*100<edges*72 || matching*100<pixels.size*40) return null
    return (255 shl 24) or (r shl 16) or (g shl 8) or b
}
