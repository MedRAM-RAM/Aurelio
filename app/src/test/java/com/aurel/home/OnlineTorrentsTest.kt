package com.aurel.home

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.libtorrent4j.SessionManager
import org.libtorrent4j.TorrentBuilder
import org.libtorrent4j.TorrentFlags
import org.libtorrent4j.TorrentInfo
import java.io.File
import java.util.Random

class OnlineTorrentsTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun waitFor(what: String, seconds: Int = 60, ok: () -> Boolean) {
        val end = System.currentTimeMillis() + seconds * 1000
        while (!ok()) { assertTrue("waited for $what", System.currentTimeMillis() < end); Thread.sleep(50) }
    }

    @Test fun aVideoIsReadFromTheMiddleWhileItArrivesAndIsGoneAfterwards() {
        val root = tmp.newFolder("seed"); val folder = File(root, "pack").apply { mkdirs() }
        val second = ByteArray(12 shl 20).also { Random(3).nextBytes(it) }
        File(folder, "Show.S01E01.mkv").writeBytes(ByteArray(14 shl 20).also { Random(2).nextBytes(it) }); File(folder, "Show.S01E02.mkv").writeBytes(second)
        val info = TorrentInfo(TorrentBuilder().path(folder).pieceSize(64 * 1024).generate().entry().bencode())
        val seeder = SessionManager(); seeder.start(); seeder.download(info, root)
        val handle = seeder.find(info.infoHash()); handle.unsetFlags(TorrentFlags.AUTO_MANAGED); handle.resume()
        waitFor("the seeder") { handle.status().isSeeding && seeder.swig().listen_port() > 0 }

        val dir = tmp.newFolder("online")
        val torrents = OnlineTorrents(dir, keepMs = 1500) { 1L shl 20 }
        val hash = info.infoHash().toHex()
        val video = torrents.open(hash, emptyList(), null, pick = { names -> names.indexOfFirst { "E02" in it } }, peers = "&x.pe=127.0.0.1:${seeder.swig().listen_port()}")
        assertEquals("Show.S01E02.mkv" to second.size.toLong(), video.name to video.size)
        fun part(from: Int, count: Int): ByteArray {
            val out = java.io.ByteArrayOutputStream(); val buf = ByteArray(1 shl 16)
            while (out.size() < count) { val n = video.read(from + out.size().toLong(), buf, minOf(buf.size, count - out.size())); assertTrue(n > 0); out.write(buf, 0, n) }
            return out.toByteArray()
        }
        val at = 9 shl 20
        assertArrayEquals(second.copyOfRange(at, at + 300_000), part(at, 300_000))
        assertArrayEquals(second.copyOfRange(0, 200_000), part(0, 200_000))
        assertEquals(-1, video.read(second.size.toLong(), ByteArray(10), 10))
        video.close()
        waitFor("the files go", 30) { dir.walk().none { it.isFile } }
        torrents.stop(); seeder.stop()
    }
}
