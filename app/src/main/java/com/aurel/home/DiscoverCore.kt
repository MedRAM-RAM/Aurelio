package com.aurel.home

import org.json.JSONArray
import org.json.JSONObject

/** Discover's pure rules: sorting and filtering a list of titles, recent searches and the Watch later list. */
object DiscoverCore {
    enum class Sort { DEFAULT, RATING, NEWEST, OLDEST, NAME }
    enum class Era { ANY, NEW, TENS, NOUGHTS, OLDER }

    fun eraOf(year: Int?): Era = when {
        year == null -> Era.ANY
        year >= 2020 -> Era.NEW
        year >= 2010 -> Era.TENS
        year >= 2000 -> Era.NOUGHTS
        else -> Era.OLDER
    }

    /** Titles from [era] only (titles without a year are hidden while an era is chosen), then ordered by [sort]. */
    fun apply(list: List<StremioCore.MetaPreview>, sort: Sort, era: Era): List<StremioCore.MetaPreview> {
        val kept = if (era == Era.ANY) list else list.filter { it.year != null && eraOf(it.year) == era }
        return when (sort) {
            Sort.DEFAULT -> kept
            Sort.RATING -> kept.sortedByDescending { it.rating ?: 0.0 }
            Sort.NEWEST -> kept.sortedWith(compareByDescending<StremioCore.MetaPreview> { it.year != null }.thenByDescending { it.year ?: 0 })
            Sort.OLDEST -> kept.sortedWith(compareByDescending<StremioCore.MetaPreview> { it.year != null }.thenBy { it.year ?: 0 })
            Sort.NAME -> kept.sortedBy { it.name.lowercase() }
        }
    }

    /** What the user narrows a list down to. [minRating] leaves out titles nobody rated as well. */
    data class Filters(val sort: Sort = Sort.DEFAULT, val era: Era = Era.ANY, val minRating: Int = 0) {
        val count get() = listOf(sort != Sort.DEFAULT, era != Era.ANY, minRating > 0).count { it }
    }

    fun refine(list: List<StremioCore.MetaPreview>, f: Filters, without: Set<String> = emptySet()): List<StremioCore.MetaPreview> =
        apply(list.filter { it.id !in without && (f.minRating == 0 || (it.rating ?: 0.0) >= f.minRating) }, f.sort, f.era)

    /** A row of Discover: a catalog, or one genre of it. */
    data class Shelf(val url: String, val type: String, val id: String, val name: String, val addon: String, val genre: String?, val genres: List<String>, val genreRequired: Boolean) {
        val key get() = "$url|$type|$id|$genre"
        fun json(): JSONObject = JSONObject().put("url", url).put("type", type).put("id", id).put("name", name).put("addon", addon)
            .put("genre", genre ?: JSONObject.NULL).put("genres", JSONArray(genres)).put("genreRequired", genreRequired)
    }

    /** From [Shelf.json], or from a catalog as the engine lists it. */
    fun shelf(o: JSONObject) = Shelf(o.optString("url"), o.optString("type"), o.optString("id"), o.optString("name"), o.optString("addon"), o.text("genre"), o.strings("genres"), o.optBoolean("genreRequired"))

    /** The rows of [genres] (at most [most]) in the first catalog for [type] that has them. */
    fun genreShelves(catalogs: List<Shelf>, type: String, genres: List<String>, most: Int = 3): List<Shelf> =
        catalogs.filter { it.type == type }.map { c -> genres.filter { it in c.genres }.take(most).map { c.copy(genre = it) } }.maxByOrNull { it.size }.orEmpty()

    /** What people look for first, when nothing is known of this one. */
    private val GENRES = listOf("Action", "Comedy", "Drama", "Thriller", "Sci-Fi", "Crime", "Adventure", "Animation", "Mystery", "Fantasy", "Horror", "Family", "Documentary", "Romance")
    const val GENRE_SHELVES = 8

