package com.aurel.home

import org.json.JSONArray
import org.json.JSONObject

/** The JSON API over [MediaEngine] that the screens call in-process (see [MediaHost.call]). */
internal class MediaRoutes(private val engine: MediaEngine) {
    private val stremio get() = engine.stremio
    private val organizer get() = engine.organizer
    private val cfg get() = engine.cfg

    fun handle(r: Request, seg: List<String>): Response = try {
        route(r, seg)
    } catch (e: MediaEngine.ApiError) {
        Response.error(e.status, e.message ?: "failed")
    } catch (e: Told) {
        Response.error(400, engine.say(e))
    } catch (e: IllegalArgumentException) {
        Response.error(400, e.message ?: "invalid request")
    } catch (e: java.net.UnknownHostException) {
        Response.error(502, engine.tr(R.string.err_offline))
    } catch (e: java.io.IOException) {
        Response.error(502, e.message ?: "network error")
    } catch (e: org.json.JSONException) {
        Response.error(502, "Unexpected answer: ${e.message}")
    }

    private fun kind(s: String?) = s?.takeIf { it == "movie" || it == "series" } ?: throw IllegalArgumentException("Choose movies or shows")
    private fun JSONObject.number(k: String) = optInt(k, -1).takeIf { it >= 0 }

    private fun route(r: Request, seg: List<String>): Response = when (seg.firstOrNull()) {
        "discover" -> discover(r, seg.drop(1))
        "library" -> library(r, seg.drop(1))
        "series" -> engine.series.route(r, seg.drop(1))
        "movies" -> engine.movies.route(r, seg.drop(1))
        "monitored" -> monitored(r, seg.drop(1))
        else -> null
    } ?: Response.error(404, "no such endpoint")

    // --- Discover -------------------------------------------------------------------------------

    private fun addonsJson() = JSONObject().put("addons", JSONArray(stremio.list().map { it.json().put("health", stremio.healthJson(it.url)) }))

