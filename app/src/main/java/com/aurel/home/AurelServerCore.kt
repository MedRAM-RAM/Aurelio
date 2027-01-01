package com.aurel.home

import java.io.File

/**
 * The library Aurel Server keeps on the same phone: `AurelServerMedia/Movies` and `AurelServerMedia/TV` on any
 * volume. Aurelio shows and serves those files but never renames or deletes them: Radarr and Sonarr own them.
 */
object AurelServerCore {
    const val BASE = "AurelServerMedia"

    /** Movies and shows folders found under [volumes], leaving out any that is part of Aurelio's [own] library. */
    fun folders(volumes: List<File>, own: MediaDirs): List<Pair<File?, File?>> {
        val mine = listOf(own.movies, own.shows).map(::path)
        fun usable(f: File) = f.takeIf { it.isDirectory && mine.none { m -> within(path(f), m) || within(m, path(f)) } }
        return volumes.map { it.absoluteFile.normalize() }.distinct().mapNotNull { v ->
            val movies = usable(File(v, "$BASE/Movies"))
            val shows = usable(File(v, "$BASE/TV"))
            if (movies == null && shows == null) null else movies to shows
        }
    }

    private fun path(f: File) = f.absoluteFile.normalize().path.trimEnd('/')
    private fun within(a: String, b: String) = a == b || a.startsWith("$b/")
}
