package com.aurel.home

import org.json.JSONArray
import org.json.JSONObject

/**
 * Which release is taken, in the user's own order. Movies and shows each have a [Choice], and a monitored title may
 * have its own. The resolution decides first, then the codec, then the words, the source and the seeders
 * ([StremioCore.rank]). Pure Kotlin, unit tested.
 */
object PickCore {
    /** What a release can be in the settings; 0: its name doesn't say. */
    val RESOLUTIONS = listOf(2160, 1080, 720, 480, 0)
    const val AV1 = "av1"; const val HEVC = "hevc"; const val AVC = "avc"; const val OTHER = "other"
    val CODECS = listOf(HEVC, AV1, AVC, OTHER)

    /** The times [Choice.waitMinutes] offers; a show's next episode is out before a longer one ends. */
    val SHOW_WAITS = listOf(0, 30, 60, 120, 360, 720, 1440, 2880)
    val MOVIE_WAITS = listOf(0, 60, 360, 720, 1440, 2880, 4320, 10080)

    fun resolutionOf(q: MediaNameCore.Quality) = when {
        q.resolution >= 2160 -> 2160; q.resolution >= 1080 -> 1080; q.resolution >= 720 -> 720; q.resolution > 0 -> 480; else -> 0
    }

    /** The resolution of a file from the score kept when it was filed; null for a camera recording. A disc of an unnamed or SD resolution can be taken for the next one up. */
    fun resolutionOf(score: Int): Int? = when { score < 0 -> null; score >= 400 -> 2160; score >= 300 -> 1080; score >= 200 -> 720; score < 150 -> 480; else -> 0 }

    fun codecOf(q: MediaNameCore.Quality) = when (q.codec) { "AV1" -> AV1; "x265" -> HEVC; "x264" -> AVC; else -> OTHER }

    /** The smallest, the preferred and the largest size in MB; 0: none. */
    data class Size(val min: Int = 0, val like: Int = 0, val max: Int = 0) {
        fun refusal(bytes: Long?): Refusal? = when {
            bytes == null -> null
            max > 0 && bytes > max * MB -> Refusal.SIZE
            min > 0 && bytes < min * MB -> Refusal.SMALL
            else -> null
        }

        /** How far [bytes] is from the preferred size: twice or half of it costs as much as a much worse source. */
        fun distance(bytes: Long?): Int = if (like <= 0 || bytes == null || bytes <= 0) 0
            else minOf(180, (kotlin.math.abs(kotlin.math.ln(bytes.toDouble() / (like * MB))) / kotlin.math.ln(2.0) * 90).toInt())
    }
    private const val MB = 1L shl 20

    /** The sizes the settings offer, in MB. */
    val MOVIE_SIZES = listOf(200, 300, 400, 500, 700, 900) + listOf(1.0, 1.25, 1.5, 1.75, 2.0, 2.5, 3.0, 4.0, 5.0, 6.0, 8.0, 10.0, 12.0, 15.0, 20.0, 25.0, 30.0, 40.0, 50.0, 60.0, 80.0).map { (it * 1024).toInt() }
    val SHOW_SIZES = listOf(50, 100, 150, 200, 250, 300, 350, 400, 500, 600, 700, 800) + listOf(1.0, 1.25, 1.5, 2.0, 2.5, 3.0, 4.0, 5.0, 6.0, 8.0, 10.0, 15.0, 20.0, 30.0).map { (it * 1024).toInt() }

    // --- who released it ---------------------------------------------------------------------------

    /** The release groups the settings offer, and the other names they go by. */
    private val ALIASES = mapOf(
        "YTS" to listOf("yts", "yify", "ytsmx", "ytsam", "ytslt", "ytsag", "ytsbz"), "QxR" to listOf("qxr", "tigole", "silence", "sampa", "ghost", "panda"),
        "RARBG" to listOf("rarbg", "rartv"), "GalaxyRG" to listOf("galaxyrg", "galaxyrg265", "galaxytv", "tgx"), "SubsPlease" to listOf("subsplease"), "Erai-raws" to listOf("erairaws"),
    )
    val MOVIE_GROUPS = listOf("YTS", "PSA", "QxR", "RARBG", "GalaxyRG", "FLUX", "NTb", "CMRG", "SPARKS", "FraMeSToR")
    val SHOW_GROUPS = listOf("MeGusta", "PSA", "ELiTE", "GalaxyRG", "FLUX", "NTb", "CAKES", "ETHEL", "Kitsune", "playWEB", "SubsPlease", "Erai-raws")
    fun offeredGroups(movie: Boolean) = if (movie) MOVIE_GROUPS else SHOW_GROUPS