    private fun discover(r: Request, seg: List<String>): Response? {
        val get = r.method == "GET"; val post = r.method == "POST"
        return when {
            get && seg == listOf("addons") -> { stremio.ensureDefaults(); Response.json(addonsJson()) }
            post && seg == listOf("addons") -> { stremio.install(r.json().optString("url")); Response.json(addonsJson()) }
            post && seg == listOf("repository") -> {
                val repo = stremio.repository(r.json().optString("url"))
                val have = stremio.list().map { it.url }.toSet()
                Response.json(JSONObject().put("name", repo.name).put("addons", JSONArray(repo.addons.map {
                    JSONObject().put("url", it.url).put("name", it.name).put("description", it.about).put("installed", it.url in have)
                })))
            }
            post && seg == listOf("addons", "order") -> { stremio.order(r.json().strings("urls")); Response.json(addonsJson()) }
            post && seg == listOf("addons", "refresh") -> { stremio.refreshManifests(); Response.json(addonsJson()) }
            post && seg.size == 2 && seg[0] == "addons" -> {
                val b = r.json(); val url = b.optString("url")
                val ok = when (seg[1]) {
                    "remove" -> stremio.remove(url)
                    "toggle" -> stremio.setEnabled(url, b.optBoolean("enabled"))
                    "move" -> stremio.move(url, b.optBoolean("up"))
                    else -> return null
                }
                if (!ok) Response.error(404, "No such addon") else Response.json(addonsJson())
            }
            get && seg == listOf("catalogs") -> { stremio.ensureDefaults(); Response.json(JSONObject().put("catalogs", JSONArray(stremio.catalogs().map { it.json() } + engine.fresh.catalogs() + engine.trakt.catalogs()))) }
            get && seg == listOf("browse") -> {
                val url = r.query["url"].orEmpty(); val id = r.query["id"].orEmpty()
                if (url == Fresh.URL) stremio.ensureDefaults()
                val skip = r.query["skip"]?.toIntOrNull() ?: 0
                val anime = r.query["type"] == StremioCore.ANIME
                // Of an anime list several entries are one show: the screen is told where the addon's next page starts.
                val page = if (anime) stremio.page(url, StremioCore.ANIME, id, skip, r.query["genre"]) else null
                val list = page?.first ?: engine.browse(url, kind(r.query["type"]), id, skip, r.query["genre"])
                val o = JSONObject().put("results", JSONArray(list.map { it.json() }))
                if (page != null) o.put("next", skip + page.second).put("more", page.second > 0)
                if (url == Fresh.URL) o.put("more", false)
                if (url == MediaEngine.TRAKT) o.put("more", list.isNotEmpty() && TraktCore.shelves.firstOrNull { it.id == id }?.paged == true)
                Response.json(o)
            }
            get && seg == listOf("search") -> {
                val q = r.query["q"].orEmpty().trim()
                if (q.length !in 1..100) return Response.error(400, engine.tr(R.string.discover_search_hint))
                stremio.ensureDefaults()
                val type = r.query["type"]?.takeIf { it == "movie" || it == "series" }
                Response.json(JSONObject().put("results", JSONArray(stremio.search(q, type).map { it.json() }))
                    .put("searchable", stremio.list().any { a -> a.enabled && a.manifest.searchCatalogs.isNotEmpty() }))
            }
            get && seg == listOf("meta") -> {
                val type = r.query["type"].orEmpty(); val id = r.query["id"].orEmpty()
                val m = stremio.meta(type, id) ?: return Response.error(404, engine.tr(R.string.err_no_meta))
                val o = m.json()
                if (type == "movie" && OrganizerCore.IMDB.matches(id)) engine.outlook(id, m.year, m.released).let { o.put("out", it.out).put("cinema", it.dates.cinema ?: 0L).put("home", it.dates.home ?: 0L) }
                Response.json(o)
            }
            // The series a movie is part of, and whether its newcomers are added on their own.
            get && seg == listOf("collection") -> engine.collections.of(r.query["id"].orEmpty()).let { c ->
                Response.json(if (c == null) JSONObject() else JSONObject().put("id", "${c.id}").put("name", c.name).put("followed", engine.movies.follows(CollectionCore.URL, "${c.id}"))
                    .put("parts", JSONArray(c.parts.map { JSONObject().put("id", it.imdb).put("name", it.name).put("year", it.year ?: 0) })))
            }
            get && seg == listOf("people") -> Response.json(JSONObject().put("people", JSONArray(stremio.people(kind(r.query["type"]), r.query["id"].orEmpty()).take(24).map { it.json() })))
            get && seg == listOf("similar") -> Response.json(JSONObject().put("results", JSONArray(engine.similar(kind(r.query["type"]), r.query["id"].orEmpty()).map { it.json() })))
            get && seg == listOf("streams") -> streams(r)
            post && seg == listOf("download") -> {
                val b = r.json()
                val stream = b.optJSONObject("stream")?.let(StremioCore::streamFromJson) ?: return Response.error(400, engine.tr(R.string.err_nothing_to_download))
                Response.json(engine.take(b, stream))
            }
            post && seg == listOf("quick") -> Response.json(engine.quick(r.json()))
            else -> null
        }
    }

    private fun streams(r: Request): Response {
        val type = kind(r.query["type"]); val id = r.query["id"].orEmpty()
        val packs = r.query["packs"] == "1"
        val videoId = if (type == "series") StremioCore.videoId(id, r.query["season"]?.toIntOrNull() ?: 1, if (packs) 1 else r.query["episode"]?.toIntOrNull() ?: 1) else id
        val anime = engine.isAnime(type, id)
        val rules = engine.rulesOf(type, id, anime)
        val found = stremio.streams(type, videoId)
        val season = r.query["season"]?.toIntOrNull() ?: 1
        val whole = if (packs) SeriesCore.Season(season, engine.series.episodes(id, season)) else null
        val (fakes, real) = found.streams.partition { it.fake }
        var ranked = StremioCore.rank(real, rules.prefs(whole)).filter { !packs || it.seasonPack }
        fun usable(s: StremioCore.Stream) = s.torrent || s.url != null
        // The anime settings offer every group that has shown up.
        if (anime) {
            val known = AnimeCore.GROUPS.keys.toList()
            val seen = cfg.animeGroups
            AnimeCore.remember(seen, ranked.mapNotNull { ReleaseViewCore.group(it, known) }).let { if (it != seen) cfg.animeGroups = it }
        }
        val why = ranked.associateWith { SeriesCore.refusal(it, rules, pack = whole) }
        // After a search on its own found nothing as asked: the wanted sound first, then the best shared.
        if (r.query["near"] == "1") ranked = ranked.sortedWith(compareByDescending<StremioCore.Stream> { why[it] == null }.thenByDescending { rules.need?.sound(it) ?: 2 }.thenByDescending { it.seeders ?: 0 })
        return Response.json(JSONObject()
            .put("streams", JSONArray(ranked.take(if (r.query["all"] == "1") 300 else 80).mapIndexed { i, s -> s.json(i).put("downloadable", usable(s)).put("fits", why[s] == null).put("why", why[s]?.key ?: JSONObject.NULL) }))
            .put("fakes", fakes.size).put("addons", found.addons).put("failed", JSONArray(found.failed)).put("client", Downloader.ID)
            .put("profile", cfg.profileOf(id)?.name.orEmpty())
            .put("best", ranked.indexOfFirst { it.seeders != 0 && usable(it) && why[it] == null }))
    }

