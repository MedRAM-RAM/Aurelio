package com.aurel.home

import org.json.JSONArray
import org.json.JSONObject

/** What the calls under `/aurel/api` need from the engine. */
interface AurelBackend {
    /** One call of the engine's own API (see [MediaHost.call]); throws [MediaEngine.ApiError]. */
    fun call(method: String, path: String, query: Map<String, String> = emptyMap(), body: JSONObject? = null): JSONObject
    /** Gives up the download of request [id]; with [again] its release is blocked and another one looked for. False when it has ended. */
    fun drop(id: String, again: Boolean): Boolean
    /** Running torrent clients as `id to running`, then free and total bytes. */
    fun status(): Triple<List<Pair<String, Boolean>>, Long, Long>
    /** What waits or failed is tried again now. */
    fun wake()
    /** Where the library server answers. */
    val port: Int get() = LinkServer.PORT
}

/**
 * Aurel Player's "ask for a title" side, answered in the words Aurel Server uses, so the player needs no
 * change: lists, search, a title's page, asking, what is coming, picking a release by hand, and people.
 * "radarr" and "sonarr" in these answers mean the movie and the show tracker.
 */
class AurelApi(private val backend: AurelBackend, private val accounts: ServerAccounts, private val version: String, private val itemOf: (imdb: String) -> String) {
    private class Refused(val status: Int, val reason: String) : Exception(reason)

    /** The releases shown last, so that "grab" takes exactly the one that was picked. */
    private val offered = object : LinkedHashMap<String, JSONObject>(64, .75f, true) {
        override fun removeEldestEntry(e: MutableMap.MutableEntry<String, JSONObject>) = size > 500
    }

    fun handle(who: ServerAccounts.Person, r: Request, name: String): Response = try {
        if (name in RULING && !who.admin) throw Refused(403, "not_admin")
        val q = r.query
        val b = if (r.method == "POST") r.json() else JSONObject()
        Response.json(when (if (name == "info") name else "${r.method} $name") {
            "info" -> JSONObject().put("userId", who.id).put("userName", who.name).put("version", version).put("api", LEVEL)
                .put("request", true).put("manage", who.admin).put("people", who.admin).put("guest", !who.admin)
            "GET discover" -> discover(q)
            "GET title" -> title(q)
            "GET item" -> JSONObject().put("item", itemOf(imdb(q["imdb"])))
            "POST request" -> request(b)
            "GET downloads" -> downloads()
            "GET wanted" -> wanted()
            "POST search" -> search(b)
            "POST another" -> give(b, again = true)
            "POST cancel" -> give(b, again = false)
            "POST forget" -> forget(b)
            "GET releases" -> releases(q)
            "POST grab" -> grab(b)
            "GET status" -> status()
            "POST start" -> { backend.wake(); done() }
            "POST person" -> person(b)
            else -> throw Refused(404, "failed")
        })
    } catch (e: Refused) {
        refusal(e.status, e.reason)
    } catch (e: MediaEngine.ApiError) {
        refusal(502, "failed", e.message)
    } catch (e: Exception) {
        refusal(502, if (e is java.net.UnknownHostException) "no_internet" else "failed", e.message)
    }

    private fun refusal(status: Int, reason: String, message: String? = null) =
        Response.json(JSONObject().put("reason", reason).put("error", message ?: reason), status)

    private fun imdb(s: String?) = s?.takeIf { OrganizerCore.IMDB.matches(it) } ?: throw Refused(400, "unknown_title")
    private fun type(s: String?) = if (s == "series") "series" else "movie"
    private fun tracker(type: String) = if (type == "series") "series" else "movies"
    private fun done() = JSONObject().put("ok", true)

    private fun known(): Pair<Set<String>, Set<String>> = backend.call("GET", "library/known").let { it.strings("have").toSet() to it.strings("monitored").toSet() }

