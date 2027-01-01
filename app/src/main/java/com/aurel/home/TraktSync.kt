package com.aurel.home

import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Watched history between the library and Trakt, both ways, for the owner of the server. Titles finished here are added
 * to the Trakt history; titles Trakt knows as watched are marked as watched here. Every call blocks.
 */
class TraktSync(private val engine: MediaEngine, private val cfg: Config, private val dir: File, private val accounts: () -> ServerAccounts) {
    /** Returns the result line, which is also kept for the Trakt screen. */
    fun run(force: Boolean = false): String = synchronized(LOCK) {
        try {
            val trakt = Trakt(cfg)
            if (!trakt.connected) return engine.tr(R.string.trakt_connect_first)
            val state = JsonFile.of(File(dir, "trakt_sync.json"))
            val old = state.peek()
            fun set(key: String) = old.optJSONArray(key)?.let { a -> (0 until a.length()).map { a.getString(it) }.toSet() }.orEmpty()
            var known = set("known")
            val acts = JSONObject(trakt.get("/sync/last_activities"))
            val stamp = (acts.optJSONObject("movies")?.optString("watched_at").orEmpty()) + "|" + (acts.optJSONObject("episodes")?.optString("watched_at").orEmpty())
            if (force || stamp != old.optString("stamp") || !old.has("known")) {
                known = TraktSyncCore.watched(JSONArray(trakt.get("/sync/watched/movies")), JSONArray(trakt.get("/sync/watched/shows")))
            }

            val server = accounts()
            val owner = server.ensureOwner(android.os.Build.MODEL.orEmpty().take(30).ifBlank { "Owner" })
            val watch = server.watch(owner.id)
            // The library's files by the key Trakt is compared with, each with the id players know it by.
            val files = HashMap<String, Pair<String, TraktSyncCore.Play>>()
            for (item in engine.library.items()) {
                val imdb = item.imdb ?: continue
                for (k in item.videos.keys) {
                    val movie = item.type == "movie"
                    val id = Catalog.id(if (movie) "movie:${item.id}" else "episode:${item.id}:$k")
                    val play = TraktSyncCore.Play(imdb, if (movie) null else k.substringBefore(':').toIntOrNull(), if (movie) null else k.substringAfter(':').toIntOrNull(),
                        watch[id]?.last?.takeIf { it > 0 } ?: System.currentTimeMillis())
                    files[play.key] = id to play
                }
            }

            var offered = set("offered")
            var marked = 0
            if (cfg.traktPull) {
                val (now, remember) = TraktSyncCore.toMark(files.keys, known, offered)
                offered = remember
                val ids = now.mapNotNull { files[it]?.first }.filter { watch[it]?.played != true }
                // "Last watched" is now, so that deleting watched files gives them their full time.
                if (ids.isNotEmpty()) server.mark(owner.id, ids) { it.copy(played = true, playCount = it.playCount + 1, positionTicks = 0, last = System.currentTimeMillis()) }
                marked = ids.size
            }
            var sent = 0
            if (cfg.traktPush) {
                val plays = files.values.filter { (id, play) -> watch[id]?.played == true && play.key !in known }.map { it.second }
                if (plays.isNotEmpty()) {
                    trakt.post("/sync/history", TraktSyncCore.history(plays).toString())
                    known = known + plays.map { it.key }
                    // Sent from here: not to be marked again if the user takes the mark back.
                    offered = offered + plays.map { it.key }
                    sent = plays.size
                }
            }
            state.edit { it.put("stamp", stamp).put("known", JSONArray(known.toList())).put("offered", JSONArray(offered.toList())) }
            val line = engine.tr(R.string.trakt_synced, sent, marked)
            cfg.traktSyncAt = System.currentTimeMillis(); cfg.traktSyncResult = line
            line
        } catch (e: Exception) {
            val line = engine.tr(R.string.trakt_sync_failed, e.message.orEmpty())
            cfg.traktSyncAt = System.currentTimeMillis(); cfg.traktSyncResult = line
            line
        }
    }

    /** A scrobble Trakt counted as a watch: it is not sent to the history a second time. */
    fun addKnown(key: String) = synchronized(LOCK) {
        JsonFile.of(File(dir, "trakt_sync.json")).edit { s ->
            val a = s.optJSONArray("known") ?: JSONArray().also { s.put("known", it) }
            a.put(key)
        }
    }

    private companion object { val LOCK = Any() }
}
