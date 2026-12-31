package com.aurel.home

import com.aurel.home.DownloadsCore.Item
import com.aurel.home.DownloadsCore.Kind
import com.aurel.home.DownloadsCore.Section
import com.aurel.home.DownloadsCore.State
import org.junit.Assert.*
import org.junit.Test

class DownloadsLookTest {
    private fun item(key: String, state: State, size: Long = 100, done: Long = 0, speed: Long = 0, name: String = key, kind: Kind = Kind.TORRENT) =
        Item("a", key, name, kind, state, size, done, speed)

    @Test fun sectionsComeInTheirOrderWithoutEmptyOnes() {
        val list = listOf(item("d", State.COMPLETE), item("p", State.PAUSED), item("a", State.ACTIVE), item("e", State.ERROR), item("m", State.METADATA))
        val s = DownloadsCore.sections(list)
        assertEquals(listOf(Section.NOW, Section.FAILED, Section.PAUSED, Section.DONE), s.map { it.first })
        assertEquals(listOf("a", "m"), s.first().second.map { it.key })
        assertTrue(DownloadsCore.sections(emptyList()).isEmpty())
    }

    @Test fun allTogetherKnowsWhenItIsDone() {
        val two = DownloadsCore.overall(listOf(item("a", State.ACTIVE, 100, 50, 10), item("b", State.ACTIVE, 200, 100, 5), item("c", State.PAUSED, 999)))
        assertEquals(2, two.count); assertEquals(10L, two.eta); assertEquals(0.5, two.fraction, 0.001)
        assertEquals("a size nobody knows yet", -1L, DownloadsCore.overall(listOf(item("a", State.ACTIVE, 100, 50, 10), item("b", State.METADATA, 0))).eta)
        assertEquals("nothing moves", -1L, DownloadsCore.overall(listOf(item("a", State.ACTIVE, 100, 50, 0))).eta)
        assertEquals(0, DownloadsCore.overall(emptyList()).count)
    }

    @Test fun roomThatIsMissing() {
        val list = listOf(item("a", State.ACTIVE, 100, 40), item("b", State.WAITING, 50), item("p", State.PAUSED, 1000), item("d", State.COMPLETE, 1000, 1000))
        assertEquals(10L, DownloadsCore.missingRoom(list, 100)); assertEquals(0L, DownloadsCore.missingRoom(list, 110))
    }

    @Test fun namesForPeople() {
        fun clean(n: String, k: Kind = Kind.TORRENT) = DownloadsCore.cleanName(item("k", State.ACTIVE, name = n, kind = k))
        assertEquals("Dune Part Two (2024)", clean("Dune.Part.Two.2024.2160p.WEB-DL.x265-GRP").first)
        assertTrue(clean("Dune.Part.Two.2024.2160p.WEB-DL.x265-GRP").second!!.startsWith("4K"))
        assertEquals("The Expanse S02E05", clean("The.Expanse.S02E05.1080p.WEB-DL.x265-GRP.mkv").first)
        assertEquals("The Expanse S02E05-E06", clean("The.Expanse.S02E05E06.1080p.mkv").first)
        assertEquals("The Expanse S02", clean("The.Expanse.S02.1080p.BluRay").first)
        assertEquals("a file is called what it is called", "setup-1.2.iso" to null, clean("setup-1.2.iso", Kind.HTTP))
        assertEquals("ubuntu" to null, clean("ubuntu"))
    }

    @Test fun onlyATorrentIsTakenFromTheClipboard() {
        val hash = "0123456789abcdef0123456789abcdef01234567"
        assertEquals("magnet:?xt=urn:btih:$hash", DownloadsCore.copiedLink("magnet:?xt=urn:btih:$hash"))
        assertEquals("magnet:?xt=urn:btih:$hash", DownloadsCore.copiedLink(hash))
        assertNull(DownloadsCore.copiedLink("https://bank.example/private")); assertNull(DownloadsCore.copiedLink("hello")); assertNull(DownloadsCore.copiedLink(null))
    }

    @Test fun speedsAreWrittenDownOnceForAllScreens() {
        val log = SpeedLog(room = 3, gapMs = 900)
        assertTrue(log.add(1000, 5)); assertFalse(log.add(1500, 6)); assertTrue(log.add(2000, 7)); log.add(3000, 8); log.add(4000, 9)
        assertEquals(listOf(7L, 8L, 9L), log.recent(10)); assertEquals(listOf(9L), log.recent(1))
        log.add(100_000, 1); assertEquals("after a pause a new line begins", listOf(1L), log.recent(10))
    }
}
