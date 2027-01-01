package com.aurel.home

import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/** Watched history between Aurelio and Trakt: the keys both sides are compared by, and what is sent. Pure Kotlin. */
object TraktSyncCore {
    data class Play(val imdb: String, val season: Int?, val episode: Int?, val at: Long) {
        val key get() = if (season == null || episode == null) movieKey(imdb) else episodeKey(imdb, season, episode)
    }

    fun movieKey(imdb: String) = "m:$imdb"
    fun episodeKey(imdb: String, season: Int, episode: Int) = "e:$imdb:$season:$episode"

    private fun imdb(o: JSONObject?) = o?.optJSONObject("ids")?.optString("imdb", "").orEmpty()

    /** Every key of Trakt's /sync/watched/movies and /sync/watched/shows answers. */
    fun watched(movies: JSONArray, shows: JSONArray): Set<String> {
        val out = HashSet<String>()
        for (i in 0 until movies.length()) imdb(movies.optJSONObject(i)?.optJSONObject("movie")).takeIf { it.isNotEmpty() }?.let { out += movieKey(it) }
        for (i in 0 until shows.length()) {
            val e = shows.optJSONObject(i) ?: continue
            val id = imdb(e.optJSONObject("show")).takeIf { it.isNotEmpty() } ?: continue
            val seasons = e.optJSONArray("seasons") ?: continue
            for (s in 0 until seasons.length()) {
                val season = seasons.optJSONObject(s) ?: continue
                val eps = season.optJSONArray("episodes") ?: continue
                for (j in 0 until eps.length()) eps.optJSONObject(j)?.let { out += episodeKey(id, season.optInt("number"), it.optInt("number")) }
            }
        }
        return out
    }

    fun iso(ms: Long): String = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.'000Z'", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }.format(Date(ms))

    /** The body of POST /sync/history. */
    fun history(plays: List<Play>): JSONObject {
        fun ids(imdb: String) = JSONObject().put("imdb", imdb)
        val movies = JSONArray()
        plays.filter { it.season == null }.forEach { movies.put(JSONObject().put("watched_at", iso(it.at)).put("ids", ids(it.imdb))) }
        val shows = JSONArray()
        for ((show, list) in plays.filter { it.season != null }.groupBy { it.imdb }) {
            val seasons = JSONArray()
            for ((number, eps) in list.groupBy { it.season }) seasons.put(JSONObject().put("number", number)
                .put("episodes", JSONArray(eps.map { JSONObject().put("number", it.episode).put("watched_at", iso(it.at)) })))
            shows.put(JSONObject().put("ids", ids(show)).put("seasons", seasons))
        }
        return JSONObject().put("movies", movies).put("shows", shows)
    }

    /**
     * What Trakt knows as watched is marked here once: [offered] remembers what already was, so a title the user marks
     * unwatched again stays so. Returns the keys to mark now and what to remember.
     */
    fun toMark(here: Set<String>, trakt: Set<String>, offered: Set<String>): Pair<Set<String>, Set<String>> {
        val now = here.filter { it in trakt && it !in offered }.toSet()
        return now to (offered + now).filter { it in trakt }.toSet()
    }
}
