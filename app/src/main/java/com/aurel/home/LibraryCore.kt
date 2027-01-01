package com.aurel.home

import com.aurel.home.SeriesCore.DAY
import org.json.JSONObject

/**
 * What the Library shows: every title that is here or followed, as one list with what is known of each, and the ways to
 * look at it. Pure Kotlin, unit tested; [MediaRoutes] fills it, [LibraryActivity] draws it.
 */
object LibraryCore {
    data class Entry(
        val type: String, val id: String, val name: String, val year: Int, val poster: String, val added: Long,
        /** Something of it is in the library. */
        val here: Boolean,
        /** Aurel knows it, and looks for it on its own unless it is paused. */
        val tracked: Boolean, val active: Boolean,
        /** A movie's state ("have", "wanted", ...); of a show the counts say it. */
        val status: String = "", val have: Int = 0, val total: Int = 0, val missing: Int = 0, val downloading: Int = 0,
        /** Of a show: its next episode and whether it has ended. */
        val next: Long = 0, val nextPart: String? = null, val nextTitle: String? = null, val ended: Boolean = false,
        /** Of a movie: its first showing, the day it can be had at home, and whether that has come. */
        val cinema: Long = 0, val home: Long = 0, val out: Boolean = true,
        val rating: String = "", val runtime: String = "", val genres: List<String> = emptyList(),
        /** 2: watched, all that has aired; 1: begun; 0: not. */
        val seen: Int = 0,
    ) {
        val movie get() = type == "movie"
        val waiting get() = if (movie) active && !here && !out else active && next > 0
        val lacks get() = active && (missing > 0 || status == "wanted")
        val coming get() = downloading > 0 || status == "downloading"
        /** The day something of it comes out, 0 when nobody has said. */
        val day: Long get() = if (!movie) next else home
    }

    enum class View { ALL, FOLLOWED, SOON, MISSING, HERE }

    private fun Entry.isIn(v: View) = when (v) {
        View.ALL -> true; View.FOLLOWED -> tracked; View.SOON -> waiting; View.MISSING -> lacks; View.HERE -> here
    }

    /** How many titles each view has, of one [type] or (null) of both. */
    fun counts(all: List<Entry>, type: String?): Map<View, Int> =
        all.filter { type == null || it.type == type }.let { list -> View.entries.associateWith { v -> list.count { it.isIn(v) } } }

    /**
     * The titles of one [view], of one [type] or (null) of both, with [query] in their name and [genre] among theirs, in the
     * order of [sort] ("added", "next", "name", "year", "rating"); [reverse] turns that order round. Coming soon is always
     * nearest first.
     */
    fun show(all: List<Entry>, type: String?, view: View, query: String, sort: String, reverse: Boolean = false, genre: String? = null): List<Entry> {
        val want = MediaNameCore.normalize(query.replace("ـ", ""))
        val list = all.filter {
            (type == null || it.type == type) && it.isIn(view) && (genre == null || genre in it.genres) &&
                (query.isBlank() || want.isNotEmpty() && MediaNameCore.normalize(it.name).contains(want))
        }
        if (view == View.SOON) return list.sortedWith(compareBy<Entry> { it.day == 0L }.thenBy { it.day }.thenBy { it.name.lowercase() })
        val sorted = when (sort) {
            "name" -> list.sortedBy { sortName(it.name) }
            "year" -> list.sortedWith(compareByDescending<Entry> { it.year }.thenBy { sortName(it.name) })
            "rating" -> list.sortedWith(compareByDescending<Entry> { score(it) }.thenBy { sortName(it.name) })
            "next" -> list.sortedWith(compareBy<Entry> { !it.waiting || it.day == 0L }.thenBy { it.day }.thenByDescending { it.added })
            else -> list.sortedByDescending { it.added }
        }
        if (!reverse) return sorted
        // Titles that have no rating or no day stay at the end either way.
        val (known, unknown) = sorted.partition { when (sort) { "rating" -> score(it) >= 0; "next" -> it.waiting && it.day > 0; "year" -> it.year > 0; else -> true } }
        return known.reversed() + unknown
    }

    /** A rating as a number; -1 when there is none. */
    fun score(e: Entry): Double = e.rating.replace(',', '.').toDoubleOrNull() ?: -1.0

