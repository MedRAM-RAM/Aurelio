package com.aurel.home

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProfileCoreTest {
    private var n = 0
    private fun release(name: String, seeders: Int = 50, gb: Double = 2.0) =
        StremioCore.Stream("a", "", name, "%040d".format(++n), 0, null, null, emptyList(), seeders, (gb * (1L shl 30)).toLong(), MediaNameCore.quality(name))

    private val french = ProfileCore.Profile("1", "FR", audio = listOf("fr"), subs = listOf("en"))
    private fun rules(p: ProfileCore.Profile) = ProfileCore.apply(p, SeriesCore.Rules(taste = StremioCore.Taste(originalOnly = true)))
    private fun why(p: ProfileCore.Profile, s: StremioCore.Stream) = SeriesCore.refusal(s, rules(p))

    @Test fun theWantedDubIsTakenAndOthersAreNot() {
        assertNull("also when dubbed releases are left out otherwise", why(french, release("Film.2020.FRENCH.1080p.WEB-DL.x264")))
        assertNull(why(french, release("Film.2020.MULTi.VFF.1080p.WEB-DL.x264")))
        assertEquals(PickCore.Refusal.AUDIO, why(french, release("Film.2020.1080p.WEB-DL.x264-NTb")))
        assertEquals(PickCore.Refusal.AUDIO, why(french, release("Film.2020.GERMAN.1080p.WEB.x264")))
        assertEquals(PickCore.Refusal.AUDIO, why(french, release("Film.2020.VOSTFR.1080p.WEB.x264")))
    }

    @Test fun flagsBesideManySubtitlesAreNotADub() {
        val need = rules(french).need!!
        val flagged = release("[Trix] Show - 01 (BD 1080p AV1) [Dual Audio] [Multi Subs]").copy(title = "Multi Subs / Dual Audio / 🇬🇧 / 🇫🇷")
        assertEquals("Japanese and English", 0, need.copy(anime = true).sound(flagged))
        assertEquals(2, need.sound(release("Show - 01 MULTi BD 1080p x265")))
        assertEquals("maybe: the file will tell", 1, need.sound(release("Show.1080p.WEB.Multi-Audio").copy(title = "Multi Audio / Multi Subs / 🇫🇷")))
        val sure = release("Show.1080p.FRENCH.WEB", seeders = 30)
        val maybe = release("Show.1080p.WEB-DL.Multi-Audio", seeders = 900).copy(title = "Multi Audio / 🇫🇷")
        assertEquals(sure, SeriesCore.acceptable(listOf(maybe, sure), rules(french), emptySet()).first())
    }

    @Test fun aReleaseThatNamesNoSoundHasTheOriginal() {
        val english = ProfileCore.Need(listOf("en"), emptyList(), false, anime = false)
        assertTrue(english.hasAudio(release("Film.2020.1080p.WEB-DL.x264-NTb")))
        assertTrue(english.hasAudio(release("Film.2020.MULTi.1080p.WEB")))
        assertFalse(english.hasAudio(release("Film.2020.FRENCH.1080p.WEB")))
        assertFalse("dubbed into who knows what", english.hasAudio(release("Film.2020.Dubbed.1080p.WEB")))
        assertTrue(ProfileCore.Need(listOf("ja"), emptyList(), false, anime = true).hasAudio(release("[SubsPlease] Show - 05 (1080p) [ABCD].mkv")))
    }

    @Test fun subtitlesGoFirstAndAreOnlyDemandedWhenAsked() {
        val named = release("Film.2020.FRENCH.1080p.WEB.Eng.Sub", seeders = 40)
        val bare = release("Film.2020.FRENCH.1080p.WEB-DL.x264", seeders = 500)
        assertNull(why(french, bare))
        assertEquals(named, SeriesCore.acceptable(listOf(bare, named), rules(french), emptySet()).first())
        // One that hardly anyone shares still goes behind: the subtitle can be fetched, a dead torrent cannot.
        assertEquals(bare, SeriesCore.acceptable(listOf(bare, named.copy(seeders = 3)), rules(french), emptySet()).first())
        val must = french.copy(needSubs = true)
        assertEquals(PickCore.Refusal.SUBS, why(must, bare))
        assertNull(why(must, named))
    }

    @Test fun itsLimitsAreLaidOverTheSettings() {
        val small = ProfileCore.Profile("2", "Small", resolution = 720, maxGb = 2, minSeeders = 10)
        assertEquals(PickCore.Refusal.RESOLUTION, why(small, release("Film.2020.1080p.WEB")))
        assertEquals(PickCore.Refusal.SIZE, why(small, release("Film.2020.720p.WEB", gb = 3.0)))
        assertEquals(PickCore.Refusal.SEEDERS, why(small, release("Film.2020.720p.WEB", seeders = 4, gb = 1.0)))
        assertNull(why(small, release("Film.2020.720p.WEB", gb = 1.0)))
        assertNull("no languages asked", rules(small).need)
    }

    @Test fun savedAndReadBack() {
        val all = listOf(french.copy(needSubs = true, resolution = 1080, maxGb = 8, minSeeders = 3), ProfileCore.Profile("2", "Small", maxGb = 2))
        assertEquals(all, ProfileCore.parse(ProfileCore.json(all)))
        assertTrue(ProfileCore.parse("nonsense").isEmpty())
        assertTrue(ProfileCore.parse("""[{"id":"","name":"x"},{"id":"1","name":" "}]""").isEmpty())
        assertFalse(ProfileCore.Profile("3", "Empty").says)
    }
}