    private fun brief(m: JSONObject, type: String, known: Pair<Set<String>, Set<String>>): JSONObject? {
        val id = m.text("id")?.takeIf(OrganizerCore.IMDB::matches) ?: return null
        return JSONObject().put("imdb", id).put("type", type).put("name", m.optString("name")).put("year", m.optInt("year").takeIf { it > 0 }?.toString().orEmpty())
            .put("poster", m.text("poster").orEmpty()).put("background", "").put("rating", "").put("genres", JSONArray())
            .put("description", m.text("description").orEmpty())
            .put("state", if (id in known.first) "available" else if (id in known.second) "wanted" else "none")
    }

    private fun discover(q: Map<String, String>): JSONObject {
        val type = type(q["type"])
        val search = q["search"]?.trim().orEmpty()
        val known = known()
        val skip = q["skip"]?.toIntOrNull() ?: 0
        val list = if (search.isNotEmpty()) backend.call("GET", "discover/search", mapOf("q" to search, "type" to type)).objects("results")
        else {
            val wanted = when (q["list"]) { "imdbRating" -> "imdbRating"; "year" -> "year"; else -> "top" }
            val all = backend.call("GET", "discover/catalogs").objects("catalogs").filter { it.optString("type") == type }
            val catalog = all.firstOrNull { it.optString("id") == wanted } ?: all.firstOrNull() ?: throw Refused(502, "no_internet")
            val query = hashMapOf("url" to catalog.optString("url"), "type" to type, "id" to catalog.optString("id"), "skip" to "$skip")
            q["genre"]?.takeIf { it.isNotBlank() }?.let { query["genre"] = it }
            backend.call("GET", "discover/browse", query).objects("results")
        }
        val out = JSONObject().put("items", JSONArray(list.mapNotNull { brief(it, type, known) }))
        if (search.isEmpty() && q["page"] == "1" && list.isNotEmpty()) out.put("next", skip + list.size)
        return out
    }

    private fun title(q: Map<String, String>): JSONObject {
        val id = imdb(q["imdb"]); val type = type(q["type"])
        val meta = backend.call("GET", "discover/meta", mapOf("type" to type, "id" to id))
        val known = known()
        val out = brief(JSONObject(meta.toString()).put("id", id), type, known)!!
        out.put("background", meta.text("background").orEmpty()).put("rating", meta.text("rating").orEmpty())
            .put("genres", meta.optJSONArray("genres") ?: JSONArray()).put("cast", meta.optJSONArray("cast") ?: JSONArray())
            .put("directors", meta.optJSONArray("directors") ?: JSONArray()).put("added", id in known.second)
            .put("minutes", Regex("\\d+").find(meta.text("runtime").orEmpty())?.value?.toInt() ?: 0)
            .put("certification", "").put("logo", "").put("status", "").put("item", if (id in known.first) itemOf(id) else "")
            .put("trailer", meta.text("trailer")?.substringAfter("v=", "").orEmpty())
        if (type == "series") {
            val shown = meta.objects("videos").groupBy { it.optInt("season") }.filterKeys { it > 0 }.toSortedMap()
            val tracked = backend.call("GET", "series/item", mapOf("id" to id))
            val have = tracked.objects("episodes")
            val today = java.time.LocalDate.now().toString()
            out.put("seasons", JSONArray(shown.map { (n, eps) ->
                JSONObject().put("number", n).put("total", eps.size)
                    .put("aired", eps.count { e -> e.text("released")?.take(10)?.let { it <= today } == true })
                    .put("have", have.count { it.optInt("season") == n && it.optString("status") in setOf("have", "upgradable") })
                    .put("wanted", have.any { it.optInt("season") == n && it.optBoolean("monitored") })
                    .put("year", eps.mapNotNull { it.text("released")?.take(4) }.minOrNull().orEmpty())
            }))
        }
        return out
    }

