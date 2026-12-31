package com.aurel.home

import com.aurel.home.PickCore.AV1
import com.aurel.home.PickCore.AVC
import com.aurel.home.PickCore.Choice
import com.aurel.home.PickCore.HEVC
import com.aurel.home.PickCore.OTHER
import com.aurel.home.PickCore.Preset
import com.aurel.home.PickCore.Refusal
import com.aurel.home.PickCore.Size
import com.aurel.home.SeriesCore.DAY
import com.aurel.home.SeriesCore.HOUR
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/** Which release is taken and when, in the user's own order: for movies, shows and single titles. */
class PickCoreTest {
    private var n = 0
    private fun s(name: String, seeders: Int? = 50, gb: Double = 1.0) = StremioCore.Stream("T", "", name, "%040x".format(++n), 0, null, null, emptyList(), seeders, (gb * (1L shl 30)).toLong(), MediaNameCore.quality(name))
    private fun q(name: String) = MediaNameCore.quality(name)
    private fun order(c: Choice, vararg all: StremioCore.Stream) = SeriesCore.acceptable(all.toList(), SeriesCore.Rules(c), emptySet()).map { it.title }

    @Test fun theUsersOrderDecidesAndNotTheLargestResolution() {
        val all = arrayOf(s("A.2160p.WEB-DL"), s("B.1080p.BluRay"), s("C.720p.WEB-DL"), s("D.480p.DVDRip"), s("E.WEB-DL"))
        assertEquals(listOf("C.720p.WEB-DL", "B.1080p.BluRay"), order(Choice(listOf(720, 1080)), *all))
        assertEquals("unnamed ones only where the user put them", listOf("E.WEB-DL", "A.2160p.WEB-DL"), order(Choice(listOf(0, 2160)), *all))
    }

    @Test fun theCodecDecidesWithinAResolutionOnly() {
        val all = arrayOf(s("A.1080p.BluRay.x264", 900), s("B.1080p.WEBRip.x265", 20), s("C.1080p.WEB-DL.AV1", 20), s("D.720p.WEB-DL.AV1", 900), s("E.1080p.WEB-DL", 20))
        assertEquals(listOf("C.1080p.WEB-DL.AV1", "B.1080p.WEBRip.x265", "D.720p.WEB-DL.AV1"), order(Choice(codecs = listOf(AV1, HEVC)), *all))
        assertEquals("without an order the source and the seeders decide", "A.1080p.BluRay.x264", order(Choice(), *all).first())
        assertEquals("a release that says no codec is 'other'", listOf("E.1080p.WEB-DL"), order(Choice(codecs = listOf(OTHER)), *all))
    }

    @Test fun aReleaseHardlyAnyoneSharesGoesBehindTheOthersOfItsResolution() {
        val c = Choice(codecs = listOf(AV1, AVC))
        assertEquals(listOf("B.1080p.x264", "A.1080p.AV1", "C.720p.AV1"), order(c, s("A.1080p.AV1", 1), s("B.1080p.x264", 40), s("C.720p.AV1", 90)))
        assertEquals("an unknown number is not a small one", "A.1080p.AV1", order(c, s("A.1080p.AV1", null), s("B.1080p.x264", 40)).first())
    }

    @Test fun aRepairedReleaseGoesFirstWhenAskedTo() {
        val all = arrayOf(s("A.1080p.BluRay", 900), s("B.REPACK.1080p.HDTV", 30), s("C.PROPER.720p.WEB-DL", 900))
        assertEquals("B.REPACK.1080p.HDTV", order(Choice(), *all).first())
        assertEquals("A.1080p.BluRay", order(Choice(fixedFirst = false), *all).first())
    }

