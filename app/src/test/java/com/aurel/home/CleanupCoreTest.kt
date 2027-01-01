package com.aurel.home

import com.aurel.home.ServerAccounts.Watch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class CleanupCoreTest {
    private val day = SeriesCore.DAY
    private val now = 1_800_000_000_000L

    private val film = LibraryIndex.Item("tt1", "movie", "Film", 2020, "tt1", 0, mapOf("" to File("/m/Film/Film.mkv")), File("/m/Film"))
    private val double = File("/s/Show/S01E02-03.mkv")
    private val show = LibraryIndex.Item("tt2", "series", "Show", 2020, "tt2", 0,
        mapOf("1:1" to File("/s/Show/S01E01.mkv"), "1:2" to double, "1:3" to double), File("/s/Show"))

    private val filmId = Catalog.id("movie:tt1")
    private fun episode(e: Int) = Catalog.id("episode:tt2:1:$e")
    private fun seen(daysAgo: Int) = Watch(played = true, playCount = 1, last = now - daysAgo * day)

    private fun gone(vararg watches: Map<String, Watch>, movieDays: Int = 7, episodeDays: Int = 7, modified: Long = now - 100 * day) =
        CleanupCore.pick(listOf(film, show), watches.toList(), movieDays, episodeDays, now) { modified }.map { if (it.season == null) "film" else "e${it.episode}" }

    @Test fun onlyWhatWasFinishedLongEnoughAgo() {
        assertEquals(listOf("film"), gone(mapOf(filmId to seen(8))))
        assertTrue(gone(mapOf(filmId to seen(3))).isEmpty())
        assertTrue(gone(emptyMap()).isEmpty())
        assertTrue("movies are kept", gone(mapOf(filmId to seen(8)), movieDays = 0).isEmpty())
        assertEquals(listOf("e1"), gone(mapOf(episode(1) to seen(8))))
    }

    @Test fun whatSomebodyStillWantsStays() {
        assertTrue("half way", gone(mapOf(filmId to seen(8)), mapOf(filmId to Watch(positionTicks = 5, last = now))).isEmpty())
        assertTrue("a favourite", gone(mapOf(filmId to seen(8)), mapOf(filmId to Watch(favorite = true))).isEmpty())
        assertTrue("a favourite show", gone(mapOf(episode(1) to seen(8), Catalog.id("series:tt2") to Watch(favorite = true))).isEmpty())
        assertTrue("a favourite season", gone(mapOf(episode(1) to seen(8), Catalog.id("season:tt2:1") to Watch(favorite = true))).isEmpty())
    }

    @Test fun aCopyThatCameAfterItWasWatchedIsNotSeenYet() {
        assertTrue(gone(mapOf(filmId to seen(30)), modified = now - day).isEmpty())
    }

    @Test fun aFileOfTwoEpisodesGoesWhenBothWereSeen() {
        assertTrue(gone(mapOf(episode(2) to seen(8))).isEmpty())
        assertEquals(listOf("e2", "e3"), gone(mapOf(episode(2) to seen(8), episode(3) to seen(9))))
    }

    @Test fun aClockThatWasNeverSetDeletesNothing() {
        assertTrue(CleanupCore.pick(listOf(film), listOf(mapOf(filmId to Watch(played = true, last = 1))), 1, 1, 1000L * day) { 0 }.isEmpty())
    }

    private fun ahead(since: Int, watch: Map<String, Watch>, other: Map<String, Watch> = emptyMap(), afterMs: Long = day) =
        CleanupCore.pick(listOf(film, show), listOf(watch, other), 0, 0, now, CleanupCore.Ahead(mapOf("tt2" to now - since * day), afterMs)) { now - 100 * day }.map { "e${it.episode}" }

    @Test fun ofAShowThatComesAFewAtATimeWatchedEpisodesGoAfterADay() {
        assertEquals(listOf("e1"), ahead(5, mapOf(episode(1) to seen(2), filmId to seen(50))))
        assertTrue("finished today", ahead(5, mapOf(episode(1) to seen(0))).isEmpty())
        assertEquals("the room is needed", listOf("e1"), ahead(5, mapOf(episode(1) to Watch(played = true, last = now - 3_600_000)), afterMs = 1_800_000))
        assertTrue("watched before the show came that way", ahead(5, mapOf(episode(1) to seen(8))).isEmpty())
        assertTrue("a favourite", ahead(5, mapOf(episode(1) to seen(2)), mapOf(episode(1) to Watch(favorite = true))).isEmpty())
        assertTrue("somebody is half way", ahead(5, mapOf(episode(1) to seen(2)), mapOf(episode(1) to Watch(positionTicks = 9))).isEmpty())
    }

    @Test fun saysWhenAFileGoesOrWhyItStays() {
        fun fate(vararg watches: Map<String, Watch>, movieDays: Int = 7) =
            CleanupCore.fates(listOf(film), watches.toList(), movieDays, 0) { now - 100 * day }.singleOrNull()
        assertEquals(now + 4 * day, fate(mapOf(filmId to seen(3)))!!.at)
        assertEquals(CleanupCore.Keep.OFF, fate(mapOf(filmId to seen(3)), movieDays = 0)!!.keep)
        assertEquals(CleanupCore.Keep.FAVORITE, fate(mapOf(filmId to seen(3).copy(favorite = true)))!!.keep)
        assertEquals(null, fate(emptyMap()))
    }
}
