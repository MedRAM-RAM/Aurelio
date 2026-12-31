package com.aurel.home

import com.aurel.home.FakeCore.Trick
import org.junit.Assert.*
import org.junit.Test

class FakeCoreTest {
    private val mb = 1L shl 20

    @Test fun theBaitBesideAProgramIsKnownBeforeAnythingIsFetched() {
        // As an addon really listed them, days before the movies came out.
        assertTrue(FakeCore.suspect("Werwulf.2026.1080p.WEB.h264-SYNCOPY\nreadme/readme.mkv\n👤 110 💾 1.86 GB ⚙️ TorrentGalaxy", "readme.mkv"))
        assertTrue(FakeCore.suspect("Some.Show.S02E05.1080p.WEB.h264-ETHEL\n👤 5", "Read Me.mp4"))
        assertTrue(FakeCore.suspect("Movie.2026.1080p.WEB.h264-KOGi.exe\n👤 5", null))
        assertTrue(FakeCore.suspect("Movie 2026 1080p\n👤 5", "Movie.2026.1080p.mkv.scr"))
        assertTrue(FakeCore.suspect("Dune Part 3 (2026) Official Teaser Trailer - Ultra HD [4K] ProRes\n👤 3", "Dune Part 3 (2026) Official Teaser Trailer.mov"))
    }

    @Test fun realReleasesAreLeftAlone() {
        for ((title, file) in listOf(
            "Paper Tiger 2026 2160p AMZN WEB-DL DDP5.1 HDR H265-CHORTLE\n👤 384" to "Paper.Tiger.2026.2160p.AMZN.WEB-DL.DDP5.1.HDR.H.265-CHORTLE.mkv",
            "DUNE: PART THREE (2026) 1080p HC DCPRip AAC5 1 [Ukr Dub]\n👤 5" to "D.3.2026.1080p.Ukr.mkv",
            "Avengers Doomsday (2026) [1440p] WEB-DL 4K [Latino-Inglés] www.hdlatino.com\n👤 80" to "Avengers Doomsday (2026).mkv",
            // Titles that are called like bait.
            "Teaser 2019 1080p WEB-DL\n👤 5" to "Teaser.mkv",
            "The.Setup.2011.1080p.BluRay\n👤 5" to "The.Setup.2011.1080p.BluRay.mkv",
            "Show S01 1080p\nS01E03.mkv\n👤 5" to "S01E03.mkv",
        )) assertFalse(title, FakeCore.suspect(title, file))
    }

    @Test fun theFilesGiveItAway() {
        val seen = listOf("Werwulf.2026.1080p.WEB.h264-SYNCOPY.exe" to 849 * mb, "readme/readme.mkv" to 1900 * mb)
        assertEquals(Trick.PROGRAM, FakeCore.trick(seen, "Werwulf", asked = true))
        assertEquals(Trick.PROGRAM, FakeCore.trick(seen, null, asked = false))
        assertEquals(Trick.DECOY, FakeCore.trick(listOf("a/readme.mkv" to 900 * mb, "a/b.txt" to 10L), "Werwulf", asked = true))
        assertEquals(Trick.PROGRAM, FakeCore.trick(listOf("Movie.2026.mkv" to 900 * mb, "codec.msi" to 5 * mb), "Movie", asked = true))
        assertEquals(Trick.PROGRAM, FakeCore.trick(listOf("Movie.mkv.lnk" to 2_000L), null, asked = false))
    }

    @Test fun theEmptyMarkOfAReleaseGroupIsNoProgram() {
        val files = listOf("Movie.2019.1080p.BluRay-RARBG.mp4" to 2000 * mb, "RARBG_DO_NOT_MIRROR.exe" to 99L, "RARBG.txt" to 30L)
        assertNull(FakeCore.trick(files, "Movie", asked = true))
        // Still never fetched.
        assertEquals(setOf(1), FakeCore.unwanted(files.map { it.first }))
    }

    @Test fun whatTheUserAddsByHandMayHoldPrograms() {
        val software = listOf("tool/setup.exe" to 300 * mb, "tool/tutorial.mp4" to 40 * mb)
        assertNull(FakeCore.trick(software, null, asked = false))
        assertEquals(Trick.PROGRAM, FakeCore.trick(software, "Movie", asked = true))
        assertTrue(FakeCore.unwanted(listOf("tool/setup.exe", "tool/readme.txt")).isEmpty())
    }

    @Test fun aFileIsWhatItsFirstBytesSay() {
        fun bytes(vararg b: Int) = ByteArray(16) { b.getOrElse(it) { 0 }.toByte() }
        assertTrue(FakeCore.disguised("a.mkv", bytes(0x4D, 0x5A, 0x90)))
        assertTrue(FakeCore.disguised("a.mp4", bytes(0x52, 0x61, 0x72, 0x21, 0x1A)))
        assertTrue(FakeCore.disguised("a.mkv", bytes(0x30, 0x26, 0xB2, 0x75)))
        assertFalse(FakeCore.disguised("a.wmv", bytes(0x30, 0x26, 0xB2, 0x75)))
        assertFalse(FakeCore.disguised("a.mkv", bytes(0x1A, 0x45, 0xDF, 0xA3)))
        assertFalse(FakeCore.disguised("a.mp4", bytes(0, 0, 0, 0x20, 0x66, 0x74, 0x79, 0x70)))
        assertFalse(FakeCore.disguised("a.mkv", ByteArray(0)))
    }
}
