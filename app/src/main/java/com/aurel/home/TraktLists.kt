package com.aurel.home

import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder

/** Runs the user's Trakt lists into the movie and show trackers. The lists are kept in [Config]. Every call blocks. */
class TraktLists(private val engine: MediaEngine, private val cfg: Config) {
    private val trakt get() = Trakt(cfg)

    fun all(): List<JSONObject> = synchronized(LOCK) {
        val a = runCatching { JSONArray(cfg.traktLists) }.getOrElse { JSONArray() }
        (0 until a.length()).mapNotNull { a.optJSONObject(it) }
    }

    /** Saves [list], new or changed, keeping what its runs remember. */
    fun save(list: JSONObject) = synchronized(LOCK) {
        val all = all().toMutableList()
        val at = all.indexOfFirst { it.optString("id") == list.optString("id") }
        if (at < 0) all += list else {
            all[at].optJSONObject("state")?.let { if (!list.has("state")) list.put("state", it) }
            all[at] = list
        }
        cfg.traktLists = JSONArray(all).toString()
    }

    fun delete(id: String) = synchronized(LOCK) { cfg.traktLists = JSONArray(all().filter { it.optString("id") != id }).toString() }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    /** [paged]: the whole of the user's own list; the others are as long as their limit says. */
    private fun fetch(path: String, movie: Boolean, paged: Boolean = false) = TraktListsCore.items(if (paged) trakt.all(path) else JSONArray(trakt.get(path)), movie)

    /** The titles of a list as Trakt gives them, before the filters. */
    private fun fetch(l: JSONObject): List<TraktListsCore.Item> {
        val source = l.optString("source", "watchlist")
        val kind = l.optString("kind", "both")
        val limit = l.optInt("limit", 20).coerceIn(1, 100)
        val ext = "extended=full"
        fun both(paged: Boolean = false, path: (String) -> String) =
            (if (kind != "shows") fetch(path("movies"), true, paged) else emptyList()) + (if (kind != "movies") fetch(path("shows"), false, paged) else emptyList())
        return when (source) {
            "watchlist" -> both(paged = true) { "/sync/watchlist/$it?$ext" }
            "personal", "liked", "url" -> {
                var user = l.optString("list_user").ifEmpty { "me" }
                var slug = l.optString("list_slug")
                if (source == "url") {
                    val (u, s) = TraktListsCore.parseListUrl(l.optString("list_url")) ?: throw Exception(engine.tr(R.string.trakt_bad_address))
                    user = u; slug = s
                }
                if (slug.isEmpty()) throw Exception(engine.tr(R.string.trakt_choose_list))
                both(paged = true) { "/users/${enc(user)}/lists/${enc(slug)}/items/$it?$ext" }
            }
            "recommendations" -> both { "/recommendations/$it?limit=$limit&$ext" }
            "boxoffice" -> fetch("/movies/boxoffice?$ext", true)
            "watched" -> both { "/$it/watched/${l.optString("period", "weekly")}?limit=$limit&$ext" }
            else -> both { "/$it/$source?limit=$limit&$ext" }
        }
    }

    /** The user's own lists: (name, slug). */
    fun mine(): List<Pair<String, String>> {
        val a = trakt.all("/users/me/lists")
        return (0 until a.length()).mapNotNull { a.optJSONObject(it) }.map { it.optString("name") to it.optJSONObject("ids")?.optString("slug").orEmpty() }
    }

    /** Lists the user liked: (name, owner, slug). */
    fun liked(): List<Triple<String, String, String>> {
        val a = JSONArray(trakt.get("/users/likes/lists?limit=100"))
        return (0 until a.length()).mapNotNull { a.optJSONObject(it)?.optJSONObject("list") }.map { l ->
            val user = l.optJSONObject("user")
            val owner = user?.optJSONObject("ids")?.optString("slug").orEmpty().ifEmpty { user?.optString("username").orEmpty() }
            Triple(l.optString("name"), owner, l.optJSONObject("ids")?.optString("slug").orEmpty())
        }
    }

    /** Makes sure a private list "Download" exists on Trakt and that a list here reads it. False when it already did. */
    fun makeDownloadList(): Boolean {
        if (all().any { it.optString("source") == "personal" && it.optString("name") == TraktCore.DOWNLOAD_LIST }) return false
        save(downloadEntry(trakt.ensureDownloadList()))
        return true
    }

    private fun downloadEntry(slug: String) = TraktListsCore.newList().put("name", TraktCore.DOWNLOAD_LIST).put("source", "personal")
        .put("list_user", "me").put("list_slug", slug).put("interval", 30).put("skip_watched", false).put("monitor", SeriesCore.Monitor.FIRST.key)

    /** The "download what is added" switch of 1.1.6 and older becomes a list, which knows what was already handed over. */
    fun migrate() {
        if (!cfg.traktAuto || cfg.traktListSlug.isEmpty()) return
        val seen = TraktCore.setFromJson(cfg.traktHandled)
        save(downloadEntry(cfg.traktListSlug).apply { if (seen.isNotEmpty()) put("state", JSONObject().put("seen", JSONArray(seen.toList()))) })
        cfg.traktAuto = false
    }

