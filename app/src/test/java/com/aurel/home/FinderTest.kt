package com.aurel.home

import com.aurel.home.FoundCore.State
import com.aurel.home.OrganizerCore.Identity
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile

class FinderTest {
    @get:Rule val tmp = TemporaryFolder()
    private val phone by lazy { tmp.newFolder("phone") }
    private var now = System.currentTimeMillis()
    private var network = true
    private val asked = mutableListOf<String>()
    private val known = listOf(meta("movie", "tt0133093", "The Matrix", 1999), meta("movie", "tt0113277", "Heat", 1995), meta("series", "tt0903747", "Breaking Bad", 2008), meta("movie", "tt2543164", "Arrival", 2016))

    private fun meta(type: String, id: String, name: String, year: Int) = StremioCore.MetaPreview(id, type, name, year, null, null)
    private val finder by lazy { finder() }
    private fun finder() = Finder(JsonFile.of(File(tmp.root, "found.json")), { listOf(phone) }, { setOf(File(phone, "Aurelio")) }, { name, year, type, _ ->
        asked += name
        if (!network) throw IOException("offline")
        FoundCore.Match(known.firstOrNull { it.type == type && MediaNameCore.normalize(it.name) == MediaNameCore.normalize(name) && (year == null || it.year == year) }, FoundCore.near(known, name, year, type))
    }, { f -> if (f.name.startsWith("long")) 90 else 2 }, clock = { now })

    /** A file as large as a film that takes no room, written a while ago. */
    private fun video(path: String, mb: Long = 900) = File(phone, path).apply {
        parentFile!!.mkdirs(); RandomAccessFile(this, "rw").use { it.setLength(mb shl 20) }; setLastModified(now - 3_600_000)
    }
    private fun names() = finder.items().map { it.name }.toSet()

    @Test fun findsFilmsInAnyFolderAlsoManyInOne() {
        video("Download/The.Matrix.1999.1080p.BluRay.x264.mkv"); video("Download/Heat (1995).mp4"); video("Telegram/Telegram Video/Breaking.Bad.S01E02.720p.mkv", 300)
        video("Aurelio/Movies/Arrival (2016)/Arrival (2016).mkv"); video("Android/data/app/Arrival.2016.1080p.mkv"); video("DCIM/Camera/20240101_101010.mp4")
        val r = finder.run()!!
        assertEquals(setOf("The Matrix", "Heat", "Breaking Bad"), names())
        assertEquals(3, r.added.size); assertTrue(r.ask.isEmpty()); assertFalse(r.offline)
        assertEquals(setOf("1:2"), finder.items().first { it.type == "series" }.videos.keys)
    }

    @Test fun asksWhenANameIsNotCertain() {
        video("Movies/Heat.mkv"); video("Movies/long clip.mp4"); video("Movies/holiday.mp4")
        val r = finder.run()!!
        assertTrue(r.added.isEmpty() && names().isEmpty())
        assertEquals(emptyList<String>(), finder.listJson { it.state == State.ASK && it.weak }.map { it.optString("file") }.filter { it == "holiday.mp4" })
        assertEquals(listOf("long clip.mp4"), finder.listJson { it.state == State.ASK && it.weak }.map { it.optString("file") })
    }

    @Test fun theUserConfirmsCorrectsAndIgnores() {
        video("Films/Heat.1995.1080p.BluRay.mkv"); video("Films/The Matrx Reborn 1999 1080p BluRay.mkv")
        finder.run(askAll = true)
        assertTrue(names().isEmpty())
        assertEquals(listOf("Heat"), finder.confirm(emptySet()).map { it.identity.name })
        assertEquals(setOf("Heat"), names())
        val other = finder.entries().first { it.state == State.ASK }
        finder.correct(other.group, Identity("movie", "The Matrix", 1999, "tt0133093"))
        assertEquals(setOf("Heat", "The Matrix"), names())
        finder.ignore(finder.entries().map { it.group }.toSet())
        assertTrue(names().isEmpty())
        // The next look keeps to it.
        now += 86_400_000; finder.run()
        assertTrue(names().isEmpty())
    }

    @Test fun anImdbNumberInTheNameOrBesideItNeedsNoSearch() {
        video("Films/Heat (1995) [imdbid-tt0113277]/a.mkv"); video("Films/Something/clip long.mkv"); File(phone, "Films/Something/movie.nfo").writeText("<movie><uniqueid>tt2543164</uniqueid></movie>")
        video("Shows/Breaking Bad {imdb-tt0903747}/Season 1/Breaking Bad S01E03.mkv", 300)
        network = false; finder.run()
        assertEquals(setOf("tt0113277", "tt2543164", "tt0903747"), finder.items().map { it.imdb }.toSet()); assertTrue(asked.isEmpty())
    }

