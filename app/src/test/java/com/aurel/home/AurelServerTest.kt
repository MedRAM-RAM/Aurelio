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
        assertEquals(2, other.size)
        val library = Library({ own }, others = { other })
        val items = library.items(0)
        assertEquals(listOf("Caminandes", "Sintel"), items.map { it.name }.sorted())
        val film = items.first { it.type == "movie" }
        assertEquals("Sintel own.mkv", film.videos.values.single().name)
        library.requireOwn(film)
        val show = items.first { it.type == "series" }
        // Nothing deletes it on its own, but the user can.
        assertTrue(runCatching { library.requireOwn(show) }.exceptionOrNull() is Told)
        library.delete(show, 1, 1)
        assertTrue(!File(volume, "AurelServerMedia/TV/Caminandes (2013)/Season 01/Caminandes S01E01.mkv").exists())
    }

    @Test fun foldersOfItsJellyfinLibrariesAreReadToo() {
        val volume = tmp.newFolder("phone")
        val own = MediaFoldersCore.layout(File(volume, "AurelMedia"))
        video(volume, "AurelServerMedia/Movies/Sintel (2010)/Sintel.mkv")
        video(volume, "Films/Spring (2019)/Spring.mkv")
        video(volume, "Series/Caminandes (2013)/Season 01/Caminandes S01E01.mkv")
        val films = File(volume, "Films"); val series = File(volume, "Series")
        File(volume, AurelServerCore.LIBRARIES).writeText(
            """{"movies":["${films.path}","${File(volume, "AurelServerMedia/Movies").path}","${own.movies.path}"],"shows":["${series.path}"]}""")
        val other = AurelServerCore.folders(listOf(volume), own)
        val items = Library({ own }, others = { other }).items(0)
        assertEquals(listOf("Caminandes", "Sintel", "Spring"), items.map { it.name }.sorted())
        // A folder that holds another film too keeps it.
        video(volume, "Films/Spring (2019)/Another film.mkv")
        Library({ own }, others = { other }).delete(items.first { it.name == "Spring" })
        assertEquals(1, File(volume, "Films/Spring (2019)").listFiles()!!.size)
    }

    @Test fun ownFolderIsNotListedTwice() {
        val volume = tmp.newFolder("internal")
        val base = File(volume, "AurelServerMedia")
        video(volume, "AurelServerMedia/Movies/Spring (2019)/Spring.mkv")
        video(volume, "AurelServerMedia/TV/x/x S01E01.mkv")
        val own = MediaFoldersCore.layout(File(volume, "AurelMedia"), movies = File(base, "Movies"), shows = File(base, "TV"))
        assertEquals(emptyList<Any>(), AurelServerCore.folders(listOf(volume), own))
    }

    @Test fun movesAnotherServersTitlesIntoItsOwnFolder() {
        val volume = tmp.newFolder("card")
        val own = MediaFoldersCore.layout(File(volume, "AurelMedia"))
        video(volume, "AurelServerMedia/Movies/Sintel (2010)/Sintel.mkv")
        video(volume, "AurelServerMedia/Movies/Sintel (2010)/Sintel.en.srt")
        video(volume, "AurelServerMedia/TV/Caminandes (2013)/Season 01/Caminandes S01E02.mkv")
        video(own.shows, "Caminandes (2013)/Season 01/Caminandes S01E01.mkv")
        val other = AurelServerCore.folders(listOf(volume), own)
        val library = Library({ own }, others = { other })
        for (item in library.items(0).filter(library::elsewhere)) assertEquals(0, library.moveToOwn(item))
        val items = library.items(0)
        assertTrue(items.none(library::elsewhere))
        assertEquals(2, items.first { it.type == "series" }.videos.size)
        assertTrue(File(own.movies, "Sintel (2010)/Sintel.en.srt").isFile)
        assertTrue(!File(volume, "AurelServerMedia/Movies/Sintel (2010)").exists())
    }
}
