package com.aurel.home

import org.junit.Assert.*
import org.junit.Test

class PlaybackCoreTest {
    @Test fun nextAppearsOnlyInLastTwelveSeconds() {
        assertNull(PlaybackCore.nextCountdown(3000,12000))
        assertNull(PlaybackCore.nextCountdown(0,-1))
        assertNull(PlaybackCore.nextCountdown(17999,30000))
        assertEquals(12,PlaybackCore.nextCountdown(18000,30000))
        assertEquals(1,PlaybackCore.nextCountdown(29999,30000))
        assertNull(PlaybackCore.nextCountdown(30000,30000))
    }
    @Test fun prefetchThreshold() {
        assertFalse(PlaybackCore.ready(99,100,enabled=false))
        assertFalse(PlaybackCore.ready(0,0))
        assertFalse(PlaybackCore.ready(74,100))
        assertFalse(PlaybackCore.ready(100,-1))
        assertTrue(PlaybackCore.ready(75,100))
    }
    @Test fun onlyProgressiveFiles() {
        assertEquals("mkv",PlaybackCore.direct("/series/a.MKV"))
        assertNull(PlaybackCore.direct("/video.m3u8"))
        assertNull(PlaybackCore.direct(null))
    }
    @Test fun resumeAcrossSignedLinks() {
        assertEquals(PlaybackCore.key("tt1",1,2,"a"), PlaybackCore.key("tt1",1,2,"b"))
        assertNotEquals(PlaybackCore.key("tt1",1,2,"a"),PlaybackCore.key("tt1",1,3,"a"))
        assertNotEquals(PlaybackCore.key("",0,0,"a"),PlaybackCore.key("",0,0,"b"))
    }
}
