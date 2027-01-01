package com.aurel.home

import org.json.JSONObject
import java.io.File

/**
 * The library Aurel Server keeps on the same phone: `AurelServerMedia/Movies` and `AurelServerMedia/TV` on any
 * volume. Aurelio shows and serves those files but never renames or deletes them: Radarr and Sonarr own them.
 */
object AurelServerCore {
    const val BASE = "AurelServerMedia"

    /** Where Aurel Server (5.6.51 and newer) lists the folders of its Jellyfin libraries. */
    const val LIBRARIES = "$BASE/libraries.json"

    /** Movies and shows folders found under [volumes] or listed there, leaving out any that is part of Aurelio's [own] library. */
    fun folders(volumes: List<File>, own: MediaDirs): List<Pair<File?, File?>> {
        val mine = listOf(own.movies, own.shows).map(::path)
        fun usable(f: File) = f.takeIf { it.isDirectory && mine.none { m -> within(path(f), m) || within(m, path(f)) } }
        val roots = volumes.map { it.absoluteFile.normalize() }.distinct()
        val lists = roots.mapNotNull { v -> runCatching { JSONObject(File(v, LIBRARIES).readText()) }.getOrNull() }
        fun listed(key: String) = lists.flatMap { l -> l.optJSONArray(key)?.let { a -> (0 until a.length()).map { File(a.optString(it)) } }.orEmpty() }
        fun all(sub: String, key: String) = (roots.map { File(it, "$BASE/$sub") } + listed(key).filter { it.isAbsolute })
            .distinctBy(::path).mapNotNull(::usable)
        return all("Movies", "movies").map { it to null } + all("TV", "shows").map { null to it }
    }

    private fun path(f: File) = f.absoluteFile.normalize().path.trimEnd('/')
    private fun within(a: String, b: String) = a == b || a.startsWith("$b/")
}
