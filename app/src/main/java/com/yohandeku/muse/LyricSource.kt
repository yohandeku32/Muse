package com.yohandeku.muse

import android.content.Context
import android.util.Xml
import org.xmlpull.v1.XmlPullParser
import java.nio.ByteBuffer

internal data class Verse(val ms: Long, val text: String)

// Nusa Music LyricsTimeline's latest-start lookup, reduced to a single lead voice.
internal fun List<Verse>.activeAt(ms: Long): Int {
    var lo = 0
    var hi = size
    while (lo < hi) {
        val mid = (lo + hi) ushr 1
        if (this[mid].ms <= ms) lo = mid + 1 else hi = mid
    }
    return lo - 1
}

private val stamp = Regex("""\[(\d{1,4}):(\d{2})(?:[.:](\d{1,3}))?]""")
private val subWord = Regex("""<\d+:\d{2}(?:[.:]\d+)?>""")
internal fun parseVerses(raw: String): List<Verse> {
    if (raw.trimStart().startsWith("<") && raw.contains("<tt")) return ttml(raw)
    val offset = Regex("""(?i)\[offset:\s*([+-]?\d+)]""").find(raw)?.groupValues?.get(1)?.toIntOrNull() ?: 0
    val timed = mutableListOf<Verse>()
    val plain = mutableListOf<Verse>()
    for (line in raw.lineSequence().take(5000)) {
        val text = line.replace(stamp,"").replace(subWord,"").trim()
        if (text.isEmpty() || (text.startsWith("[") && text.endsWith("]") && ':' in text)) continue
        plain.add(Verse(-1,text))
        for (tag in stamp.findAll(line)) {
            val (m,s,f) = tag.destructured
            timed.add(Verse((m.toLong()*60000+s.toLong()*1000+f.padEnd(3,'0').toLong()-offset).coerceAtLeast(0),text))
        }
    }
    return timed.sortedBy { it.ms }.ifEmpty { plain }
}

private fun ttml(raw: String): List<Verse> {
    require(!raw.contains("<!DOCTYPE",true))
    val xml = Xml.newPullParser()
    xml.setInput(raw.reader())
    val rows = mutableListOf<Verse>()
    var text: StringBuilder? = null
    var start = -1L
    while (xml.next() != XmlPullParser.END_DOCUMENT) {
        when (xml.eventType) {
            XmlPullParser.START_TAG -> if (xml.name == "p") {
                text = StringBuilder()
                val time = xml.getAttributeValue(null,"begin").orEmpty()
                start = when {
                    time.isBlank() -> -1L
                    time.endsWith("ms") -> time.dropLast(2).toDouble().toLong()
                    else -> (time.removeSuffix("s").split(':').fold(0.0) { t,x -> t*60+x.toDouble() }*1000).toLong()
                }
            }
            XmlPullParser.TEXT -> text?.append(xml.text)
            XmlPullParser.END_TAG -> if (xml.name == "p") {
                val line = text?.toString().orEmpty().trim()
                if (line.isNotEmpty()) rows.add(Verse(start,line))
                text = null
            }
        }
    }
    return rows.filter { it.ms >= 0 }.sortedBy { it.ms }.ifEmpty { rows }
}

internal fun readVerses(context: Context, song: Song): List<Verse> {
    val tags = context.contentResolver.openAssetFileDescriptor(song.uri,"r")?.use { fd ->
        fd.createInputStream().use { stream ->
            val channel = stream.channel
            EmbeddedLyricsReader(fd.length.takeIf { it > 0 } ?: channel.size()) { pos, count ->
                val buf = ByteBuffer.allocate(count)
                while (buf.hasRemaining()) {
                    require(channel.read(buf,fd.startOffset+pos+buf.position()) > 0)
                }
                buf.array()
            }.read()
        }
    }.orEmpty()
    var plain = emptyList<Verse>()
    for (tag in tags) {
        val rows = runCatching { parseVerses(tag) }.getOrNull() ?: continue
        if (rows.isEmpty()) continue
        if (rows.first().ms >= 0) return rows
        if (plain.isEmpty()) plain = rows
    }
    return plain
}
