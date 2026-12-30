package com.aurel.home

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.InetAddress
import java.util.concurrent.ConcurrentHashMap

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
    /** A player signed in. */
    fun seen() {}
}

/**
 * The part of Jellyfin's API that Aurel Player and other Jellyfin apps use, served from the files Aurel
 * filed: sign-in, browsing, direct play with seeking, subtitles beside the video, what was watched.
 * Nothing is converted. A watch link (`/k/<key>/...`) signs its person in by the address alone and also
 * answers the Aurel calls under `/aurel/api`. Only the home network and this phone are answered.
 */
class JellyServer(private val deck: ServerDeck, private val accounts: ServerAccounts, private val api: AurelApi?) {
    /** Devices that signed in or played, for "Sessions". */
    private val devices = ConcurrentHashMap<String, JSONObject>()
    @Volatile private var catalogCache: Pair<List<LibraryIndex.Item>, Catalog>? = null

    private fun catalog(): Catalog {
        val items = deck.items()
        catalogCache?.takeIf { it.first === items }?.let { return it.second }
        return Catalog(items).also { catalogCache = items to it }
    }

    private class Call(val r: Request, val path: List<String>, val person: ServerAccounts.Person, val token: String?) {
        private val query = r.query.entries.associate { it.key.lowercase() to it.value }
        fun q(name: String) = query[name.lowercase()]?.takeIf { it.isNotEmpty() }
        fun list(name: String) = q(name)?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() }.orEmpty()
        val post get() = r.method == "POST"
        val delete get() = r.method == "DELETE"
    }

    fun handle(r: Request): Response {
        val from = r.remote
        if (from != null && !local(from)) return Response.error(403, "Only the home network is answered")
        var path = r.path.split('/').filter { it.isNotEmpty() }
        if (path == listOf("aurel", "hello")) return Response.json(hello())
        var linked: ServerAccounts.Person? = null
        if (path.size >= 2 && path[0] == "k") {
            linked = accounts.byKey(path[1]) ?: return Response.error(404, "not found")
            path = path.drop(2)
        }
        path = current(path)
        val auth = authorization(r)
        val token = auth["token"]?.takeIf { it != AurelLink.PLACEHOLDER }
        val person = linked ?: token?.let(accounts::byToken)
        val lower = path.map { it.lowercase() }

        open(r, lower, path, linked, auth)?.let { return it }
        person ?: return Response.error(401, "Sign in")
        if (lower.size >= 2 && lower[0] == "aurel" && lower[1] == "api") return api?.handle(person, r, lower.drop(2).joinToString("/")) ?: Response.error(404, "not found")
        auth["deviceid"]?.let { id -> seen(person, id, auth) }
        return signedIn(Call(r, lower, person, token)) ?: Response.error(404, "not found")
    }

    private fun hello() = JSONObject().put("Service", "Aurel Server").put("Name", deck.name).put("ServerName", deck.name)
        .put("Id", accounts.serverId).put("Version", deck.version).put("Devices", true).put("Api", if (api == null) 0 else AurelApi.LEVEL)
        .put("GatewayPort", GATEWAY_PORT).put("JellyfinPort", JELLYFIN_PORT)

    private fun publicInfo() = JSONObject().put("Id", accounts.serverId).put("ServerName", deck.name).put("Version", JELLYFIN_VERSION)
        .put("ProductName", "Jellyfin Server").put("OperatingSystem", "Android").put("StartupWizardCompleted", true)

    private fun authorization(r: Request): Map<String, String> {
        val raw = r.headers["authorization"] ?: r.headers["x-emby-authorization"]
        val out = raw?.let { AUTH.findAll(it).associate { m -> m.groupValues[1].lowercase() to decode(m.groupValues[2]) } }.orEmpty().toMutableMap()
        // Video players and picture loaders of other apps put the token in the address or in a header of its own.
        (r.headers["x-emby-token"] ?: r.headers["x-mediabrowser-token"] ?: r.query["api_key"] ?: r.query["ApiKey"])?.let { out.putIfAbsent("token", it) }
        return out
    }

    private fun decode(s: String) = runCatching { java.net.URLDecoder.decode(s.replace("+", "%2B"), "UTF-8") }.getOrDefault(s)

    /** What needs no sign-in. */
    private fun open(r: Request, lower: List<String>, raw: List<String>, linked: ServerAccounts.Person?, auth: Map<String, String>): Response? = when {
        lower == listOf("system", "info", "public") -> Response.json(publicInfo())
        lower == listOf("system", "ping") -> Response.json(JSONObject())
        lower == listOf("branding", "configuration") -> Response.json(JSONObject())
        // Names are not shown to whoever finds the server.
        lower == listOf("users", "public") -> Response.json(JSONArray())
        lower == listOf("quickconnect", "enabled") -> Response(200, "false".toByteArray())
        lower == listOf("users", "authenticatebyname") && r.method == "POST" -> {
            val b = r.json()
            val device = auth["deviceid"].orEmpty()
            if (linked != null) Response.json(signInAnswer(linked, AurelLink.PLACEHOLDER, device))
            else accounts.signIn(b.optString("Username"), b.optString("Pw"), device)?.let { (p, t) -> seen(p, device, auth); Response.json(signInAnswer(p, t, device)) }
                ?: Response.error(401, "Wrong name or password")
        }
        // Pictures are public, as in Jellyfin: their ids cannot be guessed from outside the library.
        lower.size in 4..5 && lower[0] == "items" && lower[2] == "images" -> image(lower[1], raw[3])
        else -> null
    }

    private fun image(id: String, type: String): Response {
        val node = catalog().byId[Catalog.clean(id)] ?: return Response.error(404, "not found")
        val item = node.item ?: return Response.error(404, "not found")
        val file = deck.picture(item, if (type.equals("Backdrop", true)) "Backdrop" else "Primary") ?: return Response.error(404, "not found")
        return FileServe.serve(Request("GET", "", emptyMap(), emptyMap(), "".byteInputStream(), 0), file)
            .let { Response(it.status, it.body, "image/jpeg", mapOf("Cache-Control" to "max-age=604800"), it.stream, it.length) }
    }

    private fun signedIn(c: Call): Response? {
        val p = c.path
        val n = p.size
        val tree = catalog()
        fun node(i: Int) = tree.byId[Catalog.clean(p[i])]
        val watch = accounts.watch(c.person.id)
        fun dto(x: Catalog.Node, full: Boolean = false) = dto(tree, x, watch, c.person, full)
        // A player that saves a season for later asks for the files along with the list.
        val sources = c.list("fields").any { it.equals("MediaSources", true) }
        fun page(all: List<Catalog.Node>, total: Int = all.size, start: Int = 0) =
            Response.json(JSONObject().put("Items", JSONArray(all.map { dto(tree, it, watch, c.person, false, sources) })).put("TotalRecordCount", total).put("StartIndex", start))
        fun none() = page(emptyList())
        val playable = { x: Catalog.Node -> x.file != null }

        return when {
            p == listOf("system", "info") -> Response.json(publicInfo())
            p == listOf("system", "endpoint") -> Response.json(JSONObject().put("IsLocal", true).put("IsInNetwork", true))
            p == listOf("users", "me") -> Response.json(user(c.person))
            n == 2 && p[0] == "users" -> accounts.byId(Catalog.clean(p[1]))?.takeIf { c.person.admin || it.id == c.person.id }?.let { Response.json(user(it)) }
            p == listOf("users", "configuration") -> Response(204, ByteArray(0))
            p == listOf("sessions", "logout") -> { c.token?.let(accounts::signOut); Response(204, ByteArray(0)) }
            p == listOf("sessions") -> Response.json(JSONArray(devices.values.filter { c.person.admin || it.optString("UserId") == c.person.id }))
            n >= 2 && p[0] == "sessions" && p[1] == "playing" -> playing(c, tree)
            p[0] == "sessions" -> Response(204, ByteArray(0))
            p == listOf("userviews") -> Response.json(JSONObject().put("Items", JSONArray(listOf(dto(tree.movies), dto(tree.shows)))).put("TotalRecordCount", 2).put("StartIndex", 0))
            p == listOf("items", "latest") -> {
                val parent = c.q("parentId")?.let { tree.byId[Catalog.clean(it)] }
                val list = (parent?.children ?: tree.titles()).sortedByDescending { x -> x.leaves().maxOfOrNull { it.added } ?: 0 }
                Response.json(JSONArray(list.take(limit(c, 20)).map { dto(it) }))
            }
            p == listOf("useritems", "resume") -> page(tree.byId.values.filter(playable).filter { (watch[it.id]?.positionTicks ?: 0) > 0 }
                .sortedByDescending { watch[it.id]!!.last }.take(limit(c, 20)))
            p == listOf("items") -> items(c, tree, watch)?.let { (list, total, start) -> page(list, total, start) }
            p == listOf("items", "counts") -> Response.json(JSONObject().put("MovieCount", tree.movies.children.size).put("SeriesCount", tree.shows.children.size)
                .put("EpisodeCount", tree.shows.leaves().size).put("ItemCount", tree.byId.size - 2).apply {
                    for (k in listOf("Artist", "Program", "Trailer", "Song", "Album", "MusicVideo", "BoxSet", "Book")) put("${k}Count", 0)
                })
            n == 2 && p[0] == "items" && p[1] == "filters" -> Response.json(JSONObject().put("Genres", JSONArray(genres(tree))).put("Tags", JSONArray())
                .put("OfficialRatings", JSONArray()).put("Years", JSONArray(tree.titles().mapNotNull { it.item?.year }.distinct().sorted())))
            n == 2 && p[0] == "items" && p[1] == "filters2" -> Response.json(JSONObject().put("Genres", JSONArray(genres(tree).map {
                JSONObject().put("Name", it).put("Id", Catalog.id("genre:$it"))
            })).put("Tags", JSONArray()))
            p == listOf("items", "suggestions") -> page(tree.titles().shuffled().take(limit(c, 12)))
            n == 2 && p[0] == "items" -> {
                val x = node(1) ?: return null
                if (c.delete) {
                    if (!c.person.admin || (x.type != "Movie" && x.type != "Series")) return Response.error(403, "Not allowed")
                    deck.delete(x.item!!); Response(204, ByteArray(0))
                } else Response.json(dto(x, full = true))
            }
            n == 3 && p[0] == "items" && p[2] == "playbackinfo" -> node(1)?.takeIf(playable)?.let { x ->
                Response.json(JSONObject().put("MediaSources", JSONArray().put(source(x))).put("PlaySessionId", ServerAccounts.random(16)))
            }
            n == 3 && p[0] == "items" && p[2] == "similar" -> node(1)?.let { x ->
                val mine = x.item?.let(deck::info)?.genres.orEmpty().toSet()
                page(tree.titles().filter { it !== x && it.type == x.type && it.item?.let(deck::info)?.genres.orEmpty().any(mine::contains) }.take(limit(c, 12)))
            } ?: none()
            n == 3 && p[0] == "items" && p[2] in setOf("intros", "collections", "themesongs", "themevideos") -> none()
            n == 3 && p[0] == "items" && p[2] in setOf("specialfeatures", "localtrailers") -> Response.json(JSONArray())
            n == 3 && p[0] == "items" && p[2] in setOf("download", "file") -> node(1)?.file?.let { FileServe.serve(c.r, it) }
            // Many apps name the container too: "stream.mkv".
            n == 3 && p[0] == "videos" && p[2].substringBefore('.') == "stream" -> node(1)?.file?.let { FileServe.serve(c.r, it) }
            // With or without the start position before "Stream.srt".
            n in 6..7 && p[0] == "videos" && p[3] == "subtitles" -> node(1)?.file?.let { video ->
                LibraryIndex.subtitles(video).getOrNull((p[4].toIntOrNull() ?: -1) - SUBTITLE_BASE)
                    ?.let { FileServe.subtitle(it, p.last().substringAfterLast('.', ""), video.name.substringBeforeLast('.')) }
            }
            p == listOf("genres") -> genres(tree).let { all ->
                Response.json(JSONObject().put("Items", JSONArray(all.map { JSONObject().put("Name", it).put("Id", Catalog.id("genre:$it")).put("Type", "Genre").put("ServerId", accounts.serverId) }))
                    .put("TotalRecordCount", all.size).put("StartIndex", 0))
            }
            p == listOf("studios") -> none()
            n == 3 && p[0] == "videos" && p[2] == "trickplay" -> null
            p == listOf("videos", "activeencodings") -> Response(204, ByteArray(0))
            p == listOf("shows", "nextup") -> {
                val series = c.q("seriesId")?.let { tree.byId[Catalog.clean(it)] }
                val resume = c.q("enableResumable") != "false"
                page((series?.let { listOf(it) } ?: tree.shows.children).mapNotNull { nextUp(it, watch, resume, always = series != null) }.take(limit(c, 20)))
            }
            p == listOf("shows", "upcoming") -> none()
            n == 3 && p[0] == "shows" && p[2] == "seasons" -> node(1)?.let { page(it.children) }
            n == 3 && p[0] == "shows" && p[2] == "episodes" -> node(1)?.let { series ->
                var list = series.leaves()
                c.q("seasonId")?.let { s -> list = list.filter { it.parent?.id == Catalog.clean(s) } }
                c.q("startItemId")?.let { s -> list = list.dropWhile { it.id != Catalog.clean(s) } }
                c.q("adjacentTo")?.let { a ->
                    val i = list.indexOfFirst { it.id == Catalog.clean(a) }
                    list = if (i < 0) emptyList() else list.subList(maxOf(0, i - 1), minOf(list.size, i + 2))
                }
                page(list.take(limit(c, list.size)))
            }
            n == 2 && p[0] == "userplayeditems" -> node(1)?.let { x ->
                accounts.mark(c.person.id, x.leaves().map { it.id }) {
                    if (c.delete) it.copy(played = false, playCount = 0, positionTicks = 0)
                    else it.copy(played = true, playCount = it.playCount + 1, positionTicks = 0, last = System.currentTimeMillis())
                }
                Response.json(userData(x, accounts.watch(c.person.id)))
            }
            n == 2 && p[0] == "userfavoriteitems" -> node(1)?.let { x ->
                accounts.mark(c.person.id, listOf(x.id)) { it.copy(favorite = !c.delete) }
                Response.json(userData(x, accounts.watch(c.person.id)))
            }
            n == 3 && p[0] == "useritems" && p[2] == "userdata" -> node(1)?.let { x ->
                if (c.post) {
                    val b = c.r.json()
                    accounts.mark(c.person.id, listOf(x.id)) { w ->
                        w.copy(positionTicks = if (b.has("PlaybackPositionTicks") && !b.isNull("PlaybackPositionTicks")) b.getLong("PlaybackPositionTicks") else w.positionTicks,
                            played = if (b.has("Played") && !b.isNull("Played")) b.getBoolean("Played") else w.played)
                    }
                }
                Response.json(userData(x, accounts.watch(c.person.id)))
            }
            n == 2 && p[0] == "mediasegments" -> none()
            p == listOf("movies", "recommendations") -> Response.json(JSONArray())
            p[0] == "persons" || p[0] == "playlists" || p[0] == "syncplay" && n == 2 && p[1] == "list" ->
                if (p[0] == "syncplay") Response.json(JSONArray()) else none()
            p[0] == "displaypreferences" -> Response.json(JSONObject().put("Id", p.getOrElse(1) { "usersettings" }).put("CustomPrefs", JSONObject())
                .put("SortBy", "SortName").put("SortOrder", "Ascending").put("RememberIndexing", false).put("RememberSorting", false)
                .put("PrimaryImageHeight", 250).put("PrimaryImageWidth", 250).put("ScrollDirection", "Horizontal").put("ShowBackdrop", true)
                .put("ShowSidebar", false))
            else -> null
        }
    }

    private fun limit(c: Call, fallback: Int) = c.q("limit")?.toIntOrNull()?.coerceIn(0, 2000) ?: fallback

    private fun genres(tree: Catalog) = tree.titles().flatMap { it.item?.let(deck::info)?.genres.orEmpty() }.distinct().sorted()

    private fun nextUp(series: Catalog.Node, watch: Map<String, ServerAccounts.Watch>, resume: Boolean, always: Boolean): Catalog.Node? {
        val episodes = series.leaves().filter { it.season != 0 }
        val last = episodes.indices.filter { watch[episodes[it].id]?.let { w -> w.played || w.positionTicks > 0 } == true }.maxByOrNull { watch[episodes[it].id]!!.last }
        // A show nobody started is not "next".
        if (last == null) return episodes.firstOrNull().takeIf { always }
        val here = episodes[last]
        if (resume && (watch[here.id]?.positionTicks ?: 0) > 0) return here
        return episodes.drop(last + 1).firstOrNull { watch[it.id]?.played != true }
    }

    /** The answer of "/Items": the page, how many there are in all, and where it starts. */
    private fun items(c: Call, tree: Catalog, watch: Map<String, ServerAccounts.Watch>): Triple<List<Catalog.Node>, Int, Int>? {
        val ids = c.list("ids")
        if (ids.isNotEmpty()) return ids.mapNotNull { tree.byId[Catalog.clean(it)] }.let { Triple(it, it.size, 0) }
        val parent = c.q("parentId")?.let { tree.byId[Catalog.clean(it)] ?: return Triple(emptyList(), 0, 0) }
        val without = c.list("excludeItemTypes").map { it.lowercase() }.toSet()
        val types = c.list("includeItemTypes").map { it.lowercase() }.toSet()
        val search = c.q("searchTerm")?.let(MediaNameCore::normalize)
        val deep = c.q("recursive") == "true" || search != null || types.isNotEmpty()
        fun under(x: Catalog.Node): List<Catalog.Node> = x.children + x.children.flatMap(::under)
        var list = when {
            parent != null -> if (deep) under(parent) else parent.children
            deep -> under(tree.movies) + under(tree.shows)
            else -> listOf(tree.movies, tree.shows)
        }
        if (types.isNotEmpty()) list = list.filter { it.type.lowercase() in types }
        else if (deep) list = list.filter { it.type == "Movie" || it.type == "Series" }
        if (without.isNotEmpty()) list = list.filter { it.type.lowercase() !in without }
        c.q("nameStartsWith")?.let { s -> list = list.filter { it.name.startsWith(s, true) } }
        val people = c.list("personIds").map(Catalog::clean).toSet()
        if (people.isNotEmpty()) list = list.filter { x -> x.item?.let(deck::info)?.let { it.cast + it.directors }.orEmpty().any { Catalog.id("person:$it") in people } }
        if (search != null) list = list.filter { MediaNameCore.normalize(it.name).contains(search) }
        val filters = (c.list("filters").map { it.lowercase() }).toMutableSet()
        if (c.q("isFavorite") == "true") filters += "isfavorite"
        if (c.q("isPlayed") == "true") filters += "isplayed"
        if (c.q("isPlayed") == "false") filters += "isunplayed"
        for (f in filters) list = list.filter { x ->
            val data = x.leaves().map { watch[it.id] ?: ServerAccounts.Watch() }
            when (f) {
                "isplayed" -> data.all { it.played }
                "isunplayed" -> !data.all { it.played }
                "isfavorite", "isfavoriteorlikes" -> watch[x.id]?.favorite == true
                "isresumable" -> data.any { it.positionTicks > 0 }
                else -> true
            }
        }
        val genres = c.list("genres").flatMap { it.split('|') }.toSet() + c.list("genreIds").mapNotNull { g -> genres(tree).firstOrNull { Catalog.id("genre:$it") == Catalog.clean(g) } }
        if (genres.isNotEmpty()) list = list.filter { x -> x.item?.let(deck::info)?.genres.orEmpty().any(genres::contains) }
        val years = c.list("years").mapNotNull { it.toIntOrNull() }.toSet()
        if (years.isNotEmpty()) list = list.filter { it.item?.year in years }
        val by = c.list("sortBy").firstOrNull()?.lowercase()
        if (by != null) {
            val order: Comparator<Catalog.Node> = when (by) {
                "datecreated", "datelastcontentadded" -> compareBy { x -> x.leaves().maxOfOrNull { it.added } ?: 0 }
                "premieredate", "productionyear" -> compareBy { it.item?.year ?: 0 }
                "communityrating" -> compareBy { it.item?.let(deck::info)?.rating ?: 0.0 }
                "dateplayed" -> compareBy { x -> x.leaves().maxOfOrNull { watch[it.id]?.last ?: 0 } ?: 0 }
                "runtime" -> compareBy { x -> x.file?.let { deck.known(it)?.runtimeMs } ?: 0 }
                // Episodes by their numbers: "Episode 10" does not come before "Episode 2".
                else -> compareBy({ (it.series ?: it).name.lowercase() }, { it.season ?: -1 }, { it.episode ?: -1 })
            }
            list = if (by == "random") list.shuffled() else list.sortedWith(order)
            if (c.list("sortOrder").firstOrNull().equals("Descending", true)) list = list.reversed()
        }
        val start = c.q("startIndex")?.toIntOrNull()?.coerceAtLeast(0) ?: 0
        return Triple(list.drop(start).take(limit(c, list.size)), list.size, start)
    }

    // --- playing ----------------------------------------------------------------------------------

    private fun playing(c: Call, tree: Catalog): Response {
        if (c.path.size == 3 && c.path[2] == "ping") return Response(204, ByteArray(0))
        if (!c.post) return Response(204, ByteArray(0))
        val b = c.r.json()
        val x = tree.byId[Catalog.clean(b.optString("ItemId"))] ?: return Response(204, ByteArray(0))
        val file = x.file ?: return Response(204, ByteArray(0))
        val stopped = c.path.getOrNull(2) == "stopped"
        if (b.has("PositionTicks") && !b.isNull("PositionTicks"))
            accounts.progress(c.person.id, x.id, b.getLong("PositionTicks"), deck.probe(file).runtimeMs * 10_000, stopped)
        return Response(204, ByteArray(0))
    }

    private fun source(x: Catalog.Node, probe: Probe = deck.probe(x.file!!)): JSONObject {
        val file = x.file!!
        val streams = JSONArray()
        var index = 0
        for (t in probe.tracks) {
            streams.put(stream(index, t.kind, t.codec, t.language, isDefault = probe.tracks.indexOfFirst { it.kind == t.kind } == index).apply {
                if (t.kind == "Video") put("Width", t.width).put("Height", t.height)
                if (t.kind == "Audio") put("Channels", t.channels)
            })
            index++
        }
        LibraryIndex.subtitles(file).forEachIndexed { i, sub ->
            val number = SUBTITLE_BASE + i
            val format = MediaNameCore.extension(sub.name)
            val codec = if (format == "srt") "subrip" else format
            streams.put(stream(number, "Subtitle", codec, OrganizerCore.subtitleInfo(sub.name, file.name.substringBeforeLast('.')).lang, false)
                .put("IsExternal", true).put("IsTextSubtitleStream", true).put("SupportsExternalStream", true).put("DeliveryMethod", "External")
                .put("DeliveryUrl", "/Videos/${x.id}/${x.id}/Subtitles/$number/0/Stream.$format").put("IsExternalUrl", false))
        }
        val size = file.length()
        return JSONObject().put("Id", x.id).put("Name", file.name.substringBeforeLast('.')).put("Path", file.name).put("Protocol", "File").put("Type", "Default")
            .put("Container", MediaNameCore.extension(file.name)).put("Size", size).put("IsRemote", false).put("RunTimeTicks", probe.runtimeMs * 10_000)
            .put("Bitrate", if (probe.runtimeMs > 0) (size * 8000 / probe.runtimeMs).coerceAtMost(Int.MAX_VALUE.toLong()) else 0)
            .put("SupportsDirectPlay", true).put("SupportsDirectStream", true).put("SupportsTranscoding", false).put("SupportsProbing", false)
            .put("ReadAtNativeFramerate", false).put("IgnoreDts", false).put("IgnoreIndex", false).put("GenPtsInput", false).put("IsInfiniteStream", false)
            .put("RequiresOpening", false).put("RequiresClosing", false).put("RequiresLooping", false).put("HasSegments", false)
            .put("UseMostCompatibleTranscodingProfile", false).put("TranscodingSubProtocol", "http").put("MediaStreams", streams)
    }

    private fun stream(index: Int, kind: String, codec: String, language: String?, isDefault: Boolean) = JSONObject()
        .put("Index", index).put("Type", kind).put("Codec", codec).put("Language", language ?: JSONObject.NULL)
        .put("DisplayTitle", listOfNotNull(language, codec.uppercase()).joinToString(" · "))
        .put("IsDefault", isDefault).put("IsForced", false).put("IsExternal", false).put("IsInterlaced", false).put("IsHearingImpaired", false)
        .put("IsOriginal", false).put("IsTextSubtitleStream", kind == "Subtitle").put("SupportsExternalStream", false)
        .put("VideoRange", "Unknown").put("VideoRangeType", "Unknown").put("AudioSpatialFormat", "None")

    // --- what things look like --------------------------------------------------------------------

    private fun userData(x: Catalog.Node, watch: Map<String, ServerAccounts.Watch>): JSONObject {
        val own = watch[x.id] ?: ServerAccounts.Watch()
        val leaves = x.leaves()
        val unplayed = leaves.count { watch[it.id]?.played != true }
        return JSONObject().put("Key", x.id).put("ItemId", x.id).put("PlaybackPositionTicks", own.positionTicks).put("PlayCount", own.playCount)
            .put("IsFavorite", own.favorite).put("Played", if (x.file != null) own.played else leaves.isNotEmpty() && unplayed == 0)
            .apply { if (x.file == null) put("UnplayedItemCount", unplayed) }
    }

    private fun dto(tree: Catalog, x: Catalog.Node, watch: Map<String, ServerAccounts.Watch>, person: ServerAccounts.Person, full: Boolean, sources: Boolean = full): JSONObject {
        val o = JSONObject().put("Id", x.id).put("Name", x.name).put("Type", x.type).put("ServerId", accounts.serverId)
            .put("IsFolder", x.file == null).put("MediaType", if (x.file != null) "Video" else "Unknown").put("LocationType", "FileSystem")
            .put("UserData", userData(x, watch))
        x.parent?.let { o.put("ParentId", it.id) }
        if (x.type == "CollectionFolder") return o.put("CollectionType", if (x === tree.movies) "movies" else "tvshows").put("ChildCount", x.children.size)
        val item = x.item!!
        val info = deck.info(item)
        val top = x.series ?: x
        val tags = JSONObject()
        val pictured = item.imdb != null
        if (x.type == "Movie" || x.type == "Series") {
            if (pictured) { tags.put("Primary", item.id); o.put("BackdropImageTags", JSONArray().put(item.id)) }
            (info?.year ?: item.year)?.let { o.put("ProductionYear", it) }
            info?.rating?.let { o.put("CommunityRating", it) }
            o.put("Genres", JSONArray(info?.genres.orEmpty())).put("Overview", info?.overview ?: JSONObject.NULL)
            item.imdb?.let { o.put("ProviderIds", JSONObject().put("Imdb", it)) }
        }
        o.put("ImageTags", tags)
        if (x.series != null || x.type == "Season") {
            o.put("SeriesId", top.id).put("SeriesName", top.name)
            if (pictured) o.put("SeriesPrimaryImageTag", item.id).put("ParentBackdropItemId", top.id).put("ParentBackdropImageTags", JSONArray().put(item.id))
        }
        if (x.type == "Season") o.put("IndexNumber", x.season).put("ChildCount", x.children.size)
        if (x.type == "Series") o.put("ChildCount", x.children.size)
        if (x.type == "Episode") {
            o.put("IndexNumber", x.episode).put("ParentIndexNumber", x.season).put("SeasonId", x.parent!!.id).put("SeasonName", x.parent!!.name)
            info?.episodeTitles?.get("${x.season}:${x.episode}")?.let { o.put("Name", it) }
        }
        x.file?.let { file ->
            o.put("Container", MediaNameCore.extension(file.name))
            val probe = (if (sources) deck.probe(file) else deck.known(file)) ?: return@let
            if (probe.runtimeMs > 0) o.put("RunTimeTicks", probe.runtimeMs * 10_000)
            val source = source(x, probe)
            o.put("MediaStreams", source.getJSONArray("MediaStreams"))
            if (sources) o.put("MediaSources", JSONArray().put(source))
        }
        if (full) {
            fun people(names: List<String>, kind: String) = names.map { JSONObject().put("Name", it).put("Id", Catalog.id("person:$it")).put("Type", kind) }
            o.put("People", JSONArray(people(info?.directors.orEmpty(), "Director") + people(info?.cast.orEmpty(), "Actor")))
            o.put("CanDelete", person.admin && (x.type == "Movie" || x.type == "Series"))
        }
        return o
    }

    private fun user(p: ServerAccounts.Person): JSONObject = JSONObject().put("Id", p.id).put("Name", p.name).put("ServerId", accounts.serverId)
        .put("HasPassword", p.hasPassword).put("HasConfiguredPassword", p.hasPassword).put("HasConfiguredEasyPassword", false)
        .put("Configuration", JSONObject().put("PlayDefaultAudioTrack", true).put("SubtitleMode", "Default").put("DisplayMissingEpisodes", false)
            .put("GroupedFolders", JSONArray()).put("DisplayCollectionsView", false).put("EnableLocalPassword", false).put("OrderedViews", JSONArray())
            .put("LatestItemsExcludes", JSONArray()).put("MyMediaExcludes", JSONArray()).put("HidePlayedInLatest", false)
            .put("RememberAudioSelections", true).put("RememberSubtitleSelections", true).put("EnableNextEpisodeAutoPlay", true))
        .put("Policy", policy(p))

    private fun policy(p: ServerAccounts.Person): JSONObject {
        val o = JSONObject().put("IsAdministrator", p.admin).put("EnableContentDeletion", p.admin)
        for (name in listOf("IsHidden", "IsDisabled")) o.put(name, false)
        for (name in listOf("EnableCollectionManagement", "EnableSubtitleManagement", "EnableLyricManagement", "EnableRemoteControlOfOtherUsers",
            "EnableSharedDeviceControl", "EnableLiveTvManagement", "EnableLiveTvAccess", "EnableSyncTranscoding", "EnableMediaConversion", "EnablePublicSharing",
            "EnableAudioPlaybackTranscoding", "EnableVideoPlaybackTranscoding", "ForceRemoteSourceTranscoding", "EnablePlaybackRemuxing")) o.put(name, false)
        for (name in listOf("EnableUserPreferenceAccess", "EnableRemoteAccess", "EnableMediaPlayback", "EnableContentDownloading", "EnableAllDevices",
            "EnableAllChannels", "EnableAllFolders")) o.put(name, true)
        for (name in listOf("BlockedTags", "AllowedTags", "AccessSchedules", "BlockUnratedItems", "EnableContentDeletionFromFolders", "EnabledDevices",
            "EnabledChannels", "EnabledFolders", "BlockedMediaFolders", "BlockedChannels")) o.put(name, JSONArray())
        for (name in listOf("InvalidLoginAttemptCount", "LoginAttemptsBeforeLockout", "MaxActiveSessions", "RemoteClientBitrateLimit")) o.put(name, 0)
        return o.put("AuthenticationProviderId", "Aurel").put("PasswordResetProviderId", "Aurel").put("SyncPlayAccess", "None")
    }

    private fun signInAnswer(p: ServerAccounts.Person, token: String, device: String) = JSONObject().put("User", user(p)).put("AccessToken", token)
        .put("ServerId", accounts.serverId).put("SessionInfo", devices[device] ?: JSONObject.NULL)

    private fun seen(p: ServerAccounts.Person, device: String, auth: Map<String, String>) {
        deck.seen()
        if (device.isEmpty() || (devices.size >= 100 && !devices.containsKey(device))) return
        devices[device] = JSONObject().put("Id", Catalog.id("session:$device")).put("UserId", p.id).put("UserName", p.name)
            .put("DeviceId", device).put("DeviceName", auth["device"].orEmpty()).put("Client", auth["client"].orEmpty())
            .put("ApplicationVersion", auth["version"].orEmpty()).put("ServerId", accounts.serverId)
            .put("LastActivityDate", java.time.Instant.now().toString()).put("LastPlaybackCheckIn", "0001-01-01T00:00:00Z")
            .put("PlayableMediaTypes", JSONArray()).put("SupportedCommands", JSONArray()).put("AdditionalUsers", JSONArray())
            .put("IsActive", true).put("SupportsMediaControl", false).put("SupportsRemoteControl", false).put("HasCustomDeviceName", false)
    }

    companion object {
        const val JELLYFIN_PORT = 8096
        const val GATEWAY_PORT = 8097
        /** What apps made for Jellyfin look at before they talk to a server. */
        const val JELLYFIN_VERSION = "10.11.0"
        private const val SUBTITLE_BASE = 100
        private val AUTH = Regex("(\\w+)=\"([^\"]*)\"")

        /**
         * The path as Jellyfin 10.9 and later write it: older apps, and many of today's, still ask under
         * "/Users/<id>/…", and some put "/emby" in front.
         */
        fun current(path: List<String>): List<String> {
            var p = path
            if (p.firstOrNull()?.lowercase() in setOf("emby", "mediabrowser")) p = p.drop(1)
            if (p.size < 3 || !p[0].equals("users", true)) return if (p.size == 3 && p[0].lowercase() in setOf("movies", "shows") && p[2].equals("similar", true)) listOf("Items") + p.drop(1) else p
            val rest = p.drop(3)
            return when (p[2].lowercase()) {
                "views" -> listOf("UserViews")
                "items" -> when {
                    rest.singleOrNull().equals("resume", true) -> listOf("UserItems", "Resume")
                    rest.size == 2 && rest[1].equals("userdata", true) -> listOf("UserItems") + rest
                    else -> listOf("Items") + rest
                }
                "playeditems" -> listOf("UserPlayedItems") + rest
                "favoriteitems" -> listOf("UserFavoriteItems") + rest
                else -> p
            }
        }

        /** This phone or the home network: never an address from the mobile network or the internet. */
        fun local(a: InetAddress): Boolean = a.isLoopbackAddress || a.isSiteLocalAddress || a.isLinkLocalAddress ||
            a is java.net.Inet6Address && (a.address[0].toInt() and 0xfe) == 0xfc
    }
}

internal object AurelLink {
    const val PLACEHOLDER = "aurel-link"
}
