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
}