    @Test fun saysWhyAReleaseIsNotTaken() {
        val r = SeriesCore.Rules(Choice(listOf(1080, 720), listOf(HEVC, AVC)).upToGb(4), minSeeders = 3, taste = StremioCore.Taste(blocked = listOf("grp"), noHdr = true, originalOnly = true))
        fun why(name: String, seeders: Int? = 50, gb: Double = 1.0) = SeriesCore.refusal(s(name, seeders, gb), r)
        assertNull(why("A.1080p.WEB-DL.x265"))
        assertEquals(Refusal.CAMERA, why("A.1080p.HDCAM.x264")); assertEquals(Refusal.RESOLUTION, why("A.2160p.x265")); assertEquals(Refusal.CODEC, why("A.1080p.AV1"))
        assertEquals(Refusal.SIZE, why("A.1080p.x265", gb = 4.1)); assertNull(why("A.1080p.x265", gb = 4.0)); assertEquals(Refusal.HDR, why("A.1080p.HDR.x265"))
        assertEquals(Refusal.DUBBED, why("A.2024.GERMAN.1080p.x265")); assertEquals(Refusal.WORD, why("A.1080p.x265-GRP")); assertEquals(Refusal.SEEDERS, why("A.1080p.x265", 2))
        assertEquals(Refusal.NOT_BETTER, SeriesCore.refusal(s("A.720p.x265"), r, haveScore = q("A.1080p").score))
        s("A.1080p.x265").let { assertEquals(Refusal.BLOCKED, SeriesCore.refusal(it, r, setOf(it.infoHash!!))) }
    }

    // --- who released it, and how large ---------------------------------------------------------------

    private fun t(name: String, seeders: Int? = 50, gb: Double = 1.0, site: String = "EXT", file: String? = null) = s("$name\n👤 $seeders 💾 $gb GB ⚙️ $site", seeders, gb).copy(filename = file)
    private fun first(c: Choice, vararg all: StremioCore.Stream) = SeriesCore.acceptable(all.toList(), SeriesCore.Rules(c), emptySet()).first().title.lineSequence().first()

    @Test fun findsTheGroupInTheNamesPeopleGiveTorrents() {
        fun has(group: String, x: StremioCore.Stream) = PickCore.matches(group, x)
        assertTrue(has("MeGusta", t("TIMBERLAKE S01E01 1080p HEVC x265-MeGusta", file = "TIMBERLAKE.S01E01.1080p.HEVC.x265-MeGusta[EZTVx.to].mkv")))
        assertTrue(has("YTS", t("Dune.2021.1080p.BluRay.x265.10bit.AAC5.1 [YTS.MX]"))); assertTrue(has("YTS", t("Inception (2010) 1080p BrRip x264 - 1.85GB - YIFY")))
        assertTrue("its site says so", has("YTS", t("Dune: Part Two 2024 1080p WEBRip", site = "YTS")))
        assertTrue(has("QxR", t("Dune (2021) (1080p BluRay x265 10bit Tigole)"))); assertTrue(has("Erai-raws", t("[Erai-raws] Fool Night - 01 [1080p]")))
        assertTrue("one the user wrote", has("RMTeam", t("Pride and Prejudice 2026 S01 1080p WEB HEVC x265 RMTeam")))
        assertFalse("a word of the title", has("ELiTE", t("Elite S01E01 1080p WEB H264-CAKES"))); assertFalse(has("PSA", t("PSA Wars 2024 1080p WEB-DL x264-FLUX")))
    }

    @Test fun thePreferredGroupGoesFirstAmongEqualsOnly() {
        val c = PickCore.preset(Preset.BALANCED, true)
        val yts = t("Film.2024.1080p.WEBRip.x264-YTS", 40); val flux = t("Film.2024.1080p.WEB-DL.x264-FLUX", 90)
        assertEquals("Film.2024.1080p.WEBRip.x264-YTS", first(c, flux, yts)); assertEquals("Film.2024.1080p.WEB-DL.x264-FLUX", first(c.copy(groups = emptyList(), sites = emptyList()), flux, yts))
        assertEquals("the resolution comes first", "Film.2024.1080p.WEB-DL.x264-FLUX", first(c, flux, t("Film.2024.720p.WEBRip.x264-YTS", 900)))
        assertEquals("a name is no use when hardly anyone shares it", "Film.2024.1080p.WEB-DL.x264-FLUX", first(c, flux, t("Film.2024.1080p.WEBRip.x264-YTS", 6)))
        assertEquals("the second choice before none", "Film.2024.1080p.WEBRip.x265-PSA", first(c, flux, t("Film.2024.1080p.WEBRip.x265-PSA")))
        assertEquals("A.1080p", first(Choice(sites = listOf("1337x")), t("B.1080p", 90), t("A.1080p", 60, site = "1337x")))
    }

