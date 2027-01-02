package com.aurel.home

import com.aurel.home.FoundCore.Look
import com.aurel.home.FoundCore.State
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class FoundCoreTest {
    private val film = 900L shl 20
    private fun look(name: String, parent: String? = null, grand: String? = null, size: Long = film) = FoundCore.read(name, parent, grand, size).look
    private fun hit(name: String, year: Int?, type: String = "movie") = StremioCore.MetaPreview("tt0000001", type, name, year, null, null)

    @Test fun whatMayBeAFilm() {
        assertEquals(Look.YES, look("Heat.1995.1080p.BluRay.mkv", "Download"))
        assertEquals(Look.YES, look("Dark S01E02.mkv", "Telegram Video", size = 100L shl 20))
        for (n in listOf("VID_20240101_101010.mp4", "20240101_101010.mp4", "Screen_Recording_2024.mp4", "VID-20240101-WA0001.mp4", "IMG_1234.mov", "notes.pdf")) assertEquals(n, Look.NO, look(n))
        assertEquals(Look.NO, look("Heat.1995.mkv", size = 5L shl 20))
        assertEquals(Look.LENGTH, look("wedding.mp4"))
    }

    @Test fun foldersLeftOut() {
        assertTrue(FoundCore.skips("DCIM", "0", 0)); assertTrue(FoundCore.skips(".trash", "0", 0)); assertTrue(FoundCore.skips("data", "Android", 1))
        assertFalse(FoundCore.skips("media", "Android", 1)); assertFalse(FoundCore.skips("Download", "0", 0)); assertFalse(FoundCore.skips("Telegram", "0", 0))
    }

    @Test fun certainOnlyWithNameAndYear() {
        fun decide(name: String, exact: StremioCore.MetaPreview?, near: StremioCore.MetaPreview? = null, all: Boolean = false): State {
            val said = FoundCore.read(name, null, null, film)
            return FoundCore.decide(FoundCore.guess(said.parsed, name), said, FoundCore.Match(exact, near), all).first
        }
        assertEquals(State.SURE, decide("Heat.1995.1080p.BluRay.mkv", hit("Heat", 1995)))
        assertEquals(State.ASK, decide("Heat.1995.1080p.BluRay.mkv", hit("Heat", 1995), all = true))
        assertEquals(State.ASK, decide("Heat.1080p.BluRay.mkv", hit("Heat", 1995)))
        assertEquals(State.ASK, decide("Heat.1995.1080p.BluRay.mkv", null, hit("Heat 2", 1995)))
        assertEquals(State.SURE, decide("Dark.S01E01.mkv", hit("Dark", 2017, "series")))
    }

    @Test fun theNearestNameIsProposed() {
        val hits = listOf(hit("The Dark Knight Rises", 2012), hit("The Dark Knight", 2008), hit("Knight and Day", 2010))
        assertEquals("The Dark Knight", FoundCore.near(hits, "Dark Knight", 2008, "movie")!!.name)
        assertNull(FoundCore.near(hits, "Arrival", 2016, "movie"))
    }

    @Test fun anEntrySurvivesItsJson() {
        val e = FoundCore.Entry("/a/b.mkv", 5, State.ASK, OrganizerCore.Identity("series", "Dark", 2017, "tt5753856", 1, listOf(2, 3)), "g", 7, 8, true, "https://x/y.jpg", 9)
        assertEquals(e, FoundCore.entry(JSONObject(e.json().toString())))
        val bare = e.copy(identity = OrganizerCore.Identity("movie", "X"), poster = null)
        assertEquals(bare, FoundCore.entry(JSONObject(bare.json().toString())))
    }

    @Test fun actorsWithTheirPhotos() {
        val p = StremioCore.people(JSONObject("""{"credits_cast":[{"name":"Keanu Reeves","character":"Neo","profile_path":"/k.jpg"},{"name":"B","photo":"http://x/b.jpg"},{"character":"nobody"}]}"""))
        assertEquals(listOf("Keanu Reeves", "B"), p.map { it.name }); assertEquals("https://image.tmdb.org/t/p/w185/k.jpg", p[0].photo); assertEquals("Neo", p[0].role); assertNull(StremioCore.people(JSONObject("""{"credits_cast":[{"name":"B","photo":"file:///b.jpg"}]}"""))[0].photo)
    }

    @Test fun onlyRealPicturesAreKept() {
        fun b(vararg v: Int) = ByteArray(16).also { a -> v.forEachIndexed { i, x -> a[i] = x.toByte() } }
        assertEquals("jpg", Pictures.extension(b(0xFF, 0xD8, 0xFF))); assertEquals("png", Pictures.extension(b(0x89, 0x50, 0x4E, 0x47)))
        assertNull(Pictures.extension("<html>not found".toByteArray())); assertNull(Pictures.extension(ByteArray(0)))
    }
}
