package com.aurel.home

/**
 * A search by hand, looked through: what each release says of itself, narrowed and ordered by any of it. Only what
 * the results at hand hold is offered. Pure Kotlin, unit tested.
 */
object ReleaseViewCore {
    enum class Facet { QUALITY, SIZE, CODEC, SOURCE, GROUP, SITE, SUBTITLES, AUDIO, LANGUAGE, HDR, ADDON }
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

    private val MULTI_SUBS = Regex("""(?i)multi[ ._-]?subs?(?![a-z])|(?<![a-z])msubs(?![a-z])|multi(?:ple)?[ ._-]?subtitles?""")
    private val ARABIC_SUBS = Regex("""(?i)(?<![a-z])ar(?:a|abic)?[ ._-]?sub""")
    private val ENGLISH_SUBS = Regex("""(?i)(?<![a-z])(?:eng?[ ._-]?|english[ ._-]?)sub|(?<![a-z])esubs?(?![a-z])""")
    private val FRENCH_SUBS = Regex("""(?i)(?<![a-z])(?:vostfr|subfrench)(?![a-z])""")
    private val DUAL_AUDIO = Regex("""(?i)(?<![a-z])dual(?![a-z])""")
    private val MULTI_AUDIO = Regex("""(?i)multi[ ._-]?(?:audio|dubs?)(?![a-z])|(?<![a-z])multi(?![a-z]|[ ._-]?sub)""")
    private val DUBBED = Regex("""(?i)(?<![a-z])(?:dubbed|(?:eng?|english)[ ._-]?dub)(?![a-z])""")
    // "[ENG][POR-BR][ARA]": the subtitles of a release that carries many.
    private val BRACKET_CODE = Regex("""\[([A-Z]{3})(?:-[A-Z]{2})?]""")
    private val CODES = mapOf("ENG" to "en", "ARA" to "ar", "FRE" to "fr", "GER" to "de", "SPA" to "es", "POR" to "pt", "ITA" to "it", "RUS" to "ru", "JPN" to "ja", "CHI" to "zh", "KOR" to "ko")
    private val WORDS = mapOf("french" to "fr", "truefrench" to "fr", "vff" to "fr", "vfq" to "fr", "german" to "de", "spanish" to "es", "latino" to "es", "castellano" to "es",
        "italian" to "it", "russian" to "ru", "japanese" to "ja", "korean" to "ko", "hindi" to "hi", "arabic" to "ar")
    /** Flags are how some addons name the languages: the country's language. */
    private val FLAGS = mapOf("GB" to "en", "US" to "en", "SA" to "ar", "AE" to "ar", "EG" to "ar", "JP" to "ja", "FR" to "fr", "DE" to "de", "ES" to "es", "MX" to "es",
        "IT" to "it", "RU" to "ru", "PT" to "pt", "BR" to "pt", "IN" to "hi", "CN" to "zh", "KR" to "ko", "TR" to "tr", "ID" to "id", "TH" to "th", "VN" to "vi",
        "PL" to "pl", "NL" to "nl", "SE" to "sv", "DK" to "da", "NO" to "no", "FI" to "fi", "GR" to "el", "IL" to "he", "IR" to "fa", "UA" to "uk", "CZ" to "cs", "HU" to "hu", "RO" to "ro", "MY" to "ms")

    private fun flags(text: String): List<String> = buildList {
        var first: Char? = null
        var i = 0
        while (i < text.length) {
            val c = text.codePointAt(i); i += Character.charCount(c)
            // A flag is two "regional indicator" letters.
            if (c !in 0x1F1E6..0x1F1FF) { first = null; continue }
            val letter = 'A' + (c - 0x1F1E6)
            val before = first
            if (before == null) first = letter else { FLAGS["$before$letter"]?.let(::add); first = null }
        }
    }

    private val NOT_A_GROUP = Regex("""(?i)\d+|\d{3,4}[pi]|x26[45]|hevc|dl|raws?""")

    /** Who released [s]: the name of [known] it goes by, else what its own name says; null when it doesn't. */
    fun group(s: StremioCore.Stream, known: List<String>): String? =
        known.firstOrNull { PickCore.matches(it, s) }
            ?: MediaNameCore.parse(s.release).releaseGroup?.trim()?.takeIf { it.length in 2..24 && !NOT_A_GROUP.matches(it) }

    fun read(index: Int, s: StremioCore.Stream, known: List<String>): Release {
        val text = "${s.release}\n${s.name}\n${s.title}"
        val q = s.quality
        val subs = linkedSetOf<String>()
        if (MULTI_SUBS.containsMatchIn(text)) { subs += MULTI; BRACKET_CODE.findAll(text).mapNotNullTo(subs) { CODES[it.groupValues[1]] } }
        if (ARABIC_SUBS.containsMatchIn(text)) subs += "ar"
        if (ENGLISH_SUBS.containsMatchIn(text)) subs += "en"
        if (FRENCH_SUBS.containsMatchIn(text)) subs += "fr"
        val audio = listOfNotNull(DUAL.takeIf { DUAL_AUDIO.containsMatchIn(text) }, MULTI.takeIf { MULTI_AUDIO.containsMatchIn(text) }, DUB.takeIf { DUBBED.containsMatchIn(text) })
        val languages = (MediaNameCore.parse(s.release).languages.mapNotNull { WORDS[it] } + flags(text)).distinct()
        val values = buildMap {
            put(Facet.QUALITY, listOf(PickCore.resolutionOf(q).toString()))
            put(Facet.CODEC, listOf(PickCore.codecOf(q)))
            s.sizeBytes?.let { put(Facet.SIZE, listOf(sizeStep(it).toString())) }
            q.source?.let { put(Facet.SOURCE, listOf(it)) }
            group(s, known)?.let { put(Facet.GROUP, listOf(it)) }
            s.site?.let { put(Facet.SITE, listOf(it)) }
            if (subs.isNotEmpty()) put(Facet.SUBTITLES, subs.toList())
            if (audio.isNotEmpty()) put(Facet.AUDIO, audio)
            if (languages.isNotEmpty()) put(Facet.LANGUAGE, languages)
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
            else counts.sortedWith(compareByDescending<Pair<String, Int>> { it.second }.thenBy { it.first.lowercase() })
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
