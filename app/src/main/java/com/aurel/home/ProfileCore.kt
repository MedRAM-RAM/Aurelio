package com.aurel.home

import org.json.JSONArray
import org.json.JSONObject

/**
 * The user's own sorting profiles ("French dub, English subtitles"): wanted languages and limits laid over the quality
 * settings, for the titles they are chosen for. Pure Kotlin, unit tested.
 */
object ProfileCore {
    data class Profile(
        val id: String, val name: String,
        /** The sound and the subtitles wanted, as two-letter codes; empty: any. */
        val audio: List<String> = emptyList(), val subs: List<String> = emptyList(),
        /** Take only releases that name the subtitles. Off: those go first, and a missing one is fetched from the subtitle addons. */
        val needSubs: Boolean = false,
        /** The highest resolution taken, the largest movie or episode in GB and the fewest seeders; 0: as the quality settings say. */
        val resolution: Int = 0, val maxGb: Int = 0, val minSeeders: Int = 0,
    ) {
        /** Whether it changes anything. */
        val says get() = audio.isNotEmpty() || subs.isNotEmpty() || resolution > 0 || maxGb > 0 || minSeeders > 0

        fun json(): JSONObject = JSONObject().put("id", id).put("name", name).put("audio", JSONArray(audio)).put("subs", JSONArray(subs))
            .put("needSubs", needSubs).put("res", resolution).put("gb", maxGb).put("seeders", minSeeders)
    }

    const val MOST = 20
    val RESOLUTIONS = listOf(2160, 1080, 720, 480)
    val GIGABYTES = listOf(1, 2, 3, 4, 5, 8, 10, 15, 20, 30, 50, 80)
    val SEEDERS = listOf(1, 3, 5, 10, 20, 50)
    private val CODE = Regex("[a-z]{2}")

    fun parse(text: String?): List<Profile> = runCatching { JSONArray(text ?: "[]") }.getOrElse { JSONArray() }.let { a ->
        (0 until a.length()).mapNotNull { a.optJSONObject(it) }.mapNotNull { o ->
            fun codes(k: String) = o.optJSONArray(k)?.let { c -> (0 until c.length()).mapNotNull { c.opt(it) as? String } }.orEmpty().filter { CODE.matches(it) }.distinct()
            val id = o.optString("id"); val name = o.optString("name").trim().take(40)
            if (id.isEmpty() || name.isEmpty()) null else Profile(id, name, codes("audio"), codes("subs"), o.optBoolean("needSubs"),
                o.optInt("res").takeIf { it in RESOLUTIONS } ?: 0, o.optInt("gb").coerceIn(0, 500), o.optInt("seeders").coerceIn(0, 1000))
        }.distinctBy { it.id }.take(MOST)
    }

    fun json(list: List<Profile>): String = JSONArray(list.map { it.json() }).toString()

    /** [rules], which already hold the quality settings, with what the profile says laid over them. */
    fun apply(p: Profile, rules: SeriesCore.Rules, anime: Boolean = false): SeriesCore.Rules {
        var choice = rules.choice
        if (p.resolution > 0) choice = choice.copy(resolutions = PickCore.upTo(p.resolution), cutoff = minOf(choice.cutoff, p.resolution))
        if (p.maxGb > 0) choice = choice.upToGb(p.maxGb)
        return rules.copy(
            choice = choice,
            minSeeders = if (p.minSeeders > 0) p.minSeeders else rules.minSeeders,
            packMinSeeders = if (p.minSeeders > 0) p.minSeeders else rules.packMinSeeders,
            // A wanted dub is not "a dubbed release to leave out".
            taste = if (p.audio.isEmpty()) rules.taste else rules.taste.copy(originalOnly = false),
            need = if (p.audio.isEmpty() && p.subs.isEmpty()) null else Need(p.audio, p.subs, p.needSubs, anime),
        )
    }

    private val KNOWN = (AnimeCore.GROUPS.keys + PickCore.MOVIE_GROUPS + PickCore.SHOW_GROUPS).distinct()
    private val GENERIC = setOf(ReleaseViewCore.MULTI, ReleaseViewCore.DUAL, ReleaseViewCore.DUB)

    /** The languages a release must, or had better, have. */
    data class Need(val audio: List<String>, val subs: List<String>, val needSubs: Boolean, val anime: Boolean) {
        private fun values(s: StremioCore.Stream, facet: ReleaseViewCore.Facet) = ReleaseViewCore.read(0, s, KNOWN).values[facet].orEmpty()

        /**
         * 2: the names say a wanted sound; 1: it may well have it (a flag beside several sounds, or flags alone); 0: no.
         * A release that names no language has the original sound, taken to be English (Japanese of anime); so does one
         * that says it has several. Of anime "dual audio" is those two and no third one. One that only says "dubbed"
         * could be anything. What the file itself holds is looked at once it arrives ([TrackCore]).
         */
        fun sound(s: StremioCore.Stream): Int {
            if (audio.isEmpty()) return 2
            val values = values(s, ReleaseViewCore.Facet.AUDIO)
            val codes = values.filter { it !in GENERIC }
            val said = LanguageCore.read("${s.release}\n${s.name}\n${s.title}")
            val animeDual = anime && said.dual && !said.multiAudio
            val sure = codes.filter { it in said.named || it !in said.flags || animeDual && (it == "ja" || it == "en") }
            val original = if (anime) "ja" else "en"
            val several = ReleaseViewCore.MULTI in values || ReleaseViewCore.DUAL in values
            if (audio.any { it in sure || it == original && (several || codes.isEmpty() && ReleaseViewCore.DUB !in values) }) return 2
            if (animeDual) return 0
            return if (audio.any { it in codes || it in said.flags && (said.multiAudio || said.dual) }) 1 else 0
        }

        fun hasAudio(s: StremioCore.Stream) = sound(s) > 0

        /** 2: a wanted subtitle is named, 1: only "multi subs", 0: neither, or none are wanted. */
        fun subs(s: StremioCore.Stream): Int {
            if (subs.isEmpty()) return 0
            val said = values(s, ReleaseViewCore.Facet.SUBTITLES)
            return if (subs.any { it in said }) 2 else if (ReleaseViewCore.MULTI in said) 1 else 0
        }

        fun refusal(s: StremioCore.Stream): PickCore.Refusal? = when {
            !hasAudio(s) -> PickCore.Refusal.AUDIO
            needSubs && subs.isNotEmpty() && subs(s) == 0 -> PickCore.Refusal.SUBS
            else -> null
        }
    }
}
