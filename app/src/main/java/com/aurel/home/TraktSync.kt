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
            // "v": what was read before Trakt gave its lists in pages is not the whole of it.
            if (force || stamp != old.optString("stamp") || old.optInt("v") < VERSION || cfg.traktPull && !engine.seen.fetched) {
                val watched = read(trakt)
                known = watched.times.keys.toSet()
                engine.seen.setTrakt(watched.takeIf { cfg.traktPull })
            }
            if (!cfg.traktPull && engine.seen.fetched) engine.seen.setTrakt(null)
            engine.harvest()

            val server = accounts()
            val owner = server.ensureOwner(android.os.Build.MODEL.orEmpty().take(30).ifBlank { "Owner" })
            val watch = server.watch(owner.id)
            // The library's files by the key Trakt is compared with, each with the id players know it by.
            val files = HashMap<String, String>()
            for (item in engine.library.items()) {
                val imdb = item.imdb ?: continue
                for (k in item.videos.keys) {
                    val movie = item.type == "movie"
                    val key = if (movie) TraktSyncCore.movieKey(imdb) else TraktSyncCore.episodeKey(imdb, k.substringBefore(':').toIntOrNull() ?: continue, k.substringAfter(':').toIntOrNull() ?: continue)
                    files[key] = Catalog.id(if (movie) "movie:${item.id}" else "episode:${item.id}:$k")
                }
            }

            var offered = set("offered")
            // Everything Trakt ever had: what is taken off its history is not sent there again from here.
            val ever = set("ever") + known
            var marked = 0
            if (cfg.traktPull) {
                val (now, remember) = TraktSyncCore.toMark(files.keys, known, offered)
                offered = remember
                val ids = now.mapNotNull { files[it] }.filter { watch[it]?.played != true }
                // "Last watched" is now, so that deleting watched files gives them their full time.
                if (ids.isNotEmpty()) server.mark(owner.id, ids) { it.copy(played = true, playCount = it.playCount + 1, positionTicks = 0, last = System.currentTimeMillis()) }
                marked = ids.size
            }
            var sent = 0
            if (cfg.traktPush) {
                val plays = engine.seen.here().filter { it.key !in ever && it.key !in offered }.mapNotNull { TraktSyncCore.play(it.key, it.value.takeIf { at -> at > 0 } ?: System.currentTimeMillis()) }
                for (part in plays.chunked(500)) {
                    trakt.post("/sync/history", TraktSyncCore.history(part).toString())
                    known = known + part.map { it.key }
                    // Sent from here: not to be marked again if the user takes the mark back.
                    offered = offered + part.map { it.key }
                    sent += part.size
                }
            }
            state.edit { it.put("v", VERSION).put("stamp", stamp).put("known", JSONArray(known.toList())).put("offered", JSONArray(offered.toList())).put("ever", JSONArray((ever + known).toList())) }
            engine.settleSeen()
            val line = engine.tr(R.string.trakt_synced, sent, marked)
            cfg.traktSyncAt = System.currentTimeMillis(); cfg.traktSyncResult = line
            line
        } catch (e: Exception) {
            val line = engine.tr(R.string.trakt_sync_failed, e.message.orEmpty())
            cfg.traktSyncAt = System.currentTimeMillis(); cfg.traktSyncResult = line
            line
        }
    }

    /** Trakt's whole history of what was watched, page by page. */
    private fun read(trakt: Trakt): TraktSyncCore.Watched {
        val movies = trakt.all("/sync/watched/movies")
        // The episodes come only when asked for, and not for every account.
        val progress = runCatching { trakt.all("/sync/watched/shows?extended=progress", 100) }.getOrNull()
        val shows = progress ?: trakt.all("/sync/watched/shows")
        val first = TraktSyncCore.read(movies, shows)
        val without = progress == null || TraktSyncCore.lacksSeasons(shows) || shows.length() > 0 && first.times.keys.none { it.startsWith("e:") }
        return if (without) TraktSyncCore.read(movies, shows, trakt.all("/sync/history/episodes")) else first
    }

    /** A scrobble Trakt counted as a watch: it is not sent to the history a second time. */
    fun addKnown(key: String) = synchronized(LOCK) {
        engine.seen.mark(mapOf(key to System.currentTimeMillis()))
        JsonFile.of(File(dir, "trakt_sync.json")).edit { s ->
            val a = s.optJSONArray("known") ?: JSONArray().also { s.put("known", it) }
            a.put(key)
        }
    }

    private companion object { val LOCK = Any(); const val VERSION = 2 }
}