    /**
     * The rows for [type]: every catalog, then the genres of the first one that has them, those the user [liked] in front.
     * A catalog that wants a genre gets its first one.
     */
    fun shelves(catalogs: List<Shelf>, type: String, liked: List<String> = emptyList()): List<Shelf> {
        // Aurel's own rows of what is new and what comes next stand right after the first one.
        val (own, lists) = catalogs.filter { it.type == type }.partition { it.url == Fresh.URL }
        if (lists.isEmpty()) return emptyList()
        val mine = lists.take(1) + own + lists.drop(1)
        val rows = mine.map { if (it.genreRequired) it.copy(genre = it.genres.firstOrNull()) else it }.filter { !it.genreRequired || it.genre != null }
        // Years and the like are not genres.
        val source = mine.firstOrNull { c -> !c.genreRequired && c.genres.any { g -> g.none(Char::isDigit) } } ?: return rows
        val often = liked.groupingBy { it }.eachCount().entries.sortedByDescending { it.value }.map { it.key }
        val order = (often + GENRES + source.genres).distinct().filter { it in source.genres && it.none(Char::isDigit) }
        return rows + order.take(GENRE_SHELVES).map { source.copy(genre = it) }
    }

    /** Every genre of [type] that can be browsed, as rows of the first catalog that has them: those the user [liked] first, then the usual ones. */
    fun genreChoices(catalogs: List<Shelf>, type: String, liked: List<String> = emptyList()): List<Shelf> {
        val source = catalogs.filter { it.type == type && it.url != Fresh.URL }.firstOrNull { c -> !c.genreRequired && c.genres.any { g -> g.none(Char::isDigit) } } ?: return emptyList()
        val often = liked.groupingBy { it }.eachCount().entries.sortedByDescending { it.value }.map { it.key }
        return (often + GENRES + source.genres).distinct().filter { it in source.genres && it.none(Char::isDigit) }.map { source.copy(genre = it) }
    }

    /** Titles for the top of the page: they need a picture behind them. */
    fun heroes(list: List<StremioCore.MetaPreview>, without: Set<String> = emptySet(), most: Int = 6) =
        list.filter { it.background != null && it.id !in without }.take(most)

    /** Results as they are looked through: the very name first (without its article too), then names that begin with it, then the addons' own order. */
    fun rank(list: List<StremioCore.MetaPreview>, query: String): List<StremioCore.MetaPreview> {
        val q = MediaNameCore.normalize(query)
        return list.sortedBy { m -> MediaNameCore.normalize(m.name).let { if (m.name.equals(query.trim(), true)) 0 else if (it == q) 1 else if (it.startsWith(q)) 2 else 3 } }
    }

    /** Titles like one with [genres]: each list holds those of one of its genres. Who shares more of them comes first, then the better rated. */
    fun similar(id: String, genres: List<String>, lists: List<List<StremioCore.MetaPreview>>, most: Int = 20): List<StremioCore.MetaPreview> {
        val hits = HashMap<String, Int>()
        lists.forEach { l -> l.distinctBy { it.id }.forEach { hits.merge(it.id, 1, Int::plus) } }
        fun score(m: StremioCore.MetaPreview) = maxOf(hits[m.id] ?: 0, m.genres.count { it in genres })
        return lists.flatten().distinctBy { it.id }.filter { it.id != id }.sortedWith(compareByDescending(::score).thenByDescending { it.rating ?: 0.0 }).take(most)
    }

    /** One title out of [list] for someone who can't decide: a good one they don't have, if there is one. */
    fun surprise(list: List<StremioCore.MetaPreview>, without: Set<String>, random: kotlin.random.Random): StremioCore.MetaPreview? {
        val fresh = list.filter { it.id !in without }.ifEmpty { list }
        return fresh.filter { (it.rating ?: 0.0) >= 7 }.ifEmpty { fresh }.randomOrNull(random)
    }

