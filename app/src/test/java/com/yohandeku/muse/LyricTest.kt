package com.yohandeku.muse
import org.junit.Assert.*
import org.junit.Test

class LyricTest {
    @Test fun seekAndRepeat() {
        val rows = parseVerses("[offset:+100]\n[00:03.50][00:01.2]a<00:01.50>b\n[00:02.000]c")
        assertEquals(listOf(1100L,1900L,3400L),rows.map { it.ms })
        assertEquals("ab",rows.first().text)
        assertEquals(-1,rows.activeAt(1099))
        assertEquals(2,rows.activeAt(3400))
        assertEquals(0,rows.activeAt(1100))
    }
    @Test fun noInventedTiming() {
        assertEquals(listOf(Verse(-1,"abc")),parseVerses("[ar:test]\nabc"))
    }
    @Test fun timedSyllablesKeepWordsAndGaps() {
        val row = parseVerses("""<tt xmlns="http://www.w3.org/ns/ttml"><body><div>
          <p end="4s"><span begin="00:00:01.100" dur="200ms">Se</span><span begin="1.3s" end="2s">nja</span> <span begin="3s">ini</span></p>
        </div></body></tt>""").single()
        assertEquals("Senja ini", row.text)
        assertEquals(1100L,row.ms)
        assertEquals(listOf(Syllable(0,2,1100,1300),Syllable(2,5,1300,2000),Syllable(6,9,3000,4000)),row.units)
        assertEquals(.5f,row.units.first().progress(1200),.001f)
        assertEquals(0f,row.units.last().progress(2700),.001f)
    }
    @Test fun nestedSpanAndLineOnly() {
        val rows=parseVerses("""<t:tt xmlns:t="urn:test"><t:p begin="0s"><t:span><t:span begin="0s">a</t:span><t:span begin="1s">b</t:span></t:span></t:p><t:p begin="3s">c</t:p></t:tt>""")
        assertEquals(1000L,rows.first().units.first().end)
        assertEquals(Verse(3000,"c"),rows.last())
    }
}
