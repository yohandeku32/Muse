package com.yohandeku.muse

import com.google.zxing.oned.Code128Writer
import java.util.Locale
import java.util.zip.CRC32

internal fun trackCode(uri:String):String =
    CRC32().apply { update(uri.toByteArray(Charsets.UTF_8)) }.value.toString().padStart(10,'0')

internal fun trackBars(code:String):BooleanArray = Code128Writer().encode(code)

internal data class TrackSpecs(val grade:String,val line:String,val rights:String?)

internal fun trackSpecs(mime:String?,bits:Int?,rate:Int?,kbps:Int?,rights:String?):TrackSpecs {
    val format=when(mime?.lowercase(Locale.ROOT)) {
        "audio/flac","audio/x-flac" -> "FLAC"
        "audio/alac","audio/x-alac" -> "ALAC"
        "audio/raw" -> "PCM"
        "audio/mpeg" -> "MP3"
        "audio/mp4a-latm","audio/aac" -> "AAC"
        "audio/opus" -> "Opus"
        "audio/vorbis" -> "Vorbis"
        else -> mime?.substringAfter('/')?.uppercase(Locale.ROOT) ?: "Audio"
    }
    val lossless=format in listOf("FLAC","ALAC","PCM")
    val grade=when {
        lossless && (bits ?: 0)>=24 -> "HI-RES"
        lossless -> "LOSSLESS"
        else -> "AUDIO"
    }
    val detail=buildList {
        add(format)
        if(lossless && bits!=null && bits in 1..64) add("$bits bit")
        if(!lossless && kbps!=null && kbps>0) add("$kbps kbps")
        if(rate!=null && rate>0) add((rate/1000.0).toString().removeSuffix(".0")+" kHz")
    }.joinToString(" · ")
    return TrackSpecs(grade,detail,rights?.trim()?.takeIf { it.isNotEmpty() })
}
