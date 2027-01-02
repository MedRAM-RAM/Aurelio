package com.aurel.home

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** The client of TorrServer, against a stand-in that answers as it does; a sleeping process takes the program's place. */
class TorrServerTest {
    @get:Rule val tmp = TemporaryFolder()
    private val data = ByteArray(1000) { (it % 251).toByte() }
    private val asked = ArrayList<String>()
    private var polls = 0
    private val sets = ArrayList<JSONObject>()

    private fun stats() = JSONObject().put("file_stats", JSONArray()
        .put(JSONObject().put("id", 1).put("path", "pack/E01.mkv").put("length", 2000))
        .put(JSONObject().put("id", 2).put("path", "pack/E02.mkv").put("length", data.size))
        .put(JSONObject().put("id", 3).put("path", "pack/notes.txt").put("length", 5000)))

    private fun answer(r: Request): Response {
        synchronized(asked) { asked += "${r.method} ${r.path} ${r.headers["authorization"]?.substringBefore(' ')}" }
        return when (r.path) {
            "/echo" -> Response(200, "MatriX".toByteArray(), "text/plain")
            "/settings" -> if (r.json().getString("action") == "get") Response.json(JSONObject().put("CacheSize", 1)) else { sets += r.json().getJSONObject("sets"); Response.ok() }
            // The file list is not there at once.
            "/torrents" -> Response.json(if (r.json().getString("action") == "add" || polls++ == 0) JSONObject() else stats())
            "/stream" -> {
                assertEquals("2", r.query["index"])
                val from = r.headers["range"]!!.removePrefix("bytes=").removeSuffix("-").toInt()
                Response(206, data.copyOfRange(from, data.size), "video/x-matroska")
            }
            else -> Response.error(404, "no")
        }
    }

    @Test fun theNamedFileIsFoundReadAndReadAgainElsewhere() {
        val fake = Http(0, bindAddress = java.net.InetAddress.getLoopbackAddress(), handler = ::answer).also { it.start() }
        val server = TorrServer(tmp.newFolder(), tmp.newFolder(), { listOf("sh", "-c", "exec sleep 60", "sh") }, { 42L }, freePort = { fake.localPort })
        try {
            val video = server.open("a".repeat(40), listOf("udp://t:1"), pick = { files -> files.indexOfFirst { "E02" in it.first } })
            assertEquals("E02.mkv" to 1000L, video.name to video.size)
            val buf = ByteArray(1000)
            fun part(at: Int, count: Int): ByteArray {
                var got = 0
                while (got < count) { val n = video.read((at + got).toLong(), buf, count - got); assertTrue(n > 0); System.arraycopy(buf, 0, buf2, got, n); got += n }
                return buf2.copyOf(count)
            }
            assertArrayEquals(data.copyOfRange(0, 100), part(0, 100))
            assertArrayEquals(data.copyOfRange(100, 200), part(100, 100))
            assertArrayEquals(data.copyOfRange(900, 1000), part(900, 100))
            assertEquals(-1, video.read(1000, buf, 10))
            video.close()
            // One connection as long as it reads on, another after the jump; all with the password.
            assertEquals(2, asked.count { "/stream" in it })
            assertTrue(asked.all { it.endsWith("Basic") })
            assertEquals(42L, sets.single().getLong("CacheSize"))
            assertFalse(sets.single().getBoolean("EnableBonjour"))
        } finally { server.stop(); fake.stop() }
    }

    private val buf2 = ByteArray(1000)

    @Test fun withoutTheProgramItSaysSo() {
        val server = TorrServer(tmp.newFolder(), tmp.newFolder(), { null }, { 1L })
        assertThrows(TorrServer.NotStarted::class.java) { server.open("a".repeat(40), emptyList()) }
    }
}