    // --- movies and shows together ------------------------------------------------------------------

    /** The same answer of both trackers as one: each entry says its type. */
    private fun monitored(r: Request, seg: List<String>): Response? {
        if (r.method == "POST" && seg == listOf("search")) return Response.json(JSONObject().put("queued", engine.movies.searchAll() + engine.series.searchAll()))
        if (r.method != "GET" || seg.size != 1) return null
        val parts = listOf("movie" to engine.movies, "series" to engine.series).map { (type, t) ->
            val answer = t.route(r, seg).takeIf { it.status == 200 } ?: return null
            type to JSONObject(String(answer.body))
        }
        val out = JSONObject()
        for ((type, o) in parts) for (k in o.keys()) {
            val v = o.get(k)
            if (v is JSONArray) { val all = out.array(k); v.objects().forEach { all.put(it.put("type", type)) } } else if (!out.has(k)) out.put(k, v)
        }
        SORT[seg[0]]?.let { (list, by) -> out.put(list, JSONArray(out.objects(list).sortedWith(by))) }
        return Response.json(out)
    }

    // --- library ----------------------------------------------------------------------------------

    private fun library(r: Request, seg: List<String>): Response? {
        val get = r.method == "GET"; val post = r.method == "POST"
        return when {
            get && seg.isEmpty() -> Response.json(libraryJson())
            get && seg == listOf("overview") -> {
                val tracked = listOf("movie" to engine.movies, "series" to engine.series).flatMap { (type, t) -> t.listJson().objects("items").onEach { it.put("type", type) } }
                val seen = engine.SeenNow()
                Response.json(JSONObject().put("items", JSONArray(LibraryCore.merge(tracked, engine.library.items(30_000)).onEach {
                    it.put("seen", seen.state(it.optString("type"), it.optString("id")))
                })))
            }
            get && seg == listOf("item") -> Response.json(itemJson(kind(r.query["type"]), r.query["id"].orEmpty(), r.query["name"].orEmpty(), r.query["year"]?.toIntOrNull()?.takeIf { it > 0 }))
            get && seg == listOf("known") -> Response.json(knownJson())
            get && seg == listOf("log") -> Response.json(JSONObject().put("lines", jsonArray(organizer.log.tail(300))))
            post && seg == listOf("organize") -> {
                if (r.json().optBoolean("dryRun")) return Response.json(JSONObject().put("plans", JSONArray(engine.organizeNow(true).plans.map { p ->
                    JSONObject().put("source", p.source).put("action", p.action.name.lowercase()).put("destination", p.destination ?: JSONObject.NULL)
                        .put("reason", p.reason).put("quality", p.quality.label)
                })))
                if (organizer.running) Response.error(409, engine.tr(R.string.err_organizing))
                else if (engine.organizeSoon()) Response.ok() else Response.error(409, engine.tr(R.string.err_server_off))
            }
            post && seg == listOf("undo") -> Response.json(JSONObject().put("undone", organizer.undo(r.json().optString("run")).also { engine.library.changed() }))
            post && seg.size == 2 && seg[0] == "review" -> {
                val b = r.json(); val id = identity(b)
                if (id.series && (id.season == null || id.episodes.isEmpty())) return Response.error(400, "Enter the season and episode")
                Response.json(JSONObject().put("destination", engine.resolveReview(seg[1], id, b.optBoolean("replace"))))
            }
            post && seg.size == 3 && seg[0] == "review" && seg[2] == "ignore" ->
                if (engine.ignoreReview(seg[1])) Response.ok() else throw Told(R.string.err_not_waiting)
            post && seg == listOf("delete") -> r.json().let { b ->
                Response.json(JSONObject().put("freed", engine.deleteFromLibrary(kind(b.optString("type")), b.optString("id"), b.number("season"), b.number("episode"))))
            }
            post && seg == listOf("opened") -> r.json().let { b -> engine.series.opened(b.optString("id"), b.getInt("season"), b.getInt("episode")); Response.ok() }
            post && seg == listOf("watched") -> r.json().let { b ->
                engine.watched(kind(b.optString("type")), b.optString("id"), b.number("season"), b.number("episode"), b.optLong("position"), b.optLong("duration"), if (b.has("on")) b.getBoolean("on") else null, b.optString("name"))
                Response.ok()
            }
            post && seg == listOf("rematch") -> r.json().let { b -> Response.json(JSONObject().put("folder", engine.rematch(kind(b.optString("type")), b.optString("id"), identity(b.getJSONObject("to"))))) }
            post && seg == listOf("subtitles") -> r.json().let { b ->
                val (videos, lacking) = engine.findSubtitles(kind(b.optString("type")), b.optString("id"), b.number("season"), b.number("episode"))
                Response.json(JSONObject().put("videos", videos).put("lacking", lacking))
            }
            get && seg == listOf("move") -> Response.json(moveJson())
            post && seg == listOf("move") -> {
                val picks = r.json().objects("items").map { it.optString("type") to it.optString("id") }
                Response.json(JSONObject().put("queued", engine.moveToMain(picks)))
            }
            get && seg == listOf("found") -> Response.json(foundJson())
            post && seg == listOf("found", "scan") -> { engine.findNow(again = true); Response.ok() }
            post && seg.size == 2 && seg[0] == "found" -> {
                val b = r.json(); val groups = b.strings("groups").toSet()
                when (seg[1]) {
                    "confirm" -> Response.json(JSONObject().put("added", engine.confirmFound(groups)))
                    "ignore" -> { engine.ignoreFound(groups); Response.ok() }
                    "restore" -> { groups.forEach(engine.finder::restore); Response.ok() }
                    "correct" -> { engine.correctFound(groups.first(), identity(b.getJSONObject("to"))); Response.ok() }
                    else -> null
                }
            }
            get && seg == listOf("arrange") -> Response.json(arrangeJson())
            post && seg == listOf("arrange") -> r.json().let { b ->
                val items = engine.elsewhere().filter { b.optBoolean(if (it.found) "found" else "others") }
                Response.json(JSONObject().put("queued", engine.arrange(items, b.optBoolean("tidy"), b.optBoolean("pictures"))))
            }
            get && seg == listOf("watches") -> Response.json(watchesJson())
            get && seg == listOf("deleted") -> Response.json(JSONObject().put("items", JSONArray(engine.deletedLog())))
            else -> null
        }
    }

