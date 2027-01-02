package com.aurel.home

/**
 * What is particular to anime: which titles are anime, an anime addon's lists turned into the titles the rest of the app
 * knows (by their IMDb ids), who releases anime, and episodes numbered from the first one ("Show - 1085"). Pure Kotlin, unit tested.
 */
object AnimeCore {
    fun isAnime(genres: List<String>, country: String?) = genres.any { it.equals("anime", true) } ||
        genres.any { it.equals("animation", true) } && country?.contains("japan", true) == true

    // --- the lists of an anime addon ---------------------------------------------------------------

    private val SEASON = Regex("""(?i)[\s:\-–]*\b(?:(?:the )?final season|\d{1,2}(?:st|nd|rd|th) season|season \d{1,2}|part \d)\b.*$""")

    /** "Attack on Titan Season 2" is the show "Attack on Titan": the app keeps seasons together. */
    fun showName(name: String) = name.replace(SEASON, "").ifBlank { name }

    /** Each season has an entry of its own in such a list: one title per IMDb id, and none without one. */
    fun titles(list: List<StremioCore.MetaPreview>): List<StremioCore.MetaPreview> = list.mapNotNull { m ->
        val id = (m.imdb ?: m.id).takeIf { OrganizerCore.IMDB.matches(it) } ?: return@mapNotNull null
        if (m.type != "movie" && m.type != "series") return@mapNotNull null
        m.copy(id = id, name = if (m.type == "series") showName(m.name) else m.name)
    }.distinctBy { it.type + ":" + it.id }

    // --- who releases it ----------------------------------------------------------------------------

    /** What a group is known for. */
    enum class Kind { SIMULCAST, MULTI_SUB, SMALL, DUAL, DISC }

    val GROUPS: Map<String, Kind> = linkedMapOf(
        "SubsPlease" to Kind.SIMULCAST, "Erai-raws" to Kind.SIMULCAST, "HorribleSubs" to Kind.SIMULCAST,
        "ToonsHub" to Kind.MULTI_SUB, "NanDesuKa" to Kind.MULTI_SUB, "Tsundere-Raws" to Kind.MULTI_SUB, "VARYG" to Kind.MULTI_SUB, "NC-Raws" to Kind.MULTI_SUB,
        "Judas" to Kind.SMALL, "EMBER" to Kind.SMALL, "ASW" to Kind.SMALL, "DKB" to Kind.SMALL, "Anime Time" to Kind.SMALL,
        "Yameii" to Kind.DUAL, "Golumpa" to Kind.DUAL, "Tenrai-Sensei" to Kind.DUAL, "Trix" to Kind.DUAL,
        "VCB-Studio" to Kind.DISC, "Beatrice-Raws" to Kind.DISC, "Moozzi2" to Kind.DISC,
    )

    /** The sites anime torrents come from, as the addons call them. */
    val SITES = listOf("NyaaSi", "AnimeTosho", "TokyoTosho", "AniDex", "nekoBT", "HorribleSubs", "ThePirateBay", "1337x", "TorrentGalaxy", "EXT", "Rutracker")

    val DEFAULT_GROUPS = listOf("SubsPlease", "Erai-raws", "Judas")
    val DEFAULT_SITES = listOf("NyaaSi")

    /** At most this many of the groups that showed up in searches are remembered, the latest first. */
    const val SEEN_MAX = 60

    /** [seen] with the groups of a search that aren't known yet. */
    fun remember(seen: List<String>, found: List<String>): List<String> {
        val known = (GROUPS.keys + seen).map(MediaNameCore::plain).toSet()
        val fresh = found.filter { MediaNameCore.plain(it).length >= 2 && ',' !in it && MediaNameCore.plain(it) !in known }.distinctBy(MediaNameCore::plain)
        return (fresh + seen).take(SEEN_MAX)
    }

    // --- numbering from the first episode -----------------------------------------------------------

    /**
     * Where a season lies when episodes are counted from the show's first one: [before] episodes come earlier and its own go up to
     * [count]. [absolute]: the torrent at hand is known to count that way.
     */
    data class Span(val before: Int, val count: Int, val absolute: Boolean = false)

    /** The [season] among all [episodes] (season to number); null when there is none of it. */
    fun span(episodes: List<Pair<Int, Int>>, season: Int): Span? {
        val own = episodes.filter { it.first == season && season > 0 }
        if (own.isEmpty()) return null
        return Span(episodes.filter { it.first in 1 until season }.distinct().size, own.maxOf { it.second })
    }

    /** Whether the numbers of a torrent's files count from the first episode: they reach past the season, into its place in the show. */
    fun absolute(numbers: List<Int>, span: Span) = span.before > 0 && numbers.any { it > span.count } && numbers.any { it - span.before in 1..span.count }

    /** The episode of the season that a file's number stands for; null when it is of another season. */
    fun local(number: Int, span: Span): Int? =
        (if (span.before > 0 && (span.absolute || number > span.count)) number - span.before else number).takeIf { it in 1..span.count }
}
