package com.aurel.home

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.Locale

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
        /** Those of its folders that hold something else too ([share]): never deleted, moved or renamed as a whole. */
        val shared: Set<File> = emptySet(),
        /** It lies somewhere on the phone, outside every library ([Finder]). */
        val found: Boolean = false,
    ) {
        val identity get() = OrganizerCore.Identity(type, name, year, imdb)
        fun sharedFolder(f: File) = f in shared
    }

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
    fun scan(movies: File?, shows: File?, keys: (File) -> List<String> = ::episodeKeys): List<Item> =
        Reader(keys).let { r -> movies?.let(r::movies); shows?.let(r::shows); share(r.out).sortedByDescending { it.added } }

    /** Folders that are part of a title, not one. Jellyfin's "Specials" is a season. */
    private val PARTS = OrganizerCore.EXTRAS.keys - "specials" + OrganizerCore.SUBTITLE_DIRS + OrganizerCore.IMAGE_DIRS + setOf("sample", "samples", "screens", "proof", "metadata")
    private val DISC = Regex("""(?i)(?:cd|dvd|disc|disk|part)[ ._-]?\d{1,2}|video_ts|bdmv|stream""")
    private val SEASON = Regex("""(?i)(?:season|saison|temporada|staffel|sezon|series|s|الموسم)[ ._-]?\d{1,4}|specials|\d{1,2}""")
    private val COUNTRY = Regex("""(?:us|uk|au|nz|ca|tr)?(?:19|20)?(?:\d{2})?""")
    private const val DEEP = 4

    /** Reads folders that keep to no single layout: one title to a folder, many in one, loose files, folders in folders. */
    private class Reader(private val keys: (File) -> List<String>) {
        val out = mutableListOf<Item>()

        private fun list(d: File) = d.listFiles { f -> !f.name.startsWith(".") }.orEmpty().sortedBy { it.name }
        private fun videos(d: File) = list(d).filter { MediaNameCore.isVideo(it.name) && it.isFile && !OrganizerCore.isSample(it.name, it.length()) }
        private fun folders(d: File) = list(d).filter { it.isDirectory && it.name.lowercase(Locale.ROOT) !in PARTS }
        private fun norm(s: String) = MediaNameCore.normalize(s)
        /** "The Office" and "The Office US" are one show as far as file names go; "Star Trek" and "Star Trek Picard" are not. */
        private fun alike(a: String, b: String) = a == b || a.isNotEmpty() && b.isNotEmpty() && (a.startsWith(b) && COUNTRY.matches(a.drop(b.length)) || b.startsWith(a) && COUNTRY.matches(b.drop(a.length)))

        fun movies(top: File) { films(top, videos(top), loose = true); folders(top).forEach { film(it, 0) } }

        private fun film(d: File, depth: Int) {
            val own = videos(d); val inner = folders(d)
            if (own.isEmpty()) {
                val discs = inner.filter { DISC.matches(it.name) }.flatMap(::videos)
                if (discs.isNotEmpty()) film(d, discs)
                else if (depth < DEEP) inner.forEach { film(it, depth + 1) }
                return
            }
            if (!films(d, own, loose = false) && depth < DEEP) inner.filter { !DISC.matches(it.name) }.forEach { film(it, depth + 1) }
        }

        /** The one film of folder [d]. */
        private fun film(d: File, files: List<File>) {
            val video = files.maxBy { it.length() }
            var (imdb, name, year) = folderTitle(d.name)
            // A folder that says less than its file: "New folder", "Action", or the name without the year.
            if (imdb == null && year == null) MediaNameCore.parse(video.name).let { p -> if (p.year != null && p.title.isNotEmpty() && !p.isEpisode) { name = p.title; year = p.year } }
            out += Item(imdb ?: localId("m", d.name), "movie", name, year, imdb, video.lastModified(), mapOf("" to video), d)
        }

        /** The films among [files], which lie directly in [d]. True when they are one and [d] is its folder. */
        private fun films(d: File, files: List<File>, loose: Boolean): Boolean {
            if (files.isEmpty()) return false
            val (imdb, title, folderYear) = folderTitle(d.name)
            val said = files.associateWith { MediaNameCore.parse(it.name) }
            val episodes = files.filter { f -> said.getValue(f).let { it.season != null && it.episodes.isNotEmpty() } }
            if (loose || imdb == null && episodes.size == files.size) episodes(d, episodes)
            val rest = files - episodes.toSet()
            if (rest.isEmpty()) return false
            if (imdb != null && !loose) { film(d, rest); return true }
            val largest = rest.maxOf { it.length() }
            // Different cuts and discs of a film carry its title; a clip beside it has neither a year nor a film's size.
            val groups = rest.groupBy { f -> norm(said.getValue(f).title) }
            val mine = groups.keys.firstOrNull { it == norm(title) } ?: if (folderYear != null) norm(title) else null
            val others = groups.filter { (t, fs) -> t.isNotEmpty() && t != mine && fs.any { f ->
                if (mine == null) said.getValue(f).year != null || f.length() >= largest / 5 else said.getValue(f).let { it.year != null && it.year != folderYear } && f.length() >= largest / 10
            } }
            if (!loose && others.size <= (if (mine == null) 1 else 0)) { film(d, rest); return true }
            for ((t, fs) in others) {
                val f = fs.maxBy { it.length() }; val p = said.getValue(f)
                out += Item(localId("m", "$t:${p.year ?: ""}"), "movie", p.title, p.year, null, f.lastModified(), mapOf("" to f), d)
            }
            if (!loose && mine in groups) film(d, groups.getValue(mine!!))
            return false
        }

        fun shows(top: File) { episodes(top, videos(top)); looseFilms(top, videos(top)); folders(top).forEach { show(it, 0) } }

        /** Films put among the shows: only those that say their year and no episode. */
        private fun looseFilms(d: File, files: List<File>) {
            for (f in files) MediaNameCore.parse(f.name).let { p ->
                if (p.year != null && !p.isSeries && p.title.isNotEmpty()) out += Item(localId("m", "${norm(p.title)}:${p.year}"), "movie", p.title, p.year, null, f.lastModified(), mapOf("" to f), d)
            }
        }

        private fun below(d: File, depth: Int = 0): List<File> = videos(d) + if (depth < DEEP) folders(d).flatMap { below(it, depth + 1) } else emptyList()

        private fun show(d: File, depth: Int) {
            val (imdb, name, year) = folderTitle(d.name)
            val direct = videos(d); val inner = folders(d)
            if (imdb == null && year == null) {
                // "Arabic shows/Name/…": the folder holds shows, it is not one.
                val title = norm(name)
                fun itself(sub: File): Boolean {
                    if (SEASON.matches(sub.name)) return false
                    val called = norm(folderTitle(sub.name).second)
                    if (called.isEmpty() || alike(called, title)) return false
                    return folders(sub).any { SEASON.matches(it.name) && videos(it).isNotEmpty() } ||
                        videos(sub).any { f -> MediaNameCore.parse(f.name).let { p -> p.isEpisode && norm(p.title).let { it.isNotEmpty() && !alike(it, title) && alike(it, called) } } }
                }
                if (depth < DEEP && inner.any(::itself)) { episodes(d, direct); looseFilms(d, direct); inner.forEach { show(it, depth + 1) }; return }
                val named = direct.mapNotNull { f -> MediaNameCore.parse(f.name).takeIf { it.season != null && it.episodes.isNotEmpty() && it.title.isNotEmpty() }?.let { norm(it.title) } }.distinct()
                if (inner.isEmpty() && named.size > 1 && named.none { alike(it, title) } && named.any { a -> named.none { b -> a != b && alike(a, b) } }) { episodes(d, direct); return }
            }
            val eps = LinkedHashMap<String, File>()
            for (f in below(d)) keys(f).forEach { eps.putIfAbsent(it, f) }
            if (eps.isEmpty()) { looseFilms(d, direct); return }
            out += Item(imdb ?: localId("s", d.name), "series", name, year, imdb, eps.values.maxOf { it.lastModified() }, eps, d)
        }

        /** Episodes of any number of shows side by side, told apart by their names. */
        private fun episodes(d: File, files: List<File>) {
            val named = files.mapNotNull { f -> MediaNameCore.parse(f.name).takeIf { it.isEpisode && it.title.isNotEmpty() }?.let { it to f } }
            val shows = mutableListOf<Pair<String, MutableList<Pair<MediaNameCore.Parsed, File>>>>()
            for (one in named.sortedBy { it.first.title.length }) {
                val t = norm(one.first.title)
                (shows.firstOrNull { alike(it.first, t) } ?: (t to mutableListOf<Pair<MediaNameCore.Parsed, File>>()).also { shows += it }).second += one
            }
            for ((t, all) in shows) {
                val eps = LinkedHashMap<String, File>()
                for ((_, f) in all.sortedBy { it.second.name }) keys(f).forEach { eps.putIfAbsent(it, f) }
                if (eps.isEmpty()) continue
                out += Item(localId("s", t), "series", all.first().first.title, all.firstNotNullOfOrNull { it.first.year }, null, eps.values.maxOf { it.lastModified() }, eps, d)
            }
        }
    }

    /** Notes on each title which of its folders hold something else as well. */
    fun share(items: List<Item>, tops: Collection<File> = emptyList()): List<Item> {
        val count = items.groupingBy { it.folder }.eachCount()
        val around = HashSet(tops)
        for (f in count.keys) { var up = f.parentFile; while (up != null && around.add(up)) up = up.parentFile }
        return items.map { i -> if (i.folder in around || count.getValue(i.folder) > 1) i.copy(shared = i.shared + i.folder) else i }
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
            old.first().copy(added = all.maxOf { it.added }, videos = videos, more = old.drop(1).map { it.folder }.filter { it != old.first().folder }.distinct(), shared = all.flatMap { it.shared }.toSet())
        }
    }

    internal fun localId(kind: String, folder: String): String {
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
                    .put("description", f.name + "\n" + "%.2f GB".format(Locale.ROOT, f.length() / 1073741824.0))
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

    /** What goes with [video] when it goes: everything but videos that has its name, beside it or in its subtitle folder. */
    fun companions(video: File): List<File> {
        val stem = video.name.substringBeforeLast('.') + "."
        return places(video).flatMap { d -> d.listFiles { f -> f.isFile && f.name.startsWith(stem) && !MediaNameCore.isVideo(f.name) }.orEmpty().toList() }
    }

    /** The video's own folder and the subtitle folders in it. */
    fun places(video: File): List<File> {
        val d = video.absoluteFile.parentFile ?: return emptyList()
        return listOf(d) + d.listFiles { f -> f.name.lowercase(Locale.ROOT) in OrganizerCore.SUBTITLE_DIRS && f.isDirectory }.orEmpty()
    }

    /** The subtitles of many videos, each folder read once: a season's folder holds as many files as it has episodes. */
    class Beside {
        private val folders = HashMap<File, List<File>>()

        fun subtitles(video: File): List<File> {
            val base = video.name.substringBeforeLast('.')
            val dir = video.parentFile ?: return emptyList()
            return folders.getOrPut(dir) {
                places(video).flatMap { d -> d.listFiles { f -> MediaNameCore.extension(f.name) in KINDS && f.isFile }.orEmpty().toList() }.sortedWith(compareBy({ it.lastModified() }, { it.name }))
            }.filter { OrganizerCore.namedAfter(it.name, base) }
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
