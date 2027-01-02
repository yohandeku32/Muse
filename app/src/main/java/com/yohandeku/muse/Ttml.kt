package com.yohandeku.muse

import org.w3c.dom.Element
import org.w3c.dom.Node
import org.xml.sax.InputSource
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.math.roundToLong

internal data class Syllable(val from: Int, val until: Int, val start: Long, val end: Long) {
    fun progress(now: Long) = ((now-start).toFloat()/(end-start)).coerceIn(0f,1f)
}

// As in Nusa Music normalizeTtml, preserve authored spaces and round fractional clocks.
private fun String.clock(): Long? {
    val value = trim()
    if (value.isEmpty()) return null
    val ms = when {
        value.endsWith("ms") -> value.dropLast(2).toDoubleOrNull() ?: return null
        else -> value.removeSuffix("s").split(':').fold(0.0) { acc,part ->
            acc*60 + (part.toDoubleOrNull() ?: return null)
        } * 1000
    }
    return if (ms in 0.0..Int.MAX_VALUE.toDouble()) ms.roundToLong() else null
}

private fun Element.finish(start: Long?) = getAttribute("end").clock()
    ?: start?.let { base -> getAttribute("dur").clock()?.plus(base) }

private val spaces = Regex("\\s+")
internal fun ttml(raw: String): List<Verse> {
    require(!raw.contains("<!DOCTYPE",true) && !raw.contains("<!ENTITY",true))
    val builder = DocumentBuilderFactory.newInstance().apply { isNamespaceAware=true }.newDocumentBuilder()
    builder.setEntityResolver { _,_ -> InputSource("".reader()) }
    val doc = builder.parse(InputSource(raw.reader()))
    val paragraphs = doc.getElementsByTagNameNS("*","p")
    val rows = mutableListOf<Verse>()
    for (i in 0 until paragraphs.length) {
        val p = paragraphs.item(i) as Element
        val start = p.getAttribute("begin").clock()
        val end = p.finish(start)
        val text = StringBuilder()
        val spans = mutableListOf<Syllable>()
        fun visit(node: Node, depth: Int) {
            require(depth < 64)
            if (node.nodeType == Node.TEXT_NODE || node.nodeType == Node.CDATA_SECTION_NODE) {
                val part = node.nodeValue.orEmpty().replace(spaces," ")
                text.append(if (text.isEmpty() || text.last().isWhitespace()) part.trimStart() else part)
                return
            }
            if (node !is Element) return
            if (node.localName=="br") { text.append('\n'); return }
            val from = text.length
            val previous = spans.size
            var child = node.firstChild
            while (child != null) {
                visit(child,depth+1)
                child = child.nextSibling
            }
            if (node.localName!="span" || previous!=spans.size) return
            val begin = node.getAttribute("begin").clock() ?: return
            var left = from
            var right = text.length
            while (left<right && text[left].isWhitespace()) left++
            while (right>left && text[right-1].isWhitespace()) right--
            if (left<right) spans += Syllable(left,right,begin,node.finish(begin) ?: -1)
        }
        visit(p,0)
        val line = text.toString().trimEnd()
        if (line.isEmpty()) continue
        val units = spans.mapIndexed { index,s ->
            val stop = s.end.takeIf { it>s.start } ?: spans.getOrNull(index+1)?.start?.takeIf { it>s.start }
                ?: end?.takeIf { it>s.start } ?: (s.start+450)
            s.copy(end=stop)
        }
        rows += Verse(start ?: units.firstOrNull()?.start ?: -1,line,units)
    }
    return rows.filter { it.ms>=0 }.sortedBy { it.ms }.ifEmpty { rows }
}
