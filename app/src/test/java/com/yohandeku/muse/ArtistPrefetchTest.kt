package com.yohandeku.muse

import org.junit.Assert.*
import org.junit.Test

class ArtistPrefetchTest {
    @Test fun skipsUnknownAndRepeatedArtists() {
        val input=sequenceOf("", "<unknown>", "Unknown Artist", " Muse ", "MUSE feat. Test", "Other")
        assertEquals(listOf("Muse","Other"),artistCandidates(input))
    }
    @Test fun includesEveryArtist() {
        assertEquals(500,artistCandidates((1..500).asSequence().map { "Artist $it" }).size)
    }
    @Test fun countsEachArtistOnceAndExcludesMisses() {
        val empty=ArtistAssets(false,false)
        val photo=ArtistAssets(true,false)
        val result=ArtistProgress(total=3).update(empty,photo)
            .update(photo,ArtistAssets(true,true)).update(empty,empty)
            .update(empty,ArtistAssets(false,true))
        assertEquals(2,result.saved)
        assertEquals(1,result.photos)
        assertEquals(2,result.logos)
    }
}
