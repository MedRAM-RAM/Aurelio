package com.aurel.home

import com.aurel.home.SeriesCore.Episode
import com.aurel.home.SeriesCore.Monitor
import com.aurel.home.SeriesCore.Status
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class SeriesCoreTest {
    private val day = SeriesCore.DAY
    private val now = SeriesCore.parseReleased("2025-06-10")!! + 6 * SeriesCore.HOUR

    private fun ep(s: Int, e: Int, daysFromNow: Int?) = Episode(s, e, "E$e", daysFromNow?.let { now + it * day })

    @Test fun readsAirDates() {
        assertEquals(1_749_513_600_000L, SeriesCore.parseReleased("2025-06-10"))
        assertEquals(1_749_513_600_000L, SeriesCore.parseReleased("2025-06-10T00:00:00.000Z"))
        assertEquals(1_749_513_600_000L + 3_600_000, SeriesCore.parseReleased("2025-06-10T01:00:00Z"))
        assertNull(SeriesCore.parseReleased(null)); assertNull(SeriesCore.parseReleased("null")); assertNull(SeriesCore.parseReleased("soon"))
    }

    @Test fun anEpisodeHasAiredTwelveHoursAfterItsDate() {
        val today = Episode(1, 1, "", SeriesCore.parseReleased("2025-06-10"))
        assertFalse(SeriesCore.aired(today, SeriesCore.parseReleased("2025-06-10")!! + 11 * SeriesCore.HOUR))
        assertTrue(SeriesCore.aired(today, SeriesCore.parseReleased("2025-06-10")!! + 12 * SeriesCore.HOUR))
        assertFalse(SeriesCore.aired(Episode(1, 2, "", null), now))
    }

    private val show = listOf(ep(0, 1, -400), ep(1, 1, -300), ep(1, 2, -290), ep(2, 1, -20), ep(2, 2, -10), ep(2, 3, 5), ep(2, 4, 12), ep(3, 1, null))

    @Test fun monitorModesPickEpisodes() {
        val have = setOf("1:1", "1:2")
        assertEquals(setOf("1:1", "1:2", "2:1", "2:2", "2:3", "2:4", "3:1"), SeriesCore.initialMonitored(Monitor.ALL, show, have, now))
        assertEquals(setOf("2:3", "2:4", "3:1"), SeriesCore.initialMonitored(Monitor.FUTURE, show, have, now))
        assertEquals(setOf("2:1", "2:2", "2:3", "2:4", "3:1"), SeriesCore.initialMonitored(Monitor.MISSING, show, have, now))
        assertEquals(setOf("1:1", "1:2"), SeriesCore.initialMonitored(Monitor.FIRST, show, have, now))
        assertTrue(SeriesCore.initialMonitored(Monitor.NONE, show, have, now).isEmpty())
        assertTrue("specials are never picked", "0:1" !in SeriesCore.initialMonitored(Monitor.ALL, show, emptySet(), now))
    }

    @Test fun newEpisodesAreMonitoredOnlyInTheModesThatFollowTheShow() {
        assertTrue(SeriesCore.monitorsNew(Monitor.ALL)); assertTrue(SeriesCore.monitorsNew(Monitor.FUTURE)); assertTrue(SeriesCore.monitorsNew(Monitor.MISSING))
        assertFalse(SeriesCore.monitorsNew(Monitor.FIRST)); assertFalse(SeriesCore.monitorsNew(Monitor.NONE))
        assertEquals(listOf("2:5"), SeriesCore.added(show, show + ep(2, 5, 19)).map { it.key })
    }

    @Test fun statusOfAnEpisode() {
        val past = ep(2, 1, -20); val future = ep(2, 3, 5)
        assertEquals(Status.DOWNLOADING, SeriesCore.status(past, true, false, true, false, now))
        assertEquals(Status.HAVE, SeriesCore.status(past, true, true, false, false, now))
        assertEquals(Status.UPGRADABLE, SeriesCore.status(past, true, true, false, true, now))
        assertEquals(Status.UNMONITORED, SeriesCore.status(past, false, false, false, false, now))
        assertEquals(Status.WANTED, SeriesCore.status(past, true, false, false, false, now))
        assertEquals(Status.UNAIRED, SeriesCore.status(future, true, false, false, false, now))
        assertEquals(Status.UNAIRED, SeriesCore.status(ep(3, 1, null), true, false, false, false, now))
        assertEquals("a file that is there counts even if the episode is not monitored", Status.HAVE, SeriesCore.status(past, false, true, false, false, now))
    }

    @Test fun freshEpisodesAreSearchedEveryFifteenMinutesAndOldOnesBackOff() {
        val fresh = now - 2 * day
        assertEquals(SeriesCore.SEARCH_MS, SeriesCore.searchDelay(now, fresh, fresh))
        // Wanted for ten days, but aired three days ago: still fresh.
        assertEquals(SeriesCore.SEARCH_MS, SeriesCore.searchDelay(now, now - 3 * day, now - 10 * day))
        val aired = now - 30 * day
        assertEquals(SeriesCore.SEARCH_MS, SeriesCore.searchDelay(now, aired, now - 3 * SeriesCore.HOUR))
        assertEquals(SeriesCore.HOUR, SeriesCore.searchDelay(now, aired, now - 2 * day))
        assertEquals(6 * SeriesCore.HOUR, SeriesCore.searchDelay(now, aired, now - 9 * day))
    }

    @Test fun aWholeAiredSeasonIsSearchedAsAPack() {
        val eps = listOf(ep(1, 1, -50), ep(1, 2, -49), ep(1, 3, -48), ep(2, 1, -20), ep(2, 2, -10), ep(2, 3, 5))
        val all = eps.map { it.key }.toSet()
        assertEquals("season 2 has not finished airing", listOf(SeriesCore.Season(1, 3)), SeriesCore.packSeasons(eps, all, now))
        assertEquals("two missing episodes are fetched by themselves", emptyList<Any>(), SeriesCore.packSeasons(eps, all - "1:3", now))
        assertEquals("too small for a pack", emptyList<Any>(), SeriesCore.packSeasons(eps.take(2), all, now))
        val long = (1..10).map { ep(1, it, -40) }
        assertEquals("some are here or on their way: the rest still comes as one", listOf(SeriesCore.Season(1, 10)), SeriesCore.packSeasons(long, long.drop(4).map { it.key }.toSet(), now))
        val listed = long + Episode(1, 11, "", null)
        assertEquals("an episode without a date, long after the last one", listOf(SeriesCore.Season(1, 10)), SeriesCore.packSeasons(listed, listed.map { it.key }.toSet(), now))
        assertEquals("the season may still go on", emptyList<Any>(), SeriesCore.packSeasons((1..4).map { ep(1, it, -4) } + Episode(1, 5, "", null), setOf("1:1", "1:2", "1:3", "1:4"), now))
    }

    @Test fun readsTheEpisodesOutOfATorrentsFiles() {
        fun f(vararg names: String) = names.mapIndexed { i, n -> Triple(i, n, 100L) }
        assertEquals(mapOf("1:1" to 0, "1:2" to 1), SeriesCore.episodesIn(f("/d/Show S01/Show.S01E01.mkv", "/d/Show S01/Show.S01E02.mkv", "/d/Show S01/info.nfo", "/d/Show S01/Sample/sample-show.s01e01.mkv"), 1))
        assertEquals("numbers only", mapOf("2:1" to 0, "2:2" to 1), SeriesCore.episodesIn(f("/d/Show Season 2/01 - Pilot.mkv", "/d/Show Season 2/02 - Next.mkv"), 2))
        assertEquals("anime counts without a season", mapOf("1:1" to 0, "1:2" to 1), SeriesCore.episodesIn(f("/d/x/[G] Show - 01 [1080p].mkv", "/d/x/[G] Show - 02 [1080p].mkv"), 1))
        assertEquals("the larger of two", mapOf("1:1" to 1), SeriesCore.episodesIn(listOf(Triple(0, "/d/a/S01E01.720p.mkv", 5L), Triple(1, "/d/b/S01E01.1080p.mkv", 9L)), 1))
        assertEquals("another season stays another season", setOf("1:1", "3:1"), SeriesCore.episodesIn(f("/d/x/Show.S01E01.mkv", "/d/x/Show.S03E01.mkv"), 3).keys)
    }

    @Test fun oneThatNeverBeginsIsGivenUpSoonWhileOthersMove() {
        fun v(minutes: Int, empty: Boolean) = SeriesCore.verdict(now, now - 10 * day, now - minutes * 60_000L, true, true, 6 * SeriesCore.HOUR, empty = empty)
        assertEquals(SeriesCore.Verdict.OK, v(15, true)); assertEquals(SeriesCore.Verdict.STALLED, v(25, true)); assertEquals(SeriesCore.Verdict.OK, v(25, false))
    }

    @Test fun oneThatNobodySharesIsGivenUpInMinutesOnceTheNetworkIsKnownToWork() {
        fun v(minutes: Int, empty: Boolean) = SeriesCore.verdict(now, now - day, now - minutes * 60_000L, true, true, 6 * SeriesCore.HOUR, empty = empty, nobody = true)
        assertEquals(SeriesCore.Verdict.OK, v(4, true)); assertEquals(SeriesCore.Verdict.NOBODY, v(6, true))
        assertEquals("no tracker has answered: the network may be at fault", SeriesCore.Verdict.OK, v(60, false))
    }

    @Test fun moreWaysToMonitor() {
        val eps = listOf(ep(1, 1, -900), ep(1, 2, -893), ep(2, 1, -80), ep(2, 2, 5), ep(3, 1, 300))
        fun pick(m: SeriesCore.Monitor) = SeriesCore.initialMonitored(m, eps, emptySet(), now)
        assertEquals(setOf("1:1"), pick(SeriesCore.Monitor.PILOT)); assertEquals(setOf("2:1", "2:2", "3:1"), pick(SeriesCore.Monitor.LAST)); assertEquals(setOf("2:1", "2:2", "3:1"), pick(SeriesCore.Monitor.RECENT))
        assertFalse(SeriesCore.monitorsNew(SeriesCore.Monitor.PILOT)); assertTrue(SeriesCore.monitorsNew(SeriesCore.Monitor.LAST))
    }

    // --- release choice ---------------------------------------------------------------------

    private fun streams(vararg lines: String): List<StremioCore.Stream> = StremioCore.parseStreams(JSONObject(
        """{"streams":[${lines.joinToString(",")}]}"""), "Addon")

    private fun s(hash: Char, title: String, seeders: Int?) = """{"name":"Torrentio","title":"$title ${if (seeders != null) "👤 $seeders" else ""} 💾 1.4 GB","infoHash":"${hash.toString().repeat(40)}"}"""

    private val rules = SeriesCore.Rules(PickCore.Choice(cutoff = 1080), minSeeders = 2)

    @Test fun picksTheBestReleaseThatFitsTheSettings() {
        val found = streams(
            s('a', "Show.S01E02.2160p.WEB-DL.x265", 50), s('b', "Show.S01E02.1080p.WEB-DL.x264", 30), s('c', "Show.S01E02.720p.HDTV.x264", 90),
            s('d', "Show.S01E02.1080p.CAM", 200), s('e', "Show.S01E02.1080p.BluRay", 1), s('f', "Show.S01E02.1080p.BluRay", 0),
        )
        val got = SeriesCore.acceptable(found, rules, emptySet())
        assertEquals("1080p WEB-DL beats 720p; 4K, CAM and thin torrents are out", listOf('b', 'c'), got.map { it.infoHash!![0] })
    }

    @Test fun skipsBlocklistedReleasesAndNeedsABetterOneToUpgrade() {
        val found = streams(s('b', "Show.S01E02.1080p.WEB-DL", 30), s('c', "Show.S01E02.720p.WEB-DL", 90))
        assertEquals(listOf('c'), SeriesCore.acceptable(found, rules, setOf("b".repeat(40))).map { it.infoHash!![0] })
        val have720 = MediaNameCore.Quality(resolution = 720, source = "WEB-DL").score
        assertEquals(listOf('b'), SeriesCore.acceptable(found, rules, emptySet(), haveScore = have720).map { it.infoHash!![0] })
        assertTrue(SeriesCore.acceptable(found, rules, emptySet(), haveScore = 999).isEmpty())
    }

    @Test fun sizeLimitAndPacks() {
        val found = streams(s('a', "Show.S01.1080p.WEB-DL", 40), s('b', "Show.S01E02.1080p.WEB-DL", 40))
        assertEquals(listOf('a'), SeriesCore.acceptable(found, rules, emptySet(), pack = SeriesCore.Season(1, 0)).map { it.infoHash!![0] })
        assertTrue(SeriesCore.acceptable(found, rules.copy(choice = PickCore.Choice().upToGb(1)), emptySet()).isEmpty())
    }

    @Test fun aWholeSeasonTorrentWithoutAFileIndexIsNotTakenForOneEpisode() {
        val pack = StremioCore.parseStreams(JSONObject("""{"streams":[{"name":"T","title":"Show.S01.1080p.WEB-DL 👤 40","infoHash":"${"a".repeat(40)}"},
            {"name":"T","title":"Show.S01.1080p.WEB-DL 👤 40","infoHash":"${"b".repeat(40)}","fileIdx":3}]}"""), "Addon")
        assertEquals(listOf('b'), SeriesCore.acceptable(pack, rules, emptySet()).map { it.infoHash!![0] })
        assertEquals(2, SeriesCore.acceptable(pack, rules, emptySet(), pack = SeriesCore.Season(1, 0)).size)
    }

    @Test fun oldEpisodesWithoutADateTakeTheDateOfALaterOne() {
        val eps = listOf(Episode(1, 1, "", null), Episode(1, 2, "", 100L), Episode(1, 3, "", null), Episode(2, 1, "", 300L), Episode(2, 2, "", null), Episode(0, 1, "", null))
        val got = SeriesCore.fillDates(eps).associate { it.key to it.released }
        assertEquals(100L, got["1:1"]); assertEquals(100L, got["1:2"]); assertEquals(300L, got["1:3"]); assertEquals(300L, got["2:1"])
        assertNull("nothing after it has aired", got["2:2"]); assertNull("specials are left alone", got["0:1"])
    }

    @Test fun aSeasonPackNeedsMoreSeedersThanAnEpisode() {
        val found = streams(s('a', "Show.S01.1080p.WEB-DL", 6), s('b', "Show.S01.1080p.WEB-DL", null), s('c', "Show.S01.1080p.WEB-DL", 40))
        assertEquals("only a known, well-seeded pack", listOf('c'), SeriesCore.acceptable(found, rules.copy(packMinSeeders = 10), emptySet(), pack = SeriesCore.Season(1, 0)).map { it.infoHash!![0] })
        assertEquals("a custom threshold", listOf('c', 'a'), SeriesCore.acceptable(found, rules.copy(packMinSeeders = 5), emptySet(), pack = SeriesCore.Season(1, 0)).map { it.infoHash!![0] })
        val ep = streams(s('a', "Show.S01E02.1080p.WEB-DL", 6))
        assertEquals("an episode with the same seeders is fine", 1, SeriesCore.acceptable(ep, rules, emptySet()).size)
    }

    @Test fun unknownSeedersAreAcceptedBecauseSomeAddonsDoNotSay() {
        assertEquals(1, SeriesCore.acceptable(streams(s('a', "Show.S01E02.1080p.WEB-DL", null)), rules, emptySet()).size)
    }

    @Test fun upgradesStopAtTheCutoff() {
        val r = rules
        assertTrue(SeriesCore.needsUpgrade(MediaNameCore.Quality(resolution = 720, source = "BluRay").score, r))
        assertFalse(SeriesCore.needsUpgrade(MediaNameCore.Quality(resolution = 1080, source = "HDTV").score, r))
        assertFalse(SeriesCore.needsUpgrade(MediaNameCore.Quality(resolution = 2160).score, r))
        assertFalse("unknown quality", SeriesCore.needsUpgrade(null, r))
        assertFalse("upgrades off", SeriesCore.needsUpgrade(100, r.copy(choice = PickCore.Choice(upgrade = false))))
        assertFalse("no cutoff", SeriesCore.needsUpgrade(100, r.copy(choice = PickCore.fromOld(1080, 0, "any", true, 0, false))))
    }

    @Test fun aSeriesCanOverrideTheSettingsButNeverAskForAboveTheMaximum() {
        val o = PickCore.withOld(rules.choice, JSONObject("""{"maxRes":720,"upgrade":false}"""))
        assertEquals(720, o.resolutions.max()); assertEquals("cutoff is capped by the maximum", 720, o.goal); assertFalse(o.upgrade)
        assertEquals(rules.choice, PickCore.withOld(rules.choice, JSONObject()))
    }

    @Test fun upgradesAreOnlyLookedForSoonAfterAiring() {
        assertTrue(SeriesCore.upgradeWindow(ep(1, 1, -13), now))
        assertFalse(SeriesCore.upgradeWindow(ep(1, 1, -15), now))
        assertFalse(SeriesCore.upgradeWindow(ep(1, 1, null), now))
    }

    @Test fun aShowWithNothingNearIsReadLessOften() {
        assertEquals(SeriesCore.QUIET_CHECK_MS, SeriesCore.checkDelay(listOf(0L, now - 30 * SeriesCore.DAY, now + 5 * SeriesCore.DAY), now))
        assertEquals(SeriesCore.CHECK_MS, SeriesCore.checkDelay(listOf(now - 30 * SeriesCore.DAY, now + SeriesCore.HOUR), now))
        assertEquals(SeriesCore.CHECK_MS, SeriesCore.checkDelay(listOf(now - SeriesCore.DAY), now))
    }

    // --- failed downloads ---------------------------------------------------------------------

    @Test fun adownloadFailsWhenItVanishesOrStalls() {
        val h = SeriesCore.HOUR
        assertEquals(SeriesCore.Verdict.OK, SeriesCore.verdict(now, now - 60_000, now - 60_000, false, true, 6 * h))
        assertEquals("not found in a client that answers", SeriesCore.Verdict.MISSING, SeriesCore.verdict(now, now - 11 * 60_000, now - 11 * 60_000, false, true, 6 * h))
        assertEquals("the client is down: nobody is to blame", SeriesCore.Verdict.OK, SeriesCore.verdict(now, now - 3 * h, now - 3 * h, false, false, 6 * h))
        assertEquals(SeriesCore.Verdict.OK, SeriesCore.verdict(now, now - 9 * h, now - 5 * h, true, true, 6 * h))
        assertEquals(SeriesCore.Verdict.STALLED, SeriesCore.verdict(now, now - 9 * h, now - 7 * h, true, true, 6 * h))
        assertEquals("its client may still recover", SeriesCore.Verdict.OK, SeriesCore.verdict(now, now - h, now - 5 * 60_000, true, true, 6 * h, broken = true))
        assertEquals(SeriesCore.Verdict.ERROR, SeriesCore.verdict(now, now - h, now - 11 * 60_000, true, true, 6 * h, broken = true))
    }

    // --- calendar ---------------------------------------------------------------------------

    @Test fun theCalendarIsSortedAndLimited() {
        fun c(name: String, s: Int, e: Int, d: Int) = SeriesCore.CalendarEntry("tt$name", name, s, e, "", now + d * day, Status.UNAIRED)
        val got = SeriesCore.calendar(listOf(c("B", 1, 1, 3), c("A", 1, 2, 3), c("A", 1, 1, -2), c("C", 1, 1, -30), c("D", 1, 1, 90)), now, 7, 30)
        assertEquals(listOf("A1", "A2", "B1").sorted(), got.map { "${it.name}${it.episode}" }.sorted())
        assertEquals(listOf("A", "A", "B"), got.map { it.name })
        assertEquals(listOf(1, 2, 1), got.map { it.episode })
        assertEquals("2025-06-10", SeriesCore.day(now))
    }
}
