package com.yohandeku.muse

import android.content.Context
import android.media.MediaExtractor
import android.media.MediaFormat
import android.util.LruCache
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import kotlinx.coroutines.*
import kotlin.math.round

private val specCache=LruCache<String,TrackSpecs>(64)
internal fun readSpecs(context:Context,song:Song):TrackSpecs? {
    val extractor=MediaExtractor()
    try {
        extractor.setDataSource(context,song.uri,null)
        for(i in 0 until extractor.trackCount) {
            val f=extractor.getTrackFormat(i)
            val mime=f.getString(MediaFormat.KEY_MIME) ?: continue
            if(!mime.startsWith("audio/")) continue
            fun number(key:String)=if(f.containsKey(key)) f.getInteger(key) else null
            val bits=number("bits-per-sample") ?: number("bit-depth") ?: if(android.os.Build.VERSION.SDK_INT>=31) {
                try {
                    android.media.MediaMetadataRetriever().use { tags ->
                        tags.setDataSource(context,song.uri)
                        tags.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_BITS_PER_SAMPLE)?.toIntOrNull()
                    }
                } catch(_:Exception) { null }
            } else null
            return trackSpecs(mime,bits,number(MediaFormat.KEY_SAMPLE_RATE),
                number(MediaFormat.KEY_BIT_RATE)?.div(1000),f.getString("copyright"))
        }
        return null
    } finally { extractor.release() }
}

@Composable internal fun QueueDetails(song:Song,ink:Color,progress:Float,extent:Dp) {
    val context=LocalContext.current.applicationContext
    val uri=song.uri.toString()
    val code=remember(uri) { trackCode(uri) }
    val bars=remember(code) { trackBars(code) }
    val details by produceState(specCache.get(uri),uri) {
        if(value==null) {
            delay(100)
            value=withContext(Dispatchers.IO) {
                try { readSpecs(context,song)?.also { specCache.put(uri,it) } }
                catch(e:CancellationException) { throw e }
                catch(_:Exception) { null }
            }
        }
    }
    val sub=ink.copy(alpha=.79f)
    Column(Modifier.fillMaxWidth().height(extent*progress).graphicsLayer {
        clip=true
        alpha=((progress-.25f)/.75f).coerceIn(0f,1f)
    }) {
        Row(Modifier.fillMaxWidth().weight(1f),verticalAlignment=Alignment.CenterVertically) {
            Column(Modifier.weight(1.46f).padding(end=8.dp)) {
                Text("MUSE "+code.takeLast(5).chunked(3).joinToString("-")+"    "+time(song.duration),
                    color=ink,fontWeight=FontWeight.Bold,fontSize=13.sp,lineHeight=18.sp,maxLines=1)
                Row(verticalAlignment=Alignment.CenterVertically) {
                    Canvas(Modifier.size(19.dp,12.dp)) {
                        for(j in 0..2) {
                            val path=androidx.compose.ui.graphics.Path()
                            val x=size.width*j*.18f
                            path.moveTo(x,center.y)
                            path.cubicTo(x+size.width*.2f,-size.height*.65f,x+size.width*.4f,size.height*1.65f,x+size.width*.62f,center.y)
                            drawPath(path,sub,style=androidx.compose.ui.graphics.drawscope.Stroke(1.dp.toPx()))
                        }
                    }
                    Text(details?.grade ?: "AUDIO",Modifier.padding(start=5.dp),color=sub,
                        fontSize=10.sp,lineHeight=16.sp,letterSpacing=1.8.sp,maxLines=1)
                }
                Text(details?.line ?: song.album,color=sub,fontSize=12.sp,lineHeight=16.sp,maxLines=1,overflow=TextOverflow.Ellipsis)
                Text(details?.rights ?: song.artist,color=sub,fontSize=12.sp,lineHeight=16.sp,maxLines=1,overflow=TextOverflow.Ellipsis)
            }
            Column(Modifier.weight(1f),horizontalAlignment=Alignment.CenterHorizontally) {
                Canvas(Modifier.fillMaxWidth().height(38.dp)) {
                    val module=size.width/bars.size
                    bars.forEachIndexed { i,bar ->
                        if(bar) {
                            val x=round(i*module)
                            drawRect(ink.copy(.88f),Offset(x,0f),Size(round((i+1)*module)-x,size.height))
                        }
                    }
                }
                Text(code.chunked(5).joinToString(" "),fontFamily=FontFamily.Monospace,
                    color=sub,fontSize=10.sp,lineHeight=16.sp,letterSpacing=1.3.sp,maxLines=1)
            }
        }
        HorizontalDivider(color=ink.copy(.32f),thickness=.7.dp)
    }
}
