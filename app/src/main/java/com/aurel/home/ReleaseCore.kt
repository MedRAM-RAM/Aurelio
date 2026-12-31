package com.aurel.home

import com.aurel.home.SeriesCore.DAY
import org.json.JSONObject
import java.time.LocalDate
import java.time.ZoneOffset

/**
 * When a movie can be had at home, and what came out lately. A movie in cinemas has only camera recordings and fakes,
 * so nothing is downloaded before its digital release. Pure Kotlin, unit tested; [ReleaseDates] reads the dates.
 */
object ReleaseCore {
    /** The first showing in cinemas, and the days it came or comes out to stream or buy, and on disc. */
    data class Dates(val cinema: Long? = null, val digital: Long? = null, val physical: Long? = null) {
        /** The day it can be had at home. */
        val home: Long? get() = listOfNotNull(digital, physical).minOrNull()
    }

    /** Without a date for the home, a movie is taken to be out this long after its first showing. */
    const val WINDOW = 90 * DAY
    /** So long after the first showing it is out, whatever a later date says: that one is of a new edition. */
    const val OLD = 365 * DAY

    /**
     * Whether a movie can be had at home. [home] is known for nearly all of them; without it the [first] showing decides,
     * and without that the [year]: the movie of a year is out once the next one is [WINDOW] old.
     */
    fun isOut(home: Long?, first: Long?, year: Int?, now: Long): Boolean = when {
        home != null && home <= now -> true
        first != null && first + OLD <= now -> true
        home != null -> false
        first != null -> first + WINDOW <= now
        year != null -> LocalDate.of(year + 1, 1, 1).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli() + WINDOW <= now
        else -> false
    }

    /** One movie as Radarr's list has it. */
    fun read(o: JSONObject): Dates {
        fun day(k: String) = SeriesCore.parseReleased(o.text(k))
        return Dates(day("InCinema") ?: day("Premier"), day("DigitalRelease"), day("PhysicalRelease"))
    }

    /** How long the dates of a movie stay good: they are only moved while it is not out. */
    fun keepMs(d: Dates, now: Long): Long = when {
        d.home?.let { it + 30 * DAY <= now } == true -> 60 * DAY
        d.home?.let { it - now < 3 * DAY } == true -> DAY / 2
        else -> DAY
    }

    // --- what came out lately, and what comes next ----------------------------------------------------

    const val RECENT = 75 * DAY
    const val EPISODES_BACK = 14 * DAY
    const val EPISODES_AHEAD = 90 * DAY
    /** Stands for "in cinemas" in [StremioCore.MetaPreview.part]. */
    const val CINEMA = "cinema"

    /** The movies that came out for the home lately, the newest first. */
    fun digital(list: List<StremioCore.MetaPreview>, dates: Map<String, Dates>, now: Long): List<StremioCore.MetaPreview> =
        list.mapNotNull { m -> dates[m.id]?.home?.takeIf { it in now - RECENT..now }?.let { m.copy(at = it) } }.sortedByDescending { it.at }

    /** Movies that are not out yet: first those with a day, then those in cinemas without one, then those that come to cinemas. */
    fun coming(list: List<StremioCore.MetaPreview>, dates: Map<String, Dates>, now: Long): List<StremioCore.MetaPreview> {
        val open = list.mapNotNull { m -> dates[m.id]?.takeIf { !isOut(it.home, it.cinema, m.year, now) }?.let { m to it } }
        val dated = open.filter { it.second.home != null }.map { (m, d) -> m.copy(at = d.home) }.sortedBy { it.at }
        val (soon, showing) = open.filter { it.second.home == null }.partition { (_, d) -> d.cinema?.let { it > now } == true }
        return dated + showing.map { (m, _) -> m.copy(part = CINEMA) } + soon.map { (m, d) -> m.copy(at = d.cinema, part = CINEMA) }.sortedBy { it.at }
    }

    /** The last episode that aired and the first that has not, of [videos]. */
    fun around(videos: List<StremioCore.Video>, now: Long): Pair<SeriesCore.Episode?, SeriesCore.Episode?> {
        val eps = videos.filter { it.season > 0 }.mapNotNull { v -> SeriesCore.parseReleased(v.released)?.let { SeriesCore.Episode(v.season, v.episode, v.title, it) } }
        val order = compareBy<SeriesCore.Episode>({ it.released }, { it.season }, { it.episode })
        return eps.filter { it.released!! <= now }.maxWithOrNull(order) to eps.filter { it.released!! > now }.minWithOrNull(order)
    }

    private fun StremioCore.MetaPreview.with(e: SeriesCore.Episode) = copy(at = e.released, part = episodeCode(e.season, e.episode))

    /** The shows with a new episode, the newest day first; within a day as the list has them, for that is how much they are watched. */
    fun aired(list: List<StremioCore.MetaPreview>, videos: Map<String, List<StremioCore.Video>>, now: Long): List<StremioCore.MetaPreview> =
        list.mapNotNull { m -> videos[m.id]?.let { around(it, now).first }?.takeIf { it.released!! >= now - EPISODES_BACK }?.let { m.with(it) } }
            .sortedByDescending { it.at!! / DAY }

    /** The shows whose next episode has a day, the nearest first. */
    fun airing(list: List<StremioCore.MetaPreview>, videos: Map<String, List<StremioCore.Video>>, now: Long): List<StremioCore.MetaPreview> =
        list.mapNotNull { m -> videos[m.id]?.let { around(it, now).second }?.takeIf { it.released!! <= now + EPISODES_AHEAD }?.let { m.with(it) } }.sortedBy { it.at }
}
