package com.aurel.home

import org.json.JSONArray
import org.json.JSONObject

/** What the engine takes from Trakt: its shelves, shown as catalogs, and the "Download" list. */
class TraktFeeds(private val engine: MediaEngine, private val cfg: Config) {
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

    /** What is added to the Trakt "Download" list is monitored from then on: a movie until it is found, a show's first season. */
    fun syncDownloadList() {
        val t = trakt
        val slug = cfg.traktListSlug
        if (!cfg.traktAuto || !t.connected || slug.isEmpty()) return
        val items = TraktCore.titles(JSONArray(t.get("/users/me/lists/$slug/items")), "movie")
        val handled = TraktCore.setFromJson(cfg.traktHandled).toMutableSet()
        for (it in items.filter { it.id !in handled }) runCatching {
            engine.tracker(it.type).add(it.id, it.name, it.year, it.poster, SeriesCore.Monitor.FIRST.key)
            handled += it.id
            engine.organizer.log.add("Trakt Download list: monitoring ${it.name}")
        }.onFailure { e -> engine.organizer.log.add("Trakt Download list: ${it.name}: ${e.message}") }
        val live = items.map { it.id }.toSet()
        cfg.traktHandled = JSONArray(handled.filter { it in live }).toString()
    }
}
