package com.aurel.home

import android.content.ComponentName
import android.content.Context
import android.media.MediaMetadata
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.SystemClock
import android.provider.Settings
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit

/** Android only shows other players' media sessions to an app with notification access; this service holds it and does nothing else. */
class MediaListener : android.service.notification.NotificationListenerService()

/**
 * Tells Trakt what is being watched, live: what players play from the library ([report]), and other players on this
 * phone (Stremio, Nuvio, any video app) by the media session they publish, which needs notification access. Runs while
 * the server runs. [watched] gets the history key of a title Trakt counted as watched.
 */
class Scrobbler(private val ctx: Context, private val watched: (String) -> Unit = {}) {
    private val cfg = Config(ctx)
    private var timer: ScheduledExecutorService? = null
    private class Live(val play: TraktCore.Play, val title: TraktCore.Playing, val ids: JSONObject)
    /** What Trakt was last told is playing, by where it comes from. */
    private val told = HashMap<String, Live>()
    private val found = HashMap<String, Pair<Long, JSONObject?>>()

    private class Snap(val pkg: String, val title: String, val subtitle: String, val positionMs: Long, val durationMs: Long, val paused: Boolean)

    fun start() {
        if (timer != null) return
        timer = Executors.newSingleThreadScheduledExecutor().also {
            it.scheduleWithFixedDelay({ runCatching { tick() } }, 15, 15, TimeUnit.SECONDS)
        }
    }

    fun stop() { timer?.shutdownNow(); timer = null }

    private fun tick() {
        val trakt = Trakt(cfg)
        val now = HashMap<String, Live>()
        if (trakt.connected) {
            val time = System.currentTimeMillis()
            // A player that stopped saying where it is has closed the title.
            reports.values.removeAll { it.stopped || time - it.at > QUIET_MS }
            if (cfg.traktScrobble) for ((id, r) in reports) {
                now["library:$id"] = Live(TraktCore.Play(id, false, r.percent), r.title, JSONObject().put("imdb", r.imdb))
            }
            if (cfg.traktExternal && hasAccess(ctx)) snapshots().firstOrNull()?.let { snap ->
                val title = TraktCore.parsePlaying(snap.title, snap.subtitle) ?: return@let
                val ids = resolve(trakt, title) ?: return@let
                // A library title played on this phone is already told.
                if (now.values.any { it.ids.optString("imdb") == ids.optString("imdb") && it.title.season == title.season && it.title.episode == title.episode }) return@let
                now["external"] = Live(TraktCore.Play(title.key, snap.paused, TraktCore.percent(snap.positionMs, snap.durationMs)), title, ids)
            }
        }
        for (slot in (told.keys + now.keys).toSet()) {
            val old = told[slot]; val cur = now[slot]
            // Where a library title stood at the last report, which may be the one that closed it.
            val ended = if (cur == null && old != null) last[slot.removePrefix("library:")] ?: old.play.percent else null
            for (step in TraktCore.steps(old?.play?.let { if (ended != null) TraktCore.Play(it.key, it.paused, ended) else it }, cur?.play)) {
                val live = if (step.key == cur?.play?.key) cur else old ?: continue
                val action = when (step.act) { TraktCore.Act.START -> "start"; TraktCore.Act.PAUSE -> "pause"; TraktCore.Act.STOP -> "stop" }
                runCatching { trakt.post("/scrobble/$action", TraktCore.scrobbleBody(live.ids, live.title, step.percent).toString()) }
                val t = live.title
                val imdb = live.ids.optString("imdb")
                if (step.act == TraktCore.Act.STOP && step.percent >= 80 && imdb.isNotEmpty())
                    watched(if (t.isEpisode) TraktSyncCore.episodeKey(imdb, t.season, t.episode) else TraktSyncCore.movieKey(imdb))
            }
        }
        told.clear(); told.putAll(now)
    }

    private fun resolve(trakt: Trakt, t: TraktCore.Playing): JSONObject? {
        val now = System.currentTimeMillis()
        found[t.key]?.let { if (now < it.first) return it.second }
        if (found.size > 100) found.clear()
        return try {
            val kind = if (t.isEpisode) "show" else "movie"
            val years = if (!t.isEpisode && t.year > 0) "&years=${t.year}" else ""
            val r = TraktCore.match(JSONArray(trakt.get("/search/$kind?query=${URLEncoder.encode(t.name, "UTF-8")}&limit=5$years")), t)
            found[t.key] = now + 30 * 60_000L to r; r
        } catch (_: Exception) { found[t.key] = now + 2 * 60_000L to null; null }
    }

    /** Sessions that look like a film or an episode: playing or paused, at least 8 minutes long, not music. */
    private fun snapshots(): List<Snap> {
        val mgr = ctx.getSystemService(Context.MEDIA_SESSION_SERVICE) as? MediaSessionManager ?: return emptyList()
        val sessions = try { mgr.getActiveSessions(ComponentName(ctx, MediaListener::class.java)) } catch (_: SecurityException) { return emptyList() }
        return sessions.mapNotNull { mc ->
            if (mc.packageName == ctx.packageName) return@mapNotNull null
            val st = mc.playbackState ?: return@mapNotNull null
            val playing = st.state == PlaybackState.STATE_PLAYING
            if (!playing && st.state != PlaybackState.STATE_PAUSED) return@mapNotNull null
            val md = mc.metadata ?: return@mapNotNull null
            val dur = md.getLong(MediaMetadata.METADATA_KEY_DURATION)
            if (dur < 8 * 60_000L || !md.getString(MediaMetadata.METADATA_KEY_ALBUM).isNullOrEmpty()) return@mapNotNull null
            val name = md.getString(MediaMetadata.METADATA_KEY_TITLE) ?: md.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE) ?: return@mapNotNull null
            var pos = st.position
            if (playing) pos += ((SystemClock.elapsedRealtime() - st.lastPositionUpdateTime) * st.playbackSpeed).toLong()
            Snap(mc.packageName, name, md.getString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE).orEmpty(), pos.coerceIn(0, dur), dur, !playing)
        }
    }

    companion object {
        private class Report(val title: TraktCore.Playing, val imdb: String, val percent: Double, val stopped: Boolean, val at: Long)
        private val reports = ConcurrentHashMap<String, Report>()
        private val last = ConcurrentHashMap<String, Double>()
        private const val QUIET_MS = 75_000L

        /** A player says how far into a library title it is. */
        fun report(id: String, title: TraktCore.Playing, imdb: String, percent: Double, stopped: Boolean) {
            if (last.size > 200) last.clear()
            last[id] = percent
            reports[id] = Report(title, imdb, percent, stopped, System.currentTimeMillis())
        }

        /** True when the user allowed this app in Android's notification access list. */
        fun hasAccess(c: Context): Boolean =
            Settings.Secure.getString(c.contentResolver, "enabled_notification_listeners").orEmpty().split(':').any { it.startsWith(c.packageName + "/") }
    }
}