    /** What the posters are marked by: here, followed, watched (all of it) and begun. */
    private fun knownJson(): JSONObject {
        val seen = engine.SeenNow()
        val followed = (engine.movies.listJson().objects("items") + engine.series.listJson().objects("items")).filter { it.optBoolean("monitored", true) }.map { it.optString("id") }
        val watched = JSONArray(); val begun = JSONArray()
        for (id in seen.keys.map { it.split(':')[1] }.toSet()) {
            val type = if (TraktSyncCore.movieKey(id) in seen.keys) "movie" else "series"
            when (seen.state(type, id)) { 2 -> watched.put(id); 1 -> begun.put(id) }
        }
        return JSONObject().put("have", jsonArray(engine.library.items().mapNotNull { it.imdb })).put("monitored", jsonArray(followed))
            .put("watched", watched).put("begun", begun)
    }

    private fun moveJson(): JSONObject {
        val m = engine.moving
        val items = if (m.running) emptyList() else engine.elsewhere().map { i ->
            JSONObject().put("type", i.type).put("id", i.id).put("name", i.name).put("year", i.year ?: 0).put("poster", LibraryIndex.poster(i).orEmpty())
                .put("size", i.videos.values.distinct().sumOf { it.length() })
        }.sortedBy { it.optString("name").lowercase() }
        return JSONObject().put("running", m.running).put("done", m.done).put("total", m.total).put("failed", m.failed).put("name", m.name).put("error", m.error)
            .put("items", JSONArray(items))
    }