    /** The sites the settings offer, as the addons call them. */
    fun offeredSites(movie: Boolean) = (if (movie) listOf("YTS") else listOf("EZTV")) +
        listOf("1337x", "TorrentGalaxy", "ThePirateBay", "RARBG", "KickassTorrents", "MagnetDL", "EXT", "Rutracker", "Rutor") + if (movie) emptyList() else listOf("NyaaSi", "HorribleSubs")

    fun matches(group: String, s: StremioCore.Stream): Boolean {
        val names = ALIASES[group] ?: listOf(MediaNameCore.plain(group))
        // YTS leaves its name out of many of its releases; its site doesn't.
        return names.any { it in s.groups } || (group == "YTS" && s.site?.let(MediaNameCore::plain)?.startsWith("yts") == true)
    }

    data class Choice(
        /** What may be taken, first choice first. Never empty. */
        val resolutions: List<Int> = listOf(1080, 720, 480, 0),
        /** The same for codecs; empty: they are all the same to the user. */
        val codecs: List<String> = emptyList(),
        /** How long to hold on for the first choice when only something else is out; 0: take it at once. */
        val waitMinutes: Int = 0,
        /** Who should have released it, first choice first ([GROUPS], or a name the user wrote); the others come after them. */
        val groups: List<String> = emptyList(),
        /** The same for the sites torrents come from. */
        val sites: List<String> = emptyList(),
        /** The size of a movie or an episode, by resolution. */
        val sizes: Map<Int, Size> = emptyMap(),
        /** A repaired release (REPACK, PROPER) goes before its equals, whatever their source. */
        val fixedFirst: Boolean = true,
        /** Replace a file below [goal] when a better release appears. */
        val upgrade: Boolean = true,
        val cutoff: Int = 1080,
    ) {
        /** The resolution after which a file is left alone. */
        val goal: Int get() = if (cutoff in resolutions) cutoff else resolutions.firstOrNull { it > 0 } ?: 0

        fun rank(resolution: Int?): Int = resolutions.indexOf(resolution).let { if (it < 0) Int.MAX_VALUE else it }
        fun rank(q: MediaNameCore.Quality): Int = rank(resolutionOf(q))
        fun codecRank(q: MediaNameCore.Quality): Int = if (codecs.isEmpty()) 0 else codecs.indexOf(codecOf(q)).let { if (it < 0) Int.MAX_VALUE else it }

        fun groupRank(s: StremioCore.Stream): Int = if (groups.isEmpty()) 0 else groups.indexOfFirst { matches(it, s) }.let { if (it < 0) groups.size else it }
        fun siteRank(s: StremioCore.Stream): Int = if (sites.isEmpty()) 0 else s.site?.let(MediaNameCore::plain).let { p -> sites.indexOfFirst { MediaNameCore.plain(it) == p } }.let { if (it < 0) sites.size else it }

        /** The sizes for [q]'s resolution; a release that doesn't say its own is held to the first choice's. */
        fun size(q: MediaNameCore.Quality): Size = size(resolutionOf(q))
        fun size(resolution: Int): Size = sizes[if (resolution > 0) resolution else resolutions.firstOrNull { it > 0 } ?: 0] ?: Size()
        fun withSize(resolution: Int, s: Size): Choice = copy(sizes = if (s == Size()) sizes - resolution else sizes + (resolution to s))
        /** The same largest size for every resolution, in GB (0: no limit). */
        fun upToGb(gb: Int): Choice = copy(sizes = if (gb <= 0) sizes.mapValues { it.value.copy(max = 0) }.filterValues { it != Size() }
            else RESOLUTIONS.filter { it > 0 }.associateWith { r -> (sizes[r] ?: Size()).let { Size(minOf(it.min, gb * 1024), minOf(it.like, gb * 1024), gb * 1024) } })

        /** Nothing better can come out: the first resolution, in the first codec when they are ranked. */
        fun isFirst(q: MediaNameCore.Quality) = rank(q) == 0 && codecRank(q) == 0

        fun needsUpgrade(haveScore: Int?): Boolean = upgrade && haveScore != null && goal > 0 &&
            haveScore < MediaNameCore.Quality(resolution = goal).score && rank(resolutionOf(haveScore)) > rank(goal)

        /** Whether [q] may replace a file with [haveScore]: never one of a resolution the user likes less. */
        fun beats(q: MediaNameCore.Quality, haveScore: Int): Boolean =
            q.score > haveScore && resolutionOf(haveScore).let { it == resolutionOf(q) || rank(q) < rank(it) }

        fun json(): JSONObject = JSONObject().put("res", JSONArray(resolutions)).put("codec", JSONArray(codecs)).put("wait", waitMinutes)
            .put("groups", JSONArray(groups)).put("sites", JSONArray(sites))
            .put("size", JSONObject().also { o -> sizes.forEach { (r, s) -> o.put("$r", JSONArray(listOf(s.min, s.like, s.max))) } })
            .put("fixed", fixedFirst).put("upgrade", upgrade).put("cutoff", cutoff)
    }

