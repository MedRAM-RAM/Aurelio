package com.aurel.home

/**
 * A search by hand, looked through: what each release says of itself, narrowed and ordered by any of it. Only what
 * the results at hand hold is offered. Pure Kotlin, unit tested.
 */
object ReleaseViewCore {
    enum class Facet { QUALITY, SIZE, CODEC, SOURCE, GROUP, SITE, SUBTITLES, AUDIO, HDR, ADDON }
    enum class Order { BEST, SEEDERS, LARGEST, SMALLEST, QUALITY }

    /** [values]: none for a facet the release says nothing of. [index]: its place in the search's own order. */
    data class Release(val index: Int, val values: Map<Facet, List<String>>, val size: Long?, val seeders: Int?, val score: Int)

    /** The values of [Facet.SUBTITLES] and [Facet.AUDIO] beside language codes. */
    const val MULTI = "multi"
    const val DUAL = "dual"
    const val DUB = "dub"

    /** [Facet.SIZE]'s values are the places in this: under the first, between two, over the last; in MB. */
    val SIZE_STEPS = listOf(500, 1536, 4096, 10240)

    fun sizeStep(bytes: Long): Int = SIZE_STEPS.indexOfFirst { bytes < it * (1L shl 20) }.let { if (it < 0) SIZE_STEPS.size else it }

    /** Groups whose subtitles are English and whose names don't say it. */
    private val ENGLISH_ONLY = setOf("SubsPlease", "HorribleSubs")
    /** Sites of anime alone: "dual audio" there means Japanese and English. */
    private val ANIME_SITES = setOf("NyaaSi", "AnimeTosho", "TokyoTosho", "AniDex", "nekoBT", "HorribleSubs")
    private val GENERIC = setOf(MULTI, DUAL, DUB)

    private val NOT_A_GROUP = Regex("""(?i)\d+|\d{3,4}[pi]|x26[45]|hevc|dl|raws?""")

    /** Who released [s]: the name of [known] it goes by, else what its own name says; null when it doesn't. */
    fun group(s: StremioCore.Stream, known: List<String>): String? =
        known.firstOrNull { PickCore.matches(it, s) }
            ?: MediaNameCore.parse(s.release).releaseGroup?.trim()?.takeIf { it.length in 2..24 && !NOT_A_GROUP.matches(it) }

    fun read(index: Int, s: StremioCore.Stream, known: List<String>): Release {
        val q = s.quality
        val group = group(s, known)
        val said = LanguageCore.read("${s.release}\n${s.name}\n${s.title}")
        val subs = LinkedHashSet(said.subs)
        if (group in ENGLISH_ONLY) subs += "en"
        if (said.multiSubs) subs += MULTI
        val audio = LinkedHashSet(said.audio)
        if (said.dual && (s.site in ANIME_SITES || group in AnimeCore.GROUPS) && audio.all { it == "ja" }) { audio += "ja"; audio += "en" }
        if (said.dual) audio += DUAL
        if (said.multiAudio) audio += MULTI
        if (said.dubbed && audio.all { it in GENERIC }) audio += DUB
        val values = buildMap {
            put(Facet.QUALITY, listOf(PickCore.resolutionOf(q).toString()))
            put(Facet.CODEC, listOf(PickCore.codecOf(q)))
            s.sizeBytes?.let { put(Facet.SIZE, listOf(sizeStep(it).toString())) }
            q.source?.let { put(Facet.SOURCE, listOf(it)) }
            group?.let { put(Facet.GROUP, listOf(it)) }
            s.site?.let { put(Facet.SITE, listOf(it)) }
            if (subs.isNotEmpty()) put(Facet.SUBTITLES, subs.toList())
            if (audio.isNotEmpty()) put(Facet.AUDIO, audio.toList())
            if (q.hdr) put(Facet.HDR, listOf("HDR"))
            put(Facet.ADDON, listOf(s.addon))
        }
        return Release(index, values, s.sizeBytes, s.seeders, q.score)
    }

    fun matches(r: Release, picked: Map<Facet, String>) = picked.all { (f, v) -> v in r.values[f].orEmpty() }

    /**
     * The values of [facet] among the releases the other choices leave, each with how many have it: qualities and sizes
     * from the largest, the rest by how many.
     */
    fun options(all: List<Release>, picked: Map<Facet, String>, facet: Facet): List<Pair<String, Int>> {
        val others = picked - facet
        val counts = all.filter { matches(it, others) }.flatMap { it.values[facet].orEmpty() }.groupingBy { it }.eachCount().toList()
        return if (facet == Facet.QUALITY || facet == Facet.SIZE) counts.sortedByDescending { it.first.toIntOrNull() ?: 0 }
            // Languages first: "dual audio" and the like name none.
            else counts.sortedWith(compareBy<Pair<String, Int>> { it.first in GENERIC }.thenByDescending { it.second }.thenBy { it.first.lowercase() })
    }

    /** Whether choosing in [facet] can narrow the search: there are two values, or one that not every release has. */
    fun worth(all: List<Release>, facet: Facet): Boolean {
        val values = all.flatMapTo(HashSet()) { it.values[facet].orEmpty() }
        return values.size > 1 || values.size == 1 && all.any { it.values[facet] == null }
    }

    fun view(all: List<Release>, picked: Map<Facet, String>, order: Order): List<Release> {
        val kept = all.filter { matches(it, picked) }
        return when (order) {
            Order.BEST -> kept.sortedBy { it.index }
            Order.SEEDERS -> kept.sortedByDescending { it.seeders ?: -1 }
            Order.LARGEST -> kept.sortedByDescending { it.size ?: -1 }
            Order.SMALLEST -> kept.sortedBy { it.size ?: Long.MAX_VALUE }
            Order.QUALITY -> kept.sortedWith(compareByDescending<Release> { it.score }.thenByDescending { it.seeders ?: -1 })
        }
    }
}
