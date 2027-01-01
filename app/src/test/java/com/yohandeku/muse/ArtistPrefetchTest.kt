package com.yohandeku.muse

import org.junit.Assert.*
import org.junit.Test

class ArtistPrefetchTest {
    @Test fun skipsUnknownAndRepeatedArtists() {
        val input=sequenceOf("", "<unknown>", "Unknown Artist", " Muse ", "MUSE feat. Test", "Other")
        assertEquals(listOf("Muse","Other"),artistCandidates(input))
    }
    @Test fun doesNotOverflowDiskCache() {
        assertEquals(128,artistCandidates((1..500).asSequence().map { "Artist $it" }).size)
    }
}
