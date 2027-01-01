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

    /** Why a watched file stays. [OFF]: deleting its kind is switched off. */
    enum class Keep { OFF, PART_WAY, FAVORITE, NEWER, SHARED, OTHER_SERVER }

    /** A file somebody finished: when it was, and when it goes ([at]) or why it stays ([keep]). */
    data class Fate(val item: LibraryIndex.Item, val season: Int?, val episode: Int?, val file: File, val last: Long, val at: Long?, val keep: Keep?)

    /** Every watched file. [movieDays] and [episodeDays]: 0 keeps them for ever. [watches]: what each person watched, by the players' ids. */
    fun fates(items: List<LibraryIndex.Item>, watches: List<Map<String, ServerAccounts.Watch>>, movieDays: Int, episodeDays: Int,
              ahead: Ahead? = null, modified: (File) -> Long = File::lastModified): List<Fate> {
        val catalog = Catalog(items)
        fun judge(n: Catalog.Node, days: Int): Fate? {
            val file = n.file ?: return null
            val mine = watches.mapNotNull { it[n.id] }
            val last = mine.filter { it.played }.maxOfOrNull { it.last } ?: return null
            val favorite = mine.any { it.favorite } || listOfNotNull(n.series, n.parent).any { up -> watches.any { it[up.id]?.favorite == true } }
            val keep = when {
                mine.any { it.positionTicks > 0 } -> Keep.PART_WAY
                favorite -> Keep.FAVORITE
                // A file that came after it was watched is another copy, not seen yet.
                last < modified(file) -> Keep.NEWER
                else -> null
            }
            val since = ahead?.shows?.get(n.item?.imdb)?.takeIf { n.episode != null }
            val at = if (keep != null) null else listOfNotNull(
                (last + days * SeriesCore.DAY).takeIf { days > 0 },
                since?.takeIf { last >= it }?.let { last + ahead.afterMs },
            ).minOrNull()
            return Fate(n.item!!, n.season, n.episode, file, last, at, keep ?: Keep.OFF.takeIf { at == null })
        }
        val movies = catalog.movies.children.mapNotNull { judge(it, movieDays) }
        val episodes = catalog.shows.children.flatMap { show ->
            val all = show.leaves().map { it to judge(it, episodeDays) }
            // One file may hold two episodes: it goes when both have.
            val byFile = all.groupBy { it.first.file }
            all.mapNotNull { (n, fate) ->
                if (fate == null) return@mapNotNull null
                val same = byFile.getValue(n.file).map { it.second }
                if (same.all { it?.at != null }) fate.copy(at = same.maxOf { it!!.at!! }) else fate.copy(at = null, keep = fate.keep ?: Keep.SHARED)
            }
        }
        return movies + episodes
    }

    /** The files that are due now. */
    fun pick(items: List<LibraryIndex.Item>, watches: List<Map<String, ServerAccounts.Watch>>, movieDays: Int, episodeDays: Int, now: Long,
             ahead: Ahead? = null, modified: (File) -> Long = File::lastModified): List<Doomed> {
        if (movieDays <= 0 && episodeDays <= 0 && ahead == null || now < SANE_MS) return emptyList()
        return fates(items, watches, movieDays, episodeDays, ahead, modified).filter { it.at != null && now >= it.at }
            .map { Doomed(it.item, it.season, it.episode, it.file, it.last) }
    }

    /** A phone whose clock was never set must not delete anything. */
    private const val SANE_MS = 1_700_000_000_000L
}
