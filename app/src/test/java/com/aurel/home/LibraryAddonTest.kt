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

    /** What the app does for the addon, without the app. */
    private class Deck(override val library: Boolean = true, override val online: Boolean = true) : AddonDeck {
        override val subtitles = true
        val heard = ArrayList<String>()
        override fun known(type: String, id: String) = if (id == "kitsu:9:5") OnlineCore.Known("series", "tt3230854", 2, 5) else OnlineCore.known(type, id)
        override fun details(type: String, imdb: String) = if (type == "movie") null else JSONObject("""{"id":"$imdb","name":"The Expanse","imdbRating":"8.5",
            "videos":[{"id":"$imdb:2:5","season":2,"episode":5,"title":"Home"},{"id":"$imdb:2:6","season":2,"episode":6,"title":"Next"}]}""")
        override fun streams(type: String, id: String, base: String) = org.json.JSONArray().put(JSONObject().put("url", "$base/play/x"))
        override fun subtitles(known: OnlineCore.Known, file: File?, extra: Map<String, String>, base: String) =
            org.json.JSONArray().put(JSONObject().put("lang", "eng").put("url", "$base/found/abc/x.srt").put("own", file != null))
        override fun subtitle(token: String) = if (token == "abc") "1" to "srt" else null
        override fun watched(known: OnlineCore.Known?, id: String, file: File?, step: WatchCore.Step, app: AppsCore.App?, player: AppsCore.App?) { synchronized(heard) { heard += "$id ${app?.id} ${player?.id}" } }
    }

    private fun with(deck: Deck, test: (String) -> Unit) {
        val a = LibraryAddon({ "secret" }, deck) { LibraryIndex.scan(tmp.root).map { it.copy(imdb = if (it.type == "movie") "tt2543164" else "tt3230854") } }
        a.start((17100..17120).toList())
        try { test("http://127.0.0.1:${a.port}/secret") } finally { a.stop() }
    }
    private fun at(url: String) = JSONObject(ask(url).inputStream.reader().readText())

    /** The lists use IMDb ids: an app without Cinemeta asks this addon for their details. */
    @Test fun aListedTitleHasDetails() = with(Deck()) { root ->
        val movie = at("$root/meta/movie/tt2543164.json").getJSONObject("meta")
        assertEquals("tt2543164", movie.getString("id")); assertEquals("movie", movie.getString("type"))
        val show = at("$root/meta/series/tt3230854.json").getJSONObject("meta")
        assertEquals("8.5", show.getString("imdbRating")); assertEquals(2, show.getJSONArray("videos").length())
        // Not here: nothing is said of it, and the next addon is asked.
        assertTrue(at("$root/meta/movie/tt0000001.json").isNull("meta"))
        val manifest = StremioCore.parseManifest(at("$root/manifest.json"))
        assertTrue(manifest.supports("meta", "movie", "tt2543164")); assertTrue(manifest.supports("stream", "anime", "kitsu:9:5"))
        assertEquals(1, at("$root/stream/anime/kitsu:9:5.json").getJSONArray("streams").length())
    }

    @Test fun theTwoAddonsAreApartAndEachCanBeOff() {
        with(Deck()) { root ->
            assertEquals("com.aurel.home.online", at("$root/online/manifest.json").getString("id"))
            assertEquals("$root/online/play/x", at("$root/online/stream/movie/tt1.json").getJSONArray("streams").getJSONObject(0).getString("url"))
            assertEquals(0, at("$root/stream/movie/tt1.json").getJSONArray("streams").length())
        }
        with(Deck(online = false)) { root -> assertEquals(404, ask("$root/online/manifest.json").responseCode); assertEquals(200, ask("$root/manifest.json").responseCode) }
        with(Deck(library = false)) { root -> assertEquals(200, ask("$root/online/manifest.json").responseCode); assertEquals(404, ask("$root/manifest.json").responseCode) }
    }

    @Test fun subtitlesComeFromTheAddonWhoseFileIsPlayed() = with(Deck()) { root ->
        fun count(path: String) = at("$root/$path").getJSONArray("subtitles").length()
        val mine = "filename=Arrival%20%2B%20More%20(2016).mp4"
        assertEquals(2, count("subtitles/movie/tt2543164/$mine.json")); assertEquals(0, count("online/subtitles/movie/tt2543164/$mine.json"))
        assertEquals(0, count("subtitles/movie/tt2543164/filename=Other.mkv.json")); assertEquals(1, count("online/subtitles/movie/tt2543164/filename=Other.mkv.json"))
        assertEquals("1", ask("$root/found/abc/x.srt").inputStream.reader().readText())
    }

    @Test fun theAppAnAddressWasGivenToIsKnown() {
        val deck = Deck()
        File(tmp.root, "Movies/Arrival + More (2016)/Arrival + More (2016).mp4").writeBytes(ByteArray(4 shl 20))
        with(deck) { root ->
            val url = at("$root/as-nuvio/stream/movie/tt2543164.json").getJSONArray("streams").getJSONObject(0).getString("url")
            assertTrue(url, url.startsWith("$root/as-nuvio/file/"))
            ask(url).apply { setRequestProperty("User-Agent", "VLC/3.0.21 LibVLC/3.0.21") }.inputStream.readBytes()
            assertEquals(listOf("tt2543164 nuvio vlc"), synchronized(deck.heard) { deck.heard.toList() })
        }
    }
}