    private fun foundJson(): JSONObject {
        val p = engine.finder.progress; val all = engine.finder
        return JSONObject().put("running", p.running).put("seen", p.files).put("named", p.named).put("toName", p.toName).put("folder", p.folder).put("last", all.lastRun)
            .put("ask", JSONArray(all.listJson { it.state == FoundCore.State.ASK && !it.weak })).put("weak", JSONArray(all.listJson { it.state == FoundCore.State.ASK && it.weak }))
            .put("added", JSONArray(all.listJson { it.state.listed })).put("ignored", JSONArray(all.listJson { it.state == FoundCore.State.NO && !it.weak }))
            .put("waiting", all.entries().count { it.state == FoundCore.State.NEW && it.gone == 0L })
    }

    /** What "organize everything" would do: titles and bytes to bring in, files to tidy, titles without pictures. */
    private fun arrangeJson(): JSONObject {
        val m = engine.moving
        val o = JSONObject().put("running", m.running).put("done", m.done).put("total", m.total).put("failed", m.failed).put("name", m.name).put("error", m.error).put("step", m.step)
        if (m.running) return o
        fun sum(items: List<LibraryIndex.Item>) = JSONObject().put("titles", items.size).put("size", items.flatMap { it.videos.values }.distinct().sumOf { it.length() })
        val (found, others) = engine.elsewhere().partition { it.found }; val own = engine.ownTitles()
        return o.put("found", sum(found)).put("others", sum(others)).put("tidy", own.sumOf { organizer.untidy(it).size } + engine.crowded().sumOf { it.videos.values.distinct().size }).put("pictures", engine.pictures.lacking(own).size)
            .put("free", engine.mediaDirs().movies.let { generateSequence(it) { f -> f.parentFile }.firstOrNull { f -> f.exists() }?.usableSpace ?: 0L }).put("folder", engine.mediaDirs().base.path)
    }

    /** The watched files that are here with when they go, and what else was watched. */
    private fun watchesJson(): JSONObject {
        engine.harvest()
        val here = HashSet<String>()
        val files = engine.cleanup.schedule().sortedByDescending { it.last }.map { f ->
            val imdb = f.item.imdb
            val key = imdb?.let { if (f.season == null) TraktSyncCore.movieKey(it) else TraktSyncCore.episodeKey(it, f.season, f.episode ?: 0) }
            key?.let(here::add)
            JSONObject().put("type", f.item.type).put("id", imdb ?: f.item.id).put("name", f.item.name).put("year", f.item.year ?: 0)
                .put("season", f.season ?: JSONObject.NULL).put("episode", f.episode ?: JSONObject.NULL)
                .put("watchedAt", key?.let(engine.seen::at)?.takeIf { it > 0 } ?: f.last).put("at", f.at ?: 0L).put("keep", f.keep?.name?.lowercase().orEmpty())
        }
        val past = engine.seen.keys().filter { it !in here }.mapNotNull { TraktSyncCore.play(it, engine.seen.at(it)) }.sortedByDescending { it.at }.take(300).map { p ->
            JSONObject().put("type", if (p.season == null) "movie" else "series").put("id", p.imdb).put("name", engine.seen.name(p.imdb))
                .put("season", p.season ?: JSONObject.NULL).put("episode", p.episode ?: JSONObject.NULL).put("watchedAt", p.at)
        }
        return JSONObject().put("here", JSONArray(files)).put("past", JSONArray(past)).put("movieDays", cfg.cleanMovieDays).put("episodeDays", cfg.cleanEpisodeDays)
    }

