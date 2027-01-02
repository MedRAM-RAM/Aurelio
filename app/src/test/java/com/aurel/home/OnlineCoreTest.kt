package com.aurel.home

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class OnlineCoreTest {
    private val hash = "a".repeat(40)
    private fun streams(json: String) = StremioCore.parseStreams(JSONObject(json), "Source")

    @Test fun itStandsBesideCinemetaAndCatalogs() {
        val m = StremioCore.parseManifest(OnlineCore.manifest(true))
        for (id in listOf("tt1:1:2", "kitsu:7442:2", "tmdb:5")) assertTrue(id, m.supports("stream", "series", id))
        assertFalse(m.supports("meta", "movie", "tt1"))
        assertEquals(0, OnlineCore.manifest(true).getJSONArray("catalogs").length())
        assertNotEquals(LibraryIndex.manifest().getString("id"), OnlineCore.manifest(true).getString("id"))
        assertFalse(StremioCore.parseManifest(OnlineCore.manifest(false)).supports("subtitles", "movie", "tt1"))
    }

    @Test fun idsOfOtherListsLeadToTheImdbEpisode() {
        assertEquals("tt0903747:1:2", OnlineCore.known("series", "tt0903747:1:2")!!.videoId)
        assertNull(OnlineCore.known("series", "tt0903747")); assertNull(OnlineCore.known("anime", "kitsu:7442:2"))
        val meta = JSONObject("""{"type":"series","imdb_id":"tt2560140","videos":[{"id":"kitsu:7442:2","imdb_id":"tt2560140","imdbSeason":1,"imdbEpisode":2},{"id":"kitsu:7442:3"}]}""")
        assertEquals("tt2560140:1:2", OnlineCore.fromDetails("kitsu:7442:2", meta)!!.videoId)
        assertNull(OnlineCore.fromDetails("kitsu:7442:3", meta))
    }

    @Test fun torrentsGoThroughThePhoneOrStayTorrents() {
        val list = streams("""{"streams":[{"name":"1080p","title":"Movie.2020.1080p.WEB-DL.mkv\n👤 50 💾 2 GB","infoHash":"$hash","fileIdx":3,"sources":["tracker:udp://t:1"]},
            {"name":"720p","description":"Movie.2020.720p","url":"https://example.org/v.mp4","behaviorHints":{"proxyHeaders":{"request":{"X":"y"}}}}]}""")
        fun get(t: OnlineCore.Torrents, most: Int = 10, room: Long = 1L shl 40) = JSONObject().put("s", OnlineCore.streams(list, "http://h/k/online", "tt1", t, most, room, "phone")).objects("s")

        val phone = get(OnlineCore.Torrents.PHONE)
        assertEquals(2, phone.size)
        assertTrue(phone[0].getString("url"), phone[0].getString("url").startsWith("http://h/k/online/play/$hash/3/tt1/"))
        assertTrue(phone.all { !it.has("title") && it.has("description") })
        assertEquals("y", phone[1].getJSONObject("behaviorHints").getJSONObject("proxyHeaders").getJSONObject("request").getString("X"))

        val app = get(OnlineCore.Torrents.APP)[0]
        assertEquals(hash, app.getString("infoHash")); assertEquals(3, app.getInt("fileIdx")); assertFalse(app.has("url"))
        assertEquals(3, get(OnlineCore.Torrents.BOTH).size)
        assertEquals(1, get(OnlineCore.Torrents.BOTH, most = 1).size)
        // No room on the phone for it.
        assertEquals(listOf("https://example.org/v.mp4"), get(OnlineCore.Torrents.PHONE, room = 1000).map { it.getString("url") })
    }

    @Test fun neverAnotherEpisodeThanAsked() {
        class Other : Exception()
        fun at(files: List<String>, season: Int, episode: Int) = OnlineCore.episodeIn(files, season, episode) { throw Other() }
        val pack = listOf("Show.S01/Show.S01E01.1080p.mkv", "Show.S01/Show.S01E02.1080p.mkv")
        assertEquals(1, at(pack, 1, 2))
        assertTrue(runCatching { at(pack, 1, 3) }.exceptionOrNull() is Other)
        assertEquals(1, at(listOf("[Group] Frieren - 04 [1080p].mkv", "[Group] Frieren - 05 [1080p].mkv"), 1, 5))
        // Names that say nothing leave it to the largest file.
        assertNull(at(listOf("video.mkv"), 1, 3))
    }
}