    private fun request(b: JSONObject): JSONObject {
        val id = imdb(b.optString("imdb")); val type = type(b.optString("type"))
        val picked = b.optJSONArray("seasons")?.let { a -> (0 until a.length()).map { a.optInt(it) }.filter { it > 0 } }.orEmpty()
        // With seasons picked by hand, or a release about to be picked, nothing is searched for on its own.
        val mode = when {
            b.optBoolean("quiet") || picked.isNotEmpty() -> "none"
            else -> when (b.optString("what")) { "future" -> "future"; "first" -> "first"; else -> "all" }
        }
        backend.call("POST", "${tracker(type)}/add", body = JSONObject().put("id", id).put("name", b.optString("name"))
            .put("year", b.optString("year").take(4).toIntOrNull() ?: 0).put("monitor", mode))
        if (type == "movie") backend.call("POST", "movies/set", body = JSONObject().put("id", id).put("monitored", true))
        for (season in picked) backend.call("POST", "series/monitor", body = JSONObject().put("id", id).put("season", season).put("on", true))
        // Asked for, not "now": what the settings wait for is still waited for.
        if (!b.optBoolean("quiet")) runCatching { backend.call("POST", "${tracker(type)}/search", body = JSONObject().put("id", id).put("patient", true)) }
        return done().put("id", 1).put("state", "wanted")
    }

    private fun number(id: String) = id.hashCode() and 0x7fffffff

    private fun requests() = backend.call("GET", "library").objects("requests").filter { it.optString("state") in setOf("downloading", "downloaded") }

    private fun downloads(): JSONObject = JSONObject().put("unavailable", JSONArray()).put("items", JSONArray(requests().map { req ->
        val series = req.optString("type") == "series"
        val progress = req.optDouble("progress", 0.0).coerceIn(0.0, 1.0)
        val size = req.optLong("size")
        val season = req.optInt("season", 0)
        val episode = req.optInt("episode", 0)
        val eta = req.optLong("eta", 0)
        JSONObject().put("id", number(req.optString("id"))).put("service", if (series) "sonarr" else "radarr").put("type", if (series) "series" else "movie")
            .put("imdb", req.optString("imdb")).put("title", req.optString("name")).put("season", season)
            .put("episodes", JSONArray(if (series && episode > 0) listOf(episode) else emptyList<Int>()))
            .put("sub", if (!series) req.optInt("year").takeIf { it > 0 }?.toString().orEmpty() else if (episode > 0) "S%02dE%02d".format(java.util.Locale.ROOT, season, episode) else "")
            .put("poster", req.optString("poster")).put("progress", Math.round(progress * 1000) / 10.0)
            .put("size", size).put("left", (size * (1 - progress)).toLong())
            .put("status", if (req.optString("state") == "downloaded") "completed" else if (req.optString("torrentState") == "paused") "paused" else "downloading")
            .put("state", "").put("warning", req.optString("torrentState") in setOf("missing", "error"))
            .put("timeleft", if (eta in 1..864_000) "%02d:%02d:%02d".format(java.util.Locale.ROOT, eta / 3600, eta / 60 % 60, eta % 60) else "")
    }))

    private fun wanted(): JSONObject {
        val (have, _) = known()
        val movies = backend.call("GET", "movies/list").objects("items").filter { it.optBoolean("monitored", true) && it.optString("id") !in have }.map {
            JSONObject().put("service", "radarr").put("type", "movie").put("ready", it.optString("status") != "unaired") to it
        }
        val shows = backend.call("GET", "series/wanted").objects("wanted").groupBy { it.optString("id") }.map { (_, eps) ->
            JSONObject().put("service", "sonarr").put("type", "series").put("have", 0).put("aired", eps.size) to eps.first()
        }
        return JSONObject().put("unavailable", JSONArray()).put("items", JSONArray((movies + shows).take(100).map { (o, t) ->
            o.put("imdb", t.optString("id")).put("title", t.optString("name")).put("year", t.optInt("year").takeIf { it > 0 }?.toString().orEmpty())
                .put("poster", t.optString("poster"))
        }))
    }

    private fun held(b: JSONObject): Pair<String, String> {
        val id = imdb(b.optString("imdb"))
        val movie = backend.call("GET", "movies/item", mapOf("id" to id)).optBoolean("tracked")
        if (!movie && !backend.call("GET", "series/item", mapOf("id" to id)).optBoolean("tracked")) throw Refused(404, "gone")
        return id to if (movie) "movies" else "series"
    }

