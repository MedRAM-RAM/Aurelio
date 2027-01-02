package com.aurel.home

import com.aurel.home.FoundCore.Entry
import com.aurel.home.FoundCore.State
import com.aurel.home.OrganizerCore.Identity
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Looks through the whole phone for movies and episodes that no library folder holds, and remembers what each file is
 * (found.json). Nothing is moved or renamed here: what is certain joins the library where it lies, the rest waits for the user.
 *
 * @param roots the volumes, @param skip folders somebody else takes care of (Aurelio's own, Aurel Server's),
 * @param lookup asks the addons for a name; throws without a network, @param minutes how long a video plays.
 */
class Finder(private val store: JsonFile, private val roots: () -> List<File>, private val skip: () -> Set<File>,
             private val lookup: (name: String, year: Int?, type: String, minutes: Int?) -> FoundCore.Match, private val minutes: (File) -> Int?,
             private val changed: () -> Unit = {}, private val clock: () -> Long = System::currentTimeMillis) {
    /** How far a look is: [files] videos seen, [named] of [toName] names asked for. */
    class Progress(val running: Boolean = false, val files: Int = 0, val named: Int = 0, val toName: Int = 0, val folder: String = "")
    @Volatile var progress = Progress(); private set

    /** What a look brought: new titles in the library, and new ones to ask about. */
    class Result(val added: List<Entry>, val ask: List<Entry>, val offline: Boolean)

    fun entries(): List<Entry> = store.peek().objects(JsonFile.ITEMS).map(FoundCore::entry)
    fun items(): List<LibraryIndex.Item> = FoundCore.items(entries())
    val lastRun: Long get() = store.peek().optLong("at")

    private fun save(all: List<Entry>, done: Boolean = false) {
        store.edit { r -> r.put(JsonFile.ITEMS, JSONArray(all.map { it.json() })); if (done || !r.has("at")) r.put("at", if (done) clock() else 0L); if (done) r.put("rules", RULES) }
        changed()
    }

    private fun norm(f: File) = f.absoluteFile.normalize()

    private fun walk(dir: File, out: MutableList<File>, skip: Set<File>, depth: Int) {
        if (depth > 9) return
        val list = dir.listFiles() ?: return
        val names = list.mapTo(HashSet()) { it.name }
        for (f in list) {
            if (f.isDirectory) {
                if (!FoundCore.skips(f.name, dir.name, depth) && norm(f) !in skip) walk(f, out, skip, depth + 1)
            } else if (!f.name.startsWith(".") && MediaNameCore.isVideo(f.name) && "${f.name}.part" !in names && "${f.name}.aria2" !in names && "${f.name}.crdownload" !in names) {
                out += f
                if (out.size % 25 == 0) progress = Progress(true, out.size, folder = dir.name)
            }
        }
    }

    /** One look at everything. [askAll]: nothing joins the library without the user's yes; [again]: what nobody knew is asked about once more. Null when one is running. */
    fun run(askAll: Boolean = false, again: Boolean = false): Result? {
        synchronized(this) { if (progress.running) return null; progress = Progress(true) }
        try {
            val now = clock(); val skip = skip().map(::norm).toSet()
            val volumes = roots().map(::norm).distinct()
            val files = mutableListOf<File>()
            for (v in volumes) walk(v, files, skip, 0)
            val known = entries().associateBy { it.path }
            // Names are read and looked up better than at the last look: what nobody knew then is asked about again.
            val better = again || store.peek().optInt("rules") < RULES
            val all = LinkedHashMap<String, Entry>()
            // What is gone is remembered for a month: a card comes back, and an undone move too.
            val there = files.mapTo(HashSet()) { it.path }
            for (e in known.values) when {
                e.path in there -> all[e.path] = e.copy(gone = 0)
                skip.any { norm(e.file).startsWith(it) } -> {}
                e.gone == 0L -> all[e.path] = e.copy(gone = now)
                now - e.gone < 30L * 86_400_000 -> all[e.path] = e
            }
            val todo = mutableListOf<Pair<File, FoundCore.Said>>()
            for (f in files) {
                val size = f.length(); val old = known[f.path]?.takeIf { it.size == size }
                if (old == null) all.remove(f.path)
                val open = old != null && (old.state == State.NEW || old.state == State.ASK && !old.proposed && (better || now - old.tried > 7L * 86_400_000))
                // Somebody may still be writing it.
                if (old != null && !open || now - f.lastModified() in 0 until 120_000) continue
                val said = FoundCore.read(f.name, f.parentFile?.name, f.parentFile?.parentFile?.name, size)
                if (said.look == FoundCore.Look.NO) continue
                if (said.look == FoundCore.Look.LENGTH && old == null && (minutes(f) ?: 0) < FoundCore.MINUTES && tagged(f, FoundCore.guess(said.parsed, f.name)) == null) {
                    // Remembered, so that it is not opened again at every look.
                    FoundCore.guess(said.parsed, f.name).let { all[f.path] = Entry(f.path, size, State.NO, it, "short:" + f.path, now, now, weak = true) }
                    continue
                }
                todo += f to said
            }
            val added = mutableListOf<Entry>(); val ask = mutableListOf<Entry>(); var offline = false
            val asked = HashMap<String, FoundCore.Match?>()
            todo.forEachIndexed { n, (f, said) ->
                progress = Progress(true, files.size, n, todo.size, f.name)
                val guess = FoundCore.guess(said.parsed, f.name); val group = FoundCore.group(guess, f.path)
                // Only a movie without a year needs its length: there can be several of its name.
                val plays = if (guess.type == "movie" && guess.year == null) minutes(f) else null
                val match = tagged(f, guess) ?: asked.getOrPut("${guess.type}:${guess.name}:${guess.year}:$plays") {
                    // One failure may be one addon's; after three the network is gone and the rest waits.
                    if (asked.values.count { it == null } >= 3) null else runCatching { lookup(guess.name, guess.year, guess.type, plays) }.getOrNull()
                }
                val before = all[f.path]
                val one = if (match == null) { offline = true; Entry(f.path, f.length(), State.NEW, guess, group, before?.at ?: now) } else {
                    val (state, id) = FoundCore.decide(guess, said, match, askAll)
                    Entry(f.path, f.length(), state, id, group, before?.at ?: now, now, weak = said.look == FoundCore.Look.LENGTH && id.imdb == null, poster = (match.exact ?: match.near)?.poster)
                }
                all[f.path] = one
                if (one.state == State.SURE) added += one else if (one.state == State.ASK && !one.weak && before?.state != State.ASK) ask += one
            }
            // Meanwhile the user may have decided something: that stays.
            val said = entries().filter { it.state == State.OK || it.state == State.NO }.associateBy { it.path }
            save(all.values.map { e -> said[e.path]?.takeIf { it.size == e.size }?.copy(gone = e.gone) ?: e }, done = true)
            return Result(added, ask, offline)
        } finally { progress = Progress(files = progress.files) }
    }

    /** The IMDb number in the file's own name, its folder's, or in the file Kodi and Jellyfin keep beside it. That of an episode is not its show's. */
    private fun tagged(f: File, guess: Identity): FoundCore.Match? {
        val dir = f.parentFile
        fun nfo(name: String) = File(dir, name).takeIf { it.isFile && it.length() in 1..200_000 }?.let { runCatching { it.readText() }.getOrNull() }
        val show = dir?.takeIf { MediaNameCore.parse(it.name).run { season != null && title.isEmpty() } }?.parentFile ?: dir
        val id = (if (guess.series) sequenceOf({ show?.name }, { File(show, "tvshow.nfo").takeIf { it.isFile && it.length() in 1..200_000 }?.let { runCatching { it.readText() }.getOrNull() } })
            else sequenceOf({ f.name }, { dir?.name }, { nfo(f.nameWithoutExtension + ".nfo") }, { nfo("movie.nfo").takeIf { dir?.listFiles().orEmpty().count { MediaNameCore.isVideo(it.name) } == 1 } }))
            .firstNotNullOfOrNull { it()?.let(FoundCore::tag) } ?: return null
        return FoundCore.Match(StremioCore.MetaPreview(id, guess.type, guess.name, guess.year, null, null), null, certain = true)
    }

    // --- what the user says ---------------------------------------------------------------------------------

    private fun update(groups: Set<String>, change: (Entry) -> Entry): Int {
        var n = 0
        save(entries().map { e -> if (e.group in groups) change(e).also { n++ } else e })
        return n
    }

    /** Takes the proposals of [groups] as they are; empty: all that have one. Returns what was taken. */
    fun confirm(groups: Set<String>): List<Entry> {
        val take = entries().filter { it.state == State.ASK && it.proposed && it.gone == 0L && (groups.isEmpty() || it.group in groups) }
        val paths = take.map { it.path }.toSet()
        if (take.isNotEmpty()) save(entries().map { if (it.path in paths) it.copy(state = State.OK) else it })
        return take.map { it.copy(state = State.OK) }
    }

    /** The user says what [group] is. Several files are episodes of one show and keep the numbers their names gave. */
    fun correct(group: String, to: Identity): List<Entry> {
        val mine = entries().filter { it.group == group }
        fun id(e: Entry) = when {
            !to.series -> to.copy(season = null, episodes = emptyList())
            mine.size == 1 && to.season != null && to.episodes.isNotEmpty() -> to
            else -> to.copy(season = e.identity.season ?: to.season ?: 1, episodes = e.identity.episodes.ifEmpty { to.episodes })
        }
        update(setOf(group)) { it.copy(state = State.OK, identity = id(it), weak = false, poster = to.imdb?.let(LibraryIndex::poster)) }
        return entries().filter { it.group == group }
    }

    fun ignore(groups: Set<String>) = update(groups) { it.copy(state = State.NO) }

    /** A file the user had turned down is asked about again. */
    fun restore(group: String) = update(setOf(group)) { it.copy(state = State.ASK, weak = false) }

    fun groupsOf(item: LibraryIndex.Item): Set<String> = item.videos.values.map { it.path }.toSet().let { p -> entries().filter { it.path in p }.map { it.group }.toSet() }

    /** Files that were taken into a library folder. */
    fun moved(paths: Set<String>) = save(entries().map { if (it.path in paths) it.copy(gone = clock()) else it })

    /** Groups of [state], as a screen lists them: one line for a movie or a show. */
    fun listJson(state: (Entry) -> Boolean): List<JSONObject> = entries().filter { it.gone == 0L && state(it) }.groupBy { it.group }.map { (g, all) ->
        val e = all.first(); val id = e.identity
        JSONObject().put("group", g).put("type", id.type).put("name", id.name).put("year", id.year ?: 0).put("imdb", id.imdb.orEmpty()).put("poster", e.poster ?: id.imdb?.let(LibraryIndex::poster).orEmpty())
            .put("proposed", all.all { it.proposed }).put("weak", e.weak).put("files", all.size).put("size", all.sumOf { it.size }).put("file", e.file.name).put("folder", e.file.parent.orEmpty())
            .put("season", id.season ?: JSONObject.NULL).put("episode", id.episodes.firstOrNull() ?: JSONObject.NULL).put("at", all.maxOf { it.at }).put("state", e.state.key)
            .put("parts", if (id.series) FoundCore.parts(all.map { it.identity }) else "")
    }.sortedByDescending { it.optLong("at") }

    private companion object {
        /** Goes up when names are read or looked up better. */
        const val RULES = 2
    }
}
