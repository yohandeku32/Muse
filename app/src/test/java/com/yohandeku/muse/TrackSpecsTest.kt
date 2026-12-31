package com.yohandeku.muse

import org.junit.Assert.*
import org.junit.Test

class TrackSpecsTest {
    @Test fun barcodeRoundTrip() {
        val code=trackCode("content://media/external/audio/media/42")
        assertEquals(10,code.length)
        assertEquals(code,trackCode("content://media/external/audio/media/42"))
        val bars=trackBars(code)
        val row=com.google.zxing.common.BitArray(bars.size+40)
        bars.forEachIndexed { i,b -> if(b) row.set(i+20) }
        assertEquals(code,com.google.zxing.oned.Code128Reader().decodeRow(0,row,null).text)
    }
    @Test fun displayActualFormat() {
        assertEquals("FLAC · 16 bit · 44.1 kHz",trackSpecs("audio/flac",16,44100,null,null).line)
        assertEquals("HI-RES",trackSpecs("audio/flac",24,96000,null,null).grade)
        assertEquals("AUDIO",trackSpecs("audio/mpeg",24,44100,320,null).grade)
        assertEquals("AAC · 256 kbps · 48 kHz",trackSpecs("audio/mp4a-latm",null,48000,256,null).line)
        assertNull(trackSpecs(null,null,null,null,null).rights)
    }
}
