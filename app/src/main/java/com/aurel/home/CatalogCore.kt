package com.aurel.home

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest

/** What a video file holds, as far as the device can read it. */
data class Track(val index: Int, val kind: String, val codec: String, val language: String? = null, val width: Int = 0, val height: Int = 0, val channels: Int = 0, val file: File? = null)
data class Probe(val runtimeMs: Long = 0, val tracks: List<Track> = emptyList()) {
    fun json(): JSONObject = JSONObject().put("ms", runtimeMs).put("tracks", JSONArray(tracks.map {
        JSONObject().put("i", it.index).put("k", it.kind).put("c", it.codec).put("l", it.language ?: JSONObject.NULL).put("w", it.width).put("h", it.height).put("n", it.channels)
    }))

    companion object {
        fun of(o: JSONObject) = Probe(o.optLong("ms"), o.objects("tracks").map {
            Track(it.optInt("i"), it.optString("k"), it.optString("c"), it.text("l"), it.optInt("w"), it.optInt("h"), it.optInt("n"))
        })
    }
}

/** The library as a player sees it: two libraries, movies, shows, seasons and episodes, each with a fixed id. */
class Catalog(items: List<LibraryIndex.Item>) {
    class Node(
        val id: String, val type: String, val name: String, val item: LibraryIndex.Item? = null,
        val file: File? = null, val season: Int? = null, val episode: Int? = null,
    ) {
        var parent: Node? = null
        var series: Node? = null
        val children = ArrayList<Node>()
        val added: Long get() = file?.lastModified() ?: item?.added ?: 0

        /** The files under this node: its own, or all of its episodes'. */
        fun leaves(): List<Node> = if (file != null) listOf(this) else children.flatMap { it.leaves() }
    }

    val movies = Node(id("view:movies"), "CollectionFolder", "Movies")
    val shows = Node(id("view:shows"), "CollectionFolder", "Shows")
    val byId = HashMap<String, Node>()

    init {
        byId[movies.id] = movies; byId[shows.id] = shows
        for (i in items.sortedBy { it.name.lowercase() }) if (i.type == "movie") {
            val file = i.videos[""] ?: continue
            add(movies, Node(id("movie:${i.id}"), "Movie", i.name, i, file))
        } else {
            val series = add(shows, Node(id("series:${i.id}"), "Series", i.name, i))
            val episodes = i.videos.map { (k, f) -> Triple(k.substringBefore(':').toInt(), k.substringAfter(':').toInt(), f) }.sortedWith(compareBy({ it.first }, { it.second }))
            for ((s, list) in episodes.groupBy { it.first }) {
                val season = add(series, Node(id("season:${i.id}:$s"), "Season", if (s == 0) "Specials" else "Season $s", i, season = s))
                season.series = series
                for ((_, e, f) in list) add(season, Node(id("episode:${i.id}:$s:$e"), "Episode", "Episode $e", i, f, s, e)).series = series
            }
        }
    }

    private fun add(parent: Node, n: Node): Node { n.parent = parent; parent.children += n; byId[n.id] = n; return n }

    fun titles(): List<Node> = movies.children + shows.children

    companion object {
        /** A UUID without dashes, the form Jellyfin writes. */
        fun id(of: String): String = MessageDigest.getInstance("MD5").digest("aurel:$of".toByteArray()).joinToString("") { "%02x".format(it) }

        /** An id as it comes back, with or without dashes. */
        fun clean(raw: String) = raw.replace("-", "").lowercase()
    }
}
