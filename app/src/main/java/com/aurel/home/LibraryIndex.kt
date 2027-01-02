package com.aurel.home

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.URLEncoder
import java.security.MessageDigest

/** What the library holds, as Stremio sees it, and the addon's answers. Plain java.io: unit tested. */
object LibraryIndex {
    data class Item(
        val id: String, val type: String, val name: String, val year: Int?, val imdb: String?, val added: Long,
        /** Movie: "" → file. Series: "season:episode" → file. */
        val videos: Map<String, File>,
        /** The title's own folder, directly inside Movies or Shows. */
        val folder: File,
        /** More folders of the same show ("Show S01", "Show S02"), see [merge]. */
        val more: List<File> = emptyList(),
    )

    fun scan(root: File): List<Item> = scan(File(root, OrganizerCore.MOVIES), File(root, OrganizerCore.SHOWS))

    fun scan(dirs: MediaDirs): List<Item> = scan(dirs.movies, dirs.shows)

    /** Which episodes a file in a show's folder holds. */
    fun episodeKeys(f: File): List<String> {
        val p = MediaNameCore.parse(f.name, f.parentFile?.name, f.parentFile?.parentFile?.name)
        val season = p.season ?: Regex("""(?i)season\s*(\d+)""").find(f.parentFile?.name.orEmpty())?.groupValues?.get(1)?.toInt() ?: 1
        return p.episodes.map { SeriesCore.key(season, it) }
    }

    /** What a folder is called: the clean name the organizer gives, else what the release name in it says. */
    fun folderTitle(folder: String): Triple<String?, String, Int?> {
        val (imdb, name, year) = OrganizerCore.readFolder(folder)
        if (imdb != null || year != null) return Triple(imdb, name, year)
        val parsed = MediaNameCore.parse(folder)
        return Triple(null, parsed.title.ifBlank { name }, parsed.year)
    }

    /** Every title on disk, newest first; [keys] can remember what [episodeKeys] said about a file. */
    fun scan(movies: File?, shows: File?, keys: (File) -> List<String> = ::episodeKeys): List<Item> {
        fun videos(d: File) = d.listFiles { f -> !f.name.startsWith(".") && MediaNameCore.isVideo(f.name) && f.isFile }.orEmpty()
        fun titles(top: File?) = top?.listFiles { f -> f.isDirectory && !f.name.startsWith(".") }.orEmpty()
        val out = mutableListOf<Item>()
        for (d in titles(movies)) {
            val video = videos(d).maxByOrNull { it.length() } ?: continue
            val (imdb, name, year) = folderTitle(d.name)
            out += Item(imdb ?: localId("m", d.name), "movie", name, year, imdb, video.lastModified(), mapOf("" to video), d)
        }
        for (d in titles(shows)) {
            val eps = LinkedHashMap<String, File>()
            for (dir in listOf(d) + titles(d)) for (f in videos(dir)) keys(f).forEach { eps.putIfAbsent(it, f) }
            if (eps.isEmpty()) continue
            val (imdb, name, year) = folderTitle(d.name)
            out += Item(imdb ?: localId("s", d.name), "series", name, year, imdb, eps.values.maxOf { it.lastModified() }, eps, d)
        }
        return out.sortedByDescending { it.added }
    }

    /**
     * Folders that turned out to be the same show become one. It keeps the id of its oldest folder, the one
     * that was watched from; an episode in two folders is taken from the first. A movie two folders hold is
     * listed once, the first of them.
     */
    fun merge(items: List<Item>): List<Item> {
        fun key(i: Item) = i.type + ":" + (i.imdb ?: i.id)
        val same = items.groupBy(::key).filterValues { it.size > 1 }
        if (same.isEmpty()) return items
        val done = HashSet<String>()
        return items.mapNotNull { i ->
            val all = same[key(i)] ?: return@mapNotNull i
            if (!done.add(key(i))) return@mapNotNull null
            if (i.type != "series") return@mapNotNull i
            val old = all.sortedWith(compareBy({ s -> s.videos.values.minOf { it.lastModified() } }, { it.folder.name }))
            val videos = LinkedHashMap<String, File>()
            for (s in old) for ((k, f) in s.videos) videos.putIfAbsent(k, f)
            old.first().copy(added = all.maxOf { it.added }, videos = videos, more = old.drop(1).map { it.folder })
        }
    }

    private fun localId(kind: String, folder: String): String {
        val h = MessageDigest.getInstance("SHA-1").digest(folder.toByteArray()).take(6).joinToString("") { "%02x".format(it) }
        return "aurel:$kind:$h"
    }

