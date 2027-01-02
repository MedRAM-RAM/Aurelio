package com.aurel.home

import org.junit.Assert.*
import org.junit.Test

class AppsCoreTest {
    @Test fun aPlayerIsKnownByItsPackageOrByWhatItSays() {
        assertEquals(AppsCore.App.VLC, AppsCore.byPackage("org.videolan.vlc"))
        assertNull(AppsCore.byPackage("com.example.player")); assertNull(AppsCore.byPackage(null))
        assertEquals(AppsCore.App.VLC, AppsCore.byRequest(mapOf("user-agent" to "VLC/3.0.21 LibVLC/3.0.21")))
        assertEquals(AppsCore.App.STREMIO, AppsCore.byRequest(mapOf("user-agent" to "Mozilla/5.0", "origin" to "https://app.strem.io")))
        assertNull(AppsCore.byRequest(mapOf("user-agent" to "okhttp/4.12.0")))
    }

    @Test fun countsAreKeptAndReportedWithoutUnknownNames() {
        val now = 30 * 86_400_000L
        var list = AppsCore.opened(emptyList(), "vlc", "VLC", now - 10 * 86_400_000L)
        list = AppsCore.opened(list, "com.example.player", "Example", now - 1000)
        list = AppsCore.opened(list, "nuvio", "Nuvio", now - 500)
        list = AppsCore.opened(list, "nuvio", "Nuvio", now)
        assertEquals(list, AppsCore.parse(AppsCore.json(list)))
        assertEquals("nuvio" to 2, list[0].id to list[0].opened)
        assertEquals(listOf("p_nuvio", "p_other"), AppsCore.report(list, now))
    }
}
