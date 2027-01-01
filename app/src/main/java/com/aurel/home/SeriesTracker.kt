package com.aurel.home

import org.json.JSONArray
import org.json.JSONObject

/**
 * Monitored series, the way Sonarr keeps them (state in series.json, rules in [SeriesCore], common parts in [Tracker]).
 *
 * Every 30 minutes a series' episode list is read again from the addons; an aired, monitored episode
 * that is not in the library becomes wanted. A wanted episode is searched every 15 minutes through the
 * stream addons until a release that fits the user's settings is found; it then goes to the torrent
 * client like any other download and the organizer files it. A download that stalls or vanishes is
 * blocklisted and the next release is tried.
 */
class SeriesTracker(engine: MediaEngine, cfg: Config, stremio: Stremio, organizer: Organizer, paths: Paths) :
    Tracker(engine, cfg, stremio, organizer, paths, "series", "series") {

    private fun JSONObject.episodes(): List<JSONObject> = objects("episodes")
    private fun JSONObject.episode() = SeriesCore.Episode(optInt("s"), optInt("e"), optString("t"), optLong("r", 0).takeIf { it > 0 })
    private fun JSONObject.key() = SeriesCore.key(optInt("s"), optInt("e"))

    override fun checkDelay(t: JSONObject, now: Long) = SeriesCore.checkDelay(t.episodes().map { it.optLong("r") }, now)

    // --- what the library and the downloads hold ----------------------------------------------------

    /** The "s:e" keys of a show's episodes on disk, with the quality score recorded when Aurel filed them. */
    private fun haveMap(id: String, name: String, year: Int?): Map<String, Int?> = engine.library.find(type, id, name, year)?.let { i -> i.videos.mapValues { organizer.quality(it.value) } }.orEmpty()

    private fun haveMap(s: JSONObject) = haveMap(s.optString("id"), s.optString("name"), s.year())

    /** What running downloads cover: single episodes, whole seasons, the whole show. */
    private class Coverage(val keys: Set<String>, val seasons: Set<Int>, val all: Boolean) {
        fun covers(season: Int, episode: Int) = all || season in seasons || SeriesCore.key(season, episode) in keys
    }

    private fun coverage(id: String, but: (JSONObject) -> Boolean = { false }): Coverage {
        val keys = HashSet<String>(); val seasons = HashSet<Int>(); var all = false
        for (r in running(id)) {
            if (but(r)) continue
            // Its files are known: it brings exactly those. Until then a season's download stands for all of it.
            if (r.optBoolean("pack") && (r.optJSONArray("eps")?.length() ?: 0) > 0) keys += r.strings("eps")
            else if (r.optBoolean("pack")) { if (r.isNull("season") || r.optInt("season", -1) < 0) all = true else seasons += r.optInt("season") }
            else if (!r.isNull("season") && !r.isNull("episode")) keys += SeriesCore.key(r.optInt("season"), r.optInt("episode"))
        }
        return Coverage(keys, seasons, all)
    }

    /** How many episodes [season] has, as far as they are known; 0 when the show is not monitored. */
    fun episodes(id: String, season: Int): Int = title(id)?.episodes().orEmpty().filter { it.optInt("s") == season && it.optLong("r") > 0 }.maxOfOrNull { it.optInt("e") } ?: 0

    /**
     * The episodes the season download [request] should bring: aired, wanted, and not here. One that another download brings
     * is left to it, unless the tracker started that for this episode alone and it is [slow]: then it comes with its request.
     */
    fun wantedOf(id: String, season: Int, request: String, slow: (JSONObject) -> Boolean): Map<String, JSONObject?> {
        val s = title(id) ?: return emptyMap()
        val now = System.currentTimeMillis()
        val singles = running(id).filter { !it.optBoolean("pack") && it.optBoolean("auto") && it.optInt("season", -1) == season && it.optString("state") == "downloading" && slow(it) }
        val ids = singles.map { it.optString("id") } + request
        val have = haveMap(s); val cov = coverage(id) { it.optString("id") in ids }
        return s.episodes().filter { e ->
            e.optInt("s") == season && (e.optBoolean("m") || e.optBoolean("force")) && SeriesCore.aired(e.episode(), now) && e.key() !in have && !cov.covers(season, e.optInt("e"))
        }.associate { e -> e.key() to singles.firstOrNull { it.optInt("episode", -1) == e.optInt("e") } }
    }

    /** [hash] lacks episodes of [season]: it is not taken for the whole of it again, and the rest is looked for at once. */
    fun notWhole(id: String, season: Int, hash: String) {
        edit { root ->
            val s = root.find(id) ?: return@edit
            val all = s.optJSONObject("packSkip") ?: JSONObject().also { s.put("packSkip", it) }
            all.put("$season", JSONArray((all.strings("$season") - hash + hash).takeLast(30)))
            s.optJSONObject("packNext")?.remove("$season")
        }
        kick = true
    }

    // --- the episode list ---------------------------------------------------------------------------

    /** Reads the episode list again and confirms the aired ones that are missing. */
    override fun refresh(id: String, now: Long) {
        val meta = stremio.meta("series", id, fresh = true) ?: throw java.io.IOException("No addon knows this show")
        val fresh = SeriesCore.fillDates(meta.videos.map { SeriesCore.Episode(it.season, it.episode, it.title, SeriesCore.parseReleased(it.released)) }.distinctBy { it.key })
        if (title(id) == null) return
        val have = haveMap(id, meta.name, meta.year)
        val cov = coverage(id)
        edit { root ->
            val s = root.find(id) ?: return@edit
            val mode = SeriesCore.Monitor.of(s.optString("monitor"))
            val oldByKey = s.episodes().associateBy { it.key() }
            val first = oldByKey.isEmpty()
            val initial = if (first) SeriesCore.initialMonitored(mode, fresh, have.keys, now) else emptySet()
            val out = JSONArray()
            for (e in fresh) {
                val o = oldByKey[e.key] ?: JSONObject().put("m", if (first) e.key in initial else (SeriesCore.monitorsNew(mode) && e.season > 0))
                    .also { if (!first && it.optBoolean("m")) log("New episode: ${meta.name} S%02dE%02d".format(e.season, e.episode)) }
                o.put("s", e.season).put("e", e.episode).put("t", e.title).put("r", e.released ?: 0L)
                val wants = (o.optBoolean("m") || o.optBoolean("force")) && SeriesCore.aired(e, now) && e.key !in have && !cov.covers(e.season, e.episode)
                if (wants) {
                    if (o.optLong("since") == 0L) {
                        o.put("since", now).put("next", now).put("tries", 0)
                        if (!first) log("Wanted: ${meta.name} S%02dE%02d has aired".format(e.season, e.episode))
                    }
                } else if (e.key in have || !(o.optBoolean("m") || o.optBoolean("force"))) o.drop("since", "last", "why", "holdAt", "holdUntil", "holdFor", "rush").put("tries", 0)
                if (e.key in have) o.remove("force")
                out.put(o)
            }
            s.put("episodes", out).put("checkedAt", now)
            if (meta.name.isNotEmpty()) s.put("name", meta.name)
            meta.year?.let { s.put("year", it) }
            meta.poster?.let { s.put("poster", it) }
            meta.background?.let { s.put("background", it) }
            s.put("anime", meta.anime)
            s.put("status", meta.status.orEmpty()).put("runtime", meta.runtime.orEmpty()).put("rating", meta.rating.orEmpty()).put("genres", JSONArray(meta.genres.take(3)))
        }
    }

    // --- searching ----------------------------------------------------------------------------------

    private class Job(val id: String, val name: String, val season: Int, val episode: Int?, val pack: SeriesCore.Season?, val haveScore: Int?, val fresh: Boolean, val next: Long,
        /** When it came out, and since when a better release is waited for (0: not waiting, null: the user wants it now). */
        val released: Long? = null, val holdAt: Long? = 0)

    override fun search(now: Long) {
        val jobs = titles().filter { it.optBoolean("monitored", true) }.flatMap { jobsFor(it, now) }
            .sortedWith(compareByDescending<Job> { it.pack != null }.thenByDescending { it.fresh }.thenBy { it.next })
            .take(MAX_SEARCHES)
        if (jobs.isEmpty()) return
        val ready = canDownload()
        for (job in jobs) {
            // The season decides first: taken, it covers the episodes queued behind it; not decided yet, they wait for it.
            if (job.pack == null && job.haveScore == null && title(job.id)?.let { waitsForPack(it, job.season, now) } == true) continue
            if (job.pack == null && job.episode != null && coverage(job.id).covers(job.season, job.episode)) continue
            if (!ready) { note(job, Outcome("noclient", false), now); continue }
            runCatching { execute(job, now) }.onFailure { e -> log("Search for ${job.name} failed: ${e.message}"); note(job, Outcome("error", true), now) }
        }
    }

    private fun jobsFor(s: JSONObject, now: Long): List<Job> {
        val id = s.getString("id"); val name = s.optString("name")
        val eps = s.episodes()
        if (eps.isEmpty()) return emptyList()
        val have = haveMap(s)
        val cov = coverage(id)
        val rules = rules(s)
        val covered = eps.filter { cov.covers(it.optInt("s"), it.optInt("e")) }.map { it.key() }.toSet()
        val episodes = eps.map { it.episode() }
        val due = eps.filter { e ->
            (e.optBoolean("m") || e.optBoolean("force")) && SeriesCore.aired(e.episode(), now) && e.key() !in have && e.key() !in covered &&
                e.optLong("since") > 0 && e.optLong("next") <= now && (cfg.seriesAuto || e.optBoolean("force"))
        }
        val jobs = mutableListOf<Job>()
        // An episode that comes slowly by itself still counts as missing: the season can bring it too.
        val slow = if (due.isEmpty()) emptySet() else running(id).filter { !it.optBoolean("pack") && it.optBoolean("auto") && it.optDouble("lastProgress", 0.0) < MediaEngine.SLOW_PROGRESS }
            .map { SeriesCore.key(it.optInt("season", -1), it.optInt("episode", -1)) }.toSet()
        val wanted = eps.filter { (it.optBoolean("m") || it.optBoolean("force")) && it.key() !in have && (it.key() !in covered || it.key() in slow) }.map { it.key() }.toSet()
        val packSeasons = if (due.isEmpty() || !rules.packs) emptyList() else SeriesCore.packSeasons(episodes, wanted, now)
        val packNext = s.optJSONObject("packNext")
        for (whole in packSeasons) {
            val season = whole.number
            if (due.none { it.optInt("s") == season }) continue
            // Without an answer kept with it, the time is from 1.1.3 or older, which took far fewer packs: ask again now.
            if ((packNext?.optLong(season.toString()) ?: 0L) > now && s.optJSONObject("packLast")?.has(season.toString()) == true) continue
            jobs += Job(id, name, season, null, whole, null, true, 0, episodes.filter { it.season == season }.mapNotNull { it.released }.maxOrNull(),
                if (due.any { it.optInt("s") == season && it.optBoolean("rush") }) null else s.optJSONObject("packHold")?.optLong(season.toString()) ?: 0L)
        }
        for (e in due) {
            val ep = e.episode()
            if (waitsForPack(s, ep.season, now)) continue
            jobs += Job(id, name, ep.season, ep.episode, null, null, ep.released?.let { now - it < 7 * SeriesCore.DAY } == true, e.optLong("next"),
                ep.released, if (e.optBoolean("rush")) null else e.optLong("holdAt"))
        }
        if (rules.choice.upgrade && cfg.seriesAuto) for (e in eps) {
            val k = e.key()
            if (k !in have || k in covered || !e.optBoolean("m") || e.optLong("up") > now || !SeriesCore.upgradeWindow(e.episode(), now)) continue
            val score = have[k]
            if (SeriesCore.needsUpgrade(score, rules)) jobs += Job(id, name, e.optInt("s"), e.optInt("e"), null, score, false, e.optLong("up"))
        }
        return jobs
    }

    /** The last search for the whole [season] left it open (no connection, or waiting for better): it is not fetched in pieces meanwhile. */
    private fun waitsForPack(s: JSONObject, season: Int, now: Long) = cfg.seriesPacks &&
        s.optJSONObject("packLast")?.optString("$season") in UNDECIDED && (s.optJSONObject("packNext")?.optLong("$season") ?: 0L) > now

    private fun execute(job: Job, now: Long) {
        val s = title(job.id) ?: return
        val body = JSONObject().put("season", job.season)
        job.episode?.let { body.put("episode", it) }
        val r = grab(s, StremioCore.videoId(job.id, job.season, job.episode ?: 1), body, job.haveScore, job.pack, job.released, job.holdAt,
            if (job.pack != null) s.optJSONObject("packSkip")?.strings("${job.season}").orEmpty().toSet() else emptySet())
        if (r.release != null) log("${if (job.haveScore != null) "Upgrading" else "Grabbed"} ${s.optString("name")} ${label(job)}: ${r.release}")
        note(job, r, now)
    }

    private fun label(job: Job) = if (job.pack != null) "season ${job.season}" else "S%02dE%02d".format(job.season, job.episode ?: 0)

    /** Records an attempt: when to look again, and why nothing was grabbed. */
    private fun note(job: Job, r: Outcome, now: Long) = edit { root ->
        val last = r.last
        val s = root.find(job.id) ?: return@edit
        if (job.pack != null) {
            val m = s.optJSONObject("packNext") ?: JSONObject().also { s.put("packNext", it) }
            // No client or no connection says nothing about the pack: ask again soon.
            m.put(job.season.toString(), now + when { last == "grabbed" -> SeriesCore.HOUR; last == "waiting" -> PickCore.holdDelay(r.until, now); r.counted -> SeriesCore.PACK_RETRY_MS; else -> SeriesCore.SEARCH_MS })
            val hold = s.optJSONObject("packHold") ?: JSONObject().also { s.put("packHold", it) }
            if (last == "waiting" && !hold.has(job.season.toString())) hold.put(job.season.toString(), now)
            (s.optJSONObject("packLast") ?: JSONObject().also { s.put("packLast", it) }).put(job.season.toString(), last)
            // The answer is its episodes' answer too, except that nobody has the whole of it: then they are looked for one by one.
            if (!r.counted) for (e in s.episodes()) if (e.optInt("s") == job.season && e.optLong("since") > 0 && (e.optBoolean("m") || e.optBoolean("force"))) {
                e.keep(r, now)
            }
            return@edit
        }
        val e = s.episodes().firstOrNull { it.optInt("s") == job.season && it.optInt("e") == job.episode } ?: return@edit
        e.keep(r, now)
        if (job.haveScore != null) { e.put("up", now + SeriesCore.UPGRADE_MS); return@edit }
        if (r.counted) e.put("tries", e.optInt("tries") + 1)
        val delay = if (last == "grabbed") SeriesCore.SEARCH_MS else if (last == "waiting") PickCore.holdDelay(r.until, now) else SeriesCore.searchDelay(now, e.optLong("r").takeIf { it > 0 }, e.optLong("since").takeIf { it > 0 } ?: now)
        e.put("next", now + delay)
        if (last == "grabbed" || (!cfg.seriesAuto && last != "waiting")) e.drop("force")
    }

    override fun retry(t: JSONObject, req: JSONObject) {
        val pack = req.optBoolean("pack"); val season = req.optInt("season", -1); val episode = req.optInt("episode", -1)
        if (pack) t.optJSONObject("packNext")?.remove(season.toString())
        for (e in t.episodes()) {
            val hit = if (pack) (req.isNull("season") || e.optInt("s") == season) else (e.optInt("s") == season && e.optInt("e") == episode)
            if (hit) e.put("next", 0).drop("last")
        }
    }

    // --- adding, changing -------------------------------------------------------------------------

    /** Starts monitoring [id]: its episodes are read at once, and [monitor] ([SeriesCore.Monitor]) decides which ones are wanted. */
    override fun add(id: String, name: String, year: Int?, poster: String?, monitor: String, silent: Boolean) {
        val mode = SeriesCore.Monitor.of(monitor)
        if (!OrganizerCore.IMDB.matches(id)) throw Told(R.string.err_no_imdb)
        val now = System.currentTimeMillis()
        val meta = stremio.meta("series", id, fresh = true) ?: throw Told(R.string.err_no_meta)
        edit { root ->
            if (root.find(id) != null) return@edit
            root.titleList().put(JSONObject().put("id", id).put("name", meta.name.ifEmpty { name }).put("year", meta.year ?: year ?: 0)
                .put("poster", meta.poster ?: poster ?: "").put("background", meta.background ?: "").put("monitor", mode.key)
                .put("monitored", mode != SeriesCore.Monitor.NONE).put("added", now).put("checkedAt", 0).put("episodes", JSONArray()))
        }
        refresh(id, now)
        if (!silent) log("Monitoring ${meta.name.ifEmpty { name }} (${mode.key})")
        kick = true
    }

    /** Adds a show with only [seasons] of it, as picked by hand; new seasons are not monitored on their own. */
    fun addSeasons(id: String, name: String, year: Int?, poster: String?, seasons: List<Int>) {
        add(id, name, year, poster, SeriesCore.Monitor.NONE.key)
        for (s in seasons) monitor(id, s, null, true)
    }

    override fun addFrom(m: StremioCore.MetaPreview, monitor: String) = add(m.id, m.name, m.year, m.poster, monitor, silent = true)

    override fun change(t: JSONObject, b: JSONObject) {
        if (b.has("monitor")) t.put("monitor", SeriesCore.Monitor.of(b.getString("monitor")).key)
    }

    /** Monitors or stops monitoring one episode, one season, or all of them. */
    fun monitor(id: String, season: Int?, episode: Int?, on: Boolean): Boolean = edit { root ->
        val s = root.find(id) ?: return@edit false
        val now = System.currentTimeMillis()
        for (e in s.episodes()) {
            if (season != null && e.optInt("s") != season) continue
            if (episode != null && e.optInt("e") != episode) continue
            if (season == null && e.optInt("s") == 0) continue
            e.put("m", on)
            if (!on) e.drop("since", "last", "force", "why", "holdAt", "holdUntil", "holdFor", "rush")
            else if (SeriesCore.aired(e.episode(), now) && e.optLong("since") == 0L) e.put("since", now).put("next", now).put("tries", 0)
        }
        if (on) s.put("monitored", true)
        s.put("checkedAt", 0); kick = true; true
    }

    /** Searches now: every wanted episode of the selection, even one that is not monitored. Returns how many are queued. */
    private fun searchNow(id: String, season: Int?, episode: Int?, rush: Boolean): Int = edit { root ->
        val s = root.find(id) ?: return@edit 0
        val now = System.currentTimeMillis()
        val have = haveMap(s); val cov = coverage(id); var n = 0
        for (e in s.episodes()) {
            if (season != null && e.optInt("s") != season) continue
            if (episode != null && e.optInt("e") != episode) continue
            if (season == null && e.optInt("s") == 0) continue
            if (!SeriesCore.aired(e.episode(), now) || e.key() in have || cov.covers(e.optInt("s"), e.optInt("e"))) continue
            if (!e.optBoolean("m") || !cfg.seriesAuto) e.put("force", true)
            if (rush) e.put("rush", true)
            e.put("since", e.optLong("since").takeIf { it > 0 } ?: now).put("next", 0)
            s.optJSONObject("packNext")?.remove(e.optInt("s").toString())
            n++
        }
        n
    }

    override fun searchNow(b: JSONObject): Int =
        (b.text("id")?.let { listOf(it) } ?: titles().map { it.optString("id") }).sumOf { searchNow(it, intOrNull(b, "season"), intOrNull(b, "episode"), b.has("id") && !b.optBoolean("patient")) }

    // --- answers for the screens ---------------------------------------------------------------------

    private fun counts(s: JSONObject, have: Map<String, Int?>, cov: Coverage, now: Long): JSONObject {
        var total = 0; var haveN = 0; var missing = 0; var downloading = 0; var unaired = 0; var next = 0L; var nextEp: SeriesCore.Episode? = null
        for (e in s.episodes()) {
            if (e.optInt("s") == 0) continue
            val ep = e.episode(); val isHave = e.key() in have
            if (isHave) haveN++
            if (!e.optBoolean("m") && !isHave) continue
            total++
            when (SeriesCore.status(ep, e.optBoolean("m"), isHave, cov.covers(ep.season, ep.episode), false, now)) {
                SeriesCore.Status.WANTED -> missing++
                SeriesCore.Status.DOWNLOADING -> downloading++
                SeriesCore.Status.UNAIRED -> { unaired++; if (ep.released != null && (next == 0L || ep.released < next)) { next = ep.released; nextEp = ep } }
                else -> {}
            }
        }
        return JSONObject().put("total", total).put("have", haveN).put("missing", missing).put("downloading", downloading).put("unaired", unaired).put("next", next)
            .put("nextPart", nextEp?.let { episodeCode(it.season, it.episode) } ?: JSONObject.NULL).put("nextTitle", nextEp?.title ?: JSONObject.NULL)
    }

    override fun listJson(): JSONObject {
        val now = System.currentTimeMillis()
        val out = JSONArray()
        for (s in titles()) {
            out.put(JSONObject().put("id", s.optString("id")).put("name", s.optString("name")).put("year", s.optInt("year", 0)).put("poster", s.optString("poster"))
                .put("monitored", s.optBoolean("monitored", true)).put("monitor", s.optString("monitor")).put("added", s.optLong("added")).put("ended", s.optString("status").equals("ended", true))
                .put("runtime", s.optString("runtime")).put("rating", s.optString("rating")).put("genres", s.optJSONArray("genres") ?: JSONArray()).put("anime", s.optBoolean("anime")).put("counts", counts(s, haveMap(s), coverage(s.optString("id")), now)))
        }
        return JSONObject().put("items", out)
    }

    override fun itemJson(id: String): JSONObject {
        val now = System.currentTimeMillis()
        val s = title(id) ?: return JSONObject().put("tracked", false)
        val have = haveMap(s); val cov = coverage(id)
        val rules = rules(s)
        val eps = JSONArray()
        for (e in s.episodes().sortedWith(compareBy({ it.optInt("s") }, { it.optInt("e") }))) {
            val ep = e.episode(); val score = have[ep.key]
            val status = SeriesCore.status(ep, e.optBoolean("m"), ep.key in have, cov.covers(ep.season, ep.episode),
                ep.key in have && SeriesCore.needsUpgrade(score, rules) && SeriesCore.upgradeWindow(ep, now), now)
            eps.put(JSONObject().put("season", ep.season).put("episode", ep.episode).put("title", ep.title).put("released", ep.released ?: JSONObject.NULL)
                .put("monitored", e.optBoolean("m")).put("status", status.name.lowercase()).withState(e))
        }
        return JSONObject().put("tracked", true).put("id", id).put("name", s.optString("name")).put("monitored", s.optBoolean("monitored", true)).put("monitor", s.optString("monitor"))
            .put("episodes", eps).put("counts", counts(s, have, cov, now)).withChoice(s, rules)
    }

    /** Aired and upcoming episodes of every monitored series, for the calendar. */
    override fun calendarJson(back: Int, ahead: Int): JSONObject {
        val now = System.currentTimeMillis()
        val entries = mutableListOf<SeriesCore.CalendarEntry>()
        val extra = HashMap<String, Pair<String, String>>()
        for (s in titles()) {
            if (!s.optBoolean("monitored", true)) continue
            val have = haveMap(s); val cov = coverage(s.optString("id"))
            for (e in s.episodes()) {
                val ep = e.episode(); val r = ep.released ?: continue
                if (ep.season == 0 || !e.optBoolean("m")) continue
                val st = SeriesCore.status(ep, true, ep.key in have, cov.covers(ep.season, ep.episode), false, now)
                entries += SeriesCore.CalendarEntry(s.optString("id"), s.optString("name"), ep.season, ep.episode, ep.title, r, st)
                extra[s.optString("id")] = s.optString("poster") to s.optString("name")
            }
        }
        val list = SeriesCore.calendar(entries, now, back, ahead)
        return JSONObject().put("now", now).put("entries", JSONArray(list.map { c ->
            JSONObject().put("id", c.series).put("name", c.name).put("season", c.season).put("episode", c.episode).put("title", c.title)
                .put("released", c.released).put("day", SeriesCore.day(c.released)).put("status", c.state.name.lowercase()).put("poster", extra[c.series]?.first.orEmpty())
        }))
    }

    /** Aired, monitored and missing, across all series: what is still being looked for. */
    private companion object { val UNDECIDED = setOf("waiting", "offline", "noclient", "busy") }

    override fun wantedJson(): JSONObject {
        val now = System.currentTimeMillis()
        val out = JSONArray()
        for (s in titles()) {
            if (!s.optBoolean("monitored", true)) continue
            val have = haveMap(s); val cov = coverage(s.optString("id")); val rules = rules(s)
            for (e in s.episodes()) {
                val ep = e.episode()
                if (ep.season == 0) continue
                val wanted = SeriesCore.status(ep, e.optBoolean("m"), ep.key in have, cov.covers(ep.season, ep.episode), false, now) == SeriesCore.Status.WANTED
                val upgrade = ep.key in have && e.optBoolean("m") && SeriesCore.needsUpgrade(have[ep.key], rules) && SeriesCore.upgradeWindow(ep, now)
                if (!wanted && !upgrade) continue
                out.put(JSONObject().put("id", s.optString("id")).put("name", s.optString("name")).put("poster", s.optString("poster")).put("season", ep.season).put("episode", ep.episode)
                    .put("title", ep.title).put("released", ep.released ?: JSONObject.NULL).put("upgrade", upgrade).withState(e))
            }
        }
        return JSONObject().put("wanted", out)
    }

    override fun route(r: Request, seg: List<String>): Response {
        if (r.method == "POST" && seg == listOf("add")) r.json().let { b ->
            val seasons = b.optJSONArray("seasons")?.let { a -> (0 until a.length()).map { a.optInt(it) }.filter { it > 0 } }.orEmpty()
            if (seasons.isNotEmpty()) {
                addSeasons(b.optString("id"), b.optString("name"), b.optInt("year", 0).takeIf { it > 0 }, b.text("poster"), seasons)
                return Response.json(itemJson(b.optString("id")))
            }
        }
        if (r.method == "POST" && seg == listOf("monitor")) return r.json().let { b ->
            val id = b.optString("id")
            if (monitor(id, intOrNull(b, "season"), intOrNull(b, "episode"), b.optBoolean("on"))) Response.json(itemJson(id)) else throw Told(R.string.series_st_unmonitored)
        }
        return super.route(r, seg)
    }
}
