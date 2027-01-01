package com.aurel.home

import com.aurel.home.LibraryCore.Entry
import com.aurel.home.LibraryCore.Part
import com.aurel.home.LibraryCore.View
import com.aurel.home.SeriesCore.DAY
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/** What the Library lists, and how it is looked at. */
class LibraryCoreTest {
    private val now = SeriesCore.parseReleased("2026-12-30")!!
    private fun film(id: String, here: Boolean = false, out: Boolean = true, home: Long = 0, status: String = "", active: Boolean = true, added: Long = 0) =
        Entry("movie", id, id, 2026, "", added, here, active || !here, active, status, home = home, out = out)
    private val all = listOf(film("Have", here = true, status = "have", added = 3), film("Wanted", status = "wanted", added = 5), film("Soon", out = false, home = now + 6 * DAY, status = "unaired", added = 1),
        film("Cinema", out = false, status = "unaired", added = 2), film("Paused", out = false, home = now + DAY, active = false, added = 4),
        Entry("series", "Show", "Şhow", 2020, "", 9, true, true, true, have = 3, total = 5, missing = 2, next = now + DAY, nextPart = "S02E03"))

    @Test fun viewsAndTheirCounts() {
        assertEquals(mapOf(View.ALL to 6, View.FOLLOWED to 6, View.SOON to 3, View.MISSING to 2, View.HERE to 2), LibraryCore.counts(all, null))
        assertEquals(1, LibraryCore.counts(all, "series").getValue(View.MISSING))
        assertEquals("nearest first, those without a day last", listOf("Show", "Soon", "Cinema"), LibraryCore.show(all, null, View.SOON, "", "name").map { it.id })
        assertEquals(listOf("Show", "Wanted", "Paused", "Have", "Cinema", "Soon"), LibraryCore.show(all, null, View.ALL, "", "added").map { it.id })
        assertEquals("accents do not matter", listOf("Show"), LibraryCore.show(all, null, View.ALL, "show", "added").map { it.id })
        assertEquals(listOf("Show", "Soon"), LibraryCore.show(all, null, View.ALL, "", "next").take(2).map { it.id })
    }

    @Test fun sortsByRatingAndTurnsRound() {
        fun rated(id: String, r: String, year: Int = 2000) = Entry("movie", id, id, year, "", 0, true, false, true, rating = r, genres = if (r == "") listOf("Drama") else listOf("Action", "Drama"))
        val list = listOf(rated("Low", "5.1"), rated("None", ""), rated("High", "8,4", 2010), rated("Mid", "7.0", 0))
        assertEquals(listOf("High", "Mid", "Low", "None"), LibraryCore.show(list, null, View.ALL, "", "rating").map { it.id })
        assertEquals("the unrated stay last", listOf("Low", "Mid", "High", "None"), LibraryCore.show(list, null, View.ALL, "", "rating", reverse = true).map { it.id })
        assertEquals("a title without a year stays last", listOf("None", "Low", "High", "Mid"), LibraryCore.show(list, null, View.ALL, "", "year", reverse = true).map { it.id })
        assertEquals(listOf("High", "Low", "Mid"), LibraryCore.show(list, null, View.ALL, "", "name", genre = "Action").map { it.id })
        assertEquals(listOf("Drama" to 4, "Action" to 3), LibraryCore.genres(list, null))
    }

    @Test fun namesSortWithoutTheirArticle() {
        assertEquals("matrix", LibraryCore.sortName("The Matrix"))
        assertEquals("abyss", LibraryCore.sortName("An Abyss"))
        assertEquals("a-team", LibraryCore.sortName("A-Team"))
    }

    @Test fun theSummaryAndTheWeek() {
        val s = LibraryCore.summary(all, now)
        assertEquals(LibraryCore.Summary(movies = 1, shows = 1, episodes = 3, missing = 2, downloading = 0, week = 2), s)
        val week = LibraryCore.days(listOf(now + 3, now + DAY, now + DAY + 5, now + 9 * DAY, 0), now)
        assertEquals(7, week.size)
        assertEquals(listOf(1, 2, 0, 0, 0, 0, 0), week.map { it.second })
        assertEquals(now / DAY * DAY, week.first().first)
    }

    @Test fun theAgendaGoesByDays() {
        assertEquals(listOf(Part.TOMORROW to listOf("Show"), Part.WEEK to listOf("Soon"), Part.NO_DAY to listOf("Cinema")), LibraryCore.agenda(all, now).map { (p, l) -> p to l.map { it.id } })
        assertEquals(Part.TODAY, LibraryCore.part(now + 5, now)); assertEquals(Part.MONTH, LibraryCore.part(now + 20 * DAY, now)); assertEquals(Part.LATER, LibraryCore.part(now + 90 * DAY, now))
    }

    @Test fun aTitleThatIsFollowedAndHereIsThereOnce() {
        val f = java.io.File("/m/x")
        val items = listOf(LibraryIndex.Item("tt1", "movie", "One", 2020, "tt1", 50, mapOf("" to f), f), LibraryIndex.Item("x", "series", "Two", null, null, 60, mapOf("1:1" to f, "0:1" to f), f))
        val tracked = listOf(JSONObject("""{"type":"movie","id":"tt1","name":"One","year":2020,"monitored":true,"status":"have","added":1}"""),
            JSONObject("""{"type":"series","id":"tt9","name":"Nine","monitored":false,"counts":{"have":1,"total":4,"next":5,"nextPart":"S01E02"}}"""))
        val out = LibraryCore.merge(tracked, items).let { JSONArray(it) }.objects().map(LibraryCore::read)
        assertEquals(listOf("tt1", "tt9", "x"), out.map { it.id })
        assertTrue(out[0].here && out[0].active); assertEquals(50, out[0].added)
        assertFalse(out[1].active); assertFalse("paused", out[1].waiting); assertEquals("S01E02", out[1].nextPart)
        assertFalse(out[2].tracked); assertEquals("specials are not counted", 1, out[2].have)
    }
}