    /** A saved choice; what is missing or makes no sense is as in [Choice]. Null when it isn't one at all. */
    fun parse(text: String?, movie: Boolean): Choice? = text?.let { runCatching { JSONObject(it) }.getOrNull() }?.let { parse(it, movie) }

    fun parse(o: JSONObject, movie: Boolean): Choice {
        val d = Choice()
        fun list(k: String) = o.optJSONArray(k)?.let { a -> (0 until a.length()).map { a.opt(it) } }.orEmpty().distinct()
        fun names(k: String) = list(k).mapNotNull { (it as? String)?.trim()?.take(30)?.takeIf { n -> MediaNameCore.plain(n).length >= 2 } }.distinctBy(MediaNameCore::plain).take(30)
        val resolutions = list("res").mapNotNull { (it as? Number)?.toInt() }.filter { it in RESOLUTIONS }.ifEmpty { d.resolutions }
        // 1.1.3 knew no groups: what the ready-made choice of the same kind has.
        val usual = preset(if (resolutions.first() == 2160) Preset.BEST else Preset.BALANCED, movie)
        val size = o.optJSONObject("size")
        val choice = Choice(
            resolutions, list("codec").mapNotNull { it as? String }.filter { it in CODECS },
            o.optInt("wait").coerceIn(0, MOVIE_WAITS.last()),
            if (o.has("groups")) names("groups") else usual.groups, if (o.has("sites")) names("sites") else usual.sites,
            RESOLUTIONS.mapNotNull { r ->
                val a = size?.optJSONArray("$r") ?: return@mapNotNull null
                val (min, like, max) = (0..2).map { a.optInt(it).coerceIn(0, 500 * 1024) }
                val low = if (max in 1..min) 0 else min
                Size(low, if (like > 0) maxOf(like, low).let { if (max > 0) minOf(it, max) else it } else 0, max).takeIf { it != Size() }?.let { r to it }
            }.toMap(),
            o.optBoolean("fixed", true), o.optBoolean("upgrade", true), o.optInt("cutoff", d.cutoff).takeIf { it in RESOLUTIONS && it > 0 } ?: d.cutoff,
        )
        return if (size == null && o.optInt("gb") > 0) choice.upToGb(o.optInt("gb").coerceAtMost(500)) else choice
    }

    /** Everything up to [max], largest first (0: no limit). */
    fun upTo(max: Int): List<Int> = RESOLUTIONS.filter { max <= 0 || it <= max }

    /** The choice the settings of 1.1.2 and older stand for: a largest resolution and one of three codec wishes. */
    fun fromOld(maxResolution: Int, maxGb: Int, codec: String, upgrade: Boolean, cutoff: Int, movie: Boolean) = preset(Preset.BALANCED, movie).copy(
        resolutions = upTo(maxResolution), codecs = when (codec) { "hevc" -> listOf(HEVC, AV1, AVC, OTHER); "avc" -> listOf(AVC, OTHER); else -> emptyList() },
        upgrade = upgrade && cutoff > 0, cutoff = cutoff.takeIf { it > 0 } ?: 1080,
    ).upToGb(maxGb)

    /** A title's own limits of 1.1.2 and older ("maxRes", "cutoff", "upgrade") over the settings. */
    fun withOld(base: Choice, o: JSONObject): Choice {
        val max = o.optInt("maxRes", -1)
        return base.copy(
            resolutions = if (max < 0) base.resolutions else upTo(max),
            cutoff = o.optInt("cutoff", -1).takeIf { it > 0 } ?: base.cutoff,
            upgrade = o.optInt("cutoff", -1) != 0 && o.optBoolean("upgrade", base.upgrade),
        )
    }

    // --- ready-made choices ----------------------------------------------------------------------

    enum class Preset { SMALL, BALANCED, BEST }

    /** With [anime], from those who release anime, whatever the choice takes otherwise. */
    fun preset(p: Preset, movie: Boolean, anime: Boolean = false): Choice =
        preset0(p, movie).let { if (anime) it.copy(groups = AnimeCore.DEFAULT_GROUPS, sites = AnimeCore.DEFAULT_SITES) else it }

