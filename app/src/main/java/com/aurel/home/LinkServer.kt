package com.aurel.home

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.InetAddress

/** What is known about a title beyond its files. */
data class TitleInfo(
    val overview: String? = null, val genres: List<String> = emptyList(), val rating: Double? = null,
    val year: Int? = null, val episodeTitles: Map<String, String> = emptyMap(), val cast: List<String> = emptyList(), val directors: List<String> = emptyList(),
)

/** What the server needs from the phone. All of it may be asked from several threads at once. */
interface ServerDeck {
    val name: String
    val version: String
    fun items(): List<LibraryIndex.Item>
    /** Never waits for the internet: null until the details have arrived. */
    fun info(item: LibraryIndex.Item): TitleInfo?
    fun probe(file: File): Probe
    /** What [probe] already knows of [file], without opening it: a list of hundreds must not wait for each one. */
    fun known(file: File): Probe? = probe(file)
    /** "Primary" or "Backdrop"; null when there is none. */
    fun picture(item: LibraryIndex.Item, type: String): File?
    /** Removed from the library and the disk. */
    fun delete(item: LibraryIndex.Item)
    /** A player says how far into [title] it is; [stopped] when it closed it. */
    fun playing(title: Catalog.Node, percent: Double, stopped: Boolean) {}
    /** The file's named chapters. */
    fun chapters(file: File): List<TrackCore.Chapter> = emptyList()
    /** An episode's intro, recap and credits ([PlaybackCore.segments]); null when not known or switched off. */
    fun segments(imdb: String, season: Int, episode: Int): JSONArray? = null
    /** The pictures shown while seeking: what there is, and sheet [n] of them. */
    fun trickplay(file: File): JSONObject? = null
    fun tile(file: File, n: Int): File? = null
    /** A player signed in. */
    fun seen() {}
    /** A player waits to be let in. */
    fun asked(ask: PairDesk.Ask) {}

    /** Subtitles to pick from for a video of [imdb]; [videoId] is "tt…" or "tt…:season:episode". */
    fun offers(file: File, type: String, videoId: String, language: String): JSONArray = JSONArray()

    /** Saves the offered one [id] beside the video. */
    fun addOffer(file: File, id: String): Boolean = false
}

/**
 * YtsTor's own protocol, for Aurel Player: who you are, the library with what you watched, the files,
 * their pictures and subtitles. It lives under "/yts" on one port; a person is known by the secret key in
 * the address ("/yts/k/<key>/..."), which also answers the Aurel calls under "aurel/api". Files are sent as
 * they are. Only the home network and this phone are answered.
 */
class LinkServer(private val deck: ServerDeck, private val accounts: ServerAccounts, private val api: AurelApi?, val desk: PairDesk = PairDesk()) {
    @Volatile private var catalogCache: Pair<List<LibraryIndex.Item>, Catalog>? = null

    private fun catalog(): Catalog {
        val items = deck.items()
        catalogCache?.takeIf { it.first === items }?.let { return it.second }
        return Catalog(items).also { catalogCache = items to it }
    }

    fun handle(r: Request): Response {
        val from = r.remote
        if (from != null && !local(from)) return Response.error(403, "Only the home network is answered")
        var path = r.path.split('/').filter { it.isNotEmpty() }
        if (path.firstOrNull() != ROOT) return Response.error(404, "not found")
        path = path.drop(1)
        if (path == listOf("aurel", "hello")) return Response.json(hello())
        if (path == listOf("v1", "signin") && r.method == "POST") {
            val b = r.json()
            val person = accounts.signIn(b.optString("name"), b.optString("password")) ?: return Response.error(401, "Wrong name or password")
            deck.seen()
            return Response.json(JSONObject().put("key", person.key).put("serverId", accounts.serverId))
        }
        // Let in by the owner instead of a password: the player shows the number and asks until it was allowed.
        if (path == listOf("v1", "pair") && r.method == "POST") {
            if (r.length > 4096) return Response.error(413, "too long")
            val ask = desk.ask(r.json().optString("device"), from?.hostAddress.orEmpty()) ?: return Response.error(429, "Too many devices are waiting")
            deck.asked(ask)
            return Response.json(JSONObject().put("code", ask.code).put("secret", ask.secret))
        }
        if (path.size == 3 && path[0] == "v1" && path[1] == "pair") {
            val ask = desk.find(path[2]) ?: return Response.error(404, "not found")
            val person = ask.person?.let { accounts.byId(it) ?: return Response.error(404, "not found") }
            return Response.json(JSONObject().put("approved", person != null).apply { person?.let { put("key", it.key).put("serverId", accounts.serverId) } })
        }
        if (path.size < 3 || path[0] != "k") return Response.error(404, "not found")
        val person = accounts.byKey(path[1]) ?: return Response.error(404, "not found")
        path = path.drop(2)
        if (path == listOf("aurel", "hello")) return Response.json(hello())
        deck.seen()
        if (path.size >= 2 && path[0] == "aurel" && path[1] == "api") return api?.handle(person, r, path.drop(2).joinToString("/")) ?: Response.error(404, "not found")
        if (path[0] != "v1") return Response.error(404, "not found")
        return answer(person, r, path.drop(1)) ?: Response.error(404, "not found")
    }

