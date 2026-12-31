package com.yohandeku.muse

import android.content.Context
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.util.LruCache
import java.nio.ByteBuffer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val labels=LruCache<Uri,String>(512)
private fun ByteBuffer.byteAt(i:Int)=get(i).toInt() and 255

// STREAMINFO stores bits-per-sample minus one across bytes 12 and 13.
private fun flac(data:ByteBuffer):Int? {
    val offset=when {
        data.limit()==34 -> 0
        data.limit()>=42 && data.getInt(0)==0x664c6143 -> 8
        else -> return null
    }
    return (((data.byteAt(offset+12) and 1) shl 4) or (data.byteAt(offset+13) shr 4))+1
}

private fun depth(format:MediaFormat):Int? {
    val mime=format.getString(MediaFormat.KEY_MIME)
    val config=format.getByteBuffer("csd-0")?.slice()
    val declared=if(format.containsKey("bits-per-sample")) format.getInteger("bits-per-sample") else null
    return when(mime) {
        "audio/flac" -> config?.let(::flac) ?: declared
        "audio/alac" -> when {
            config==null -> declared
            config.limit()==24 -> config.byteAt(5)
            config.limit()>=36 && config.getInt(4)==0x616c6163 -> config.byteAt(17)
            else -> declared
        }
        "audio/raw" -> declared ?: when {
            !format.containsKey(MediaFormat.KEY_PCM_ENCODING) -> null
            else -> when(format.getInteger(MediaFormat.KEY_PCM_ENCODING)) {
                android.media.AudioFormat.ENCODING_PCM_16BIT -> 16
                android.media.AudioFormat.ENCODING_PCM_24BIT_PACKED -> 24
                android.media.AudioFormat.ENCODING_PCM_32BIT,
                android.media.AudioFormat.ENCODING_PCM_FLOAT -> 32
                else -> null
            }
        }
        else -> null
    }
}

internal suspend fun quality(context:Context,uri:Uri):String {
    labels.get(uri)?.let { return it }
    return withContext(Dispatchers.IO) {
        val reader=MediaExtractor()
        try {
            reader.setDataSource(context,uri,null)
            val bits=(0 until reader.trackCount).firstNotNullOfOrNull { depth(reader.getTrackFormat(it)) }
            val result=when(bits ?: 0) {
                in 24..32 -> "Hi-Res Lossless"
                in 8..23 -> "Lossless"
                else -> ""
            }
            labels.put(uri,result)
            result
        } catch (_:Exception) { "" } finally { reader.release() }
    }
}
