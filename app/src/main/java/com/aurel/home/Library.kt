package com.aurel.home

import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/**
 * The library on disk, read once and shared by the trackers, the screens and the Stremio addon. It is read
 * again after Aurel changes something ([changed]) and every few minutes for what was changed elsewhere;
 * what a file name means is remembered, so reading again only lists folders.
 *
 * A folder without an IMDb id is looked up by its name ([identify], in the background) and then has its
 * pictures and details like any other. Nothing is renamed, and the title keeps its id, so what was
 * watched stays.
 *
 * @param found where what was looked up is remembered; misses are tried again after a week.
 */
class Library(private val dirs: () -> MediaDirs, private val found: JsonFile? = null,
              /** Movies and shows folders of another server on this phone ([AurelServerCore]), read only. */
              private val others: (MediaDirs) -> List<Pair<File?, File?>> = { emptyList() },
              private val identify: ((type: String, name: String, year: Int?) -> Triple<String, String, Int?>?)? = null) {
    private val lookups = Executors.newSingleThreadExecutor { r -> Thread(r, "identify").apply { isDaemon = true } }
    private val asked = ConcurrentHashMap.newKeySet<String>()
    @Volatile private var cache: Triple<Long, MediaDirs, List<LibraryIndex.Item>>? = null
    private val names = ConcurrentHashMap<String, List<String>>()

    /** Waits for a reading in progress, so that what it read before the change is not kept. */
    @Synchronized fun changed() { cache = null }

    fun items(maxAgeMs: Long = 5 * 60_000): List<LibraryIndex.Item> {
        val d = dirs()
        cache?.takeIf { System.currentTimeMillis() - it.first < maxAgeMs && it.second == d }?.let { return it.third }
        return synchronized(this) {
            cache?.takeIf { System.currentTimeMillis() - it.first < maxAgeMs && it.second == d }?.third ?: run {
                val at = System.currentTimeMillis()
                val keys = { f: File -> names.getOrPut(f.path) { LibraryIndex.episodeKeys(f) } }
                // Aurelio's own first: of a movie both have, its own copy is the one listed.
                val found = LibraryIndex.scan(d.movies, d.shows, keys) + others(d).flatMap { (movies, shows) -> LibraryIndex.scan(movies, shows, keys) }
                found.let(::named).let(LibraryIndex::merge).sortedByDescending { it.added }.also { cache = Triple(at, d, it) }
            }
        }
    }

    /** The folders of [others] as they are now. */
    fun otherFolders(): List<File> = others(dirs()).flatMap { listOfNotNull(it.first, it.second) }

    /** Throws when the title, or the part of it named, has files that belong to the other server. */
    fun requireOwn(item: LibraryIndex.Item, season: Int? = null, episode: Int? = null) {
        val d = dirs()
        val own = listOf(d.movies, d.shows).map { it.absoluteFile.normalize() }
        val folders = if (season == null) listOf(item.folder) + item.more else item.videos.filterKeys { k ->
            k.substringBefore(':') == "$season" && (episode == null || k.substringAfter(':') == "$episode")
        }.values.map { f -> generateSequence(f.absoluteFile.normalize().parentFile) { it.parentFile }.firstOrNull { it.parentFile in own } ?: f }
        if (folders.any { it.absoluteFile.normalize().parentFile !in own }) throw Told(R.string.err_aurel_server_files)
    }

    /** Whether files of [item] lie in another server's folders. */
    fun elsewhere(item: LibraryIndex.Item): Boolean = runCatching { requireOwn(item) }.isFailure

    /**
     * Brings what another server holds of [item] into Aurelio's own folder of its kind. Nothing that is there already is
     * written over, and a folder that holds another title too keeps it. Returns how many of its videos stayed behind.
     */
    fun moveToOwn(item: LibraryIndex.Item): Int {
        val d = dirs()
        fun norm(f: File) = f.absoluteFile.normalize()
        val own = norm(if (item.type == "series") d.shows else d.movies)
        val folders = (listOf(item.folder) + item.more).map(::norm)
        val videos = item.videos.values.map(::norm).toSet()
        // Its folder here, when it has one already: the parts come together.
        val home = folders.firstOrNull { it.parentFile == own }
        var left = 0
        try {
            for (folder in folders.filter { it.parentFile != own }) {
                val target = home ?: File(own, folder.name)
                val mine = videos.filter { it.startsWith(folder) }.toSet()
                val largest = mine.maxOfOrNull { it.length() } ?: continue
                val files = folder.walkTopDown().filter { it.isFile }.toList()
                val shared = files.any { MediaNameCore.isVideo(it.name) && it !in mine && it.length() > largest / 10 }
                val take = if (!shared) files else {
                    val stems = mine.map { it.parentFile to it.name.substringBeforeLast('.') + "." }
                    files.filter { f -> f in mine || !MediaNameCore.isVideo(f.name) && stems.any { (dir, stem) -> f.parentFile == dir && f.name.startsWith(stem) } }
                }
                for (f in take) {
                    val dest = File(target, f.relativeTo(folder).path)
                    if (dest.exists()) { if (f in mine) left++; continue }
                    dest.parentFile!!.mkdirs()
                    // Across storages it is copied, checked and only then taken away.
                    if (!f.renameTo(dest)) {
                        LibraryFiles.copy(f, dest)
                        if (!f.delete()) { dest.delete(); throw IOException("Could not move ${f.name}") }
                    }
                }
                for (dir in folder.walkBottomUp().filter { it.isDirectory }.toList()) if (dir.list()?.isEmpty() == true) dir.delete()
            }
        } finally { changed() }
        return left
    }

    private fun named(items: List<LibraryIndex.Item>): List<LibraryIndex.Item> {
        val store = found ?: return items
        val known = store.peek()
        val missing = mutableListOf<Pair<String, LibraryIndex.Item>>()
        val out = items.map { item ->
            if (item.imdb != null) return@map item
            val key = item.type + ":" + MediaNameCore.normalize(item.name) + ":" + (item.year ?: "")
            val hit = known.optJSONObject(key)
            if (hit == null || (!hit.has("id") && System.currentTimeMillis() - hit.optLong("at") > RETRY)) missing += key to item
            val id = hit?.optString("id").orEmpty()
            if (id.isEmpty()) item else item.copy(imdb = id, name = hit!!.optString("name"), year = hit.optInt("year").takeIf { it > 0 } ?: item.year)
        }
        val ask = identify ?: return out
        for ((key, item) in missing) if (asked.add(key)) lookups.execute {
            // Offline: nothing is written, and it is asked again at the next reading.
            runCatching {
                val match = ask(item.type, item.name, item.year)
                store.edit { s ->
                    s.put(key, JSONObject().put("at", System.currentTimeMillis()).apply {
                        if (match != null) put("id", match.first).put("name", match.second).put("year", match.third ?: 0)
                    })
                }
                if (match != null) changed()
            }
            asked.remove(key)
        }
        return out
    }

    fun find(type: String, id: String, name: String = "", year: Int? = null): LibraryIndex.Item? = LibraryIndex.find(items(), type, id, name, year)

    /**
     * Deletes a movie or a show, or one season or episode of it, with the subtitles beside each video. Returns the
     * bytes freed. Files of the other server go too: this is only for what the user asked; whatever deletes on its own
     * checks [requireOwn] first.
     */
    fun delete(item: LibraryIndex.Item, season: Int? = null, episode: Int? = null): Long {
        val d = dirs(); val series = item.type == "series"
        fun norm(f: File) = f.absoluteFile.normalize()
        val own = norm(if (series) d.shows else d.movies)
        val tops = others(d).mapNotNull { if (series) it.second else it.first }.map(::norm).toSet() + own
        val folders = listOf(item.folder) + item.more
        for (f in folders) if (norm(f).parentFile !in tops) throw IOException("Not a library folder: ${f.path}")
        val videos = item.videos.filterKeys { k -> season == null || k.substringBefore(':') == "$season" && (episode == null || k.substringAfter(':') == "$episode") }.values.distinct()
        fun size(folder: File) = folder.walkBottomUp().filter { it.isFile }.sumOf { it.length() }
        fun remove(folder: File): Long {
            val bytes = size(folder)
            if (!folder.deleteRecursively()) throw IOException("Could not delete all of ${folder.name}")
            return bytes
        }
        fun removeVideo(f: File): Long {
            val bytes = f.length(); val stem = f.name.substringBeforeLast('.') + "."
            if (!f.delete()) throw IOException("Could not delete ${f.name}")
            f.parentFile?.listFiles { x -> x.isFile && x.name.startsWith(stem) && !MediaNameCore.isVideo(x.name) }?.forEach { it.delete() }
            return bytes
        }
        try {
            // Aurelio made its own folders, one to a title. In another server's library a folder may hold more than the
            // title: only its videos go, and the folder only when no other film or episode is left in it.
            if (season == null && folders.all { norm(it).parentFile == own }) return folders.sumOf(::remove)
            val largest = videos.maxOfOrNull { it.length() } ?: 0
            var freed = 0L
            for (f in videos) {
                freed += removeVideo(f)
                LibraryFiles.pruneParents(f, tops)
            }
            if (season == null) for (folder in folders) if (folder.isDirectory && folder.walkTopDown().none {
                    it.isFile && MediaNameCore.isVideo(it.name) && it.length() > largest / 10
                }) freed += remove(folder)
            return freed
        } finally { changed() }
    }

    /** Gives a title's folder the name of what it really is, which is what Jellyfin goes by. Returns the new folder. */
    fun rename(item: LibraryIndex.Item, id: OrganizerCore.Identity): File {
        requireOwn(item)
        val to = File(item.folder.parentFile, OrganizerCore.folderName(id))
        if (to == item.folder) return to
        if (to.exists()) throw Told(R.string.err_in_library, to.name)
        if (!item.folder.renameTo(to)) throw IOException("Could not rename ${item.folder.name}")
        changed()
        return to
    }

    private companion object { const val RETRY = 7L * 86_400_000 }
}