    fun poster(imdb: String) = "https://images.metahub.space/poster/medium/$imdb/img"
    fun poster(i: Item) = i.imdb?.let(::poster)

    /** The title [id] (or, for a folder without an IMDb id, the one with the same name and year). */
    fun find(items: List<Item>, type: String, id: String, name: String, year: Int?): Item? {
        items.firstOrNull { it.type == type && (it.id == id || it.imdb == id) }?.let { return it }
        val want = MediaNameCore.normalize(name)
        return items.firstOrNull { it.type == type && it.imdb == null && want.isNotEmpty() && MediaNameCore.normalize(it.name) == want && (it.year == null || year == null || it.year == year) }
    }

    /**
     * The library's own addon. It answers details for the IMDb ids its lists use as well: an app without Cinemeta has nobody
     * else to ask. [shelves]: its two lists are shown.
     */
    fun manifest(shelves: Boolean = true): JSONObject = JSONObject()
        .put("id", "com.aurel.home.library").put("version", "1.2.0").put("name", "Aurelio library")
        .put("description", "Movies and shows from your Aurelio phone, played from your home network.")
        .put("types", JSONArray(OnlineCore.TYPES))
        .put("idPrefixes", JSONArray(OnlineCore.PREFIXES + "aurel:"))
        .put("resources", JSONArray(listOf(
            OnlineCore.resource("catalog", MEDIA, listOf("tt", "aurel:")), OnlineCore.resource("meta", MEDIA, listOf("tt", "aurel:")),
            OnlineCore.resource("stream", OnlineCore.TYPES, OnlineCore.PREFIXES + "aurel:"), OnlineCore.resource("subtitles", OnlineCore.TYPES, OnlineCore.PREFIXES + "aurel:"))))
        .put("catalogs", JSONArray(if (!shelves) emptyList() else listOf("movie" to "Aurelio movies", "series" to "Aurelio shows").map { (t, n) ->
            JSONObject().put("type", t).put("id", "aurel-$t").put("name", n)
                .put("extra", JSONArray().put(JSONObject().put("name", "search")).put(JSONObject().put("name", "skip")))
        }))
        .put("behaviorHints", JSONObject().put("configurable", false))

    private val MEDIA = listOf("movie", "series")

    /** A title found by a lookup keeps its own id for the watch history, but Stremio knows it by its IMDb id. */
    private fun publicId(i: Item) = i.imdb ?: i.id

    internal fun Item.isCalled(id: String) = this.id == id || imdb == id

    private fun preview(i: Item) = JSONObject().put("id", publicId(i)).put("type", i.type).put("name", i.name)
        .put("releaseInfo", i.year?.toString() ?: "").put("poster", poster(i) ?: JSONObject.NULL).put("posterShape", "poster")

    private val EXTRA = Regex("&(?=(?:videoHash|videoSize|filename|search|skip|genre)=)")

    /** "search=arr.json" and the like. A file's name may hold what separates them. */
    internal fun extra(s: String?): Map<String, String> = s?.removeSuffix(".json")?.split(EXTRA)?.mapNotNull {
        val kv = it.split('=', limit = 2); if (kv.size == 2) kv[0] to kv[1] else null
    }?.toMap().orEmpty()

    /**
     * What a title's page shows: [details] as Cinemeta has them (every episode, also those that are not here: another addon may have
     * them), and always what is here, which is all there is without a network.
     */
    private fun page(i: Item, details: JSONObject?): JSONObject {
        val m = details?.let { JSONObject(it.toString()) } ?: preview(i)
        m.put("id", publicId(i)).put("type", i.type)
        if (m.text("name") == null) m.put("name", i.name)
        if (i.type == "movie") return m.put("behaviorHints", (m.optJSONObject("behaviorHints") ?: JSONObject()).put("defaultVideoId", publicId(i)))
        val listed = m.objects("videos").filter { it.has("season") && it.text("id") != null }
        val known = listed.map { SeriesCore.key(it.optInt("season"), it.optInt("episode", it.optInt("number"))) }.toSet()
        val own = i.videos.keys.filter { it !in known }.map { k ->
            val (s, e) = k.split(':').map(String::toInt)
            JSONObject().put("id", "${publicId(i)}:$s:$e").put("season", s).put("episode", e).put("title", "Episode $e")
                .put("released", java.time.Instant.ofEpochMilli(i.videos.getValue(k).lastModified()).toString())
        }
        return m.put("videos", JSONArray((listed + own).sortedWith(compareBy({ it.optInt("season") }, { it.optInt("episode", it.optInt("number")) }))))
    }