    private fun search(b: JSONObject): JSONObject {
        val (id, tracker) = held(b)
        backend.call("POST", "$tracker/search", body = JSONObject().put("id", id))
        return done()
    }

    private fun forget(b: JSONObject): JSONObject {
        val (id, tracker) = held(b)
        backend.call("POST", "$tracker/remove", body = JSONObject().put("id", id))
        return done()
    }

    private fun give(b: JSONObject, again: Boolean): JSONObject {
        val req = requests().firstOrNull { number(it.optString("id")) == b.optInt("id", -1) } ?: throw Refused(404, "gone")
        if (!backend.drop(req.optString("id"), again)) throw Refused(404, "gone")
        return done()
    }

    private fun releases(q: Map<String, String>): JSONObject {
        val id = imdb(q["imdb"])
        val series = backend.call("GET", "series/item", mapOf("id" to id)).optBoolean("tracked") || q["season"] != null
        val type = if (series) "series" else "movie"
        val season = q["season"]?.toIntOrNull()
        val episode = q["episode"]?.toIntOrNull()
        val query = hashMapOf("type" to type, "id" to id)
        if (series) {
            if (season == null) throw Refused(400, "failed")
            query["season"] = "$season"
            if (episode == null) query["packs"] = "1" else query["episode"] = "$episode"
        }
        val found = backend.call("GET", "discover/streams", query)
        val name = backend.call("GET", "discover/meta", mapOf("type" to type, "id" to id)).optString("name")
        val items = found.objects("streams").filter { it.optBoolean("downloadable") }.mapIndexed { i, s ->
            val guid = ServerAccounts.random(12)
            synchronized(offered) {
                offered[guid] = JSONObject().put("stream", s).put("type", type).put("id", id).put("name", name)
                    .put("season", season ?: -1).put("episode", episode ?: -1).put("pack", series && episode == null)
            }
            JSONObject().put("guid", guid).put("indexerId", i).put("site", s.optString("addon")).put("title", s.optString("release"))
                .put("quality", s.optString("quality")).put("lines", s.optInt("resolution")).put("source", "")
                .put("size", s.optLong("size")).put("hours", 0).put("protocol", "torrent").put("score", s.optInt("score"))
                .put("languages", JSONArray()).put("whole", s.optBoolean("seasonPack")).put("episodes", JSONArray(listOfNotNull(episode)))
                .put("fits", s.optBoolean("fits")).put("why", JSONArray())
                .apply { if (!s.isNull("seeders")) put("seeders", s.optInt("seeders")) }
        }
        return JSONObject().put("items", JSONArray(items))
    }

    private fun grab(b: JSONObject): JSONObject {
        val pick = synchronized(offered) { offered[b.optString("guid")] } ?: throw Refused(404, "gone")
        backend.call("POST", "discover/download", body = JSONObject(pick.toString()).apply { if (optInt("season") < 0) remove("season"); if (optInt("episode") < 0) remove("episode") })
        return done()
    }

    private fun status(): JSONObject {
        val (clients, free, total) = backend.status()
        return JSONObject().put("version", version).put("free", free).put("total", total).put("services", JSONArray(clients.map { (id, on) ->
            JSONObject().put("id", id).put("state", if (on) "on" else "off")
        }))
    }

    private fun person(b: JSONObject): JSONObject {
        val name = b.optString("name").trim()
        if (name.isEmpty()) throw Refused(400, "bad_name")
        val made = accounts.add(name, null) ?: throw Refused(400, "bad_name")
        return JSONObject().put("key", made.key).put("user", made.name).put("port", backend.port)
    }

    companion object {
        /** The level of these calls, as Aurel Server counts them: the fourth lists releases and takes the one that is picked. */
        const val LEVEL = 4
        private val RULING = setOf("another", "cancel", "forget", "status", "start", "releases", "grab", "person")
    }
}
