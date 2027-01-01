package com.aurel.home

import org.json.JSONArray
import org.json.JSONObject

/**
 * Monitored movies, the way Radarr keeps them (state in movies.json, rules in [MovieCore] and [ReleaseCore], common parts in
 * [Tracker]): a movie that came out for the home and not in the library is searched through the stream addons until a
 * release fits the user's settings, and one filed below the cutoff is replaced when a better release appears.
 */
class MovieTracker(engine: MediaEngine, cfg: Config, stremio: Stremio, organizer: Organizer, paths: Paths) :
    Tracker(engine, cfg, stremio, organizer, paths, "movie", "movies") {

    private fun JSONObject.releasedAt() = optLong("released", 0).takeIf { it > 0 }
    private fun JSONObject.day(k: String) = optLong(k, 0).takeIf { it > 0 }
    private fun JSONObject.dates() = ReleaseCore.Dates(day("cinema") ?: releasedAt(), day("digital"), day("physical"))
    private fun JSONObject.isOut(now: Long) = dates().let { ReleaseCore.isOut(it.home, it.cinema, year(), now) }
    /** When it could be had, as far as that is known. */
    private fun JSONObject.outAt() = dates().let { it.home ?: it.cinema }

    // One from before the dates were read, or while they could not be, is looked at again soon.
    override fun checkDelay(t: JSONObject, now: Long) = if (!t.optBoolean("dated") && cfg.releaseDates) SeriesCore.HOUR else MovieCore.checkDelay(t.isOut(now))

    /** Whether the movie is in the library, and with what quality score (null when Aurel did not file it). */
    private class Have(val present: Boolean, val score: Int?)

    private fun have(t: JSONObject): Have {
        val file = engine.library.find(type, t.optString("id"), t.optString("name"), t.year())?.videos?.values?.firstOrNull() ?: return Have(false, null)
        return Have(true, organizer.quality(file))
    }

    private fun status(t: JSONObject, have: Have, rules: SeriesCore.Rules, now: Long) = MovieCore.status(
        t.optBoolean("monitored", true), have.present, running(t.optString("id")).isNotEmpty(),
        t.optBoolean("monitored", true) && have.present && SeriesCore.needsUpgrade(have.score, rules), t.isOut(now))

    // --- the clock --------------------------------------------------------------------------------

    override fun refresh(id: String, now: Long) {
        val dates = engine.releases.of(id, fresh = true)
        val meta = stremio.meta(type, id, fresh = true) ?: throw java.io.IOException("No addon knows this movie")
        edit { root ->
            val t = root.find(id) ?: return@edit
            fill(t, meta, dates)
            t.put("checkedAt", now)
        }
    }

    private fun fill(t: JSONObject, meta: StremioCore.Meta, dates: ReleaseCore.Dates?) {
        if (meta.name.isNotEmpty()) t.put("name", meta.name)
        meta.year?.let { t.put("year", it) }
        meta.poster?.let { t.put("poster", it) }
        t.put("released", SeriesCore.parseReleased(meta.released) ?: 0L)
        t.put("runtime", meta.runtime.orEmpty()).put("rating", meta.rating.orEmpty()).put("genres", JSONArray(meta.genres.take(3)))
        if (dates != null) t.put("cinema", dates.cinema ?: 0L).put("digital", dates.digital ?: 0L).put("physical", dates.physical ?: 0L).put("dated", true)
    }

    override fun settle() {
        val watched = engine.seen.keys()
        fun seen(t: JSONObject) = TraktSyncCore.movieKey(t.optString("id")) in watched
        if (titles().none { Seen.unsettled(it, "monitored", true, seen(it)) }) return
        edit { root ->
            for (t in root.titleList().objects()) if (Seen.settle(t, "monitored", true, seen(t)) && t.optBoolean("monitored", true)) t.put("next", 0)
        }
    }

    override fun search(now: Long) {
        class Due(val t: JSONObject, val have: Have, val at: Long)
        val due = titles().filter { it.optBoolean("force") || (cfg.seriesAuto && it.optBoolean("monitored", true)) }.mapNotNull { t ->
            val have = have(t)
            val at = when {
                !have.present -> t.optLong("next")
                t.optBoolean("monitored", true) && SeriesCore.needsUpgrade(have.score, rules(t)) -> t.optLong("up")
                else -> return@mapNotNull null
            }
            if (at > now || !t.isOut(now) || running(t.optString("id")).isNotEmpty()) null else Due(t, have, at)
        }.sortedWith(compareBy({ it.have.present }, { it.at })).take(MAX_SEARCHES)
        if (due.isEmpty()) return
        val ready = canDownload()
        for (d in due) {
            if (!ready) { note(d.t, Outcome("noclient", false), d.have, now); continue }
            val r = runCatching { grab(d.t, d.t.optString("id"), JSONObject(), if (d.have.present) d.have.score else null, pack = null,
                d.t.outAt(), if (d.t.optBoolean("rush")) null else d.t.optLong("holdAt")) }
                .getOrElse { e -> log("Search for ${d.t.optString("name")} failed: ${e.message}"); Outcome("error", true) }
            if (r.release != null) log("${if (d.have.present) "Upgrading" else "Grabbed"} ${d.t.optString("name")}: ${r.release}")
            note(d.t, r, d.have, now)
        }
    }

    /** Records an attempt: when to look again, and why nothing was grabbed. */
    private fun note(movie: JSONObject, r: Outcome, have: Have, now: Long) = edit { root ->
        val t = root.find(movie.optString("id")) ?: return@edit
        val last = r.last; val count = r.counted
        t.keep(r, now)
        if (last == "grabbed" || have.present || (!cfg.seriesAuto && last != "waiting")) t.drop("force")
        if (have.present) {
            if (t.optLong("haveAt") == 0L) t.put("haveAt", now)
            t.put("up", now + if (count || last == "grabbed") MovieCore.upgradeDelay(now, t.optLong("haveAt")) else SeriesCore.SEARCH_MS)
            return@edit
        }
        if (t.optLong("since") == 0L) t.put("since", now)
        if (count) t.put("tries", t.optInt("tries") + 1)
        t.put("next", now + when {
            last == "waiting" -> PickCore.holdDelay(r.until, now)
            count -> MovieCore.searchDelay(now, t.outAt(), t.optLong("since"))
            else -> SeriesCore.SEARCH_MS
        })
        if (last == "grabbed") t.drop("haveAt").put("tries", 0)
    }

    override fun retry(t: JSONObject, req: JSONObject) { t.put("next", 0).put("up", 0).drop("last") }

    // --- adding, changing -------------------------------------------------------------------------

    override fun add(id: String, name: String, year: Int?, poster: String?, monitor: String, silent: Boolean) {
        if (!OrganizerCore.IMDB.matches(id)) throw Told(R.string.err_no_imdb)
        val now = System.currentTimeMillis()
        // An addon that is down for a moment must not refuse the movie: its details are read again on the next pass.
        val meta = runCatching { stremio.meta(type, id, fresh = true) }.getOrNull()
        if (meta == null && name.isBlank()) throw Told(R.string.err_no_meta)
        val dates = engine.releases.of(id)
        edit { root ->
            if (root.find(id) != null) return@edit
            val t = JSONObject().put("id", id).put("name", name).put("year", year ?: 0).put("poster", poster ?: "")
                .put("monitored", monitor != SeriesCore.Monitor.NONE.key).put("added", now).put("since", now).put("checkedAt", if (meta == null) 0 else now)
            meta?.let { fill(t, it, dates) }
            root.titleList().put(t)
        }
        if (!silent) log("Monitoring ${meta?.name ?: name}")
        kick = true
    }

    override fun addFrom(m: StremioCore.MetaPreview, monitor: String) = add(m.id, m.name, m.year, m.poster, monitor, silent = true)

    override fun change(t: JSONObject, b: JSONObject) {
        if (b.optBoolean("monitored")) t.put("next", 0).put("since", System.currentTimeMillis())
    }

    override fun searchNow(b: JSONObject): Int {
        val now = System.currentTimeMillis(); val id = b.text("id")
        val wanted = titles().filter { t ->
            val h = have(t)
            (if (id != null) t.optString("id") == id else t.optBoolean("monitored", true)) && t.isOut(now) &&
                running(t.optString("id")).isEmpty() && (!h.present || SeriesCore.needsUpgrade(h.score, rules(t)))
        }.map { it.optString("id") }.toSet()
        if (wanted.isNotEmpty()) edit { root ->
            for (t in root.titleList().objects()) if (t.optString("id") in wanted) {
                // Asked for by hand: also one that is not monitored.
                t.put("next", 0).put("up", 0).put("since", t.optLong("since").takeIf { it > 0 } ?: now)
                if (id != null || !cfg.seriesAuto) t.put("force", true)
                if (id != null && engine.seen.movie(id)) t.put("again", true).remove("sw")
                if (id != null && !b.optBoolean("patient")) t.put("rush", true)
            }
        }
        return wanted.size
    }

    // --- answers for the screens ---------------------------------------------------------------------

    private fun brief(t: JSONObject, status: SeriesCore.Status): JSONObject = JSONObject()
        .put("id", t.optString("id")).put("name", t.optString("name")).put("year", t.optInt("year", 0)).put("poster", t.optString("poster"))
        .put("released", t.outAt() ?: JSONObject.NULL).put("cinema", t.dates().cinema ?: 0L).put("home", t.dates().home ?: 0L).put("out", t.isOut(System.currentTimeMillis()))
        .put("runtime", t.optString("runtime")).put("rating", t.optString("rating")).put("genres", t.optJSONArray("genres") ?: JSONArray()).put("added", t.optLong("added"))
        .put("monitored", t.optBoolean("monitored", true)).put("status", status.name.lowercase())
        .withState(t)

    override fun listJson(): JSONObject {
        val now = System.currentTimeMillis()
        return JSONObject().put("items", JSONArray(titles().map { brief(it, status(it, have(it), rules(it), now)) }))
    }

    override fun itemJson(id: String): JSONObject {
        val t = title(id) ?: return JSONObject().put("tracked", false)
        val rules = rules(t)
        return brief(t, status(t, have(t), rules, System.currentTimeMillis())).put("tracked", true).withChoice(t, rules)
    }

    override fun wantedJson(): JSONObject {
        val now = System.currentTimeMillis()
        return JSONObject().put("wanted", JSONArray(titles().filter { it.optBoolean("monitored", true) }.mapNotNull { t ->
            val st = status(t, have(t), rules(t), now)
            if (st == SeriesCore.Status.WANTED || st == SeriesCore.Status.UPGRADABLE) brief(t, st).put("upgrade", st == SeriesCore.Status.UPGRADABLE) else null
        }))
    }

    /** The days of the monitored movies: when each comes to cinemas, and when it can be had at home. */
    override fun calendarJson(back: Int, ahead: Int): JSONObject {
        val now = System.currentTimeMillis(); val span = now - back * SeriesCore.DAY..now + ahead * SeriesCore.DAY
        val days = titles().filter { it.optBoolean("monitored", true) }.flatMap { t ->
            val d = t.dates()
            listOfNotNull(d.cinema?.takeIf { d.home == null || it < d.home!! }?.let { Triple(t, "cinema", it) }, d.home?.let { Triple(t, "home", it) })
        }.filter { it.third in span }.sortedBy { it.third }
        return JSONObject().put("now", now).put("entries", JSONArray(days.map { (t, kind, at) ->
            brief(t, status(t, have(t), rules(t), now)).put("released", at).put("day", SeriesCore.day(at)).put("kind", kind)
        }))
    }
}
