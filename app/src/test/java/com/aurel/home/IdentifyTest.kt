package com.aurel.home

import java.io.File
import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Test

class IdentifyTest {
    private fun waitFor(ok: () -> Boolean) {
        val end = System.currentTimeMillis() + 5_000
        while (!ok()) { assertTrue("timed out", System.currentTimeMillis() < end); Thread.sleep(20) }
    }

    @Test fun releaseNamedFolderIsIdentifiedAndKeepsItsId() {
        val root = Files.createTempDirectory("identify").toFile()
        val movies = File(root, "Movies"); val shows = File(root, "Shows")
        val folder = File(movies, "The.Matrix.1999.1080p.BluRay.x264").apply { mkdirs() }
        File(folder, "movie.mkv").writeText("x")
        val dirs = MediaDirs(base = root, downloads = File(root, "d"), downloadsMovies = File(root, "dm"), downloadsShows = File(root, "ds"), movies = movies, shows = shows)
        var asked = 0
        val store = JsonFile.of(File(root, "identified.json"))
        val library = Library({ dirs }, store) { type, name, year ->
            asked++
            assertEquals(Triple("movie", "The Matrix", 1999), Triple(type, name, year))
            Triple("tt0133093", "The Matrix", 1999)
        }
        val before = library.items().single()
        assertEquals("The Matrix", before.name)
        waitFor { library.items().single().imdb != null }
        val after = library.items().single()
        assertEquals("tt0133093", after.imdb)
        assertEquals(before.id, after.id)
        library.changed(); library.items()
        assertEquals(1, asked)
        assertTrue(folder.isDirectory)
        root.deleteRecursively()
    }
}
