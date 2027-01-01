package com.aurel.home

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

private const val TRIX = "[Trix] Cyberpunk Edgerunners S01 (COMPLETE) [Dual Audio] [Multi Subs] (BD 1080p AV1) [Optional Multi Audio / VF] (VOSTFR)\n" +
    "[Trix] Cyberpunk Edgerunners 01 (BD 1080p AV1) [915ECA70].mkv\n👤 189 💾 274.23 MB ⚙️ NyaaSi\n" +
    "Dubbed / Multi Audio / Multi Subs / Dual Audio / 🇬🇧 / 🇫🇷 / 🇸🇦"

class LanguageCoreTest {
    private fun says(name: String, audio: String, subs: String = "") {
        val found = LanguageCore.read(name)
        assertEquals("sound of $name", audio.split(' ').filter { it.isNotEmpty() }.toSet(), found.audio)
        assertEquals("subtitles of $name", subs.split(' ').filter { it.isNotEmpty() }.toSet(), found.subs)
    }

    @Test fun whatIsSpokenStandsApartFromWhatIsWritten() {
        says("Dune - Parte due (2024) 1080p H265 WebDl Rip ita eng AC3 5.1 sub ita eng Licdom", "it en", "it en")
        says("Темный рыцарь / The Dark Knight [2008 BDRip-AVC] Dub + Original (Eng) + Sub (Rus Eng)", "en", "ru en")
        says("Spider-Man Across the Spider-Verse (2023) 720p WEBRip x264 AAC [ Hin Eng ] ESub", "hi en", "en")
        says("Dune Parte Dos (2024) (Spanish.English.Subs) HD 1080p", "", "es en")
        says("Film.2024.1080p.ENG.And.ESP.LATINO.Multi.Sub.DDP5.1", "en es")
        says("Dune.Parte.Due.2024.iTA-ENG.WEBDL.2160p.mkv", "it en")
        says("The.Dark.Knight.2008.Eng.Fre.Ger.Spa.Jpn.2160p.BluRay.mkv", "en fr de es ja")
        says("Dune.Part.Two.2024.MULTi.TRUEFRENCH.1080p.WEB-DL", "fr")
        says("[Erai-raws] Show - 01 [1080p][Multiple Subtitle] [ENG][POR-BR][SPA-LA][ARA]", "", "en pt es ar")
        says("[Anime Time] Show [BD][Dual Audio][1080p][Eng Sub]", "", "en")
        says("[JesuSub] Show 01 - VOSTFR Bluray 1080p", "", "fr")
        says("Batman.2008.SWESUB.DVDScr.Xvid", "", "sv")
        says("Shingeki no Kyojin [TV] [JAP+Sub] [2013 HDTVRip]", "ja")
        says("Dune: Part Two (2024) [720p] [WEB-DL] [Napisy PL]", "", "pl")
    }

    @Test fun aWordOfTheTitleIsNoLanguage() {
        says("The.French.Dispatch.2021.1080p.WEB-DL", "")
        says("The Italian Job (1969) 1080p BluRay", "")
        says("Man.of.Tai.Chi.2013.1080p.BluRay", "")
        says("The.Spa.2018.1080p", "")
        says("[HorribleSubs] Show - 03 [480p]", "")
    }

    @Test fun flagsAreReadByWhatTheReleaseSaysOfItself() {
        says("Film.2024.1080p\n👤 5 ⚙️ 1337x\n🇬🇧 / 🇮🇹", "en it")
        says("Film.2024.1080p\nMulti Subs / 🇬🇧 / 🇸🇦", "", "en ar")
        says("Film.2024.1080p\nDual Audio / 🇬🇧 / 🇮🇳", "en hi")
        says("[Group] Show - 01 [Eng Sub]\n🇬🇧", "", "en")
        says("[PuyaSubs!] Show - 03 [1080p]\n🇪🇸", "", "es")
        assertTrue(LanguageCore.read("Film.2024\nDubbed").dubbed)
    }

    /** Torrentio's own words for a release whose French sound is another torrent altogether. */
    @Test fun soundOfferedApartIsNotInTheRelease() {
        val found = LanguageCore.read(TRIX)
        assertEquals(emptySet<String>(), found.audio)
        assertTrue(found.dual && !found.multiAudio && !found.dubbed)
        assertTrue("fr" in found.subs && "ar" in found.subs)
    }

    @Test fun frenchMulti() {
        says("Show - 01 MULTi BD 1080p x265 AAC", "fr")
        says("Show.S01E01.MULTI.1080p.WEB.x264", "fr")
        says("Show.S01E01.DUAL.AUDIO.MULTiSUB.1080p", "")
        says("Show 01 [MULTI-AUDIO] [1080p]", "")
    }
}