    /** Local Watch later search. Ignore accents, Arabic vowel marks and kashida. */
    fun searchSaved(saved: List<StremioCore.MetaPreview>, query: String): List<StremioCore.MetaPreview> {
        if (query.isBlank()) return saved
        fun key(text: String) = MediaNameCore.normalize(text.replace("ـ", ""))
        val terms = query.trim().split(Regex("\\s+")).map(::key).filter { it.isNotEmpty() }
        return saved.filter { m ->
            val name = key(m.name)
            terms.isNotEmpty() && terms.all { it in name || it == m.year?.toString() }
        }
    }

    /** Stop paginating when an addon ignores the offset and repeats a page. */
    fun appendPage(items: MutableList<StremioCore.MetaPreview>, page: List<StremioCore.MetaPreview>): Boolean {
        val seen = items.mapTo(hashSetOf()) { it.type to it.id }
        return items.addAll(page.filter { seen.add(it.type to it.id) })
    }

    const val HISTORY_MAX = 8

    /** [query] goes first; an earlier copy (any letter case) is dropped and only the newest [HISTORY_MAX] stay. */
    fun remember(history: List<String>, query: String): List<String> {
        val q = query.trim()
        if (q.isEmpty()) return history
        return (listOf(q) + history.filterNot { it.equals(q, ignoreCase = true) }).take(HISTORY_MAX)
    }

    fun historyFromJson(text: String?): List<String> = runCatching {
        val a = JSONArray(text ?: "[]")
        (0 until a.length()).map { a.getString(it) }.filter { it.isNotBlank() }.take(HISTORY_MAX)
    }.getOrDefault(emptyList())

    fun historyToJson(history: List<String>): String = JSONArray(history).toString()

    const val WATCH_LATER_MAX = 200

    /** Adds [item] at the top, or removes it when it is already saved. */
    fun toggle(saved: List<StremioCore.MetaPreview>, item: StremioCore.MetaPreview): List<StremioCore.MetaPreview> =
        if (saved.any { it.id == item.id }) saved.filterNot { it.id == item.id } else (listOf(item) + saved).take(WATCH_LATER_MAX)

    fun watchLaterToJson(saved: List<StremioCore.MetaPreview>): String = JSONArray(saved.map {
        JSONObject().put("id", it.id).put("type", it.type).put("name", it.name).apply {
            it.year?.let { y -> put("year", y) }; it.poster?.let { p -> put("poster", p) }; it.rating?.let { r -> put("rating", r) }
            it.background?.let { b -> put("background", b) }; if (it.genres.isNotEmpty()) put("genres", JSONArray(it.genres))
        }
    }).toString()

    fun watchLaterFromJson(text: String?): List<StremioCore.MetaPreview> = runCatching {
        val a = JSONArray(text ?: "[]")
        (0 until a.length()).mapNotNull { i ->
            val o = a.getJSONObject(i)
            val id = o.optString("id"); val name = o.optString("name")
            if (id.isEmpty() || name.isEmpty()) null
            else StremioCore.MetaPreview(id, o.optString("type"), name, o.optInt("year", 0).takeIf { it > 0 }, o.optString("poster").ifEmpty { null }, null,
                o.optDouble("rating").takeIf { it > 0 }, o.text("background"), o.strings("genres"))
        }
    }.getOrDefault(emptyList())

    /** A YouTube link for the first trailer an addon lists ("trailers": [{"source": "<id>"}] or "trailerStreams": [{"ytId": "<id>"}]). */
    fun trailerUrl(meta: JSONObject): String? {
        val id = listOf("trailerStreams" to "ytId", "trailers" to "source").firstNotNullOfOrNull { (list, key) ->
            val a = meta.optJSONArray(list) ?: return@firstNotNullOfOrNull null
            (0 until a.length()).firstNotNullOfOrNull { a.optJSONObject(it)?.optString(key)?.takeIf { v -> Regex("[A-Za-z0-9_-]{6,20}").matches(v) } }
        }
        return id?.let { "https://www.youtube.com/watch?v=$it" }
    }
}
