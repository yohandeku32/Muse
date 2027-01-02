package com.yohandeku.muse

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.unit.IntSize
import kotlinx.coroutines.flow.collectLatest
import kotlin.math.exp
import kotlin.math.sqrt

// RMS preserves small bright highlights. Overlapping windows soften zone boundaries.
internal fun ambientZones(pixels:IntArray,scaleX:Float,scaleY:Float):IntArray {
    return IntArray(16) { i ->
        val x=(16+(i%4*8-12)/scaleX).toInt()
        val y=(16+(i/4*8-12)/scaleY).toInt()
        val dx=(6/scaleX).toInt().coerceAtLeast(1)
        val dy=(6/scaleY).toInt().coerceAtLeast(1)
        var r=0; var g=0; var b=0; var n=0
        for(row in maxOf(0,y-dy) until minOf(32,y+dy)) {
            for(col in maxOf(0,x-dx) until minOf(32,x+dx)) {
                val p=pixels[row*32+col]
                val red=p shr 16 and 255
                val green=p shr 8 and 255
                val blue=p and 255
                r+=red*red; g+=green*green; b+=blue*blue; n++
            }
        }
        fun rms(sum:Int)=sqrt(sum.toDouble()/n).toInt()
        (rms(r) shl 16) or (rms(g) shl 8) or rms(b)
    }
}

// Interpolate only the tiny texture. No frame state is read by the player composition.
@Composable internal fun AmbientLight(zones:State<IntArray?>,light:Boolean) {
    val map=remember(zones,light) { Bitmap.createBitmap(4,4,Bitmap.Config.ARGB_8888) }
    val image=remember(map) { map.asImageBitmap() }
    var revision by remember(map) { mutableIntStateOf(0) }
    LaunchedEffect(map) {
        val channels=FloatArray(48)
        val colors=IntArray(16)
        var opacity=0f
        var last=0L
        snapshotFlow { zones.value }.collectLatest { target ->
            if(target==null && opacity==0f) return@collectLatest
            do {
                val now=withFrameNanos { it }
                val factor=1f-exp(-((now-last).coerceAtMost(32_000_000L)/72_000_000f))
                last=now
                opacity+=((if(target==null) 0f else 1f)-opacity)*factor
                var changing=if(target==null) opacity>.003f else opacity<.997f
                for(i in colors.indices) {
                    val gain=if(light) .44f else .94f-i.div(4)*.135f
                    val floor=if(light) 142f else 0f
                    var rgb=0
                    for(c in 0..2) {
                        val k=i*3+c
                        if(target!=null) {
                            val value=floor+gain*(target[i] shr (16-8*c) and 255)
                            val delta=value-channels[k]
                            if(kotlin.math.abs(delta)>1f) changing=true
                            channels[k]+=delta*(if(opacity<=factor) 1f else factor)
                        }
                        rgb=(rgb shl 8) or channels[k].toInt()
                    }
                    colors[i]=((opacity*228).toInt() shl 24) or rgb
                }
                map.setPixels(colors,0,4,0,0,4,4)
                revision++
            } while(changing)
        }
    }
    Canvas(Modifier.fillMaxSize()) {
        if(revision>0) drawImage(image,dstSize=IntSize(size.width.toInt(),size.height.toInt()),filterQuality=FilterQuality.Low)
    }
}

// Keep the 4x4 ambient prefix. Mirror the visible crop, widening the
// averaging window with distance from the seam. Runs on Dispatchers.Default.
internal fun artworkSample(pixels:IntArray,sx:Float,sy:Float):IntArray {
    val result=ambientZones(pixels,sx,sy).copyOf(16+256)
    for(y in 0..15) for(x in 0..15) {
        val cx=16+(2*x-15)/sx
        val cy=16+(15-2*y)/sy
        val radius=1+y/3
        var r=0; var g=0; var b=0; var n=0
        for(j in -radius..radius) for(i in -radius..radius) {
            val col=(cx+i/sx).toInt().coerceIn(0,31)
            val row=(cy+j/sy).toInt().coerceIn(0,31)
            val p=pixels[row*32+col]
            r+=p shr 16 and 255
            g+=p shr 8 and 255
            b+=p and 255
            n++
        }
        result[16+y*16+x]=((r/n) shl 16) or ((g/n) shl 8) or (b/n)
    }
    return result
}

@Composable internal fun LiveReflection(sample:State<IntArray?>,modifier:Modifier,strength:()->Float) {
    val map=remember(sample) { Bitmap.createBitmap(16,16,Bitmap.Config.ARGB_8888) }
    val image=remember(map) { map.asImageBitmap() }
    var revision by remember(map) { mutableIntStateOf(0) }
    LaunchedEffect(map) {
        val colors=IntArray(256)
        val channels=FloatArray(768)
        var last=0L
        var opacity=0f
        snapshotFlow { sample.value }.collectLatest { target ->
            if(target==null && opacity==0f) return@collectLatest
            do {
                val now=withFrameNanos { it }
                val mix=1f-exp(-((now-last).coerceAtMost(32_000_000L)/42_000_000f))
                last=now
                val first=opacity==0f
                opacity+=((if(target==null) 0f else 1f)-opacity)*mix
                var changing=if(target==null) opacity>.003f else opacity<.997f
                for(i in colors.indices) {
                    var rgb=0
                    for(c in 0..2) {
                        val k=i*3+c
                        if(target!=null) {
                            val delta=(target[16+i] shr (16-8*c) and 255)-channels[k]
                            if(kotlin.math.abs(delta)>1f) changing=true
                            channels[k]+=delta*(if(first) 1f else mix)
                        }
                        rgb=(rgb shl 8) or channels[k].toInt()
                    }
                    val fade=1f-i.div(16)/15f
                    colors[i]=((255*opacity*fade*fade).toInt() shl 24) or rgb
                }
                map.setPixels(colors,0,16,0,0,16,16)
                revision++
            } while(changing)
        }
    }
    Canvas(modifier) {
        if(revision>0) drawImage(image,dstSize=IntSize(size.width.toInt(),size.height.toInt()),
            alpha=strength(),filterQuality=FilterQuality.Low)
    }
}
