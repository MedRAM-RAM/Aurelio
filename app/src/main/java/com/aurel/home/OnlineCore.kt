package com.aurel.home

import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder

/**
 * The second addon of [LibraryAddon]: what Aurelio's own sources have for a title, to watch without downloading it first.
 * It has no lists and no details, so it stands beside Cinemeta and every catalog addon and only adds streams and
 * subtitles to their titles; the library is the other addon. Pure Kotlin, unit tested.
 */
object OnlineCore {
    /** How a torrent is played: [PHONE] sends it on as a plain video, which every app plays; [APP] leaves the torrent to the app. */
    enum class Torrents { PHONE, APP, BOTH }

    /** What fetches a torrent that goes through the phone: TorrServer, or the app's own libtorrent. */
    enum class Engine { TORRSERVER, BUILTIN }

    /** The ids catalogs use: IMDb (Cinemeta), Kitsu and the others of anime lists, TMDB. */
    val PREFIXES = listOf("tt", "kitsu:", "tmdb:", "mal:", "anilist:", "anidb:")
    val TYPES = listOf("movie", "series", StremioCore.ANIME)

    fun manifest(subtitles: Boolean): JSONObject = JSONObject()
        .put("id", "com.aurel.home.online").put("version", "1.0.0").put("name", "Aurelio online")
        .put("description", "Watch online from the sources set up in Aurelio, in the order of its quality settings, with subtitles timed to each other.")
        .put("types", JSONArray(TYPES)).put("idPrefixes", JSONArray(PREFIXES))
        .put("resources", JSONArray(listOfNotNull("stream", "subtitles".takeIf { subtitles }).map { resource(it, TYPES, PREFIXES) }))
        .put("catalogs", JSONArray())
        .put("behaviorHints", JSONObject().put("configurable", false).put("p2p", true))

    /** Spelled out for each resource: some apps do not look at the manifest's own lists. */
    fun resource(name: String, types: List<String>, prefixes: List<String>): JSONObject =
        JSONObject().put("name", name).put("types", JSONArray(types)).put("idPrefixes", JSONArray(prefixes))

    /** What Aurelio knows a video by: an IMDb id, and the episode. */
    data class Known(val type: String, val imdb: String, val season: Int? = null, val episode: Int? = null) {
        val videoId get() = StremioCore.videoId(imdb, season, episode)
    }

    /** "tt1", "tt1:2:3"; null for the ids of other lists, which [Lookup] has to ask for. */
    fun known(type: String, id: String): Known? {
        val p = id.split(':')
        if (!OrganizerCore.IMDB.matches(p[0])) return null
        if (p.size == 1) return if (type == "series") null else Known("movie", p[0])
        return Known("series", p[0], p.getOrNull(1)?.toIntOrNull() ?: return null, p.getOrNull(2)?.toIntOrNull() ?: return null)
    }

    /** From an anime list's own details of [id] ("kitsu:7442:2"), which name the IMDb title and episode of each video. */
    fun fromDetails(id: String, meta: JSONObject): Known? {
        val video = meta.objects("videos").firstOrNull { it.optString("id") == id }
        val imdb = (video?.text("imdb_id") ?: meta.text("imdb_id"))?.takeIf { OrganizerCore.IMDB.matches(it) } ?: return null
        if (meta.optString("type") == "movie") return Known("movie", imdb)
        val season = video?.optInt("imdbSeason", -1)?.takeIf { it >= 0 } ?: return null
        return Known("series", imdb, season, video.optInt("imdbEpisode", -1).takeIf { it >= 0 } ?: return null)
    }

    /**
     * Where [episode] is among the files of a torrent, by their names; null when the names say nothing. [other] is called when they
     * say that all of them are other episodes.
     */
    fun episodeIn(files: List<String>, season: Int, episode: Int, other: () -> Nothing): Int? {
        val read = files.map { MediaNameCore.parse(it.substringAfterLast('/')) }
        read.indexOfFirst { it.season in listOf(season, null) && episode in it.episodes }.takeIf { it >= 0 }?.let { return it }
        // Anime is numbered through: "Show - 05" is the fifth of the first season.
        if (season == 1) read.indexOfFirst { it.season == null && episode in it.absolute }.takeIf { it >= 0 }?.let { return it }
        // Later seasons of it may be counted from the first one: such a number does not say which episode it is.
        if (read.isNotEmpty() && read.all { it.season != null && it.episodes.isNotEmpty() }) other()
        return null
    }

    /** The address of a stream's torrent on this phone. */
    private fun play(base: String, s: StremioCore.Stream, k: String): String =
        "$base/play/${s.infoHash}/${s.fileIdx ?: -1}/${enc(k)}/${enc(name(s))}"

    /** A file name a player can tell the kind of video from. */
    private fun name(s: StremioCore.Stream): String =
        s.release.replace('/', ' ').ifEmpty { "video" }.let { if (MediaNameCore.isVideo(it)) it else "$it.mkv" }

    /**
     * The best [most] of [ranked] as the apps read them. [videoId] goes along in the address, so what is watched is known.
     * The text is in "description" alone: Stremio refuses a stream that has a "title" too.
     */
    fun streams(ranked: List<StremioCore.Stream>, base: String, videoId: String, torrents: Torrents, most: Int, room: Long, fromPhone: String): JSONArray {
        val out = ArrayList<JSONObject>()
        for (s in ranked) {
            if (out.size >= most) break
            val quality = s.quality.label.ifEmpty { "?" }
            val about = listOfNotNull(s.release.ifEmpty { null },
                listOfNotNull(s.seeders?.let { "👤 $it" }, s.sizeBytes?.let { "💾 %.2f GB".format(java.util.Locale.ROOT, it / 1073741824.0) }).joinToString("  ").ifEmpty { null },
                listOfNotNull(s.addon, s.site).distinct().joinToString(" · ")).joinToString("\n")
            fun entry(label: String) = JSONObject().put("name", "$label\n$quality").put("description", about)
            fun hints(from: JSONObject? = null) = (from?.let { JSONObject(it.toString()) } ?: JSONObject())
                .put("bingeGroup", "aurelio-online|${s.quality.resolution}|${s.addon}")
                .apply { s.filename?.let { put("filename", it) }; s.sizeBytes?.let { put("videoSize", it) } }
            if (!s.torrent) { out += entry("Aurelio online").put("url", s.url).put("behaviorHints", hints(s.hints)); continue }
            // What does not fit on the phone cannot be sent through it.
            val fits = s.sizeBytes == null || s.seasonPack && s.fileIdx == null || s.sizeBytes < room
            if (torrents != Torrents.APP && fits) out += entry(if (torrents == Torrents.BOTH) "Aurelio online · $fromPhone" else "Aurelio online")
                .put("url", play(base, s, videoId)).put("behaviorHints", hints().put("notWebReady", true))
            if (torrents != Torrents.PHONE && out.size < most) out += entry("Aurelio online").put("infoHash", s.infoHash)
                .apply { s.fileIdx?.let { put("fileIdx", it) } }
                .put("sources", JSONArray(s.trackers.map { "tracker:$it" } + "dht:${s.infoHash}")).put("behaviorHints", hints())
        }
        return JSONArray(out)
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8").replace("+", "%20")
}
