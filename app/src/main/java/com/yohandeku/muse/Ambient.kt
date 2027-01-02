package com.yohandeku.muse

import android.graphics.Bitmap
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.unit.dp
import kotlin.math.ceil
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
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


internal fun mirrorDepth(available:Float,cover:Float,limit:Float)=
    minOf(available,cover,limit).coerceAtLeast(0f)

// Record once, retaining the AndroidView's hardware display list. Both
// draws reference the same video texture; no readback or second player.
internal fun Modifier.mirrorSource(layer:GraphicsLayer)=drawWithContent {
    layer.record { this@drawWithContent.drawContent() }
    drawLayer(layer)
}

@Composable internal fun ArtworkMirror(source:GraphicsLayer,coverHeight:androidx.compose.ui.unit.Dp,modifier:Modifier,
    light:Boolean,strength:()->Float) {
    val soft=rememberGraphicsLayer()
    val diffuse=rememberGraphicsLayer()
    val paper=if(light) Color.White else Color.Black
    val modern=android.os.Build.VERSION.SDK_INT>=31
    // Extend only the drawing area upward, preserving the controls' layout.
    val feather=24.dp
    Canvas(modifier.layout { measurable,c ->
        val extra=feather.roundToPx()
        val child=measurable.measure(c.copy(minHeight=c.maxHeight+extra,maxHeight=c.maxHeight+extra))
        layout(child.width,c.maxHeight) { child.place(0,-extra) }
    }.graphicsLayer {
        alpha=strength().coerceIn(0f,1f)
        compositingStrategy=CompositingStrategy.Offscreen
        clip=true
    }) {
        val seam=coverHeight.roundToPx().toFloat()
        val edge=feather.roundToPx().toFloat()
        val h=size.height-edge
        if(h<1f) return@Canvas
        drawRect(paper)
        // Blur both sides together before feathering into the original video.
        fun DrawScope.mirror() {
            clipRect(right=source.size.width.toFloat(),bottom=edge) { translate(top=edge-seam) { drawLayer(source) } }
            translate(top=edge+seam) {
                scale(1f,-1f,Offset.Zero) { drawLayer(source) }
            }
        }
        fun DrawScope.pass(node:GraphicsLayer,step:Int,radius:Float,from:Float,to:Float) {
            val w=ceil(size.width/step).toInt().coerceAtLeast(1)
            val rows=ceil(size.height/step).toInt().coerceAtLeast(1)
            val sx=w/size.width
            val sy=rows/size.height
            node.compositingStrategy=androidx.compose.ui.graphics.layer.CompositingStrategy.Offscreen
            node.renderEffect=if(modern) BlurEffect(radius*sx,radius*sy,TileMode.Clamp) else null
            node.record(androidx.compose.ui.unit.Density(density,fontScale),layoutDirection,IntSize(w,rows)) {
                scale(sx,sy,Offset.Zero) { mirror() }
                if(to>from) drawRect(Brush.verticalGradient(listOf(Color.Transparent,Color.Black),
                    startY=(edge+from*h)*sy,endY=(edge+to*h)*sy),blendMode=BlendMode.DstIn)
            }
            scale(1f/sx,1f/sy,Offset.Zero) { drawLayer(node) }
        }
        pass(soft,if(modern) 2 else 5,6.dp.toPx(),0f,0f)
        pass(diffuse,if(modern) 4 else 14,22.dp.toPx(),.08f,.58f)
        drawRect(Brush.verticalGradient(
            0f to paper.copy(alpha=0f),.15f to paper.copy(alpha=.34f),
            .44f to paper.copy(alpha=.71f),.87f to paper,1f to paper,
            startY=edge,endY=size.height))
        drawRect(Brush.verticalGradient(
            0f to Color.Transparent,.25f to Color.Black.copy(alpha=.16f),
            .75f to Color.Black.copy(alpha=.84f),1f to Color.Black,
            endY=edge),blendMode=BlendMode.DstIn)
    }
}
