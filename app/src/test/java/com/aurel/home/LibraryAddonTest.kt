package com.aurel.home

import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/** The addon over real connections, asked the way Stremio, Nuvio and their players do. */
class LibraryAddonTest {
    @get:Rule val tmp = TemporaryFolder()
    private val addon by lazy {
        // Found by a lookup: the folder has no IMDb id, the title does.
        LibraryAddon({ "secret" }) { LibraryIndex.scan(tmp.root).map { it.copy(imdb = if (it.type == "movie") "tt2543164" else "tt3230854") } }
    }
    private val root get() = "http://127.0.0.1:${addon.port}/secret"

    @Before fun start() {
        for (p in listOf("Movies/Arrival + More (2016)/Arrival + More (2016).mp4", "Movies/Arrival + More (2016)/Arrival + More (2016).ar.srt", "Shows/The Expanse (2015)/Season 02/The Expanse S02E05.mkv"))
            File(tmp.root, p).apply { parentFile!!.mkdirs(); writeText("0123456789") }
        addon.start((17070..17090).toList())
    }

    @After fun stop() = addon.stop()

    private fun ask(url: String, method: String = "GET", range: String? = null): HttpURLConnection = (URL(url).openConnection() as HttpURLConnection).apply {
        requestMethod = method; range?.let { setRequestProperty("Range", it) }
    }
    private fun json(path: String) = JSONObject(ask("$root/$path").inputStream.reader().readText())

    @Test fun aTitleFoundByALookupPlaysOnItsUsualPage() {
        assertEquals("tt2543164", json("catalog/movie/aurel-movie.json").getJSONArray("metas").getJSONObject(0).getString("id"))
        val stream = json("stream/movie/tt2543164.json").getJSONArray("streams").getJSONObject(0)
        assertTrue(stream.getJSONObject("behaviorHints").getBoolean("notWebReady"))
        val url = stream.getString("url")
        assertTrue(url, url.startsWith(root))
        assertEquals("0123456789", ask(url).inputStream.reader().readText())
        assertEquals(1, json("stream/series/tt3230854:2:5.json").getJSONArray("streams").length())
        assertEquals(1, json("stream/series/tt3230854%3A2%3A5.json").getJSONArray("streams").length())
        val sub = json("subtitles/movie/tt2543164.json").getJSONArray("subtitles").getJSONObject(0)
        assertEquals("ara", sub.getString("lang"))
        assertEquals(200, ask(sub.getString("url")).responseCode)
    }

    @Test fun playersAskForTheSizeAndForParts() {
        val url = json("stream/movie/tt2543164.json").getJSONArray("streams").getJSONObject(0).getString("url")
        val head = ask(url, "HEAD")
        assertEquals(200, head.responseCode)
        assertEquals("10", head.getHeaderField("Content-Length"))
        val part = ask(url, range = "bytes=4-6")
        assertEquals(206, part.responseCode)
        assertEquals("456", part.inputStream.reader().readText())
        assertEquals("bytes 4-6/10", part.getHeaderField("Content-Range"))
    }

    @Test fun aBrowserMayReadEveryAnswer() {
        for ((method, path, code) in listOf(Triple("OPTIONS", "secret/manifest.json", 204), Triple("GET", "secret/manifest.json", 200), Triple("GET", "wrong/manifest.json", 404))) {
            val c = ask("http://127.0.0.1:${addon.port}/$path", method)
            assertEquals(code, c.responseCode)
            assertEquals("*", c.getHeaderField("Access-Control-Allow-Origin"))
        }
    }
}
