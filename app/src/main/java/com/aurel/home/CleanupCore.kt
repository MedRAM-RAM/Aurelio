package com.aurel.home

import java.io.File

/**
 * What of the library has been watched long enough ago to be deleted. A file goes only when somebody finished that very
 * file at least the set days ago, and nobody is part way through it or has it (or its show or season) as a favourite.
 * Pure Kotlin, unit tested.
 */
object CleanupCore {
    data class Doomed(val item: LibraryIndex.Item, val season: Int?, val episode: Int?, val file: File, val last: Long = 0)

    /** Shows that come a few episodes at a time, by IMDb number, and since when: what was finished after that goes [afterMs] later, whatever the days say. */
    data class Ahead(val shows: Map<String, Long>, val afterMs: Long = SeriesCore.DAY)

    /** [movieDays] and [episodeDays]: 0 keeps them for ever. [watches]: what each person watched, by the players' ids. */
    fun pick(items: List<LibraryIndex.Item>, watches: List<Map<String, ServerAccounts.Watch>>, movieDays: Int, episodeDays: Int, now: Long,
             ahead: Ahead? = null, modified: (File) -> Long = File::lastModified): List<Doomed> {
        if (movieDays <= 0 && episodeDays <= 0 && ahead == null || now < SANE_MS) return emptyList()
        val catalog = Catalog(items)
        fun last(n: Catalog.Node) = watches.mapNotNull { it[n.id] }.filter { it.played }.maxOfOrNull { it.last }
        fun due(n: Catalog.Node, days: Int): Boolean {
            val file = n.file ?: return false
            val mine = watches.mapNotNull { it[n.id] }
            if (mine.any { it.positionTicks > 0 || it.favorite }) return false
            if (listOfNotNull(n.series, n.parent).any { up -> watches.any { it[up.id]?.favorite == true } }) return false
            val last = last(n) ?: return false
            // A file that came after it was watched is another copy, not seen yet.
            if (last < modified(file)) return false
            val since = ahead?.shows?.get(n.item?.imdb)?.takeIf { n.episode != null }
            return days > 0 && now - last >= days * SeriesCore.DAY || since != null && last >= since && now - last >= ahead.afterMs
        }
        val movies = if (movieDays <= 0) emptyList() else catalog.movies.children.filter { due(it, movieDays) }
            .map { Doomed(it.item!!, null, null, it.file!!, last(it) ?: 0) }
        val episodes = if (episodeDays <= 0 && ahead == null) emptyList() else catalog.shows.children.flatMap { show ->
            val all = show.leaves()
            // One file may hold two episodes: it goes when both have.
            val ready = all.filter { due(it, episodeDays) }.map { it.id }.toSet()
            all.filter { n -> n.id in ready && all.all { it.file != n.file || it.id in ready } }
                .map { Doomed(it.item!!, it.season, it.episode, it.file!!, last(it) ?: 0) }
        }
        return movies + episodes
    }

    /** A phone whose clock was never set must not delete anything. */
    private const val SANE_MS = 1_700_000_000_000L
}
