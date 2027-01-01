package com.aurel.home

import org.json.JSONArray
import org.json.JSONObject

/** What the engine takes from Trakt for Discover: its shelves, shown as catalogs. */
class TraktFeeds(private val cfg: Config) {
    private val trakt get() = Trakt(cfg)

    /** Trending, Coming soon, Recommended and the watchlist as catalogs of a pseudo addon whose address is [MediaEngine.TRAKT]. */
    fun catalogs(): List<JSONObject> {
        val t = trakt
        if (!cfg.traktShelves || !t.hasClientId) return emptyList()
        return TraktCore.shelves.filter { !it.signedIn || t.connected }.flatMap { s ->
            listOf("movie", "series").map { JSONObject().put("addon", "Trakt").put("url", MediaEngine.TRAKT).put("type", it).put("id", s.id).put("name", s.name) }
        }
    }

    /** One page of the shelf [id]. */
    fun page(id: String, type: String, skip: Int): List<StremioCore.MetaPreview> {
        val path = TraktCore.shelfPath(id, type, skip) ?: throw IllegalArgumentException("No such Trakt list")
        return TraktCore.titles(JSONArray(trakt.get(path)), type)
    }
}
