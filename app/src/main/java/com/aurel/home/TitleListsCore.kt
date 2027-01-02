package com.aurel.home

import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import kotlin.math.abs

/**
 * Finding a title in the public lists that need no account: the movie list Radarr reads, the show list Sonarr reads,
 * TVmaze, and the suggestions of IMDb's own search box. They know titles by their names in other languages, which the
 * addons' catalogs mostly do not. Pure: [Stremio] does the requests.
 */
object TitleListsCore {
    /** [names]: everything it is called. [minutes]: how long the movie is. */
    data class Hit(val id: String, val type: String, val name: String, val year: Int?, val poster: String? = null, val names: List<String> = emptyList(), val minutes: Int? = null) {
        fun preview() = StremioCore.MetaPreview(id, type, name, year, poster, null)
        fun called(wanted: Collection<String>) = (names + name).any { FoundCore.key(it) in wanted }
    }

    class Source(val name: String, val site: String, val types: Set<String>, val url: (String) -> String, val read: (String) -> List<Hit>)

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8").replace("+", "%20")

    val SOURCES = listOf(
        Source("Radarr", "https://api.radarr.video", setOf("movie"), { "https://api.radarr.video/v1/search?q=${enc(it)}" }) { radarr(JSONArray(it)) },
        Source("Sonarr", "https://skyhook.sonarr.tv", setOf("series"), { "https://skyhook.sonarr.tv/v1/tvdb/search/en/?term=${enc(it)}" }) { sonarr(JSONArray(it)) },
        Source("TVmaze", "https://api.tvmaze.com", setOf("series"), { "https://api.tvmaze.com/search/shows?q=${enc(it)}" }) { tvmaze(JSONArray(it)) },
        Source("IMDb", "https://v3.sg.media-imdb.com", setOf("movie", "series"), { "https://v3.sg.media-imdb.com/suggestion/x/${enc(it.lowercase(java.util.Locale.ROOT))}.json" }) { imdb(JSONObject(it)) },
    )

    private fun year(s: String?) = s?.take(4)?.toIntOrNull()?.takeIf { it > 1870 }

    private fun hit(id: String?, type: String, name: String?, year: Int?, poster: String? = null, names: List<String> = emptyList(), minutes: Int? = null) =
        if (id == null || name == null || !OrganizerCore.IMDB.matches(id)) null else Hit(id, type, name, year, poster, names, minutes?.takeIf { it > 0 })

    private fun JSONArray.each() = (0 until length()).mapNotNull { optJSONObject(it) }
    private fun JSONObject.list(key: String) = optJSONArray(key)?.each().orEmpty()

    fun radarr(a: JSONArray): List<Hit> = a.each().mapNotNull { o ->
        hit(o.text("ImdbId"), "movie", o.text("Title"), o.optInt("Year").takeIf { it > 0 },
            o.list("Images").firstOrNull { it.optString("CoverType") == "Poster" }?.text("Url")?.replace("/original/", "/w342/"),
            listOfNotNull(o.text("OriginalTitle")) + (o.list("AlternativeTitles") + o.list("Translations")).mapNotNull { it.text("Title") }, o.optInt("Runtime"))
    }

    fun sonarr(a: JSONArray): List<Hit> = a.each().mapNotNull { hit(it.text("imdbId"), "series", it.text("title"), year(it.text("firstAired"))) }

    fun tvmaze(a: JSONArray): List<Hit> = a.each().mapNotNull { it.optJSONObject("show") }
        .mapNotNull { hit(it.optJSONObject("externals")?.text("imdb"), "series", it.text("name"), year(it.text("premiered")), it.optJSONObject("image")?.text("medium")) }

    fun imdb(o: JSONObject): List<Hit> = o.list("d").mapNotNull { x ->
        val type = when (x.optString("qid")) { "movie", "tvMovie", "video" -> "movie"; "tvSeries", "tvMiniSeries" -> "series"; else -> return@mapNotNull null }
        hit(x.text("id"), type, x.text("l"), x.optInt("y").takeIf { it > 0 })
    }

    /** A file plays this many minutes longer or shorter than the lists say of its movie. */
    private const val MINUTES_OFF = 3

    /**
     * What the answers of [lists], each in its own order, make of a title called [names]. Certain is the very name, in any
     * language. Without a year it is the one movie of that name which is as long as the file. And lists that know nothing
     * of each other and all put the same title first mean that one, whatever name they give it.
     */
    fun match(lists: List<List<Hit>>, names: List<String>, year: Int?, type: String, minutes: Int?): FoundCore.Match {
        val own = lists.map { l -> l.filter { it.type == type } }; val all = own.flatten()
        fun fits(h: Hit) = year == null || h.year == null || abs(h.year - year) <= 1
        val wanted = names.map(FoundCore::key).filter { it.isNotEmpty() }.toSet()
        val named = all.filter { it.called(wanted) && fits(it) }
        if (type == "movie" && year == null && minutes != null)
            named.filter { it.minutes != null && abs(it.minutes - minutes) <= MINUTES_OFF }.distinctBy { it.id }.singleOrNull()?.let { return FoundCore.Match(it.preview(), null, certain = true) }
        (named.firstOrNull { year != null && it.year == year } ?: named.firstOrNull())?.let { return FoundCore.Match(it.preview(), null) }
        val (id, votes) = own.mapNotNull { it.firstOrNull()?.id }.groupingBy { it }.eachCount().maxByOrNull { it.value }?.toPair() ?: return FoundCore.Match(null, null)
        val first = all.first { it.id == id }
        if (votes >= 2 && fits(first)) return (all.firstOrNull { it.id == id && it.poster != null } ?: first).preview().let {
            if (year != null && first.year != null || votes >= 3) FoundCore.Match(it, null) else FoundCore.Match(null, it)
        }
        return FoundCore.Match(null, names.firstNotNullOfOrNull { n -> FoundCore.near(all.map { it.preview() }, n, year, type) })
    }
}
