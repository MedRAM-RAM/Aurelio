package com.aurel.home

import com.aurel.home.ReleaseViewCore.Facet
import com.aurel.home.ReleaseViewCore.Order
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReleaseViewCoreTest {
    private val known = AnimeCore.GROUPS.keys.toList() + PickCore.SHOW_GROUPS

    private fun stream(file: String, title: String = file, mb: Long = 1000, seeders: Int = 10) =
        StremioCore.Stream("Torrentio", "", title, "a".repeat(40), 0, null, file, emptyList(), seeders, mb shl 20, MediaNameCore.quality(file))

    private val all = listOf(
        stream("[SubsPlease] Show - 05 (1080p) [AAAA1111].mkv", "[SubsPlease] Show - 05\n👤 40 💾 1.3 GB ⚙️ NyaaSi", mb = 1400, seeders = 40),
        stream("[Erai-raws] Show - 05 [720p][HEVC].mkv", "[Erai-raws] Show - 05 [720p][Multiple Subtitle] [ENG][ARA][POR-BR]\n👤 12 ⚙️ NyaaSi\nMulti Subs / 🇬🇧 / 🇸🇦", mb = 400, seeders = 12),
        stream("Show.S01E05.2160p.WEB-DL.Dual-Audio.HDR.x265-Yameii.mkv", "Show S01 Dual Audio\n👤 3 ⚙️ 1337x\nDual Audio / Dubbed", mb = 5000, seeders = 3),
    ).mapIndexed { i, s -> ReleaseViewCore.read(i, s, known) }

    @Test fun whatAReleaseSaysOfItself() {
        val (first, second, third) = all
        assertEquals(listOf("SubsPlease"), first.values[Facet.GROUP])
        assertEquals(listOf("NyaaSi"), first.values[Facet.SITE])
        assertEquals(listOf("1080"), first.values[Facet.QUALITY])
        assertEquals(listOf("1"), first.values[Facet.SIZE])
        assertEquals(listOf("Erai-raws"), second.values[Facet.GROUP])
        assertEquals(listOf(PickCore.HEVC), second.values[Facet.CODEC])
        assertTrue(second.values.getValue(Facet.SUBTITLES).containsAll(listOf("multi", "en", "ar", "pt")))
        assertEquals(null, second.values[Facet.AUDIO])
        assertEquals(listOf("Yameii"), third.values[Facet.GROUP])
        assertEquals(listOf("ja", "en", ReleaseViewCore.DUAL), third.values[Facet.AUDIO])
        assertEquals(listOf("HDR"), third.values[Facet.HDR])
    }

    @Test fun theDubsAndSubtitlesAreNamed() {
        // Anime in two voices: Japanese and English, though its name says only "dual audio".
        val anime = ReleaseViewCore.read(0, stream("[Judas] Show - 05 [1080p][Dual-Audio].mkv"), known)
        assertEquals(listOf("ja", "en", ReleaseViewCore.DUAL), anime.values[Facet.AUDIO])
        val weekly = ReleaseViewCore.read(0, stream("[SubsPlease] Show - 05 (1080p).mkv", "[SubsPlease] Show - 05\n🇬🇧"), known)
        assertEquals(null, weekly.values[Facet.AUDIO])
        assertEquals(listOf("en"), weekly.values[Facet.SUBTITLES])
        val film = ReleaseViewCore.read(1, stream("Film.2024.1080p.Hindi.English.Dual.Audio.ESubs.mkv"), known)
        assertEquals(listOf("en" to 2, "hi" to 1, "ja" to 1, ReleaseViewCore.DUAL to 2), ReleaseViewCore.options(listOf(anime, film), emptyMap(), Facet.AUDIO))
    }

    @Test fun onlyWhatTheResultsHoldIsOffered() {
        assertFalse(ReleaseViewCore.worth(all, Facet.ADDON))
        assertTrue(ReleaseViewCore.worth(all, Facet.HDR))
        assertEquals(listOf("2160", "1080", "720"), ReleaseViewCore.options(all, emptyMap(), Facet.QUALITY).map { it.first })
        // The counts follow the other choices, so one never ends with nothing.
        assertEquals(listOf("NyaaSi" to 2, "1337x" to 1), ReleaseViewCore.options(all, emptyMap(), Facet.SITE))
        assertEquals(listOf("1337x" to 1), ReleaseViewCore.options(all, mapOf(Facet.QUALITY to "2160"), Facet.SITE))
    }

    @Test fun narrowedAndOrdered() {
        fun places(picked: Map<Facet, String> = emptyMap(), order: Order = Order.BEST) = ReleaseViewCore.view(all, picked, order).map { it.index }
        assertEquals(listOf(0, 1, 2), places())
        assertEquals(listOf(0, 1), places(mapOf(Facet.SITE to "NyaaSi")))
        assertEquals(listOf(1), places(mapOf(Facet.SUBTITLES to "ar")))
        assertEquals(listOf(1, 0, 2), places(order = Order.SMALLEST))
        assertEquals(listOf(2, 0, 1), places(order = Order.LARGEST))
        assertEquals(listOf(0, 1, 2), places(order = Order.SEEDERS))
        assertEquals(listOf(2, 0, 1), places(order = Order.QUALITY))
    }
}
