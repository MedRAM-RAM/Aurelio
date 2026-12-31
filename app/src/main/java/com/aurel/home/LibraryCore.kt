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

    fun show(all: List<Entry>, type: String?, view: View, query: String, sort: String): List<Entry> {
        val want = MediaNameCore.normalize(query.replace("ـ", ""))
        val list = all.filter { (type == null || it.type == type) && it.isIn(view) && (query.isBlank() || want.isNotEmpty() && MediaNameCore.normalize(it.name).contains(want)) }
        if (view == View.SOON) return list.sortedWith(compareBy<Entry> { it.day == 0L }.thenBy { it.day }.thenBy { it.name.lowercase() })
        return when (sort) {
            "name" -> list.sortedBy { it.name.lowercase() }
            "year" -> list.sortedByDescending { it.year }
            "next" -> list.sortedWith(compareBy<Entry> { !it.waiting || it.day == 0L }.thenBy { it.day }.thenByDescending { it.added })
            else -> list.sortedByDescending { it.added }
        }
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
            o.optLong("cinema"), o.optLong("home"), o.optBoolean("out", true), o.optString("rating"), o.optString("runtime"), o.strings("genres"))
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
