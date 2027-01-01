package com.aurel.home

import java.time.LocalDate
import java.time.ZoneOffset

/**
 * The rules of a monitored series, in the way Sonarr works: which episodes are wanted, when to look
 * for them, which release is acceptable and when a download counts as failed. Pure Kotlin, unit tested;
 * [SeriesTracker] keeps the state in series.json and does the network calls.
 *
 * The clock has two steps. Every [checkDelay] a series' episode list is read again; an episode that has
 * aired, is monitored and is not in the library becomes *wanted* ("confirmed"). From then on it is
 * searched every [SEARCH_MS] until an acceptable release is found.
 */
object SeriesCore {
    const val CHECK_MS = 30 * 60_000L
    const val QUIET_CHECK_MS = 6 * 3_600_000L
    const val SEARCH_MS = 15 * 60_000L
    const val UPGRADE_MS = 6 * 3_600_000L
    /** A season pack that was not found or not good enough is looked for again after this; episodes are searched meanwhile. */
    const val PACK_RETRY_MS = 6 * 3_600_000L
    const val HOUR = 3_600_000L
    const val DAY = 24 * HOUR

    /** What to monitor when a series is added. */
    enum class Monitor(val key: String) {
        ALL("all"), FUTURE("future"), MISSING("missing"), RECENT("recent"), LAST("last"), FIRST("first"), PILOT("pilot"), NONE("none");

        companion object { fun of(key: String?) = entries.firstOrNull { it.key == key } ?: FUTURE }
    }

    data class Episode(val season: Int, val episode: Int, val title: String, val released: Long?) {
        val key get() = key(season, episode)
    }

    fun key(season: Int, episode: Int) = "$season:$episode"

    /** What a screen shows next to an episode. */
    enum class Status { HAVE, UPGRADABLE, DOWNLOADING, WANTED, UNAIRED, UNMONITORED }

    /** "2024-05-12", "2024-05-12T00:00:00.000Z": the instant, or null when there is no date. */
    fun parseReleased(s: String?): Long? {
        if (s.isNullOrBlank() || s == "null" || s.length < 10) return null
        val date = runCatching { LocalDate.parse(s.take(10)) }.getOrNull() ?: return null
        val time = runCatching { java.time.Instant.parse(s).toEpochMilli() }.getOrNull()
        return time ?: date.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
    }

    /**
     * Cinemeta gives an air date at midnight UTC: nothing is out yet at that moment, so an episode
     * counts as aired [GRACE_MS] after it. Episodes without a date are not aired.
     */
    const val GRACE_MS = 12 * HOUR
    fun aired(e: Episode, now: Long) = e.released != null && e.released + GRACE_MS <= now

    /** The episodes to monitor for a new series; [have] are the "s:e" keys already in the library. Specials (season 0) are never monitored on their own. */
    fun initialMonitored(mode: Monitor, episodes: List<Episode>, have: Set<String>, now: Long): Set<String> {
        val regular = episodes.filter { it.season > 0 }
        val pick = when (mode) {
            Monitor.ALL -> regular
            Monitor.FUTURE -> regular.filter { !aired(it, now) && it.key !in have }
            Monitor.MISSING -> regular.filter { it.key !in have }
            Monitor.FIRST -> regular.filter { it.season == (regular.minOfOrNull { e -> e.season } ?: 1) }
            Monitor.RECENT -> regular.filter { it.released == null || it.released > now - RECENT_MS }
            Monitor.LAST -> (regular.filter { aired(it, now) }.maxOfOrNull { it.season } ?: 1).let { last -> regular.filter { it.season >= last } }
            Monitor.PILOT -> regular.minWithOrNull(compareBy({ it.season }, { it.episode })).let(::listOfNotNull)
            Monitor.NONE -> emptyList()
        }
        return pick.map { it.key }.toSet()
    }

    /**
     * Cinemeta often lacks the air date of old episodes. One without a date has aired if a later one has:
     * it takes that episode's date. Episodes after the last dated one stay undated (not announced yet).
     */
    fun fillDates(episodes: List<Episode>): List<Episode> {
        val sorted = episodes.sortedWith(compareBy({ it.season }, { it.episode }))
        var next: Long? = null
        val out = HashMap<String, Episode>()
        for (e in sorted.asReversed()) {
            if (e.season > 0 && e.released != null) next = e.released
            out[e.key] = if (e.released == null && e.season > 0 && next != null) e.copy(released = next) else e
        }
        return sorted.map { out.getValue(it.key) }
    }

    /** How far back "recent" goes. */
    const val RECENT_MS = 90 * DAY

    /** Whether episodes that show up later in the list are monitored on their own. */
    fun monitorsNew(mode: Monitor) = mode != Monitor.FIRST && mode != Monitor.PILOT && mode != Monitor.NONE

