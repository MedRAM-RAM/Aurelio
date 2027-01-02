package com.aurel.home

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class StremioAppTest {
    @Test fun linksOpenTheTitleOrTheEpisode() {
        assertEquals("stremio:///detail/movie/tt1/tt1", StremioApp.titleLink("movie", "tt1"))
        assertEquals("stremio:///detail/series/tt2", StremioApp.titleLink("series", "tt2"))
        assertEquals("stremio:///detail/series/tt2/tt2:1:3", StremioApp.titleLink("series", "tt2", 1, 3))
    }

    @Test fun onlyAnHttpsAddonCanBeInstalledByALink() {
        assertEquals("stremio://addon.example/cfg/manifest.json", StremioApp.installLink("https://addon.example/cfg"))
        assertNull(StremioApp.installLink("http://127.0.0.1:7000"))
    }
}
