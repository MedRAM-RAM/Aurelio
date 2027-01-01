package com.aurel.home

import org.json.JSONArray
import org.json.JSONObject

/** Trakt lists that feed the movie and show trackers: where titles come from and what is left out. Pure Kotlin. */
object TraktListsCore {
    val SOURCES = listOf("watchlist", "personal", "liked", "url", "recommendations", "trending", "popular", "anticipated", "watched", "boxoffice")
    val KINDS = listOf("both", "movies", "shows")
    val PERIODS = listOf("weekly", "monthly", "yearly", "all")
    /** Minutes; 0: only when asked. */
    val INTERVALS = listOf(30, 60, 360, 1440, 0)
    val ON_REMOVE = listOf("none", "unmonitor", "delete", "delete_files")
    val FIRST_RUN = listOf("all", "new")

    data class Item(val movie: Boolean, val imdb: String, val title: String, val year: Int, val rating: Int, val language: String, val genres: List<String>)

    enum class Why { OLD, NEW, RATING, GENRE, LANGUAGE, WATCHED }

    fun newList(): JSONObject = JSONObject().put("id", java.lang.Long.toHexString(System.nanoTime())).put("name", "Watchlist").put("enabled", true)
        .put("source", "watchlist").put("kind", "both").put("period", "weekly").put("limit", 20).put("skip_watched", true)
        .put("interval", 60).put("on_remove", "none").put("first_run", "all").put("monitor", "all").put("monitored", true).put("profile", "")

    /** Titles with an IMDb id from a Trakt array; [movie] says what a bare title is. */
    fun items(a: JSONArray, movie: Boolean): List<Item> = (0 until a.length()).mapNotNull { i ->
        val e = a.optJSONObject(i) ?: return@mapNotNull null
        val isMovie = e.has("movie") || !e.has("show") && movie
        val x = e.optJSONObject("movie") ?: e.optJSONObject("show") ?: e
        val imdb = x.optJSONObject("ids")?.optString("imdb", "").orEmpty()
        if (!OrganizerCore.IMDB.matches(imdb)) return@mapNotNull null
        val g = x.optJSONArray("genres")
        Item(isMovie, imdb, x.optString("title"), x.optInt("year", 0), Math.round(x.optDouble("rating", 0.0) * 10).toInt(), x.optString("language"),
            if (g == null) emptyList() else (0 until g.length()).map { g.optString(it).lowercase() })
    }

    private val LIST_URL = Regex("""trakt\.tv/users/([^/?#]+)/lists/([^/?#]+)""")

    /** (user, slug) of an address like https://trakt.tv/users/someone/lists/my-list, or null. */
    fun parseListUrl(url: String): Pair<String, String>? = LIST_URL.find(url.trim())?.let { it.groupValues[1] to it.groupValues[2] }

    private fun csv(s: String) = s.split(',').map { it.trim().lowercase() }.filter { it.isNotEmpty() }.toSet()

    /** Why [it] is left out by the list's filters, or null when it passes. */
    fun filteredOut(l: JSONObject, it: Item, watched: Set<String>): Why? {
        val from = l.optInt("year_from"); val to = l.optInt("year_to")
        if (from > 0 && it.year in 1 until from) return Why.OLD
        if (to > 0 && it.year > to) return Why.NEW
        if (it.rating < l.optInt("min_rating")) return Why.RATING
        val wanted = csv(l.optString("genres_in"))
        if (wanted.isNotEmpty() && it.genres.none { g -> g in wanted } || it.genres.any { g -> g in csv(l.optString("genres_out")) }) return Why.GENRE
        val langs = csv(l.optString("languages"))
        if (langs.isNotEmpty() && it.language.isNotEmpty() && it.language.lowercase() !in langs) return Why.LANGUAGE
        if (l.optBoolean("skip_watched", true) && it.movie && TraktSyncCore.movieKey(it.imdb) in watched) return Why.WATCHED
        return null
    }
}
