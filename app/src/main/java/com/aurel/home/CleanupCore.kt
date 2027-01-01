package com.aurel.home

import java.io.File

/**
 * What of the library has been watched long enough ago to be deleted. A file goes only when somebody finished that very
 * file at least the set days ago, and nobody is part way through it or has it (or its show or season) as a favourite.
 * Pure Kotlin, unit tested.
 */
object CleanupCore {
    data class Doomed(val item: LibraryIndex.Item, val season: Int?, val episode: Int?, val file: File)

    /** [movieDays] and [episodeDays]: 0 keeps them for ever. [watches]: what each person watched, by the players' ids. */
    fun pick(items: List<LibraryIndex.Item>, watches: List<Map<String, ServerAccounts.Watch>>, movieDays: Int, episodeDays: Int, now: Long,
             modified: (File) -> Long = File::lastModified): List<Doomed> {
        if (movieDays <= 0 && episodeDays <= 0 || now < SANE_MS) return emptyList()
        val catalog = Catalog(items)
        fun due(n: Catalog.Node, days: Int): Boolean {
            val file = n.file ?: return false
            val mine = watches.mapNotNull { it[n.id] }
            if (mine.any { it.positionTicks > 0 || it.favorite }) return false
            if (listOfNotNull(n.series, n.parent).any { up -> watches.any { it[up.id]?.favorite == true } }) return false
            val last = mine.filter { it.played }.maxOfOrNull { it.last } ?: return false
            // A file that came after it was watched is another copy, not seen yet.
            return last >= modified(file) && now - last >= days * SeriesCore.DAY
        }
        val movies = if (movieDays <= 0) emptyList() else catalog.movies.children.filter { due(it, movieDays) }
            .map { Doomed(it.item!!, null, null, it.file!!) }
        val episodes = if (episodeDays <= 0) emptyList() else catalog.shows.children.flatMap { show ->
            val all = show.leaves()
            // One file may hold two episodes: it goes when both have.
            val ready = all.filter { due(it, episodeDays) }.map { it.id }.toSet()
            all.filter { n -> n.id in ready && all.all { it.file != n.file || it.id in ready } }
                .map { Doomed(it.item!!, it.season, it.episode, it.file!!) }
        }
        return movies + episodes
    }

    /** A phone whose clock was never set must not delete anything. */
    private const val SANE_MS = 1_700_000_000_000L
}