    @Test fun theSizeHasLimitsAndAFavourite() {
        val c = Choice().withSize(1080, Size(500, 2048, 6144))
        assertNull(c.size(1080).refusal(null)); assertEquals(Refusal.SMALL, c.size(1080).refusal(400L shl 20)); assertEquals(Refusal.SIZE, c.size(1080).refusal(7L shl 30))
        assertEquals("only of its own resolution", Size(), c.size(720)); assertEquals("one that doesn't say its resolution", Size(500, 2048, 6144), c.size(0))
        val all = arrayOf(t("A.1080p.WEB-DL", gb = 5.8), t("B.1080p.WEB-DL", gb = 2.2), t("C.1080p.WEB-DL", gb = 0.6))
        assertEquals("B.1080p.WEB-DL", first(c, *all)); assertEquals("C.1080p.WEB-DL", first(c.withSize(1080, Size(0, 600, 0)), *all))
        assertEquals(Choice(), c.withSize(1080, Size())); assertEquals(Size(500, 1024, 1024), c.upToGb(1).size(1080)); assertEquals(Size(500, 2048, 0), c.upToGb(0).size(1080))
        for (l in listOf(PickCore.MOVIE_SIZES, PickCore.SHOW_SIZES)) assertEquals(l.distinct().sorted(), l)
    }

    @Test fun whatVersion113KeptIsReadWithTheUsualGroups() {
        val c = PickCore.parse(JSONObject("""{"res":[1080,720],"codec":[],"wait":0,"gb":3,"fixed":true,"upgrade":true,"cutoff":1080}"""), false)
        assertEquals("MeGusta", c.groups.first()); assertEquals(Size(max = 3072), c.size(1080)); assertEquals(Size(max = 3072), c.size(720))
        assertEquals("one who wants none keeps none", emptyList<String>(), PickCore.parse(JSONObject("""{"groups":[]}"""), false).groups)
    }

    // --- whole seasons --------------------------------------------------------------------------------

    @Test fun knowsAWholeSeasonByTheNamesTorrentsReallyHave() {
        fun holds(name: String, season: Int = 1, count: Int = 8, file: String? = null) = t(name, file = file).pack?.holds(season, count) == true
        for (n in listOf("Blade Runner 2099 S01 Season 1 2026 1080p AMZN WEBRip AAC5.1 10bits x265-Rapta", "Trinity.2026.S01.Complete.1080p.WEBRip.10Bit.DDP5.1.x265-NeoNoir", "Show.S01-S03.1080p.BluRay",
            "Бегущий по лезвию 2099 / Blade Runner 2099 / Сезон: 1 / Серии: 1-8 из 8 [2026 HDR10 WEB-DL 1080p]", "[Erai-raws] Fool Night - 01 ~ 12 [1080p NF WEB-DL HEVC EAC3][MultiSub] [BATCH]",
            "The Show (2026) S01 EP (01-08) TRUE WEB-DL - 1080p - AVC", "Toos [Sezon 1] [MULTi] [1080p] [NF] [WEB-DL]", "Show.S01E01-E08.1080p.WEB-DL")) assertTrue(n, holds(n))
        for (n in listOf("Show.S01E01.1080p.WEB.H264-CAKES", "Show / Сезон: 1 / Серии: 1-4 из 8 [2026 WEB-DL 1080p]", "Show.S02.1080p.WEB-DL", "Show.S01E01-E04.1080p.WEB-DL", "Show.2026.S01E01E02.1080p.WEB-DL")) assertFalse(n, holds(n))
        assertTrue("only its file is an episode", holds("Trinity (2026) 1080p WEBRip x265 DDP 5.1 ESub", file = "Trinity S01 E01.mkv"))
        assertFalse(holds("Trinity S01E01 1080p", file = "trinity.s01e01.1080p.mkv")); assertNull("a movie", t("Film 2024 1080p", file = "Film.2024.1080p.mkv").pack)
    }

    @Test fun ofASeasonTheSizeIsThatOfOneEpisode() {
        val r = SeriesCore.Rules(Choice().upToGb(2)); val season = SeriesCore.Season(1, 8)
        val whole = t("Show.S01.1080p.WEB-DL", gb = 12.0).copy(fileIdx = null)
        assertNull(SeriesCore.refusal(whole, r, pack = season)); assertEquals(Refusal.SIZE, SeriesCore.refusal(whole.copy(sizeBytes = 20L shl 30), r, pack = season))
        assertEquals("the addon gave the episode's own", Refusal.SIZE, SeriesCore.refusal(whole.copy(fileIdx = 0), r, pack = season))
    }

