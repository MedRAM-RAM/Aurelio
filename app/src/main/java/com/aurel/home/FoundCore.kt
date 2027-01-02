package com.aurel.home

import com.aurel.home.OrganizerCore.Identity
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Locale

/**
 * Movies and episodes that lie anywhere on the phone: which files may be one, what their names say, and when that is
 * certain enough to show them without asking. Plain java: unit tested. [Finder] walks the folders and remembers.
 */
object FoundCore {
    enum class State {
        /** Not looked up yet: there was no network. */
        NEW,
        /** Certain by its name and an exact match. */
        SURE,
        /** Waits for the user. */
        ASK,
        /** The user said what it is. */
        OK,
        /** The user said it is no movie or episode. */
        NO;
        val key get() = name.lowercase(Locale.ROOT)
        val listed get() = this == SURE || this == OK
        companion object { fun of(s: String) = values().firstOrNull { it.key == s } ?: NEW }
    }

    /** [group]: what is decided in one go, the episodes of a show. [weak]: the name says little, so it is no news. */
    data class Entry(
        val path: String, val size: Long, val state: State, val identity: Identity, val group: String, val at: Long, val tried: Long = 0,
        val weak: Boolean = false, val poster: String? = null,
        /** It was not there at the last look since then. */
        val gone: Long = 0,
    ) {
        val file get() = File(path)
        /** There is something to say yes to. */
        val proposed get() = identity.imdb != null && (!identity.series || identity.season != null && identity.episodes.isNotEmpty())

        fun json(): JSONObject = JSONObject().put("path", path).put("size", size).put("state", state.key).put("type", identity.type).put("name", identity.name)
            .put("year", identity.year ?: 0).put("imdb", identity.imdb.orEmpty()).put("season", identity.season ?: -1).put("episodes", JSONArray(identity.episodes))
            .put("group", group).put("at", at).put("tried", tried).put("weak", weak).put("poster", poster.orEmpty()).put("gone", gone)
    }

    fun entry(o: JSONObject) = Entry(
        o.optString("path"), o.optLong("size"), State.of(o.optString("state")),
        Identity(o.optString("type", "movie"), o.optString("name"), o.optInt("year").takeIf { it > 0 }, o.text("imdb"), o.optInt("season", -1).takeIf { it >= 0 },
            o.optJSONArray("episodes")?.let { a -> (0 until a.length()).map(a::getInt) }.orEmpty()),
        o.optString("group"), o.optLong("at"), o.optLong("tried"), o.optBoolean("weak"), o.text("poster"), o.optLong("gone"),
    )

    // --- which folders and files ------------------------------------------------------------------------

    /** Folders of apps and of the camera: what is in them is no movie, or nobody else may read it. */
    private val NOT_HERE = setOf("dcim", "camera", "recordings", "screenrecorder", "screenrecord", "screen recorder", "screen recordings", "screenrecorders", "ringtones", "notifications", "alarms",
        "lost.dir", "system volume information", "\$recycle.bin", "whatsapp", "whatsapp business", "com.whatsapp", "com.whatsapp.w4b", "cache", "thumbnails", "tiktok", "instagram", "snapchat", "capcut", "inshot")

    /** Whether the walk leaves [dir] out; [depth] 0 is right under a volume. */
    fun skips(dir: String, parent: String, depth: Int): Boolean {
        val name = dir.lowercase(Locale.ROOT)
        return name.startsWith(".") || name in NOT_HERE || name.startsWith("whatsapp") || (depth == 1 && parent.equals("Android", true) && name != "media")
    }

    /** Folders that say where a file came from, not what it is. */
    private val PLACES = Regex("""(?i)(?:telegram(?: ?(?:video|documents?|files?))?|video|bluetooth|share ?it|xender|idm\+?|1dm\+?|adm|snaptube|vidmate|files?|documents?|new folder.*|مجلد جديد.*|افلام|أفلام|مسلسلات|فيديو.*|تنزيلات|received|send anywhere|zapya|nearby share|quick share|browser|chrome|others?)""")

    private val CAMERA = Regex("""(?i)^(?:vid|mov|img|pxl|dji|gopr|gx|gh|screen|record|rec|wp|lv|capcut|inshot|snapchat|tiktok|ssstik|snaptik|insta|fb_|facebook|whatsapp|signal|video|mvi|dsc|trim|status|msg|untitled)[-_ .]?(?:\d.*|recording.*|recorder.*|record.*)$|^\d{8}[-_ ]\d{4,}|^\d{10,}|^[0-9a-f]{16,}\.""")

    enum class Look { NO, YES,
        /** Its name says too little: its length decides whether it is worth a question. */
        LENGTH }

    private const val MB = 1L shl 20
    /** Shorter than this it is a clip, unless its name says otherwise. */
    const val MINUTES = 18

