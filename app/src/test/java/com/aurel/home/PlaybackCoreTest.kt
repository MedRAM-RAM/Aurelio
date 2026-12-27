package com.aurel.home

import org.junit.Assert.*
import org.junit.Test

class PlaybackCoreTest {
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
