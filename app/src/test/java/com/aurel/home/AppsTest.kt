package com.aurel.home

import org.junit.Assert.*
import org.junit.Test
import java.io.File

class AppsTest {
    @Test fun parsesRealCatalogWithValidUpdateSpecs() {
        val file = listOf(File("src/main/assets/apps.json"), File("app/src/main/assets/apps.json")).first(File::isFile)
        val catalog = Apps.parse(file.readText())
        // Download clients only: the library server is built in and holds Jellyfin's port.
        assertEquals(listOf("qbittorrent", "aria2"), catalog.map { it.id })
        assertEquals(listOf("qbittorrent-nox"), catalog.first().packages)
        assertFalse(catalog.any { "media-stack" in it.install })
    }
}