    // --- replacing a file ---------------------------------------------------------------------------

    @Test fun aFileIsReplacedUpToTheGoalAndNeverByOneTheUserLikesLess() {
        val c = Choice(listOf(1080, 720), cutoff = 1080)
        assertTrue(c.needsUpgrade(q("720p.WEB-DL").score)); assertFalse(c.needsUpgrade(q("1080p.HDTV").score)); assertFalse(c.needsUpgrade(null))
        assertTrue("one of a resolution that was left out since", c.needsUpgrade(q("480p").score))
        val small = Choice(listOf(720, 1080), cutoff = 1080)
        assertFalse("720p is what the user wants most", small.needsUpgrade(q("720p.WEB-DL").score))
        assertFalse(small.copy(cutoff = 720).needsUpgrade(q("1080p").score))
        assertFalse(small.beats(q("1080p.BluRay"), q("720p.WEB-DL").score)); assertTrue(c.beats(q("1080p.HDTV"), q("720p.BluRay").score))
        assertTrue("a better source of the same resolution", c.beats(q("720p.BluRay"), q("720p.HDTV").score))
    }

    @Test fun aGoalThatWasLeftOutIsTheFirstChoice() {
        assertEquals(720, Choice(listOf(720, 480), cutoff = 1080).goal); assertEquals(480, Choice(listOf(0, 480), cutoff = 1080).goal)
        Choice(listOf(0)).let { assertEquals(0, it.goal); assertFalse(it.needsUpgrade(q("480p").score)) }
    }

    @Test fun everyScoreGivesItsResolutionBack() {
        for (r in listOf("2160p" to 2160, "1080p" to 1080, "720p" to 720)) for (src in listOf("", "REMUX HDR PROPER", "BluRay", "HDTV", "WEB-DL HDR PROPER"))
            assertEquals("${r.first} $src", r.second, PickCore.resolutionOf(q("A ${r.first} $src").score))
        for (r in listOf("576p" to 480, "480p WEB-DL" to 480, "480p DVDRip" to 480, "x" to 0, "WEB-DL" to 0)) assertEquals(r.first, r.second, PickCore.resolutionOf(q("A ${r.first}").score))
        assertNull(PickCore.resolutionOf(q("A 1080p HDCAM").score))
    }

    // --- waiting ------------------------------------------------------------------------------------

    private val now = SeriesCore.parseReleased("2025-06-10")!!

    @Test fun waitsForTheFirstChoiceFromTheFirstReleaseThatFits() {
        val c = Choice(listOf(1080, 720), waitMinutes = 120)
        fun hold(name: String, seen: Long, out: Long? = now - HOUR, movie: Boolean = false, choice: Choice = c) = PickCore.holdUntil(choice, q(name), seen, out, movie, now)
        assertEquals(now + 2 * HOUR, hold("A.720p", now)); assertEquals(now + HOUR, hold("A.720p", now - HOUR))
        assertEquals("the time is up", 0L, hold("A.720p", now - 2 * HOUR))
        assertEquals("the first choice is taken at once", 0L, hold("A.1080p", now))
        assertEquals(0L, hold("A.720p", now, choice = c.copy(waitMinutes = 0)))
        val codec = c.copy(codecs = listOf(HEVC, AVC))
        assertEquals("its codec is not the first one", now + 2 * HOUR, hold("A.1080p.x264", now, choice = codec)); assertEquals(0L, hold("A.1080p.x265", now, choice = codec))
    }

    @Test fun nothingBetterIsOnItsWayForAnOldTitle() {
        val c = Choice(listOf(1080, 720), waitMinutes = 120)
        fun waits(out: Long?, movie: Boolean) = PickCore.holdUntil(c, q("A.720p"), now, out, movie, now) > 0
        assertTrue(waits(now - 6 * DAY, false)); assertFalse(waits(now - 8 * DAY, false)); assertFalse(waits(null, false))
        assertTrue(waits(now - 100 * DAY, true)); assertFalse(waits(now - 200 * DAY, true)); assertTrue("asked for before it is out", waits(now + DAY, true))
    }

    @Test fun looksAgainOftenWhileWaitingAndWhenTheTimeIsUp() {
        assertEquals(SeriesCore.SEARCH_MS, PickCore.holdDelay(now + 5 * HOUR, now)); assertEquals(5 * 60_000L, PickCore.holdDelay(now + 5 * 60_000L, now))
        assertEquals(60_000L, PickCore.holdDelay(now + 5, now))
    }