    private fun preset0(p: Preset, movie: Boolean): Choice = when (p) {
        Preset.SMALL -> Choice(listOf(720, 480, 0), listOf(HEVC, AV1, AVC, OTHER), if (movie) 360 else 120, usualGroups(movie), usualSites(movie),
            if (movie) mapOf(720 to Size(0, 900, 2048), 480 to Size(0, 700, 2048)) else mapOf(720 to Size(0, 300, 1024), 480 to Size(0, 200, 1024)), cutoff = 720)
        Preset.BALANCED -> Choice(groups = usualGroups(movie), sites = usualSites(movie))
        Preset.BEST -> Choice(listOf(2160, 1080, 720), waitMinutes = if (movie) 1440 else 720, groups = if (movie) listOf("FraMeSToR", "FLUX", "NTb", "CMRG") else listOf("FLUX", "NTb", "CAKES"), cutoff = 2160)
    }

    private fun usualGroups(movie: Boolean) = if (movie) listOf("YTS", "PSA", "QxR") else listOf("MeGusta", "PSA", "ELiTE")
    private fun usualSites(movie: Boolean) = if (movie) listOf("YTS") else listOf("EZTV")

    fun presetOf(c: Choice, movie: Boolean, anime: Boolean = false): Preset? = Preset.values().firstOrNull { preset(it, movie, anime) == c }

    // --- changing a list --------------------------------------------------------------------------

    /** [list] with [item] at [to]. */
    fun <T> move(list: List<T>, item: T, to: Int): List<T> = if (item !in list) list else (list - item).let { it.toMutableList().apply { add(to.coerceIn(0, it.size), item) } }

    /** Takes [item] in as the last choice, or leaves it out; the last one left stays. */
    fun <T> toggle(list: List<T>, item: T): List<T> = if (item !in list) list + item else if (list.size > 1) list - item else list

    // --- why a release is not taken -----------------------------------------------------------------

    enum class Refusal { FAKE, CAMERA, AUDIO, SUBS, RESOLUTION, CODEC, SIZE, SMALL, HDR, DUBBED, WORD, SEEDERS, BLOCKED, WHOLE_SEASON, NOT_BETTER;
        val key get() = name.lowercase()
    }

    // --- waiting for better -------------------------------------------------------------------------

    /** Better releases of an episode come within days; those of a movie (the disc after the web release) within months. */
    const val SHOW_NEW_MS = 7 * SeriesCore.DAY
    const val MOVIE_NEW_MS = 180 * SeriesCore.DAY

    /**
     * Until when to hold on, now that [best] is the best there is; 0: take it. The time counts from [firstSeen], when
     * something that fits was found first. An old title has nothing better on its way, so it never waits.
     */
    fun holdUntil(c: Choice, best: MediaNameCore.Quality, firstSeen: Long, released: Long?, movie: Boolean, now: Long): Long {
        if (c.waitMinutes <= 0 || c.isFirst(best)) return 0
        if (released == null || now - released > if (movie) MOVIE_NEW_MS else SHOW_NEW_MS) return 0
        val until = firstSeen + c.waitMinutes * 60_000L
        return if (until > now) until else 0
    }

    /** When to look again while holding on: as often as for a new episode, and right when the time is up. */
    fun holdDelay(until: Long, now: Long) = (until - now).coerceIn(60_000L, SeriesCore.SEARCH_MS)

    // --- the example on the settings screen ----------------------------------------------------------

    /** Five releases as they typically come out, to show what a choice does with them. */
    fun examples(movie: Boolean, anime: Boolean = false): List<StremioCore.Stream> = (if (anime) listOf(
        Triple("2160p.WEB-DL.x265-ToonsHub", 6.0, 2.6), Triple("1080p.BluRay.x265-Judas", 2.4, 0.5), Triple("1080p.WEB-DL.x264-SubsPlease", 5.0, 1.4),
        Triple("1080p.WEB-DL.AV1-EMBER", 1.7, 0.4), Triple("720p.WEB-DL.x264-Erai", 2.0, 0.7),
    ) else listOf(
        Triple("2160p.WEB-DL.HDR.x265-FLUX", 14.0, 5.5), Triple("1080p.WEB-DL.x264-NTb", 5.2, 2.4), Triple(if (movie) "1080p.WEBRip.x264-YTS" else "1080p.WEB.x265-MeGusta", 2.1, 0.5),
        Triple("1080p.WEB-DL.AV1", 1.7, 0.6), Triple("720p.WEBRip.x265-PSA", 0.9, 0.3),
    )).mapIndexed { i, (name, film, episode) ->
        StremioCore.Stream("", "", name, "$i".repeat(40), 0, null, null, emptyList(), 50, ((if (movie) film else episode) * (1L shl 30)).toLong(), MediaNameCore.quality(name))
    }
}
