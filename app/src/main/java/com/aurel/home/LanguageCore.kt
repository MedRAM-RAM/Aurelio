package com.aurel.home

/**
 * The languages a release says it has, what is spoken apart from what is written under it: read from its names ("iTA-ENG",
 * "Sub (Rus Eng)", "Eng Sub") and from the flags some addons add. A guess until the file is read ([TrackCore]). A name doesn't tell a dub from the original sound, so
 * both are [audio]. Pure Kotlin, unit tested.
 */
object LanguageCore {
    /**
     * Codes of languages; [multiSubs], [dual], [multiAudio] and [dubbed] are said with or without naming them. [named]
     * is the sound the names themselves say, [flags] what an addon's flags show, which may be of the sound or the subtitles.
     */
    data class Said(val audio: Set<String>, val subs: Set<String>, val multiSubs: Boolean, val dual: Boolean, val multiAudio: Boolean, val dubbed: Boolean,
                    val named: Set<String> = emptySet(), val flags: Set<String> = emptySet())

    private val WORDS = HashMap<String, String>()
    /** Three letters: a language only in a list of them, beside "sub", "dub" or "audio", or written in capitals. */
    private val CODES = HashMap<String, String>()
    /** Codes that are also words or names: capitals alone are not enough for these. */
    private val LIKE_WORDS = setOf("ara", "spa", "chi", "tel", "dan", "nor", "fin", "pol", "tam", "ind", "hin", "por", "tha", "tur", "ger", "dut", "jap", "lat")

    init {
        fun of(code: String, words: String, codes: String = "") {
            words.split(' ').forEach { WORDS[it] = code }
            codes.split(' ').filter { it.isNotEmpty() }.forEach { CODES[it] = code }
        }
        of("ar", "arabic", "ara"); of("en", "english", "eng"); of("fr", "french truefrench vf vff vfq vf2 vfi", "fre"); of("de", "german", "ger deu")
        of("es", "spanish latino castellano", "spa esp lat"); of("it", "italian", "ita"); of("ru", "russian", "rus"); of("ja", "japanese", "jpn jap")
        of("ko", "korean", "kor"); of("zh", "chinese mandarin cantonese", "chi"); of("hi", "hindi", "hin"); of("pt", "portuguese dublado", "por")
        of("ta", "tamil", "tam"); of("te", "telugu", "tel"); of("ml", "malayalam"); of("kn", "kannada"); of("bn", "bengali")
        of("tr", "turkish", "tur"); of("pl", "polish", "pol"); of("uk", "ukrainian", "ukr"); of("th", "thai", "tha"); of("id", "indonesian", "ind")
        of("nl", "dutch", "dut"); of("sv", "swedish", "swe"); of("da", "danish", "dan"); of("no", "norwegian", "nor"); of("fi", "finnish", "fin")
        of("cs", "czech", "cze"); of("hu", "hungarian", "hun"); of("el", "greek"); of("he", "hebrew"); of("fa", "persian"); of("vi", "vietnamese"); of("ro", "romanian")
    }

    /** Every language a release can be read to have. */
    val languages: Set<String> get() = WORDS.values.toSet()

    /** One word that says a subtitle and its language. */
    private val OWN_SUBS = mapOf("esub" to "en", "esubs" to "en", "vostfr" to "fr", "subfrench" to "fr", "vose" to "es", "legendado" to "pt", "napisy" to "pl")
    private val SUB_WORDS = setOf("sub", "subs", "subbed", "subtitle", "subtitles")
    private val SOUND_WORDS = setOf("dub", "dubbed", "audio", "original", "plus")

    private val MULTI_SUBS = Regex("""(?i)multi(?:ple)?[ ._-]?sub(?:s|titles?)?(?![a-z])|(?<![a-z])msubs?(?![a-z])""")
    private val DUAL = Regex("""(?i)(?<![a-z])dual(?![a-z])""")
    private val MULTI_AUDIO = Regex("""(?i)multi[ ._-]?(?:audio|dubs?)(?![a-z])|(?<![a-z])multi(?!ple|[a-z]|[ ._-]?sub)""")
    /** "MULTi" is how French releases say they have the French sound beside the original one. */
    private val FRENCH_MULTI = Regex("""(?<![A-Za-z])MULT[Ii](?![A-Za-z]|[ ._-]?(?i:sub|audio|dub))""")
    /** "[Optional Multi Audio / VF]": sound offered apart, in files of its own or another torrent, not in this video. */
    private val OPTIONAL_SOUND = Regex("""(?i)[\[(][^\[\]()\n]*optional[^\[\]()\n]*(?:audio|dub|vf)[^\[\]()\n]*[])]""")
    private val DUBBED = Regex("""(?i)(?<![a-z])(?:dubbed|dublado|dub)(?![a-z])""")
    /** Where a name stops being the title: "The French Dispatch 2021" says nothing of its sound before the year. */
    private val PAST_TITLE = Regex("""(?i)[\[(]|(?<![a-z0-9])(?:19\d\d|20\d\d|s\d{1,2}(?:e\d+)?|\d{3,4}p|4k|uhd|web(?:-?dl|rip)?|blu-?ray|bdrip|hdtv|dvdrip|hdrip)(?![a-z0-9])""")
    /** "[POR-BR]" is Portuguese: the country is not a word of its own. */
    private val REGION = Regex("""\[([A-Z]{3})-[A-Z]{2}]""")
    /** "JAP+Sub", "Ingles+Subs": sound plus subtitles, not subtitles in that language. */
    private val PLUS_SUBS = Regex("""(?i)\+\s*(?=subs?(?![a-z]))""")
    /** "[SubsPlease]", "[PuyaSubs!]": a group that subtitles and does not dub. */
    private val FANSUB = Regex("""(?i)\[[^]\n]*subs[^]\n]*]""")
    private val NOT_WORD = Regex("""[^\p{L}\p{N}]+""")