    private fun identity(b: JSONObject) = OrganizerCore.Identity(
        kind(b.optString("type")), b.optString("name").trim().ifEmpty { throw Told(R.string.lib_title_missing) }, b.optInt("year", 0).takeIf { it in 1870..2200 },
        b.optString("imdb").takeIf { OrganizerCore.IMDB.matches(it) }, b.number("season"), listOfNotNull(b.number("episode")),
    )

    /** What the library holds of one title, file by file. */
    private fun itemJson(type: String, id: String, name: String, year: Int?): JSONObject {
        val found = engine.library.find(type, id, name, year)
        val watched = engine.SeenNow()
        val all = JSONObject().put("watched", watched.state(type, found?.imdb ?: id) == 2)
        val item = found ?: return all.put("present", false).put("seen", jsonArray(engine.seen.episodesOf(id)))
        val seen = if (type == "series") engine.watchedOf(item) else emptySet()
        if (type == "movie" && item.imdb == null) all.put("watched", engine.movieWatched(item))
        val files = item.videos.entries.groupBy({ it.value }, { it.key }).map { (f, keys) ->
            val key = keys.first()
            JSONObject().put("path", f.path).put("name", f.name).put("size", f.length())
                // Files are filed under clean names: what they were is on record.
                .put("quality", MediaNameCore.quality(f.name).label.ifEmpty { engine.organizer.quality(f)?.let(MediaNameCore.Quality::labelOf).orEmpty() })
                .put("watched", jsonArray(keys.filter { it in seen })).put("keys", jsonArray(keys)).put("season", key.substringBefore(':').toIntOrNull() ?: JSONObject.NULL).put("episode", key.substringAfter(':', "").toIntOrNull() ?: JSONObject.NULL)
                .put("subs", jsonArray(LibraryIndex.subtitles(f).mapNotNull { OrganizerCore.subtitleInfo(it.name, f.name.substringBeforeLast('.')).lang }.distinct()))
        }
        return all.put("present", true).put("elsewhere", engine.library.elsewhere(item)).put("found", item.found).put("seen", jsonArray(seen)).put("id", item.id).put("name", item.name).put("year", item.year ?: 0).put("folder", item.folder.name)
            .put("size", files.sumOf { it.getLong("size") }).put("files", JSONArray(files.sortedWith(compareBy({ it.optInt("season") }, { it.optInt("episode") }, { it.getString("name") }))))
    }

    private fun libraryJson(): JSONObject {
        val snap = engine.snapshot
        val reqs = engine.requestsSnapshot().asReversed().take(100).map { req ->
            val t = engine.torrentFor(req, snap)
            JSONObject(req.toString()).apply {
                remove("key")
                if (t != null) put("progress", if (req.has("fileIdx") && t.files.size > req.optInt("fileIdx")) t.files[req.getInt("fileIdx")].let { f -> if (f.done) 1.0 else t.progress } else t.progress)
                    .put("speed", t.downSpeed).put("eta", t.eta).put("torrentState", t.state)
                else put("torrentState", if (req.optString("state") == "downloading") "missing" else JSONObject.NULL)
            }
        }
        return JSONObject()
            .put("requests", JSONArray(reqs))
            .put("organizer", organizer.stateJson())
            .put("counts", organizer.libraryCounts())
            .put("clients", JSONArray().put(JSONObject().put("id", Downloader.ID).put("running", engine.downloader.running())))
            .put("hasClient", true)
            .put("hold", engine.holdReason ?: JSONObject.NULL)
    }

    private companion object {
        val SORT = mapOf<String, Pair<String, Comparator<JSONObject>>>(
            "calendar" to ("entries" to compareBy({ it.optLong("released") }, { it.optString("name") }, { it.optInt("season") }, { it.optInt("episode") })),
            "wanted" to ("wanted" to compareBy({ it.optString("name") }, { it.optInt("season") }, { it.optInt("episode") })),
            "history" to ("history" to compareByDescending { it.optLong("updated") }),
            "list" to ("items" to compareBy { it.optString("name").lowercase() }),
        )
    }
}
