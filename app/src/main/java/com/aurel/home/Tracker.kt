package com.aurel.home

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * What monitored shows ([SeriesTracker]) and monitored movies ([MovieTracker]) have in common: the state file,
 * the clock, the search settings with each title's own overrides, the blocklist, followed lists, the history
 * and the part of the API that is the same. Everything slow runs on one background thread per tracker, and
 * only while the server runs (the engine's tick calls [tick]).
 */
abstract class Tracker(
    protected val engine: MediaEngine,
    protected val cfg: Config,
    protected val stremio: Stremio,
    protected val organizer: Organizer,
    paths: Paths,
    /** "series" or "movie", as in the Stremio protocol. */
    protected val type: String,
    /** The state's list, and its file's name: "series" or "movies". */
    private val listKey: String,
) {
    private val store = JsonFile.of(File(paths.root, "$listKey.json"))
    protected val worker = Executors.newSingleThreadExecutor()
    private val busy = AtomicBoolean(false)
    @Volatile private var lastPass = 0L
    @Volatile protected var kick = false

    fun stop() { worker.shutdownNow() }

    // --- storage ----------------------------------------------------------------------------

    /** The titles as saved. Shared: read them, never change them. */
    protected fun titles(): List<JSONObject> = store.peek().objects(listKey)
    protected fun title(id: String): JSONObject? = titles().firstOrNull { it.optString("id") == id }
    protected fun <T> edit(block: (JSONObject) -> T): T = store.edit(block)
    protected fun JSONObject.titleList(): JSONArray = array(listKey)
    protected fun JSONObject.find(id: String) = titleList().objects().firstOrNull { it.optString("id") == id }
    protected fun JSONObject.year() = optInt("year", 0).takeIf { it > 0 }
    protected fun log(line: String) = organizer.log.add(line)

    /** Whether [id] is monitored here, so a failed download of it is looked for again. */
    fun tracks(id: String): Boolean = title(id)?.optBoolean("monitored", true) == true

    /** What a backup needs to monitor the same titles on another phone. */
    fun backup(): JSONObject = JSONObject()
        .put("titles", JSONArray(titles().map { t -> JSONObject(t.toString()).drop("checkedAt", "packNext", "packHold", "packLast", "packSkip", "whole", "ahead", "next", "tries", "last", "lastAt", "since", "up", "why", "holdAt", "holdUntil", "holdFor", "rush", "sw") }))
        .put("lists", JSONArray(store.peek().objects("lists").map { JSONObject(it.toString()).put("syncedAt", 0) }))
        .put("blocklist", store.peek().optJSONArray("blocklist") ?: JSONArray())

    /** Adds the titles, lists and blocked releases of a backup to what is here; returns how many titles were new. */
    fun restore(b: JSONObject): Int = edit { root ->
        var n = 0
        for (t in b.objects("titles")) if (OrganizerCore.IMDB.matches(t.optString("id")) && root.find(t.optString("id")) == null) { root.titleList().put(t.put("checkedAt", 0)); n++ }
        val lists = root.array("lists")
        for (l in b.objects("lists")) if (lists.objects().none { sameList(it, l.optString("url"), l.optString("catalog")) }) lists.put(l)
        val blocked = root.array("blocklist"); val known = blocked.objects().map { it.optString("hash") }.toSet()
        for (x in b.objects("blocklist")) if (x.optString("hash") !in known) blocked.put(x)
        kick = true; n
    }

    // --- rules ------------------------------------------------------------------------------

    /** The settings, with the title's own choice of releases when it has one. */
    protected fun rules(t: JSONObject): SeriesCore.Rules {
        val r = cfg.rules(type, t.optBoolean("anime")).let { r -> ownChoice(t, r.choice)?.let { r.copy(choice = it) } ?: r }
        return cfg.withProfile(r, t.optString("id"), t.optBoolean("anime"))
    }

    /** What is allowed of a followed title: the settings, its own choice and its profile; null when it is not followed. */
    fun rulesFor(id: String): SeriesCore.Rules? = title(id)?.let(::rules)

    private fun ownChoice(t: JSONObject, base: PickCore.Choice): PickCore.Choice? =
        t.optJSONObject("pick")?.let { PickCore.parse(it, type == "movie") } ?: t.optJSONObject("override")?.takeIf { it.length() > 0 }?.let { PickCore.withOld(base, it) }

    /** What the title's own screen needs of its choice. */
    protected fun JSONObject.withChoice(t: JSONObject, rules: SeriesCore.Rules): JSONObject = put("pick", rules.choice.json()).put("own", t.has("pick") || (t.optJSONObject("override")?.length() ?: 0) > 0)

    /** Why the last search of [e] (a movie or an episode) took nothing, for the screens. */
    protected fun JSONObject.withState(e: JSONObject): JSONObject = put("last", e.text("last") ?: JSONObject.NULL).put("next", e.optLong("next")).put("tries", e.optInt("tries"))
        .put("why", e.text("why") ?: JSONObject.NULL).put("holdUntil", e.optLong("holdUntil")).put("holdFor", e.optString("holdFor"))

    /** The running (or not yet filed) downloads of one title. */
    protected fun running(id: String): List<JSONObject> = engine.requestsSnapshot()
        .filter { it.optString("imdb") == id && it.optString("type") == type && it.optString("state") in MediaEngine.OPEN_STATES }

    // --- the clock --------------------------------------------------------------------------------

    /** Called every engine tick (10 s): cheap unless something is due. */
    fun tick(now: Long = System.currentTimeMillis()) {
        if (!kick && now - lastPass < PASS_MS) return
        if (titles().isEmpty() && store.peek().objects("lists").isEmpty()) return
        if (!busy.compareAndSet(false, true)) return
        worker.execute {
            try { pass(System.currentTimeMillis()) } catch (e: Throwable) { log("Pass over monitored $listKey failed: ${e.message}") } finally { busy.set(false) }
        }
    }

    /** Looks at what is due at the next tick. */
    fun wake() { kick = true }

    private fun pass(now: Long) {
        lastPass = now; kick = false
        val due = titles().filter { it.optBoolean("monitored", true) && now - it.optLong("checkedAt") >= checkDelay(it, now) }.map { it.getString("id") }
        for (id in due.take(6)) runCatching { refresh(id, now) }.onFailure { e ->
            log("Could not read the details of ${title(id)?.optString("name") ?: id}: ${e.message}")
            // Again in five minutes, not on the next pass.
            edit { r -> r.find(id)?.let { it.put("checkedAt", now - checkDelay(it, now) + 5 * 60_000L) } }
        }
        runCatching { syncLists(now) }.onFailure { e -> log("List sync failed: ${e.message}") }
        runCatching { settle() }.onFailure { e -> log("Could not look at what was watched: ${e.message}") }
        // Nothing is fetched before Trakt was asked what was watched already.
        if (engine.holdReason == null && engine.watchedKnown()) search(now)
    }

    /** How long a title's details stay good before they are read again. */
    protected abstract fun checkDelay(t: JSONObject, now: Long): Long
    /** Reads a title's details again and finds what is now wanted. */
    protected abstract fun refresh(id: String, now: Long)
    /** Searches what is due, a few at a time; with [Config.seriesAuto] off only what the user asked for ("force"). */
    protected abstract fun search(now: Long)
    /** A download of [t] failed: look for another release at once. */
    protected abstract fun retry(t: JSONObject, req: JSONObject)
    /** A title of a followed list or an import: [monitor] is the choice made there. */
    protected abstract fun addFrom(m: StremioCore.MetaPreview, monitor: String)
    /** What was watched is not looked for any more ([Seen.settle]). */
    abstract fun settle()
    /** The user asks for [id] although it was watched: a movie is fetched again. */
    fun askedFor(id: String) {
        if (type != "movie" || !engine.seen.movie(id)) return
        edit { root -> root.find(id)?.put("monitored", true)?.put("again", true)?.remove("sw") }
        kick = true
    }
    /** Fields of a title that only this kind has. */
    protected open fun change(t: JSONObject, b: JSONObject) {}

    /** Whether downloads can start now. */
    protected fun canDownload(): Boolean = engine.downloader.running()

    /**
     * What a search ended with. [counted]: it says something about the releases there are. "waiting" has the time it waits
     * until and what it found; "unsuitable" has the most common reason.
     */
    protected class Outcome(val last: String, val counted: Boolean, val release: String? = null, val until: Long = 0, val found: String? = null, val why: String? = null,
        /** What was taken, or what was too large ([large] says why). */
        val size: Long = 0, val large: AheadCore.Why? = null)

    /**
     * Looks for the best acceptable release and starts it. When something better than what is out may still come
     * ([PickCore.holdUntil]), it waits instead; [firstSeen] is when it began to (0: not yet), and null means the user asked for it now.
     * [few]: the show comes a few episodes at a time, where one over the largest size is better than none. [brings]: how many
     * episodes of a [pack] are missing; 0: take it however large it is.
     */
    protected fun grab(t: JSONObject, videoId: String, body: JSONObject, haveScore: Int?, pack: SeriesCore.Season?, released: Long?, firstSeen: Long?, skip: Set<String> = emptySet(),
                       few: Boolean = false, brings: Int = 0): Outcome {
        val found = stremio.streams(type, videoId, background = true)
        if (found.addons == 0) return Outcome("noaddon", false)
        if (found.streams.isEmpty() && found.failed.size == found.addons) return Outcome("offline", false)
        val rules = rules(t); val blocked = blocked(t.optString("id")) + skip
        fun size(s: StremioCore.Stream) = if (pack == null) 0L else SeriesCore.packBytes(s, pack.episodes, brings)
        val fit = SeriesCore.acceptable(found.streams, rules, blocked, haveScore, pack).filter { it.seeders != 0 }
        // Of the seasons that fit, one this phone can take goes first.
        val best = (if (pack != null && brings > 0) fit.firstOrNull { engine.tooLarge(size(it)) == null } else null) ?: fit.firstOrNull()
            ?: if (few) SeriesCore.smallest(found.streams, rules, blocked) else null
        // Releases are out, but none is as the title's profile asks: the user may want to choose one.
        if (best == null && found.streams.isNotEmpty() && haveScore == null && pack == null)
            cfg.profileOf(t.optString("id"))?.let { engine.noFit(type, t.optString("id"), t.optString("name"), videoId, it.name) }
        if (best == null) return if (found.streams.isEmpty()) Outcome("none", true) else Outcome("unsuitable", true,
                why = found.streams.mapNotNull { SeriesCore.refusal(it, rules, blocked, haveScore, pack) }.groupingBy { it }.eachCount().maxByOrNull { it.value }?.key?.key)
        if (pack != null && brings > 0) size(best).let { bytes -> engine.tooLarge(bytes)?.let { return Outcome("large", true, size = bytes, large = it) } }
        if (haveScore == null && firstSeen != null) {
            val now = System.currentTimeMillis()
            val until = PickCore.holdUntil(rules.choice, best.quality, if (firstSeen > 0) firstSeen else now, released, type == "movie", now)
            if (until > 0) return Outcome("waiting", false, until = until, found = best.quality.label)
        }
        body.put("type", type).put("id", t.optString("id")).put("name", t.optString("name")).put("year", t.optInt("year", 0))
            .put("poster", t.optString("poster")).put("pack", pack != null).put("count", pack?.episodes ?: 1).put("auto", true)
        return try {
            engine.startDownload(body, best, pack != null)
            Outcome("grabbed", false, best.release, size = if (pack == null) best.sizeBytes ?: 0 else 0)
        } catch (e: MediaEngine.ApiError) {
            // "Already downloading", "client not running" and "no space" are not the release's fault.
            Outcome(if (e.status == 409) "busy" else if (e.status == 507) "nospace" else "error", e.status != 409)
        }
    }

    /** Keeps the outcome with a movie or an episode. The wait begins once: a download that failed after it does not start another. */
    protected fun JSONObject.keep(r: Outcome, now: Long) {
        put("last", r.last).put("lastAt", now)
        if (r.why != null) put("why", r.why) else remove("why")
        if (r.last == "waiting") {
            if (optLong("holdAt") == 0L) put("holdAt", now)
            put("holdUntil", r.until).put("holdFor", r.found.orEmpty())
        } else drop("holdUntil", "holdFor")
        // Asked for now, and answered: the next search is an ordinary one.
        if (r.counted || r.last == "grabbed" || r.last == "busy") remove("rush")
    }

    // --- blocklist ---------------------------------------------------------------------------------

    /** One that nobody shared may be shared again tomorrow; the others stay out for long. */
    internal fun blocked(id: String): Set<String> {
        val now = System.currentTimeMillis()
        return store.peek().objects("blocklist").filter { it.optString("id") == id && now - it.optLong("at") < if (it.optString("reason") == "nobody") SeriesCore.DAY else SeriesCore.BLOCK_MS }.map { it.optString("hash").lowercase() }.toSet()
    }

    /** A download failed or was removed: its release is never taken again for that title and, with [retryNow], the next one is looked for at once. */
    fun block(req: JSONObject, reason: String, retryNow: Boolean = true) {
        val id = req.optString("imdb"); val hash = req.text("infoHash")
        val now = System.currentTimeMillis()
        edit { root ->
            val t = root.find(id)
            if (hash != null && (t != null || req.optBoolean("auto") || req.optBoolean("quick") || reason == "fake")) {
                val keep = root.array("blocklist").objects().filter { now - it.optLong("at") < SeriesCore.BLOCK_MS && !(it.optString("hash").equals(hash, true) && it.optString("id") == id) }.takeLast(499)
                root.put("blocklist", JSONArray(keep + JSONObject().put("hash", hash.lowercase()).put("id", id).put("name", req.optString("name")).put("season", req.opt("season") ?: JSONObject.NULL)
                    .put("episode", req.opt("episode") ?: JSONObject.NULL).put("release", req.optString("release")).put("reason", reason).put("at", now)))
            }
            if (t != null && retryNow) retry(t, req)
        }
        if (retryNow) kick = true
    }

    private fun unblock(hash: String?, id: String?): Int = edit { root ->
        val list = root.array("blocklist"); val keep = list.objects().filter { hash != null && !(it.optString("hash").equals(hash, true) && (id == null || it.optString("id") == id)) }
        root.put("blocklist", JSONArray(keep)); list.length() - keep.size
    }

    // --- followed lists ------------------------------------------------------------------------------

    /** Whether the list [catalog] of [url] is followed here. */
    fun follows(url: String, catalog: String): Boolean = store.peek().objects("lists").any { sameList(it, url, catalog) }

    private fun sameList(l: JSONObject, url: String, catalog: String) = l.optString("url") == url && l.optString("catalog") == catalog

    private fun syncLists(now: Long) {
        for (l in store.peek().objects("lists").filter { now - it.optLong("syncedAt") >= LIST_MS }) {
            val url = l.optString("url"); val catalog = l.optString("catalog"); var added = 0
            val read = runCatching {
                // What the user removed is not brought back by the list it came from.
                val known = titles().map { it.optString("id") }.toSet() + store.peek().strings("removed")
                val fresh = engine.browse(url, type, catalog, 0, null).filter { it.id.startsWith("tt") }.take(l.optInt("limit", 25)).filter { it.id !in known }
                for (m in fresh) if (runCatching { addFrom(m, l.optString("monitor")) }.isSuccess) added++
            }.onFailure { e -> log("List ${l.optString("name")} failed: ${e.message}") }
            edit { r -> r.array("lists").objects().firstOrNull { sameList(it, url, catalog) }?.put("syncedAt", if (read.isSuccess) now else now - LIST_MS + 30 * 60_000L) }
            if (added > 0) log("List ${l.optString("name")}: added $added")
        }
    }

    // --- changing ---------------------------------------------------------------------------------

    fun remove(id: String): Boolean = edit { root ->
        val list = root.titleList(); val keep = list.objects().filter { it.optString("id") != id }
        if (keep.size != list.length()) root.put("removed", JSONArray((root.strings("removed") - id + id).takeLast(500)))
        root.put(listKey, JSONArray(keep)); keep.size != list.length()
    }

    /** A title that is not followed, which a followed list must not bring back either. */
    fun keepOut(id: String) = edit { root -> root.put("removed", JSONArray((root.strings("removed") - id + id).takeLast(500))) }

    fun set(id: String, b: JSONObject): Boolean = edit { root ->
        val t = root.find(id) ?: return@edit false
        if (b.has("monitored")) {
            val on = b.getBoolean("monitored")
            t.put("monitored", on).remove("sw")
            if (type == "movie") { if (on && engine.seen.movie(id)) t.put("again", true) else if (!on) t.remove("again") }
        }
        // The title's own choice of releases; null follows the settings again.
        if (b.has("pick")) {
            t.drop("override", "pick")
            b.optJSONObject("pick")?.let { t.put("pick", PickCore.parse(it, type == "movie").json()) }
        }
        change(t, b)
        if (b.optBoolean("monitored")) t.put("checkedAt", 0)
        kick = true; true
    }

    private fun refreshAll() { edit { root -> root.titleList().objects().forEach { it.put("checkedAt", 0) } }; kick = true }

    // --- answers for the screens ---------------------------------------------------------------------

    abstract fun listJson(): JSONObject
    abstract fun itemJson(id: String): JSONObject
    abstract fun wantedJson(): JSONObject
    abstract fun calendarJson(back: Int, ahead: Int): JSONObject
    /** Titles in the library that are not monitored yet. */
    private fun libraryCandidates(): JSONObject {
        val tracked = titles().map { it.optString("id") }.toSet()
        val out = engine.library.items().filter { it.type == type }.sortedBy { it.name }.mapNotNull { i ->
            val meta = if (i.imdb != null) null else runCatching { stremio.identify(i.name, i.year, type) }.getOrNull()
            val id = i.imdb ?: meta?.id ?: return@mapNotNull null
            if (id in tracked) null else JSONObject().put("id", id).put("name", meta?.name ?: i.name).put("year", meta?.year ?: i.year ?: 0)
                .put("poster", meta?.poster ?: LibraryIndex.poster(id)).put("files", i.videos.values.distinct().size)
        }
        return JSONObject().put("items", JSONArray(out))
    }

    /** Adds the followed lists and the number of blocked releases to a [listJson] answer. */
    protected fun JSONObject.withLists(): JSONObject = put("lists", store.peek().optJSONArray("lists") ?: JSONArray()).put("blocked", store.peek().objects("blocklist").size)

    /** Past downloads (kept 30 days): what was grabbed, what failed and why. */
    private fun historyJson(): JSONObject = JSONObject()
        .put("history", JSONArray(engine.requestsSnapshot().filter { it.optString("type") == type }.sortedByDescending { it.optLong("updated") }.take(100)))
        .put("blocklist", JSONArray(store.peek().objects("blocklist").asReversed()))

    protected fun intOrNull(b: JSONObject, k: String) = b.optInt(k, -1).takeIf { it >= 0 }

    /** Starts monitoring one title, at once: [monitor] is the user's choice of episodes (shows only). */
    abstract fun add(id: String, name: String, year: Int?, poster: String?, monitor: String, silent: Boolean = false)

    /** Searches now what the request [b] names; with no id, everything. Returns how many searches are queued. */
    protected abstract fun searchNow(b: JSONObject): Int

    fun ids(): List<String> = titles().map { it.optString("id") }

    fun searchAll(): Int = searchNow(JSONObject()).also { if (it > 0) kick = true }

    open fun route(r: Request, seg: List<String>): Response {
        val get = r.method == "GET"; val post = r.method == "POST"
        fun answer(id: String, ok: Boolean) = if (ok) Response.json(itemJson(id)) else throw Told(R.string.series_st_unmonitored)
        return when {
            get && seg == listOf("list") -> Response.json(listJson().withLists())
            get && seg == listOf("item") -> Response.json(itemJson(r.query["id"].orEmpty()))
            post && seg == listOf("add") -> r.json().let { b ->
                val id = b.optString("id")
                add(id, b.optString("name"), b.optInt("year", 0).takeIf { it > 0 }, b.text("poster"), b.optString("monitor"))
                // Also one that was here already and had stopped being followed.
                if (b.optString("monitor") != SeriesCore.Monitor.NONE.key) set(id, JSONObject().put("monitored", true))
                Response.json(itemJson(id))
            }
            post && seg == listOf("set") -> r.json().let { b -> answer(b.optString("id"), set(b.optString("id"), b)) }
            post && seg == listOf("remove") -> if (remove(r.json().optString("id"))) Response.ok() else throw Told(R.string.series_st_unmonitored)
            post && seg == listOf("search") -> Response.json(JSONObject().put("queued", searchNow(r.json()).also { if (it > 0) kick = true }))
            post && seg == listOf("refresh") -> { refreshAll(); Response.ok() }
            get && seg == listOf("calendar") -> Response.json(calendarJson(r.query["back"]?.toIntOrNull()?.coerceIn(0, 60) ?: 7, r.query["ahead"]?.toIntOrNull()?.coerceIn(1, 370) ?: 30))
            get && seg == listOf("wanted") -> Response.json(wantedJson().put("auto", cfg.seriesAuto))
            get && seg == listOf("history") -> Response.json(historyJson())
            post && seg == listOf("blocklist", "remove") -> r.json().let { b -> Response.json(JSONObject().put("removed", unblock(b.text("hash"), b.text("id")))) }
            get && seg == listOf("import", "library") -> Response.json(libraryCandidates())
            post && seg == listOf("import") -> {
                val b = r.json(); val monitor = b.optString("monitor")
                val items = b.objects("items").filter { OrganizerCore.IMDB.matches(it.optString("id")) }
                // Each title's details are read one after the other: that is slow for a long list, so it goes on in the background.
                worker.execute {
                    for (m in items) runCatching { add(m.optString("id"), m.optString("name"), m.optInt("year", 0).takeIf { it > 0 }, m.text("poster"), monitor, silent = true) }
                        .onFailure { e -> log("Could not add ${m.optString("name")}: ${e.message}") }
                    log("Imported ${items.size} titles")
                }
                Response.json(JSONObject().put("queued", items.size))
            }
            post && seg == listOf("lists", "add") -> r.json().let { b ->
                val url = b.optString("url"); val catalog = b.optString("catalog")
                edit { root ->
                    val lists = root.array("lists")
                    if (lists.objects().none { sameList(it, url, catalog) }) lists.put(JSONObject().put("url", url).put("type", type).put("catalog", catalog).put("name", b.optString("name"))
                        .put("monitor", b.optString("monitor")).put("limit", b.optInt("limit", 25).coerceIn(5, 100)).put("syncedAt", 0))
                }
                kick = true
                Response.json(listJson().withLists())
            }
            post && seg == listOf("lists", "remove") -> r.json().let { b ->
                edit { root -> root.put("lists", JSONArray(root.array("lists").objects().filter { !sameList(it, b.optString("url"), b.optString("catalog")) })) }
                Response.json(listJson().withLists())
            }
            else -> Response.error(404, "no such endpoint")
        }
    }

    companion object {
        /** The most one pass searches: each search asks every stream addon. */
        const val MAX_SEARCHES = 3
        /** The shortest time between passes. */
        const val PASS_MS = 60_000L
        const val LIST_MS = 12 * SeriesCore.HOUR
    }
}
