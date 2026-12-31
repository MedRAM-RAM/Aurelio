package com.aurel.home

import java.time.LocalDate
import java.time.ZoneOffset

/**
 * Aurel's own shelves in Discover: what came out for the home lately and what comes next. The titles are the ones
 * people watch now, out of the addons' lists; the days are from [ReleaseDates] (movies) and the addon's calendar (episodes).
 */
class Fresh(private val stremio: Stremio, private val dates: ReleaseDates) {
    private class Made(val at: Long, val out: List<StremioCore.MetaPreview>, val soon: List<StremioCore.MetaPreview>)
    private val made = java.util.concurrent.ConcurrentHashMap<String, Made>()

    /** As catalogs of a pseudo addon whose address is [URL]. */
    fun catalogs() = listOf("movie", "series").flatMap { t -> listOf(OUT, SOON).map { id ->
        org.json.JSONObject().put("addon", "Aurel").put("url", URL).put("type", t).put("id", id).put("name", if (id == SOON) "Coming soon" else if (t == "movie") "New digital releases" else "New episodes")
    } }

    fun browse(type: String, id: String, now: Long = System.currentTimeMillis()): List<StremioCore.MetaPreview> {
        val m = made[type]?.takeIf { now - it.at < KEEP_MS } ?: synchronized(this) {
            made[type]?.takeIf { now - it.at < KEEP_MS } ?: (if (type == "movie") movies(now) else shows(now)).also { if (it.out.isNotEmpty() || it.soon.isNotEmpty()) made[type] = it }
        }
        return if (id == SOON) m.soon else m.out
    }

    /** The titles of this year and the ones watched most; early in a year also those of the last one. */
    private fun current(type: String, now: Long, years: Int, top: Int): List<StremioCore.MetaPreview> {
        val today = LocalDate.ofEpochDay(now / SeriesCore.DAY); val lists = stremio.catalogs().filter { it.catalog.type == type }
        val yearly = lists.firstOrNull { "${today.year}" in it.catalog.genres || "${today.year - 1}" in it.catalog.genres }
        val most = lists.firstOrNull { !it.catalog.genreRequired }
        val pages = mutableListOf<Stremio.Page>()
        for (y in if (today.monthValue <= 4) listOf(today.year, today.year - 1) else listOf(today.year))
            if (yearly != null && "$y" in yearly.catalog.genres) for (n in 0 until years) pages += Stremio.Page(yearly, n * STEP, "$y")
        if (most != null) for (n in 0 until top) pages += Stremio.Page(most, n * STEP, null)
        return stremio.gather(pages).filter { it.type == type && OrganizerCore.IMDB.matches(it.id) }.distinctBy { it.id }
    }

    private fun movies(now: Long): Made {
        val year = LocalDate.ofEpochDay(now / SeriesCore.DAY).year
        val list = current("movie", now, 4, 2).filter { it.year == null || it.year >= year - 1 }
        val days = dates.many(list, now)
        return Made(now, ReleaseCore.digital(list, days, now).take(MOST), ReleaseCore.coming(list, days, now).take(MOST))
    }

    private fun shows(now: Long): Made {
        val list = current("series", now, 2, 3).take(200)
        val videos = stremio.airings(list.map { it.id })
        return Made(now, ReleaseCore.aired(list, videos, now).take(MOST), ReleaseCore.airing(list, videos, now).take(MOST))
    }

    companion object {
        const val URL = "aurel:"
        const val OUT = "out"
        const val SOON = "soon"
        private const val KEEP_MS = 30 * 60_000L
        private const val STEP = 50
        private const val MOST = 60
    }
}