    /** Flags are how some addons name the languages: the country's language. */
    private val FLAGS = mapOf("GB" to "en", "US" to "en", "SA" to "ar", "AE" to "ar", "EG" to "ar", "JP" to "ja", "FR" to "fr", "DE" to "de", "ES" to "es", "MX" to "es",
        "IT" to "it", "RU" to "ru", "PT" to "pt", "BR" to "pt", "IN" to "hi", "CN" to "zh", "KR" to "ko", "TR" to "tr", "ID" to "id", "TH" to "th", "VN" to "vi",
        "PL" to "pl", "NL" to "nl", "SE" to "sv", "DK" to "da", "NO" to "no", "FI" to "fi", "GR" to "el", "IL" to "he", "IR" to "fa", "UA" to "uk", "CZ" to "cs", "HU" to "hu", "RO" to "ro", "MY" to "ms")

    private fun flags(text: String): Set<String> = buildSet {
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

    /** "engsubs", "swesub": the language and the word in one. */
    private fun joined(word: String): String? = OWN_SUBS[word] ?: listOf("subs", "sub").firstNotNullOfOrNull { end ->
        if (word.length > end.length && word.endsWith(end)) word.dropLast(end.length).let { WORDS[it] ?: CODES[it] } else null
    }

    private fun line(text: String, audio: MutableSet<String>, subs: MutableSet<String>) {
        val cut = PAST_TITLE.find(text)?.range?.first ?: 0
        val tokens = text.substring(cut).split(NOT_WORD).filter { it.isNotEmpty() }
        val low = tokens.map { it.lowercase() }
        val isName = { i: Int -> i in low.indices && (low[i] in WORDS || low[i] in CODES) }
        val taken = BooleanArray(low.size)
        /** The languages standing in a row from [start], going by [step]; "and" does not break the row. */
        fun row(start: Int, step: Int): List<Int> {
            val found = mutableListOf<Int>()
            var i = start
            while (isName(i) || i in low.indices && low[i] == "and" && isName(i + step)) { if (isName(i)) found += i; i += step }
            return found
        }
        fun language(i: Int) = WORDS[low[i]] ?: CODES.getValue(low[i])
        for (i in low.indices) {
            joined(low[i])?.let { subs += it }
            if (low[i] !in SUB_WORDS) continue
            // "Eng Sub" and "sub ita eng": the languages after the word are its own, else those before it. Before
            // "Multi Subs" stands what is spoken.
            val after = row(i + 1, 1)
            val found = after.ifEmpty { if (i > 0 && low[i - 1].startsWith("multi")) emptyList() else row(i - 1, -1) }
            found.forEach { taken[it] = true; subs += language(it) }
        }
        for (i in low.indices) {
            if (taken[i] || !isName(i)) continue
            WORDS[low[i]]?.let { audio += it; continue }
            val inRow = isName(i - 1) || isName(i + 1)
            val besideSound = low.getOrNull(i - 1) in SOUND_WORDS || low.getOrNull(i + 1) in SOUND_WORDS
            // "ENG", "iTA": capitals past the first letter.
            val capitals = tokens[i].drop(1).all { it.isUpperCase() } && low[i] !in LIKE_WORDS
            if (inRow || besideSound || capitals) audio += CODES.getValue(low[i])
        }
    }

    fun read(text: String): Said {
        val audio = LinkedHashSet<String>(); val subs = LinkedHashSet<String>()
        // With sound offered apart, an addon's summary line and flags count it in, so they say nothing of this video's.
        val apart = OPTIONAL_SOUND.containsMatchIn(text)
        val spoken = if (!apart) text else OPTIONAL_SOUND.replace(text, " ").lines().filter { flags(it).isEmpty() }.joinToString("\n")
        PLUS_SUBS.replace(REGION.replace(spoken, "[$1]"), " plus ").lines().forEach { line(it, audio, subs) }
        val multiSubs = MULTI_SUBS.containsMatchIn(text)
        val dual = DUAL.containsMatchIn(spoken)
        val multiAudio = MULTI_AUDIO.containsMatchIn(spoken)
        val dubbed = DUBBED.containsMatchIn(spoken)
        if (FRENCH_MULTI.containsMatchIn(spoken)) audio += "fr"
        val named = LinkedHashSet(audio)
        // A flag does not say of what. With many subtitles they are of those: "Dual Audio, Multi Subs" has two
        // languages spoken and a flag for every one written.
        val flags = flags(text)
        when {
            apart -> { subs += flags; return Said(audio, subs, multiSubs, dual, multiAudio, dubbed, named, emptySet()) }
            multiSubs -> subs += flags
            dual || multiAudio || dubbed -> audio += flags
            FANSUB.containsMatchIn(text) -> subs += flags
            else -> audio += flags - subs
        }
        return Said(audio, subs, multiSubs, dual, multiAudio, dubbed, named, flags)
    }
}