    private fun hello() = JSONObject().put("Service", "YtsTor").put("Name", deck.name).put("ServerName", deck.name)
        .put("Id", accounts.serverId).put("Version", deck.version).put("Devices", true).put("Api", if (api == null) 0 else AurelApi.LEVEL)
        .put("Protocol", PROTOCOL)

    private fun answer(person: ServerAccounts.Person, r: Request, p: List<String>): Response? {
        val get = r.method == "GET"
        // A film that plays asks for its file and says where it is again and again: what was read before answers that. Reading the
        // library takes the storage the film is sent from. Only what is not known there, or has gone, is looked up anew.
        fun node(i: Int) = p.getOrNull(i)?.let(Catalog::clean)?.let { id ->
            catalogCache?.second?.byId?.get(id)?.takeIf { r.method != "DELETE" && it.file?.isFile != false } ?: catalog().byId[id]
        }
        return when {
            get && p == listOf("me") -> Response.json(JSONObject().put("id", person.id).put("name", person.name).put("admin", person.admin)
                .put("hasPassword", person.hasPassword).put("serverId", accounts.serverId).put("serverName", deck.name))
            get && p == listOf("library") -> {
                val tree = catalog()
                val watch = accounts.watch(person.id)
                val beside = LibraryIndex.Beside()
                val all = listOf(tree.movies, tree.shows) + tree.titles().flatMap(::withChildren)
                Response.json(JSONObject().put("nodes", JSONArray(all.map { json(it, watch, false, beside) })))
            }
            p.size == 2 && p[0] == "node" -> node(1)?.let { x ->
                if (r.method == "DELETE") {
                    if (!person.admin || (x.type != "Movie" && x.type != "Series")) return Response.error(403, "Not allowed")
                    deck.delete(x.item!!); Response(204, ByteArray(0))
                } else Response.json(json(x, accounts.watch(person.id), true))
            }
            p.size == 2 && p[0] == "state" && r.method == "POST" -> node(1)?.let { x -> change(person, x, r.json()); Response(204, ByteArray(0)) }
            get && p.size == 2 && p[0] == "file" -> node(1)?.file?.let { FileServe.serve(r, it) }
            get && p.size == 3 && p[0] == "picture" -> node(1)?.item?.let { item ->
                deck.picture(item, if (p[2] == "backdrop") "Backdrop" else "Primary")
            }?.let { file ->
                val sent = FileServe.serve(r, file)
                Response(sent.status, sent.body, "image/jpeg", mapOf("Cache-Control" to "max-age=604800"), sent.stream, sent.length)
            }
            get && p.size == 3 && p[0] == "trickplay" -> node(1)?.file?.let { video -> p[2].toIntOrNull()?.let { deck.tile(video, it) } }?.let { sheet ->
                val sent = FileServe.serve(r, sheet)
                Response(sent.status, sent.body, "image/jpeg", mapOf("Cache-Control" to "max-age=604800"), sent.stream, sent.length)
            }
            get && p.size == 3 && p[0] == "subsearch" -> node(1)?.let { x ->
                val file = x.file; val imdb = x.item?.imdb
                if (!person.admin) Response.error(403, "Not allowed")
                else if (file == null || imdb == null) Response.json(JSONObject().put("subtitles", JSONArray()))
                else {
                    val season = x.season; val episode = x.episode
                    val videoId = if (x.type == "Episode" && season != null && episode != null) "$imdb:$season:$episode" else imdb
                    Response.json(JSONObject().put("subtitles", deck.offers(file, x.item!!.type, videoId, p[2])))
                }
            }
            p.size == 2 && p[0] == "subadd" && r.method == "POST" -> node(1)?.file?.let { file ->
                if (!person.admin) Response.error(403, "Not allowed")
                else if (deck.addOffer(file, r.json().optString("id"))) Response(204, ByteArray(0))
                else Response.error(502, "That subtitle could not be downloaded")
            }
            // "2.vtt": the third subtitle beside the video, in the form asked for.
            get && p.size == 3 && p[0] == "sub" -> node(1)?.file?.let { video ->
                LibraryIndex.subtitles(video).getOrNull(p[2].substringBefore('.').toIntOrNull() ?: -1)
                    ?.let { FileServe.subtitle(it, p[2].substringAfter('.', ""), video.name.substringBeforeLast('.')) }
            }
            else -> null
        }
    }

