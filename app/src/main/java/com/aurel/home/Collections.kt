package com.aurel.home

import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

/**
 * Movie collections from the same public list as the release dates (api.radarr.video), under the same switch
 * ([Config.releaseDates]). It is told an IMDb or collection number and nothing else.
 */
class Collections(private val on: () -> Boolean, private val ask: (url: String) -> String = ::fetch) {
    /** 0: the movie stands alone. */
    private val ofMovie = ConcurrentHashMap<String, Int>()
    private val kept = ConcurrentHashMap<Int, Pair<Long, CollectionCore.Collection>>()

    /** The collection the movie [imdb] is part of; null when it has none or the list can't be read. */
    fun of(imdb: String): CollectionCore.Collection? {
        if (!on() || !OrganizerCore.IMDB.matches(imdb)) return null
        val id = ofMovie[imdb] ?: runCatching {
            val text = ask("$BASE/imdb/$imdb").trim()
            val record = if (text.startsWith("[")) JSONArray(text).optJSONObject(0) ?: JSONObject() else JSONObject(text)
            (CollectionCore.of(record) ?: 0).also { ofMovie[imdb] = it }
        }.getOrNull() ?: return null
        return if (id == 0) null else runCatching { get(id) }.getOrNull()
    }

    /** The collection [id], read again after [KEEP_MS]; throws when it can't be read. */
    fun get(id: Int, now: Long = System.currentTimeMillis()): CollectionCore.Collection {
        check(on()) { "The movie list is switched off" }
        kept[id]?.takeIf { now - it.first < KEEP_MS }?.let { return it.second }
        val found = CollectionCore.read(JSONObject(ask("$BASE/collection/$id"))) ?: throw java.io.IOException("Not a collection")
        kept[id] = now to found
        return found
    }

    private companion object {
        const val BASE = "https://api.radarr.video/v1/movie"
        const val KEEP_MS = 6 * SeriesCore.HOUR
        fun fetch(url: String) = String(Stremio.get(url, 15_000, 16 shl 20), Charsets.UTF_8)
    }
}