    /** The answer for a path after the key: a JSON object, a [File] to send, or null for 404. */
    fun answer(rest: List<String>, items: List<Item>, base: String, details: (Item) -> JSONObject? = { null }): Any? {
        if (rest == listOf("manifest.json")) return manifest()
        if (rest.size < 3) return null
        val (kind, type) = rest[0] to rest[1]
        val id = rest[2].removeSuffix(".json")
        return when (kind) {
            "catalog" -> {
                if (rest.size == 3 && !rest[2].endsWith(".json")) return null
                val ex = extra(rest.getOrNull(3))
                val q = ex["search"]?.let(MediaNameCore::normalize)
                val list = items.filter { it.type == type && (q == null || MediaNameCore.normalize(it.name).contains(q)) }
                val skip = ex["skip"]?.toIntOrNull() ?: 0
                JSONObject().put("metas", JSONArray(list.drop(skip).take(100).map(::preview)))
            }
            "meta" -> {
                val i = items.firstOrNull { it.isCalled(id) && it.type == type } ?: return JSONObject().put("meta", JSONObject.NULL)
                JSONObject().put("meta", page(i, details(i)))
            }
            "stream" -> {
                val f = video(items, type, id) ?: return JSONObject().put("streams", JSONArray())
                val q = MediaNameCore.quality(f.name)
                JSONObject().put("streams", JSONArray().put(JSONObject()
                    .put("name", "Aurelio library\n" + (q.label.ifEmpty { "?" }))
                    // "description" alone: Stremio refuses a stream that has a "title" too.
                    .put("description", f.name + "\n" + "%.2f GB".format(java.util.Locale.ROOT, f.length() / 1073741824.0))
                    .put("url", "$base/file/${enc(id)}/${enc(f.name)}")
                    // Plain http is never "web ready", whatever the file: Stremio then plays it through its own server.
                    .put("behaviorHints", JSONObject().put("notWebReady", true)
                        .put("bingeGroup", "aurel-library").put("filename", f.name).put("videoSize", f.length()))))
            }
            "subtitles" -> {
                val f = video(items, type, id) ?: return JSONObject().put("subtitles", JSONArray())
                JSONObject().put("subtitles", JSONArray(subtitles(f).mapIndexed { n, s ->
                    JSONObject().put("id", "aurel-$n").put("lang", OrganizerCore.subtitleInfo(s.name, f.name.substringBeforeLast('.')).lang ?: "und")
                        .put("url", "$base/sub/${enc(id)}/$n/${enc(s.name)}")
                }))
            }
            "file" -> video(items, null, rest[1])
            "sub" -> video(items, null, rest[1])?.let { f -> subtitles(f).getOrNull(rest[2].toIntOrNull() ?: -1) }
            else -> null
        }
    }

    fun subtitles(video: File): List<File> = Beside().subtitles(video)

    /** The subtitles beside many videos, each folder read once: a season's folder holds as many files as it has episodes. */
    class Beside {
        private val folders = HashMap<File, List<File>>()

        fun subtitles(video: File): List<File> {
            val base = video.name.substringBeforeLast('.')
            val dir = video.parentFile ?: return emptyList()
            return folders.getOrPut(dir) { dir.listFiles { f -> MediaNameCore.extension(f.name) in KINDS && f.isFile }?.sortedWith(compareBy({ it.lastModified() }, { it.name })).orEmpty() }
                .filter { OrganizerCore.namedAfter(it.name, base) }
        }

        private companion object { val KINDS = setOf("srt", "vtt", "ass", "ssa") }
    }

    /** "tt123", "tt123:1:2", "aurel:s:abc:1:2" → the file. */
    fun video(items: List<Item>, type: String?, id: String): File? {
        val parts = id.split(':')
        val (itemId, key) = when {
            id.startsWith("aurel:") && parts.size >= 5 -> parts.take(3).joinToString(":") to "${parts[3]}:${parts[4]}"
            id.startsWith("aurel:") -> id to ""
            parts.size >= 3 -> parts[0] to "${parts[1]}:${parts[2]}"
            else -> id to ""
        }
        val item = items.firstOrNull { it.isCalled(itemId) && (type == null || it.type == type) } ?: return null
        return item.videos[key]
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8").replace("+", "%20")
}