    private fun withChildren(x: Catalog.Node): List<Catalog.Node> = listOf(x) + x.children.flatMap(::withChildren)

    /** "position" (with "stopped") is where playing stands; "resume" sets it as it is; "played" and "favorite" mark. */
    private fun change(person: ServerAccounts.Person, x: Catalog.Node, b: JSONObject) {
        if (b.has("position")) {
            val file = x.file ?: return
            val runtime = deck.probe(file).runtimeMs * 10_000
            accounts.progress(person.id, x.id, b.getLong("position"), runtime, b.optBoolean("stopped"))
            // Only the owner's watching goes to the owner's Trakt.
            if (runtime > 0 && person.id == accounts.people().firstOrNull()?.id)
                deck.playing(x, TraktCore.percent(b.getLong("position"), runtime), b.optBoolean("stopped"))
        }
        if (b.has("favorite")) accounts.mark(person.id, listOf(x.id)) { it.copy(favorite = b.getBoolean("favorite")) }
        if (b.has("resume")) accounts.mark(person.id, listOf(x.id)) { it.copy(positionTicks = b.getLong("resume")) }
        if (b.has("played")) {
            val played = b.getBoolean("played")
            accounts.mark(person.id, x.leaves().map { it.id }) {
                if (played) it.copy(played = true, playCount = it.playCount + 1, positionTicks = 0, last = System.currentTimeMillis())
                else it.copy(played = false, playCount = 0, positionTicks = 0)
            }
        }
    }

    /** One entry of the library. [open] reads the file's tracks now; a list only says what is already known. */
    private fun json(x: Catalog.Node, watch: Map<String, ServerAccounts.Watch>, open: Boolean, beside: LibraryIndex.Beside = LibraryIndex.Beside()): JSONObject {
        val o = JSONObject().put("id", x.id).put("kind", KINDS.getValue(x.type)).put("name", x.name).put("added", x.added)
        x.parent?.let { o.put("parent", it.id) }
        x.series?.let { o.put("series", it.id) }
        x.season?.let { o.put("season", it) }
        x.episode?.let { o.put("episode", it) }
        watch[x.id]?.let { w -> o.put("position", w.positionTicks).put("played", w.played).put("favorite", w.favorite).put("playCount", w.playCount).put("last", w.last) }
        val item = x.item ?: return o.put("name", x.name)
        item.imdb?.let { o.put("imdb", it).put("pictured", true) }
        val info = deck.info(item)
        if (x.type == "Movie" || x.type == "Series") {
            (info?.year ?: item.year)?.let { o.put("year", it) }
            info?.rating?.let { o.put("rating", it) }
            info?.overview?.let { o.put("overview", it) }
            o.put("genres", JSONArray(info?.genres.orEmpty()))
            o.put("cast", JSONArray(info?.cast.orEmpty())).put("directors", JSONArray(info?.directors.orEmpty()))
        }
        if (x.type == "Episode") info?.episodeTitles?.get("${x.season}:${x.episode}")?.let { o.put("name", it) }
        x.file?.let { file ->
            val media = (if (open) deck.probe(file) else deck.known(file))?.json() ?: JSONObject()
            val subs = beside.subtitles(file).map {
                JSONObject().put("format", MediaNameCore.extension(it.name))
                    .put("language", OrganizerCore.subtitleInfo(it.name, file.name.substringBeforeLast('.')).lang ?: JSONObject.NULL)
            }
            o.put("media", media.put("name", file.name).put("size", file.length()).put("subs", JSONArray(subs)))
            // Only for the one a player opens: these take reading, and one of them asks the internet.
            if (open) {
                deck.chapters(file).takeIf { it.isNotEmpty() }?.let { all -> o.put("chapters", JSONArray(all.map { JSONObject().put("name", it.name).put("ms", it.ms) })) }
                val season = x.season; val episode = x.episode; val imdb = item.imdb
                if (x.type == "Episode" && imdb != null && season != null && episode != null) deck.segments(imdb, season, episode)?.let { o.put("segments", it) }
                deck.trickplay(file)?.let { o.put("trickplay", it) }
            }
        }
        return o
    }

    companion object {
        /** The first port tried; the one in use is [ServerHost.port]. */
        const val PORT = 8097
        const val ROOT = "yts"
        /** 2: players can ask to be let in ("v1/pair"). */
        const val PROTOCOL = 2
        private val KINDS = mapOf("CollectionFolder" to "folder", "Movie" to "movie", "Series" to "series", "Season" to "season", "Episode" to "episode")

        /** This phone or the home network: never an address from the mobile network or the internet. */
        fun local(a: InetAddress): Boolean = a.isLoopbackAddress || a.isSiteLocalAddress || a.isLinkLocalAddress ||
            a is java.net.Inet6Address && (a.address[0].toInt() and 0xfe) == 0xfc
    }
}
