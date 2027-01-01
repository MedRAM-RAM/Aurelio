package com.aurel.home

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class AurelServerTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun video(root: File, path: String) = File(root, path).apply { parentFile!!.mkdirs(); writeText("v") }

    @Test fun aurelServerFoldersJoinTheLibraryReadOnly() {
        val volume = tmp.newFolder("sd")
        val own = MediaFoldersCore.layout(File(volume, "AurelMedia"))
        video(volume, "AurelServerMedia/Movies/Sintel (2010)/Sintel.mkv")
        video(volume, "AurelServerMedia/TV/Caminandes (2013)/Season 01/Caminandes S01E01.mkv")
        video(volume, "AurelMedia/Movies/Sintel (2010)/Sintel own.mkv")
        val other = AurelServerCore.folders(listOf(volume, volume), own)
        assertEquals(1, other.size)
        val library = Library({ own }, others = { other })
        val items = library.items(0)
        assertEquals(listOf("Caminandes", "Sintel"), items.map { it.name }.sorted())
        val film = items.first { it.type == "movie" }
        assertEquals("Sintel own.mkv", film.videos.values.single().name)
        library.requireOwn(film)
        val show = items.first { it.type == "series" }
        assertTrue(runCatching { library.delete(show) }.exceptionOrNull() is Told)
        assertTrue(runCatching { library.delete(show, 1, 1) }.exceptionOrNull() is Told)
        assertTrue(File(volume, "AurelServerMedia/TV/Caminandes (2013)/Season 01/Caminandes S01E01.mkv").exists())
    }

    @Test fun ownFolderIsNotListedTwice() {
        val volume = tmp.newFolder("internal")
        val base = File(volume, "AurelServerMedia")
        video(volume, "AurelServerMedia/Movies/Spring (2019)/Spring.mkv")
        video(volume, "AurelServerMedia/TV/x/x S01E01.mkv")
        val own = MediaFoldersCore.layout(File(volume, "AurelMedia"), movies = File(base, "Movies"), shows = File(base, "TV"))
        assertEquals(emptyList<Any>(), AurelServerCore.folders(listOf(volume), own))
    }
}