    @Test fun withoutANetworkItWaitsAndTriesAgain() {
        video("a/Heat.1995.1080p.BluRay.mkv"); network = false
        assertTrue(finder.run()!!.offline); assertEquals(listOf(State.NEW), finder.entries().map { it.state })
        network = true
        assertEquals(1, finder.run()!!.added.size); assertEquals(setOf("Heat"), names())
        asked.clear(); finder.run(); assertTrue(asked.isEmpty())
    }

    @Test fun whatIsGoneLeavesAndComesBack() {
        val f = video("a/Heat.1995.1080p.BluRay.mkv"); finder.run()
        f.renameTo(File(tmp.root, "away.mkv"))
        assertTrue(names().isEmpty()); finder.run(); assertTrue(names().isEmpty())
        File(tmp.root, "away.mkv").renameTo(f); asked.clear(); finder.run()
        assertEquals(setOf("Heat"), names()); assertTrue(asked.isEmpty())
    }

    @Test fun anUnfinishedOrFreshFileIsLeftAlone() {
        video("Download/Heat.1995.1080p.BluRay.mkv"); File(phone, "Download/Heat.1995.1080p.BluRay.mkv.part").writeText("")
        video("Download/The.Matrix.1999.1080p.BluRay.mkv").setLastModified(now - 1000)
        assertTrue(finder.run()!!.added.isEmpty())
    }

    @Test fun twoCopiesAreOneTitleWithTheLargerFile() {
        video("a/Heat.1995.720p.BluRay.mkv", 700); val big = video("b/Heat.1995.1080p.BluRay.mkv", 1500); finder.run()
        assertEquals(listOf(big.path), finder.items().single().videos.values.map { it.path })
    }

    // --- with the library ---------------------------------------------------------------------------------

    private val library by lazy {
        Library({ File(phone, "Aurelio").let { d -> MediaDirs(d, d, d, d, File(d, "Movies"), File(d, "Shows")) } }, JsonFile.of(File(tmp.root, "identified.json")), anywhere = { finder.items() })
    }

    @Test fun deletingAFoundFilmLeavesItsNeighbours() {
        val heat = video("Download/Heat.1995.1080p.BluRay.mkv"); val matrix = video("Download/The.Matrix.1999.1080p.BluRay.mkv"); val note = File(phone, "Download/taxes.pdf").apply { writeText("x") }
        finder.run(); library.changed()
        library.delete(library.find("movie", "tt0113277")!!)
        assertFalse(heat.exists()); assertTrue(matrix.exists() && note.exists())
    }

    @Test fun manyFilmsInOneLibraryFolderAreAllListedAndDeletedAlone() {
        val a = video("Aurelio/Movies/Collection/Heat (1995).mkv"); val b = video("Aurelio/Movies/Collection/The Matrix (1999).mkv"); video("Aurelio/Movies/Arrival (2016).mkv")
        assertEquals(setOf("Heat", "The Matrix", "Arrival"), library.items().map { it.name }.toSet())
        library.delete(library.items().first { it.name == "Heat" })
        assertFalse(a.exists()); assertTrue(b.exists())
    }

    @Test fun aSharedFolderIsNotRenamed() {
        video("Aurelio/Movies/Collection/Heat (1995).mkv"); video("Aurelio/Movies/Collection/The Matrix (1999).mkv")
        assertThrows(Told::class.java) { library.rename(library.items().first { it.name == "Heat" }, Identity("movie", "Heat", 1995, "tt0113277")) }
    }

    @Test fun showsInAFolderOfShowsAndLooseEpisodes() {
        video("Aurelio/Shows/English/Breaking Bad/Season 1/Breaking Bad S01E01.mkv"); video("Aurelio/Shows/English/Dark/Dark S01E01.mkv"); video("Aurelio/Shows/Lost.S02E03.720p.mkv")
        assertEquals(setOf("Breaking Bad", "Dark", "Lost"), library.items().map { it.name }.toSet())
    }

    @Test fun subtitlesInTheirOwnFolderAreFound() {
        val v = video("Aurelio/Movies/Heat (1995)/Heat (1995).mkv"); val s = File(v.parentFile, "Subtitles/Heat (1995).ara.srt").apply { parentFile!!.mkdirs(); writeText("x") }
        assertEquals(listOf(s), LibraryIndex.companions(v))
    }
}