    // --- keeping it -----------------------------------------------------------------------------------

    @Test fun aChoiceIsKeptAndNonsenseIsNot() {
        val c = Choice(listOf(720, 2160), listOf(AVC), 360, listOf("YTS", "My Group"), listOf("1337x"), mapOf(720 to Size(300, 900, 2048), 2160 to Size(max = 9000)), false, false, 720)
        assertEquals(c, PickCore.parse(c.json().toString(), true))
        assertEquals(PickCore.preset(Preset.BALANCED, true), PickCore.parse("{}", true)); assertNull(PickCore.parse("[", true)); assertNull(PickCore.parse(null as String?, true))
        val odd = PickCore.parse(JSONObject("""{"res":[999,1080,1080,"x"],"codec":["vp7","av1",3],"wait":-5,"groups":["x",5," Abc "],"sites":[],"size":{"1080":[900,100,500],"99":[1,2,3]},"cutoff":7}"""), true)
        assertEquals(Choice(listOf(1080), listOf(AV1), 0, listOf("Abc"), sizes = mapOf(1080 to Size(0, 100, 500))), odd)
        assertEquals("an empty list would take nothing", Choice().resolutions, PickCore.parse("""{"res":[]}""", true)!!.resolutions)
    }

    @Test fun theOldSettingsMeanWhatTheyDid() {
        assertEquals("nothing was changed", PickCore.preset(Preset.BALANCED, false), PickCore.fromOld(1080, 0, "any", true, 1080, false))
        val hevc = PickCore.fromOld(0, 4, "hevc", true, 0, true)
        assertEquals(PickCore.RESOLUTIONS, hevc.resolutions); assertEquals(HEVC, hevc.codecs.first()); assertTrue(PickCore.RESOLUTIONS.all { hevc.size(it).max == 4096 }); assertFalse("upgrade until: never", hevc.upgrade)
        assertEquals(listOf(AVC, OTHER), PickCore.fromOld(720, 0, "avc", true, 1080, true).codecs)
        val title = PickCore.withOld(Choice(waitMinutes = 60), JSONObject("""{"maxRes":720,"upgrade":false}"""))
        assertEquals(listOf(720, 480, 0), title.resolutions); assertEquals(720, title.goal); assertFalse(title.upgrade); assertEquals(60, title.waitMinutes)
        assertEquals("above the settings' own largest", listOf(2160, 1080, 720, 480, 0), PickCore.withOld(Choice(), JSONObject("""{"maxRes":2160}""")).resolutions)
    }

    @Test fun readyMadeChoicesAreRecognised() {
        for (movie in listOf(true, false)) for (p in Preset.values()) {
            val c = PickCore.preset(p, movie)
            assertEquals(p, PickCore.presetOf(c, movie)); assertEquals(c, PickCore.parse(c.json(), movie))
            assertTrue(c.waitMinutes in if (movie) PickCore.MOVIE_WAITS else PickCore.SHOW_WAITS)
        }
        assertEquals("what a new phone starts with", Preset.BALANCED, PickCore.presetOf(PickCore.fromOld(1080, 0, "any", true, 1080, true), true))
        assertNull(PickCore.presetOf(Choice().upToGb(9), true))
    }

    @Test fun arrangingTheList() {
        val l = listOf(1080, 720, 480)
        assertEquals(listOf(720, 1080, 480), PickCore.move(l, 720, 0)); assertEquals(listOf(720, 480, 1080), PickCore.move(l, 1080, 9)); assertEquals(l, PickCore.move(l, 2160, 0))
        assertEquals(listOf(1080, 480), PickCore.toggle(l, 720)); assertEquals(l + 2160, PickCore.toggle(l, 2160)); assertEquals("the last one stays", listOf(720), PickCore.toggle(listOf(720), 720))
    }

    @Test fun theExampleFollowsTheChoice() {
        for (movie in listOf(true, false)) {
            fun first(p: Preset) = StremioCore.rank(PickCore.examples(movie), StremioCore.Prefs(PickCore.preset(p, movie))).first().quality
            assertEquals(2160, first(Preset.BEST).resolution); assertEquals(1080, first(Preset.BALANCED).resolution); assertEquals(720, first(Preset.SMALL).resolution)
        }
    }
}