    /** The status of one episode. [active] are keys covered by a running download; [upgradable] is judged by [needsUpgrade]. */
    fun status(e: Episode, monitored: Boolean, have: Boolean, active: Boolean, upgradable: Boolean, now: Long): Status = when {
        active -> Status.DOWNLOADING
        have -> if (upgradable) Status.UPGRADABLE else Status.HAVE
        !monitored -> Status.UNMONITORED
        !aired(e, now) -> Status.UNAIRED
        else -> Status.WANTED
    }

    // --- searching -------------------------------------------------------------------------------

    /**
     * When to look again, as a delay in ms. A fresh episode is searched every [SEARCH_MS]: releases
     * usually appear within hours. A back-catalog episode (aired more than a week ago) is searched
     * every 15 minutes for the first day only, then hourly, then every six hours: nothing found in
     * a week rarely turns up in the next hour, and every search costs the phone battery and data.
     */
    fun searchDelay(now: Long, airedAt: Long?, wantedSince: Long): Long {
        if (airedAt != null && now - airedAt < 7 * DAY + GRACE_MS) return SEARCH_MS
        val waiting = now - wantedSince
        return when {
            waiting < DAY -> SEARCH_MS
            waiting < 7 * DAY -> HOUR
            else -> 6 * HOUR
        }
    }

    /** A season and how many episodes it has (0: not known). */
    data class Season(val number: Int, val episodes: Int)

    /**
     * Seasons worth one season-pack search before one search per episode: aired completely, with at least [minEpisodes]
     * episodes [wanted]. What the library already has, or another download brings, doesn't stand in the way: only the
     * missing files of a pack are downloaded. An episode without a date is not counted once the season has been over for a while.
     */
    fun packSeasons(episodes: List<Episode>, wanted: Set<String>, now: Long, minEpisodes: Int = 3): List<Season> =
        episodes.filter { it.season > 0 }.groupBy { it.season }.mapNotNull { (season, eps) ->
            val dated = eps.filter { it.released != null }
            val over = dated.isNotEmpty() && dated.all { aired(it, now) } && (dated.size == eps.size || dated.maxOf { it.released!! } < now - OVER_MS)
            if (over && dated.count { it.key in wanted } >= minEpisodes) Season(season, dated.maxOf { it.episode }) else null
        }.sortedBy { it.number }
    private const val OVER_MS = 21 * DAY

    /** The episodes in a torrent's [files] (its paths with their numbers): "s:e" to the file's number. The largest file of an episode counts. */
    fun episodesIn(files: List<Triple<Int, String, Long>>, season: Int?, span: AnimeCore.Span? = null): Map<String, Int> {
        val out = HashMap<String, Pair<Int, Long>>()
        for ((index, path, size) in files) {
            if (!MediaNameCore.isVideo(path) || path.contains("sample", ignoreCase = true)) continue
            val parts = path.split('/').filter { it.isNotEmpty() }
            val name = MediaNameCore.parse(parts.last(), parts.getOrNull(parts.size - 2), parts.getOrNull(parts.size - 3))
            for (e in name.episodes.ifEmpty { name.absolute }) {
                // A number counted from the show's first episode is put back into its season; a folder's own season numbering doesn't count.
                val key = if (span != null && season != null && name.absolute.isNotEmpty()) key(season, AnimeCore.local(e, span) ?: continue)
                    else key(name.season ?: season ?: continue, e)
                if (size > (out[key]?.second ?: -1)) out[key] = index to size
            }
        }
        return out.mapValues { it.value.first }
    }

    /** What the user's settings (or the title's own [choice]) allow. */
    data class Rules(
        val choice: PickCore.Choice = PickCore.Choice(),
        val minSeeders: Int = 1,
        val torrentOnly: Boolean = false,
        /** Search a whole aired season as one pack first. */
        val packs: Boolean = true,
        /** A pack is taken only with at least this many seeders (and a known count); without one, episodes are fetched one by one. */
        val packMinSeeders: Int = 3,
        val taste: StremioCore.Taste = StremioCore.Taste(),
        /** The languages of the title's profile ([ProfileCore]). */
        val need: ProfileCore.Need? = null,
    ) {
        val prefs get() = prefs(null)
        fun prefs(pack: Season?) = StremioCore.Prefs(choice, torrentOnly, taste, pack?.episodes ?: 0, need)
    }

    /**
     * Why [s] may not be grabbed, or null: what the settings refuse, too few seeders, on the blocklist (hashes, lower
     * case), or, with [haveScore], not better than the file in the library. With [pack] only a torrent of that whole season will do.
     */
    fun refusal(s: StremioCore.Stream, rules: Rules, blocked: Set<String> = emptySet(), haveScore: Int? = null, pack: Season? = null): PickCore.Refusal? =
        rules.prefs(pack).refusal(s) ?: when {
            if (pack != null) s.seeders == null || s.seeders < rules.packMinSeeders else s.seeders != null && s.seeders < rules.minSeeders -> PickCore.Refusal.SEEDERS
            s.infoHash != null && s.infoHash.lowercase() in blocked -> PickCore.Refusal.BLOCKED
            // A whole-season torrent without a file index would be filed as one episode, whatever its files are.
            if (pack != null) s.pack?.holds(pack.number, pack.episodes) != true else s.torrent && s.seasonPack && s.fileIdx == null -> PickCore.Refusal.WHOLE_SEASON
            haveScore != null && !rules.choice.beats(s.quality, haveScore) -> PickCore.Refusal.NOT_BETTER
            else -> null
        }