    data class Said(val look: Look, val parsed: MediaNameCore.Parsed)

    /** What the names of a file and its two folders say. */
    fun read(name: String, parent: String?, grand: String?, size: Long): Said {
        fun use(s: String?) = s?.takeIf { !PLACES.matches(MediaNameCore.spaced(it)) }
        val p = MediaNameCore.parse(name, use(parent), use(grand).takeIf { use(parent) != null })
        val look = when {
            !MediaNameCore.isVideo(name) || size < 15 * MB || CAMERA.containsMatchIn(name) || OrganizerCore.isSample(name, size) -> Look.NO
            p.season != null && p.episodes.isNotEmpty() && p.title.isNotEmpty() -> Look.YES
            size < 60 * MB -> Look.NO
            p.title.isEmpty() -> Look.LENGTH
            p.year != null || p.quality.resolution > 0 && p.quality.source != null -> Look.YES
            else -> Look.LENGTH
        }
        return Said(look, p)
    }

    /** Who it seems to be, before anybody is asked. */
    fun guess(p: MediaNameCore.Parsed, name: String): Identity {
        val title = p.title.ifEmpty { name.substringBeforeLast('.') }
        return if (p.isSeries) Identity("series", title, p.year, null, p.season ?: 1, p.episodes.ifEmpty { p.absolute }) else Identity("movie", title, p.year)
    }

    fun group(id: Identity, path: String): String =
        if (id.series && id.episodes.isEmpty()) "file:" + path else id.type + ":" + MediaNameCore.normalize(id.name) + ":" + (id.year ?: "")

    // --- how certain --------------------------------------------------------------------------------------

    /** What a search gave for a name: [exact] has the same name and year, [near] only looks like it. */
    data class Match(val exact: StremioCore.MetaPreview?, val near: StremioCore.MetaPreview?)

    private fun words(s: String) = MediaNameCore.spaced(s).lowercase(Locale.ROOT).split(Regex("""[^\p{L}\p{N}]+""")).filter { it.isNotEmpty() && it !in setOf("the", "a", "of", "and", "in") }.toSet()

    /** The hit to propose when none has the very name: most words in common, and at least half of them. */
    fun near(hits: List<StremioCore.MetaPreview>, name: String, year: Int?, type: String): StremioCore.MetaPreview? {
        val want = words(name); if (want.isEmpty()) return null
        return hits.filter { it.type == type && OrganizerCore.IMDB.matches(it.id) && (year == null || it.year == null || kotlin.math.abs(it.year - year) <= 1) }
            .map { it to words(it.name).let { w -> w.intersect(want).size.toDouble() / w.union(want).size } }.filter { it.second >= 0.5 }.maxByOrNull { it.second }?.first
    }

    /**
     * An episode is certain by its number and the show's exact name, a movie by its exact name and year. Everything else is
     * a proposal: names repeat, and a wrong title in the library is worse than a question.
     */
    fun decide(id: Identity, said: Said, m: Match, askAll: Boolean): Pair<State, Identity> {
        val hit = m.exact ?: m.near ?: return State.ASK to id
        val named = id.copy(name = hit.name, year = hit.year ?: id.year, imdb = hit.id)
        val numbered = said.parsed.season != null && said.parsed.episodes.isNotEmpty()
        val sure = m.exact != null && said.look == Look.YES && if (id.series) numbered else id.year != null && hit.year != null
        return (if (sure && !askAll) State.SURE else State.ASK) to named
    }

    // --- in the library ------------------------------------------------------------------------------------

    /** What the library lists of [entries]; [here] says whether a file is there now. */
    fun items(entries: List<Entry>, here: (File) -> Boolean = File::isFile): List<LibraryIndex.Item> =
        entries.filter { it.state.listed && it.gone == 0L && (!it.identity.series || it.identity.episodes.isNotEmpty()) && here(it.file) }
            .groupBy { it.identity.type + ":" + (it.identity.imdb ?: (MediaNameCore.normalize(it.identity.name) + ":" + (it.identity.year ?: ""))) }.map { (key, all) ->
                val id = all.first().identity
                val videos = LinkedHashMap<String, File>()
                // Of two copies the larger one.
                for (e in all.sortedByDescending { it.size }) {
                    if (!id.series) videos.putIfAbsent("", e.file) else for (n in e.identity.episodes) videos.putIfAbsent(SeriesCore.key(e.identity.season ?: 1, n), e.file)
                }
                val folders = videos.values.map { it.parentFile!! }.distinct()
                LibraryIndex.Item(id.imdb ?: LibraryIndex.localId(if (id.series) "s" else "m", key.substringAfter(':')), id.type, id.name, id.year, id.imdb, all.maxOf { it.at },
                    videos, folders.first(), folders.drop(1), folders.toSet(), found = true)
            }
}