    /** A name as it is sorted: without "The", "A" or "An" in front, and without case. */
    fun sortName(name: String): String = name.trim().lowercase().replace(Regex("^(the|an|a) +"), "")

    /** The genres of the titles of [type] (null: all), most titles first. */
    fun genres(all: List<Entry>, type: String?): List<Pair<String, Int>> =
        all.filter { type == null || it.type == type }.flatMap { it.genres.distinct() }.groupingBy { it }.eachCount()
            .entries.sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key }).map { it.key to it.value }

    /** How the library stands, at a glance. */
    data class Summary(val movies: Int, val shows: Int, val episodes: Int, val missing: Int, val downloading: Int, val week: Int)

    fun summary(all: List<Entry>, now: Long): Summary = Summary(
        movies = all.count { it.movie && it.here }, shows = all.count { !it.movie && it.here },
        episodes = all.filter { !it.movie }.sumOf { it.have },
        missing = all.count { it.lacks },
        downloading = all.sumOf { if (it.movie) (if (it.status == "downloading") 1 else 0) else it.downloading },
        week = all.count { it.waiting && it.day > 0 && it.day / DAY - now / DAY in 0L..6L },
    )

    /** The next [days] days from [now], each with how many of [releases] (times) fall on it. */
    fun days(releases: List<Long>, now: Long, days: Int = 7): List<Pair<Long, Int>> {
        val today = now / DAY
        val count = releases.filter { it > 0 }.groupingBy { it / DAY }.eachCount()
        return (0 until days).map { (today + it) * DAY to (count[today + it] ?: 0) }
    }

    /** The parts of what is coming, by how far away it is. */
    enum class Part { TODAY, TOMORROW, WEEK, MONTH, LATER, NO_DAY }

    fun part(at: Long, now: Long): Part = if (at == 0L) Part.NO_DAY else when (at / DAY - now / DAY) {
        in Long.MIN_VALUE..0L -> Part.TODAY; 1L -> Part.TOMORROW; in 2L..7L -> Part.WEEK; in 8L..31L -> Part.MONTH; else -> Part.LATER
    }

    fun agenda(list: List<Entry>, now: Long): List<Pair<Part, List<Entry>>> =
        list.filter { it.waiting }.groupBy { part(it.day, now) }.toSortedMap().map { (p, l) -> p to l.sortedBy { it.day } }

    /** An answer of "library/overview". */
    fun read(o: JSONObject): Entry {
        val c = o.optJSONObject("counts") ?: JSONObject()
        return Entry(o.optString("type"), o.optString("id"), o.optString("name"), o.optInt("year"), o.optString("poster"), o.optLong("added"),
            o.optBoolean("here"), o.optBoolean("tracked"), o.optBoolean("tracked") && o.optBoolean("monitored", true),
            o.optString("status"), c.optInt("have"), c.optInt("total"), c.optInt("missing"), c.optInt("downloading"),
            c.optLong("next"), c.text("nextPart"), c.text("nextTitle"), o.optBoolean("ended"),
            o.optLong("cinema"), o.optLong("home"), o.optBoolean("out", true), o.optString("rating"), o.optString("runtime"), o.strings("genres"), o.optInt("seen"))
    }

    /** The two trackers' lists and what is on the disk as one: a title that is in both is there once. */
    fun merge(tracked: List<JSONObject>, items: List<LibraryIndex.Item>): List<JSONObject> {
        val rest = items.toMutableList()
        val known = tracked.map { t ->
            val here = LibraryIndex.find(rest, t.optString("type"), t.optString("id"), t.optString("name"), t.optInt("year").takeIf { it > 0 })
            if (here != null) rest.remove(here)
            JSONObject(t.toString()).put("tracked", true).put("here", here != null).apply { if (here != null) put("added", here.added) }
        }
        return known + rest.map { i ->
            JSONObject().put("type", i.type).put("id", i.imdb ?: i.id).put("name", i.name).put("year", i.year ?: 0).put("poster", LibraryIndex.poster(i).orEmpty())
                .put("added", i.added).put("here", true).put("tracked", false).put("status", "have")
                .apply { if (i.type == "series") put("counts", JSONObject().put("have", i.videos.keys.count { !it.startsWith("0:") }).put("total", 0)) }
        }
    }
}