    /** The releases that may be grabbed, best first; of the packs, those that say what they are before those that only look like one. */
    fun acceptable(streams: List<StremioCore.Stream>, rules: Rules, blocked: Set<String>, haveScore: Int? = null, pack: Season? = null): List<StremioCore.Stream> =
        StremioCore.rank(if (pack == null) streams else streams.filter { it.seasonPack }, rules.prefs(pack)).filter { refusal(it, rules, blocked, haveScore, pack) == null }
            .let { ok -> if (pack == null) ok else ok.sortedBy { it.guessedPack } }

    /** The smallest release that is only refused for being larger than the settings like; null when none is. */
    fun smallest(streams: List<StremioCore.Stream>, rules: Rules, blocked: Set<String>): StremioCore.Stream? =
        acceptable(streams, rules.copy(choice = rules.choice.upToGb(0)), blocked).filter { it.seeders != 0 && it.sizeBytes != null }.minByOrNull { it.sizeBytes!! }

    /** What [wanted] of the [episodes] in a season's torrent take: an addon gives the size of one episode when it names a file, else that of the whole. 0: not known. */
    fun packBytes(s: StremioCore.Stream, episodes: Int, wanted: Int): Long {
        val size = s.sizeBytes ?: return 0
        return if (s.fileIdx != null) size * maxOf(wanted, 1) else if (episodes > 0 && wanted in 1 until episodes) size / episodes * wanted else size
    }

    /** A file in the library below the user's goal may be replaced by a better release. */
    fun needsUpgrade(haveScore: Int?, rules: Rules): Boolean = rules.choice.needsUpgrade(haveScore)

    /** Upgrades are only worth searching soon after an episode aired: that is when better releases appear. */
    fun upgradeWindow(e: Episode, now: Long) = e.released != null && now - e.released < 14 * DAY

    /** How long an episode list stays good, given when its episodes came out: short around an episode's day, long for a show with nothing near. */
    fun checkDelay(released: List<Long>, now: Long): Long = if (released.any { it > now - 2 * DAY && it < now + DAY }) CHECK_MS else QUIET_CHECK_MS

    // --- downloads that go wrong -------------------------------------------------------------------

    const val EMPTY_MS = 20 * 60_000L
    const val NOBODY_MS = 5 * 60_000L

    enum class Verdict { OK, MISSING, STALLED, ERROR, NOBODY }

    /**
     * Whether a download started by the tracker has failed: its torrent is gone from a client that is
     * answering, its client gave up on it ([broken], with a disk that is fine), or nothing has moved for [stallMs]. One that
     * never began ([empty], while the network is known to work) is not waited for that long, and one that has nobody
     * connected and not even its file list ([nobody]) hardly at all: nobody shares it.
     */
    fun verdict(now: Long, added: Long, progressAt: Long, torrentFound: Boolean, clientAnswering: Boolean, stallMs: Long, broken: Boolean = false, empty: Boolean = false, nobody: Boolean = false): Verdict = when {
        !clientAnswering -> Verdict.OK
        !torrentFound -> if (now - added > 10 * 60_000L) Verdict.MISSING else Verdict.OK
        broken && now - progressAt > 10 * 60_000L -> Verdict.ERROR
        empty && nobody && now - progressAt > NOBODY_MS -> Verdict.NOBODY
        now - progressAt > if (empty) minOf(stallMs, EMPTY_MS) else stallMs -> Verdict.STALLED
        else -> Verdict.OK
    }

    // --- calendar -------------------------------------------------------------------------------

    data class CalendarEntry(val series: String, val name: String, val season: Int, val episode: Int, val title: String, val released: Long, val state: Status)

    /** Entries from [daysBack] ago to [daysAhead] ahead, earliest first. */
    fun calendar(entries: List<CalendarEntry>, now: Long, daysBack: Int, daysAhead: Int): List<CalendarEntry> =
        entries.filter { it.released >= now - daysBack * DAY && it.released <= now + daysAhead * DAY }
            .sortedWith(compareBy({ it.released }, { it.name }, { it.season }, { it.episode }))

    /** "2024-05-12" for grouping a calendar by day (UTC, as the air dates are). */
    fun day(ms: Long): String = java.time.Instant.ofEpochMilli(ms).atZone(ZoneOffset.UTC).toLocalDate().toString()

    // --- merging ---------------------------------------------------------------------------------

    /** Episodes in [fresh] that [old] did not know: new on the list. */
    fun added(old: List<Episode>, fresh: List<Episode>): List<Episode> {
        val known = old.map { it.key }.toSet()
        return fresh.filter { it.key !in known }
    }

    /** A blocklist entry older than this is forgotten. */
    const val BLOCK_MS = 60 * DAY
}