    /** Runs every enabled list whose time has come. */
    fun tick() {
        migrate()
        if (!trakt.connected) return
        val now = System.currentTimeMillis()
        for (l in all()) {
            val every = l.optInt("interval", 60)
            if (l.optBoolean("enabled", true) && every > 0 && now - (l.optJSONObject("state")?.optLong("at") ?: 0) >= every * 60_000L) run(l.optString("id"), false)
        }
    }

    /** Runs one list; with [preview] nothing changes and the report says what would happen. The first line sums it up. */
    fun run(id: String, preview: Boolean): List<String> = synchronized(RUN) {
        val l = all().firstOrNull { it.optString("id") == id } ?: return emptyList()
        val state = l.optJSONObject("state") ?: JSONObject()
        fun strings(key: String) = state.optJSONArray(key)?.let { a -> (0 until a.length()).map { a.getString(it) } }.orEmpty()
        val report = ArrayList<String>()
        try {
            val firstRun = !state.has("seen")
            val seen = strings("seen").toMutableSet()
            val added = state.optJSONObject("added") ?: JSONObject()
            val current = fetch(l).distinctBy { it.imdb }
            val watched = if (l.optBoolean("skip_watched", true))
                runCatching { TraktSyncCore.watched(trakt.all("/sync/watched/movies"), JSONArray()) }.getOrDefault(emptySet()) + engine.seen.keys() else emptySet()
            var count = 0; var failed = 0
            for (item in current) {
                if (item.imdb in seen) continue
                if (firstRun && l.optString("first_run") == "new") { seen += item.imdb; continue }
                val label = item.title + if (item.year > 0) " (${item.year})" else ""
                val why = TraktListsCore.filteredOut(l, item, watched)
                if (why != null) { report += "– $label: ${engine.tr(whyText(why))}"; seen += item.imdb; continue }
                val type = if (item.movie) "movie" else "series"
                val tracker = engine.tracker(type)
                if (item.imdb in tracker.ids() || engine.library.find(type, item.imdb) != null) { seen += item.imdb; continue }
                if (preview) { report += "+ $label"; count++; continue }
                runCatching {
                    val monitor = if (!item.movie) l.optString("monitor", "all") else if (l.optBoolean("monitored", true)) "all" else SeriesCore.Monitor.NONE.key
                    l.optString("profile").takeIf { it.isNotEmpty() }?.let { cfg.setProfile(item.imdb, it) }
                    tracker.add(item.imdb, item.title, item.year.takeIf { it > 0 }, LibraryIndex.poster(item.imdb), monitor)
                    // A list that takes watched titles too wants them, watched or not.
                    if (!l.optBoolean("skip_watched", true) && monitor != SeriesCore.Monitor.NONE.key) tracker.askedFor(item.imdb)
                    added.put(item.imdb, JSONObject().put("type", type).put("title", label))
                    seen += item.imdb; report += "+ $label"; count++
                }.onFailure { report += "! $label: ${engine.say(it)}"; failed++ }
            }
            var removed = 0
            val onRemove = l.optString("on_remove", "none")
            val here = current.map { it.imdb }.toSet()
            if (onRemove != "none") for (imdb in added.keys().asSequence().toList().filter { it !in here }) {
                val a = added.getJSONObject(imdb); val type = a.optString("type")
                report += "× ${a.optString("title")}"
                if (preview) continue
                runCatching {
                    // On its own it deletes only Aurelio's own files, never the other server's.
                    if (onRemove == "delete_files") engine.library.find(type, imdb)?.let { engine.library.requireOwn(it); engine.deleteFromLibrary(type, imdb, null, null, "list") }
                    if (onRemove == "unmonitor") engine.tracker(type).set(imdb, JSONObject().put("monitored", false)) else engine.tracker(type).remove(imdb)
                    added.remove(imdb); seen.remove(imdb); removed++
                }.onFailure { report += "! ${a.optString("title")}: ${engine.say(it)}"; failed++ }
            }
            val summary = engine.tr(if (preview) R.string.trakt_list_preview else R.string.trakt_list_ran, current.size, count, removed, failed)
            report.add(0, summary)
            if (!preview) keep(l, state.put("seen", JSONArray(seen.toList())).put("added", added), summary, report)
        } catch (e: Exception) {
            val summary = engine.tr(R.string.trakt_sync_failed, e.message.orEmpty())
            report.add(0, summary)
            if (!preview) keep(l, state, summary, report)
        }
        report
    }

    private fun keep(l: JSONObject, state: JSONObject, summary: String, report: List<String>) {
        val log = state.optJSONArray("log")
        val older = if (log == null) emptyList() else (0 until log.length()).map { log.optString(it) }
        state.put("at", System.currentTimeMillis()).put("result", summary).put("log", JSONArray((report + older).take(40)))
        // Deleted while it ran: it stays deleted.
        synchronized(LOCK) { if (all().any { it.optString("id") == l.optString("id") }) save(l.put("state", state)) }
    }

    private fun whyText(why: TraktListsCore.Why) = when (why) {
        TraktListsCore.Why.OLD, TraktListsCore.Why.NEW -> R.string.trakt_why_year
        TraktListsCore.Why.RATING -> R.string.trakt_why_rating
        TraktListsCore.Why.GENRE -> R.string.trakt_why_genre
        TraktListsCore.Why.LANGUAGE -> R.string.trakt_why_language
        TraktListsCore.Why.WATCHED -> R.string.trakt_why_watched
    }

    private companion object { val LOCK = Any(); val RUN = Any() }
}
