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

    /** The play a key stands for; null when it is none. */
    fun play(key: String, at: Long): Play? = key.split(':').let { p ->
        when {
            p.size == 2 && p[0] == "m" -> Play(p[1], null, null, at)
            p.size == 4 && p[0] == "e" -> Play(p[1], p[2].toIntOrNull() ?: return null, p[3].toIntOrNull() ?: return null, at)
            else -> null
        }
    }

    fun movieKey(imdb: String) = "m:$imdb"
    fun episodeKey(imdb: String, season: Int, episode: Int) = "e:$imdb:$season:$episode"

    private fun imdb(o: JSONObject?) = o?.optJSONObject("ids")?.optString("imdb", "").orEmpty()

    /** What Trakt knows as watched: each key with when, the titles' names, and how many episodes of a show have aired. */
    class Watched(val times: Map<String, Long>, val names: Map<String, String>, val aired: Map<String, Int>)

    private fun at(o: JSONObject?, key: String) = runCatching { java.time.Instant.parse(o?.optString(key).orEmpty()).toEpochMilli() }.getOrDefault(0L)

    /**
     * Reads /sync/watched/movies and /sync/watched/shows (with their seasons), and the episodes of /sync/history for
     * shows Trakt gives without seasons.
     */
    fun read(movies: JSONArray, shows: JSONArray, history: JSONArray = JSONArray()): Watched {
        val times = HashMap<String, Long>(); val names = HashMap<String, String>(); val aired = HashMap<String, Int>()
        fun put(key: String, time: Long) { times[key] = maxOf(time, times[key] ?: 0L) }
        fun name(id: String, o: JSONObject?) { o?.optString("title")?.takeIf { it.isNotEmpty() }?.let { names[id] = it } }
        for (i in 0 until movies.length()) {
            val e = movies.optJSONObject(i) ?: continue
            val m = e.optJSONObject("movie")
            val id = imdb(m).takeIf { it.isNotEmpty() && it != "null" } ?: continue
            put(movieKey(id), at(e, "last_watched_at")); name(id, m)
        }
        for (i in 0 until shows.length()) {
            val e = shows.optJSONObject(i) ?: continue
            val show = e.optJSONObject("show")
            val id = imdb(show).takeIf { it.isNotEmpty() && it != "null" } ?: continue
            name(id, show)
            show?.optInt("aired_episodes")?.takeIf { it > 0 }?.let { aired[id] = it }
            val seasons = e.optJSONArray("seasons") ?: continue
            for (s in 0 until seasons.length()) {
                val season = seasons.optJSONObject(s) ?: continue
                val eps = season.optJSONArray("episodes") ?: continue
                for (j in 0 until eps.length()) {
                    val ep = eps.optJSONObject(j) ?: continue
                    // An answer about progress also lists what was not watched.
                    if (ep.has("completed") && !ep.optBoolean("completed")) continue
                    put(episodeKey(id, season.optInt("number"), ep.optInt("number")), at(ep, "last_watched_at"))
                }
            }
        }
        for (i in 0 until history.length()) {
            val e = history.optJSONObject(i) ?: continue
            val show = e.optJSONObject("show"); val ep = e.optJSONObject("episode") ?: continue
            val id = imdb(show).takeIf { it.isNotEmpty() && it != "null" } ?: continue
            name(id, show)
            put(episodeKey(id, ep.optInt("season"), ep.optInt("number")), at(e, "watched_at"))
        }
        return Watched(times, names, aired)
    }

    /** Whether some show in /sync/watched/shows came without its episodes: they are then read from the history. */
    fun lacksSeasons(shows: JSONArray) = (0 until shows.length()).any { shows.optJSONObject(it)?.has("seasons") == false }

    /** Every key of Trakt's /sync/watched/movies and /sync/watched/shows answers. */
    fun watched(movies: JSONArray, shows: JSONArray): Set<String> = read(movies, shows).times.keys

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
