package com.aurel.home

import com.sun.net.httpserver.HttpServer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.libtorrent4j.SessionManager
import org.libtorrent4j.TorrentBuilder
import org.libtorrent4j.TorrentFlags
import org.libtorrent4j.TorrentInfo
import java.io.File
import java.net.InetSocketAddress
import java.nio.file.Files
import java.util.concurrent.Executors
import kotlin.random.Random

class DownloaderTest {
    private fun temp() = Files.createTempDirectory("dl").toFile()

    private fun waitFor(what: String, seconds: Int = 60, ok: () -> Boolean) {
        val end = System.currentTimeMillis() + seconds * 1000
        while (!ok()) {
            assertTrue("timed out: $what", System.currentTimeMillis() < end)
            Thread.sleep(200)
        }
    }

    private fun server(bytes: ByteArray): HttpServer = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
        executor = Executors.newCachedThreadPool()
        createContext("/") { x ->
            val range = x.requestHeaders.getFirst("Range")?.removePrefix("bytes=")?.split('-')
            val from = range?.get(0)?.toInt() ?: 0
            val to = range?.get(1)?.toInt() ?: (bytes.size - 1)
            x.responseHeaders.add("Content-Disposition", "attachment; filename=\"clip.bin\"")
            if (range != null) x.responseHeaders.add("Content-Range", "bytes $from-$to/${bytes.size}")
            x.sendResponseHeaders(if (range != null) 206 else 200, (to - from + 1).toLong())
            runCatching { x.responseBody.use { it.write(bytes, from, to - from + 1) } }
        }
        start()
    }

    @Test fun stepsBackWhileSomebodyWatches() {
        val web = server(Random(1).nextBytes(12 shl 20))
        val state = temp(); val media = temp()
        val d = Downloader(state) { media.path }
        try {
            d.yields = { true }
            StreamCore.sent()
            d.start()
            waitFor("stepping back") { d.yielding }
            d.add("http://127.0.0.1:${web.address.port}/x")
            Thread.sleep(3_000)
            assertTrue("went on at full speed", !d.list().single().complete)
            StreamCore.forget()
            waitFor("the whole file") { d.list().single().complete }
        } finally {
            StreamCore.forget()
            d.stop(); web.stop(0); state.deleteRecursively(); media.deleteRecursively()
        }
    }

    @Test fun directLinkInPiecesStopsAndGoesOn() {
        val bytes = Random(1).nextBytes(12 shl 20)
        val web = server(bytes)
        val state = temp(); val media = temp()
        try {
            var d = Downloader(state) { media.path }
            d.start()
            d.setLimits(Downloader.Limits(4L shl 20, 0, 3))
            val key = d.add("http://127.0.0.1:${web.address.port}/x")
            waitFor("some of it") { (d.list().single().progress > 0.2) }
            d.stop()
            assertTrue(File(media, "clip.bin.part").isFile)
            d = Downloader(state) { media.path }
            d.start()
            d.setLimits(Downloader.Limits(0, 0, 3))
            waitFor("the whole file") { d.list().single().complete }
            assertArrayEquals(bytes, File(media, "clip.bin").readBytes())
            d.remove(key, deleteFiles = true)
            assertTrue(!File(media, "clip.bin").exists() && d.list().isEmpty())
            d.stop()
        } finally { web.stop(0) }
    }

    @Test fun torrentOnlyThePickedFileAndSurvivesARestart() {
        val root = temp()
        val folder = File(root, "pack").apply { mkdirs() }
        val first = Random(2).nextBytes(3 shl 20); val second = Random(3).nextBytes(2 shl 20)
        File(folder, "a.mkv").writeBytes(first); File(folder, "b.mkv").writeBytes(second)
        val torrent = TorrentBuilder().path(folder).pieceSize(64 * 1024).generate().entry().bencode()
        val info = TorrentInfo(torrent)

        val seeder = SessionManager()
        seeder.start()
        seeder.download(info, root)
        val handle = seeder.find(info.infoHash())
        handle.unsetFlags(TorrentFlags.AUTO_MANAGED); handle.resume()
        waitFor("the seeder") { handle.status().isSeeding && seeder.swig().listen_port() > 0 }

        val state = temp(); val media = temp()
        var d = Downloader(state) { media.path }
        d.start()
        // A magnet that names the seeder as a peer: the file list comes from it, then only the second file.
        val magnet = "magnet:?xt=urn:btih:${info.infoHash().toHex()}&x.pe=127.0.0.1:${seeder.swig().listen_port()}&dn=a.mkv"
        d.add(magnet, fileIdx = 1)
        waitFor("the picked file") { d.list().single().complete }
        val done = d.list().single()
        // The one file picked names it, not what the magnet said.
        waitFor("the file's name", 10) { d.list().single().name == "b.mkv" }
        assertEquals(listOf(false, true), done.files.map { it.selected })
        assertArrayEquals(second, File(media, "pack/b.mkv").readBytes())
        assertTrue(File(media, "pack/a.mkv").length() < first.size)
        d.stop()
        seeder.stop()

        d = Downloader(state) { media.path }
        d.start()
        waitFor("it is still complete", 20) { d.list().single().complete }
        // All of it wanted: called what the torrent is.
        d.add(magnet)
        waitFor("the torrent's own name") { d.list().single().name == "pack" }
        d.remove(info.infoHash().toHex(), deleteFiles = true)
        waitFor("the files go", 10) { !File(media, "pack/b.mkv").exists() }
        d.stop()
    }

    /** The first tracker answers and knows nobody: the others must still be asked. */
    @Test fun everyTrackerIsAskedNotOnlyTheFirstThatAnswers() {
        val asked = java.util.concurrent.ConcurrentHashMap.newKeySet<Int>()
        val trackers = (1..4).map { n ->
            HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
                executor = Executors.newCachedThreadPool()
                createContext("/announce") { x ->
                    asked += n
                    val body = "d8:intervali1800e5:peers0:e".toByteArray()
                    x.sendResponseHeaders(200, body.size.toLong())
                    x.responseBody.use { it.write(body) }
                }
                start()
            }
        }
        val d = Downloader(temp()) { it }
        try {
            d.start()
            d.add("magnet:?xt=urn:btih:${"ab".repeat(20)}&dn=x" + trackers.joinToString("") { "&tr=" + java.net.URLEncoder.encode("http://127.0.0.1:${it.address.port}/announce", "UTF-8") }, dir = temp().path)
            waitFor("all four trackers, not only $asked", 20) { asked.size == 4 }
            waitFor("it says that they answered", 10) { d.list().single().let { it.asked && it.peers == 0 && !it.hasMetadata } }
        } finally { d.stop(); trackers.forEach { it.stop(0) } }
    }
}
