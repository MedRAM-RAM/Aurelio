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

    data class Choice(
        /** What may be taken, first choice first. Never empty. */
        val resolutions: List<Int> = listOf(1080, 720, 480, 0),
        /** The same for codecs; empty: they are all the same to the user. */
        val codecs: List<String> = emptyList(),
        /** How long to hold on for the first choice when only something else is out; 0: take it at once. */
        val waitMinutes: Int = 0,
        /** The largest movie or episode, 0: no limit. */
        val maxGb: Int = 0,
        /** A repaired release (REPACK, PROPER) goes before its equals, whatever their source and seeders. */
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

        /** Nothing better can come out: the first resolution, in the first codec when they are ranked. */
        fun isFirst(q: MediaNameCore.Quality) = rank(q) == 0 && codecRank(q) == 0

        fun needsUpgrade(haveScore: Int?): Boolean = upgrade && haveScore != null && goal > 0 &&
            haveScore < MediaNameCore.Quality(resolution = goal).score && rank(resolutionOf(haveScore)) > rank(goal)

        /** Whether [q] may replace a file with [haveScore]: never one of a resolution the user likes less. */
        fun beats(q: MediaNameCore.Quality, haveScore: Int): Boolean =
            q.score > haveScore && resolutionOf(haveScore).let { it == resolutionOf(q) || rank(q) < rank(it) }

        fun json(): JSONObject = JSONObject().put("res", JSONArray(resolutions)).put("codec", JSONArray(codecs)).put("wait", waitMinutes)
            .put("gb", maxGb).put("fixed", fixedFirst).put("upgrade", upgrade).put("cutoff", cutoff)
    }

    /** A saved choice; what is missing or makes no sense is as in [Choice]. Null when it isn't one at all. */
    fun parse(text: String?): Choice? = text?.let { runCatching { JSONObject(it) }.getOrNull() }?.let(::parse)

    fun parse(o: JSONObject): Choice {
        val d = Choice()
        fun list(k: String) = o.optJSONArray(k)?.let { a -> (0 until a.length()).map { a.opt(it) } }.orEmpty().distinct()
        return Choice(
            list("res").mapNotNull { (it as? Number)?.toInt() }.filter { it in RESOLUTIONS }.ifEmpty { d.resolutions },
            list("codec").mapNotNull { it as? String }.filter { it in CODECS },
            o.optInt("wait").coerceIn(0, MOVIE_WAITS.last()), o.optInt("gb").coerceIn(0, 500),
            o.optBoolean("fixed", true), o.optBoolean("upgrade", true), o.optInt("cutoff", d.cutoff).takeIf { it in RESOLUTIONS && it > 0 } ?: d.cutoff,
        )
    }

    /** Everything up to [max], largest first (0: no limit). */
    fun upTo(max: Int): List<Int> = RESOLUTIONS.filter { max <= 0 || it <= max }

    /** The choice the settings of 1.1.2 and older stand for: a largest resolution and one of three codec wishes. */
    fun fromOld(maxResolution: Int, maxGb: Int, codec: String, upgrade: Boolean, cutoff: Int) = Choice(
        upTo(maxResolution), when (codec) { "hevc" -> listOf(HEVC, AV1, AVC, OTHER); "avc" -> listOf(AVC, OTHER); else -> emptyList() },
        maxGb = maxGb, upgrade = upgrade && cutoff > 0, cutoff = cutoff.takeIf { it > 0 } ?: 1080,
    )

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

    fun preset(p: Preset, movie: Boolean): Choice = when (p) {
        Preset.SMALL -> Choice(listOf(720, 480, 0), listOf(HEVC, AV1, AVC, OTHER), if (movie) 360 else 120, if (movie) 3 else 1, cutoff = 720)
        Preset.BALANCED -> Choice()
        Preset.BEST -> Choice(listOf(2160, 1080, 720), waitMinutes = if (movie) 1440 else 720, cutoff = 2160)
    }

    fun presetOf(c: Choice, movie: Boolean): Preset? = Preset.values().firstOrNull { preset(it, movie) == c }

    // --- changing a list --------------------------------------------------------------------------

    /** [list] with [item] at [to]. */
    fun <T> move(list: List<T>, item: T, to: Int): List<T> = if (item !in list) list else (list - item).let { it.toMutableList().apply { add(to.coerceIn(0, it.size), item) } }

    /** Takes [item] in as the last choice, or leaves it out; the last one left stays. */
    fun <T> toggle(list: List<T>, item: T): List<T> = if (item !in list) list + item else if (list.size > 1) list - item else list

    // --- why a release is not taken -----------------------------------------------------------------

    enum class Refusal { CAMERA, RESOLUTION, CODEC, SIZE, HDR, DUBBED, WORD, SEEDERS, BLOCKED, WHOLE_SEASON, NOT_BETTER;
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
    fun examples(movie: Boolean): List<StremioCore.Stream> = listOf(
        Triple("2160p.WEB-DL.HDR.x265", 14.0, 5.5), Triple("1080p.WEB-DL.x264", 5.2, 2.4), Triple("1080p.WEBRip.x265", 2.1, 0.8),
        Triple("1080p.WEB-DL.AV1", 1.7, 0.6), Triple("720p.WEB-DL.x264", 1.4, 0.7),
    ).mapIndexed { i, (name, film, episode) ->
        StremioCore.Stream("", "", name, "$i".repeat(40), 0, null, null, emptyList(), 50, ((if (movie) film else episode) * (1L shl 30)).toLong(), MediaNameCore.quality(name))
    }
}
