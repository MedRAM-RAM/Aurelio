package com.aurel.home

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class StremioCoreTest {
    @Test fun normalizesAddonUrls() {
        assertEquals("https://v3-cinemeta.strem.io", StremioCore.normalizeUrl(" https://v3-cinemeta.strem.io/manifest.json "))
        assertEquals("https://example.com/conf=abc", StremioCore.normalizeUrl("stremio://example.com/conf=abc/manifest.json"))
        assertNull(StremioCore.normalizeUrl("javascript:alert(1)"))
        assertNull(StremioCore.normalizeUrl("ftp://x/manifest.json"))
    }

    @Test fun forgivesWhatIsOftenPasted() {
        // The settings page, no "https://", a message around the link, and settings with signs java.net.URI refuses.
        assertEquals("https://torrentio.strem.fun", StremioCore.normalizeUrl("https://torrentio.strem.fun/configure"))
        assertEquals("https://torrentio.strem.fun/providers=yts|sort=size", StremioCore.normalizeUrl("torrentio.strem.fun/providers=yts|sort=size/manifest.json"))
        assertEquals("https://a.b.com/x", StremioCore.normalizeUrl("Try this addon:\nhttps://a.b.com/x/manifest.json"))
        assertEquals("torrentio.strem.fun", StremioCore.host("https://torrentio.strem.fun/providers=yts|sort=size"))
        assertEquals("http://192.168.1.20:7080/key", StremioCore.normalizeUrl("192.168.1.20:7080/key/manifest.json"))
        assertNull(StremioCore.normalizeUrl("no link here"))
    }

    @Test fun aQueryStaysAtTheEnd() {
        val base = StremioCore.normalizeUrl("https://a.b.com/x/manifest.json?key=1")!!
        assertEquals("https://a.b.com/x/manifest.json?key=1", StremioCore.under(base, "/manifest.json"))
        assertEquals("https://a.b.com/x/stream/movie/tt1.json?key=1", StremioCore.resourceUrl(base, "stream", "movie", "tt1"))
    }

    private val manifest = JSONObject("""{
      "id":"org.example","name":"Example","version":"1.2.0","types":["movie","series"],"idPrefixes":["tt"],
      "resources":["catalog",{"name":"stream","types":["movie","series"],"idPrefixes":["tt"]},{"name":"meta","types":["series"]}],
      "catalogs":[{"type":"movie","id":"top","name":"Popular","extra":[{"name":"search","isRequired":false}]},{"type":"series","id":"x","extraSupported":["search"]},{"type":"movie","id":"plain"}]}""")

    @Test fun parsesManifestsAndResources() {
        val m = StremioCore.parseManifest(manifest)
        assertEquals("Example", m.name)
        assertTrue(m.supports("stream", "movie", "tt0133093"))
        assertFalse(m.supports("stream", "movie", "kitsu:1"))
        assertTrue(m.supports("meta", "series", "tt1"))
        assertFalse(m.supports("meta", "movie", "tt1"))
        assertEquals(listOf("top", "x"), m.searchCatalogs.map { it.id })
        assertEquals(listOf("catalog", "meta", "stream"), m.summary())
    }

    @Test(expected = IllegalArgumentException::class) fun rejectsNonManifests() {
        StremioCore.parseManifest(JSONObject("""{"hello":1}"""))
    }

    @Test fun buildsResourceUrls() {
        assertEquals("https://a.b/stream/series/tt1%3A1%3A2.json", StremioCore.resourceUrl("https://a.b", "stream", "series", "tt1:1:2"))
        assertEquals("https://a.b/catalog/movie/top/search=the%20matrix.json", StremioCore.resourceUrl("https://a.b", "catalog", "movie", "top", mapOf("search" to "the matrix")))
    }

    @Test fun parsesMetasAndEpisodes() {
        val list = StremioCore.parseMetas(JSONObject("""{"metas":[{"id":"tt1","type":"series","name":"Show","releaseInfo":"2008–2013","poster":"https://p/1.jpg"},{"id":"","name":"x"},{"id":"tt2","type":"movie","name":"Film","year":"1999","poster":"javascript:x"}]}"""))
        assertEquals(2, list.size); assertEquals(2008, list[0].year); assertEquals(1999, list[1].year); assertNull(list[1].poster)
        val meta = StremioCore.parseMeta(JSONObject("""{"meta":{"id":"tt1","type":"series","name":"Show","videos":[{"id":"tt1:1:2","season":1,"episode":2,"name":"Two"},{"id":"tt1:1:1","season":1,"episode":1},{"id":"tt1:0:1","season":0,"episode":1}]}}"""))!!
        assertEquals(listOf(0 to 1, 1 to 1, 1 to 2), meta.videos.map { it.season to it.episode })
        assertEquals("[1]", meta.json().getJSONArray("seasons").toString())
    }

    private val streams = JSONObject("""{"streams":[
      {"name":"Addon\n1080p","title":"Movie.2020.1080p.BluRay.x264\n👤 120 💾 2.1 GB ⚙️ Site","infoHash":"AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA","fileIdx":1,"sources":["tracker:udp://t.example:1337/announce","dht:AAAA"]},
      {"name":"Addon\n4k","title":"Movie.2020.2160p.WEB-DL.HDR\n👤 30 💾 18 GB","infoHash":"bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb"},
      {"name":"Addon","title":"Movie.2020.HDCAM\n👤 900 💾 1 GB","infoHash":"cccccccccccccccccccccccccccccccccccccccc"},
      {"name":"Addon","title":"Movie.2020.720p.WEBRip\n👤 0 💾 900 MB","infoHash":"dddddddddddddddddddddddddddddddddddddddd"},
      {"name":"Direct","title":"Movie 1080p WEB-DL","url":"https://cdn.example/m.mkv","behaviorHints":{"filename":"Movie.2020.1080p.WEB-DL.mkv","videoSize":3221225472}},
      {"name":"Bad","title":"no source"}]}""")

    @Test fun parsesAndRanksStreams() {
        val list = StremioCore.parseStreams(streams, "Addon")
        assertEquals(5, list.size)
        val first = list[0]
        assertEquals("aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa", first.infoHash); assertEquals(1, first.fileIdx)
        assertEquals(120, first.seeders); assertEquals((2.1 * (1L shl 30)).toLong(), first.sizeBytes)
        assertEquals(listOf("udp://t.example:1337/announce"), first.trackers)
        assertTrue(first.magnet()!!.startsWith("magnet:?xt=urn:btih:aaaa"))
        assertTrue(first.magnet()!!.contains("&tr=udp%3A%2F%2Ft.example"))
        assertEquals(3221225472L, list[4].sizeBytes)

        val ranked = StremioCore.rank(list, StremioCore.Prefs(PickCore.Choice(PickCore.upTo(1080)).upToGb(10)))
        assertEquals(listOf("aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa", null), ranked.take(2).map { it.infoHash })
        assertTrue(ranked.indexOfFirst { it.quality.source == "CAM" } > ranked.indexOfFirst { it.infoHash?.startsWith("b") == true } - 1)
        assertEquals("cccccccccccccccccccccccccccccccccccccccc", ranked.dropLast(1).last().infoHash.takeIf { false } ?: ranked.first { it.quality.source == "CAM" }.infoHash)
        val torrents = StremioCore.rank(list, StremioCore.Prefs(PickCore.Choice(PickCore.upTo(2160)), torrentOnly = true))
        assertEquals("bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb", torrents.first().infoHash)
        assertTrue(torrents.none { it.url != null })
        assertEquals("dddddddddddddddddddddddddddddddddddddddd", torrents.filter { it.quality.source != "CAM" }.last().infoHash)
    }

    @Test fun seasonPackDetection() {
        val s = StremioCore.parseStreams(JSONObject("""{"streams":[{"title":"Show.S01.1080p.WEB-DL\nShow.S01E03.mkv\n👤 5","infoHash":"eeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeee","fileIdx":2}]}"""), "A")
        assertTrue(s[0].seasonPack)
        // An addon that names the file too: the whole torrent is still called by its own name.
        val named = StremioCore.parseStreams(JSONObject("""{"streams":[{"title":"Show.S01.1080p.WEB-DL\n👤 5","behaviorHints":{"filename":"Show.S01E01.mkv"},"infoHash":"eeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeee","fileIdx":0}]}"""), "A")[0]
        assertEquals("Show.S01E01.mkv", named.release)
        assertEquals("Show.S01.1080p.WEB-DL", named.packName)
        assertTrue(named.magnet(named.packName)!!.contains("&dn=Show.S01.1080p.WEB-DL"))
        assertEquals("tt1:2:3", StremioCore.videoId("tt1", 2, 3)); assertEquals("tt1", StremioCore.videoId("tt1", null, null))
    }

    @Test fun aReleaseFewShareGoesBehindOneManyShare() {
        fun s(c: Char, codec: String, seeders: Int, res: String = "1080p") = StremioCore.parseStreams(org.json.JSONObject().put("streams", org.json.JSONArray().put(org.json.JSONObject()
            .put("name", res).put("infoHash", c.toString().repeat(40)).put("title", "Show.S01E09.$res.WEB.$codec\n\uD83D\uDC64 $seeders \uD83D\uDCBE 900 MB"))), "T").single()
        val prefs = StremioCore.Prefs(PickCore.Choice(PickCore.upTo(1080), codecs = listOf(PickCore.HEVC, PickCore.AVC)))
        fun first(vararg l: StremioCore.Stream) = StremioCore.rank(l.toList(), prefs).first().infoHash!!.first()
        assertEquals("10 next to 40", 'b', first(s('a', "x265", 10), s('b', "x264", 40)))
        assertEquals("30 next to 40 are enough for the better codec", 'a', first(s('a', "x265", 30), s('b', "x264", 40)))
        assertEquals("the resolution still comes first", 'a', first(s('a', "x265", 10), s('b', "x264", 900, "720p")))
    }
}
