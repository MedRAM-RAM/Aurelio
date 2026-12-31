package com.aurel.home

import com.aurel.home.SeriesCore.DAY
import com.aurel.home.SeriesCore.HOUR
import com.aurel.home.SeriesCore.Status

/**
 * The rules of a monitored movie, in the way Radarr works: when it is worth looking for, how often, and
 * when a better release is still wanted. Which releases qualify is decided by [SeriesCore.acceptable], as
 * for episodes. Pure Kotlin, unit tested; [MovieTracker] keeps the state in movies.json.
 */
object MovieCore {
    /** How often a movie's release date is read again: daily until it is out, weekly afterwards. */
    fun checkDelay(released: Boolean) = if (released) 7 * DAY else DAY

    fun status(monitored: Boolean, have: Boolean, active: Boolean, upgradable: Boolean, released: Boolean): Status = when {
        active -> Status.DOWNLOADING
        have -> if (upgradable) Status.UPGRADABLE else Status.HAVE
        !monitored -> Status.UNMONITORED
        !released -> Status.UNAIRED
        else -> Status.WANTED
    }

    /**
     * When to look again. A movie just asked for, or just out ([releasedAt] is the day it could be had at home), is searched
     * often for a few hours; then every three hours while it is new, and twice a day once it is old and still nowhere to be found.
     */
    fun searchDelay(now: Long, releasedAt: Long?, wantedSince: Long): Long {
        val waiting = now - maxOf(wantedSince, releasedAt?.takeIf { it <= now } ?: 0)
        return when {
            waiting < 6 * HOUR -> SeriesCore.SEARCH_MS
            waiting < 2 * DAY -> HOUR
            releasedAt != null && now - releasedAt < 180 * DAY -> 3 * HOUR
            waiting < 30 * DAY -> 6 * HOUR
            else -> 12 * HOUR
        }
    }

    /** A movie below the cutoff is looked for again this often, more and more rarely after it was filed. */
    fun upgradeDelay(now: Long, haveSince: Long): Long = if (now - haveSince < 30 * DAY) 12 * HOUR else 7 * DAY
}
