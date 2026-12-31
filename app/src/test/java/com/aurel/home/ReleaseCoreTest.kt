package com.aurel.home

import com.aurel.home.ReleaseCore.Dates
import com.aurel.home.SeriesCore.DAY
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/** When a movie can be had at home, and the shelves of what is new and what comes next. */
class ReleaseCoreTest {
    private val now = SeriesCore.parseReleased("2026-12-30")!!
    private fun out(home: Long?, first: Long?, year: Int? = 2026) = ReleaseCore.isOut(home, first, year, now)

    @Test fun aMovieInCinemasIsNotOut() {
        assertFalse("digital next week", out(now + 6 * DAY, now - 30 * DAY)); assertTrue("digital today", out(now, now - 30 * DAY))
        assertFalse("no digital date yet", out(null, now - 30 * DAY)); assertTrue("nobody said, but long ago", out(null, now - 90 * DAY))
        assertTrue("a new edition of an old one", out(now + 6 * DAY, now - 3000 * DAY, 2018))
        assertFalse(out(null, now + 5 * DAY)); assertFalse(out(null, null)); assertFalse(out(null, null, null)); assertTrue(out(null, null, 2024))
        assertFalse("the last weeks of the year before", ReleaseCore.isOut(null, null, 2025, SeriesCore.parseReleased("2026-02-01")!!))
    }

    @Test fun readsRadarrsList() {
        val d = ReleaseCore.read(JSONObject("""{"ImdbId":"tt1","Premier":"2026-10-01T00:00:00Z","InCinema":"2026-11-20T00:00:00Z","DigitalRelease":"2027-01-05T00:00:00Z","PhysicalRelease":null}"""))
        assertEquals(SeriesCore.parseReleased("2026-11-20"), d.cinema); assertEquals(SeriesCore.parseReleased("2027-01-05"), d.home); assertNull(d.physical)
        assertEquals("disc before digital", 5L, Dates(1, 9, 5).home); assertNull(ReleaseCore.read(JSONObject()).home)
        assertTrue(ReleaseCore.keepMs(Dates(null, now - 90 * DAY), now) > 30 * DAY); assertTrue(ReleaseCore.keepMs(Dates(null, now + DAY), now) < DAY)
    }

    private fun title(id: String, type: String = "movie") = StremioCore.MetaPreview(id, type, id, 2026, null, null)

    @Test fun theShelvesOfMovies() {
        val dates = mapOf("new" to Dates(null, now - DAY), "older" to Dates(null, now - 20 * DAY), "ancient" to Dates(null, now - 400 * DAY), "soon" to Dates(now - 9 * DAY, now + 9 * DAY),
            "next" to Dates(now - 9 * DAY, now + 2 * DAY), "showing" to Dates(now - 9 * DAY), "announced" to Dates(now + 40 * DAY))
        val all = listOf("older", "announced", "new", "ancient", "showing", "soon", "next", "unknown").map { title(it) }
        assertEquals(listOf("new", "older"), ReleaseCore.digital(all, dates, now).map { it.id })
        val coming = ReleaseCore.coming(all, dates, now)
        assertEquals(listOf("next", "soon", "showing", "announced"), coming.map { it.id }); assertEquals(listOf(null, null, ReleaseCore.CINEMA, ReleaseCore.CINEMA), coming.map { it.part })
        val again = StremioCore.parseMetas(JSONObject().put("metas", org.json.JSONArray(coming.map { it.json() })))
        assertEquals("the day travels with the title", coming.map { it.at }, again.map { it.at })
    }

    @Test fun theShelvesOfShows() {
        fun v(s: Int, e: Int, at: Long) = StremioCore.Video("x:$s:$e", s, e, "E$e", java.time.Instant.ofEpochMilli(at).toString())
        val videos = mapOf("a" to listOf(v(0, 1, now - 1), v(2, 4, now - DAY), v(2, 5, now + 6 * DAY)), "b" to listOf(v(1, 1, now - 2 * DAY), v(1, 2, now - 2 * DAY), v(1, 3, now + DAY)), "c" to listOf(v(9, 9, now - 60 * DAY)))
        val all = listOf("c", "b", "a", "none").map { title(it, "series") }
        val aired = ReleaseCore.aired(all, videos, now)
        assertEquals(listOf("a" to "S02E04", "b" to "S01E02"), aired.map { it.id to it.part })
        assertEquals(listOf("b" to "S01E03", "a" to "S02E05"), ReleaseCore.airing(all, videos, now).map { it.id to it.part })
    }

    @Test fun datesAreAskedForOnceAndTheServiceCanBeOff() {
        val dir = java.nio.file.Files.createTempDirectory("dates").toFile()
        val asked = mutableListOf<String>(); var on = true; var broken = false
        val list = ReleaseDates(JsonFile.of(java.io.File(dir, "r.json")), { on }) { url, body ->
            asked += url + "|" + body; if (broken) throw java.io.IOException("offline")
            if (body == null) """{"TmdbId":7,"DigitalRelease":"2027-01-05T00:00:00Z"}""" else """[{"TmdbId":7,"DigitalRelease":"2027-01-05T00:00:00Z"},{"TmdbId":8}]"""
        }
        val day = SeriesCore.parseReleased("2027-01-05")
        assertEquals(day, list.of("tt7", now = now)!!.home); assertEquals(day, list.of("tt7", now = now)!!.home); assertEquals(1, asked.size)
        val many = list.many(listOf(title("tt7").copy(tmdb = 7), title("tt8").copy(tmdb = 8), title("tt9")), now)
        assertEquals("only what is not known yet", "https://api.radarr.video/v1/movie/bulk|[8]", asked.last()); assertEquals(setOf("tt7", "tt8"), many.keys)
        broken = true
        assertEquals("an old date is better than none", day, list.of("tt7", fresh = true, now = now)!!.home); assertNull(list.of("tt5", now = now))
        on = false; val n = asked.size
        assertNull(list.of("tt7", now = now)); assertTrue(list.many(listOf(title("tt7").copy(tmdb = 7)), now).isEmpty()); assertEquals(n, asked.size)
        dir.deleteRecursively()
    }
}
