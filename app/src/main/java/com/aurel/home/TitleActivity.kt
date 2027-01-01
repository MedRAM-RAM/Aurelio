package com.aurel.home

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.LinearLayout
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * One movie or show: its details, what the library has of it (play, subtitles, delete), whether Aurel monitors
 * it, and downloading it, an episode or a season by hand. The parts load on their own, so a title in the
 * library works without internet.
 */
class TitleActivity : MobileActivity() {
    private val p get() = design.p
    private val ui = Handler(Looper.getMainLooper())
    private lateinit var head: LinearLayout
    private lateinit var parts: LinearLayout
    private lateinit var type: String
    private lateinit var id: String
    private var name = ""
    private var year = 0
    private var poster = ""
    private var season = -1
    private val series get() = type == "series"
    /** The details from the addons; null while they load or when none could be read. */
    private var meta: JSONObject? = null
    private var metaError: String? = null
    /** The tracker's answer for this title: null while loading, tracked=false when it isn't monitored. */
    private var tracked: JSONObject? = null
    /** What the library has of it. */
    private var owned: JSONObject? = null
    private var laterButton: UiButton? = null
    /** Opened from "nothing matches": the releases there are show at once. */
    private var showNear = false

    private val known get() = OrganizerCore.IMDB.matches(id)
    private val isTracked get() = tracked?.optBoolean("tracked") == true
    private val present get() = owned?.optBoolean("present") == true
    private val api get() = if (series) "series" else "movies"

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        type = intent.getStringExtra("type").orEmpty(); id = intent.getStringExtra("id").orEmpty()
        name = intent.getStringExtra("name").orEmpty(); year = intent.getIntExtra("year", 0); poster = intent.getStringExtra("poster").orEmpty().ifEmpty { if (known) LibraryIndex.poster(id) else "" }
        season = savedInstanceState?.getInt("season", -1) ?: -1
        playing = savedInstanceState?.getString("playing")?.let(::JSONObject)
        showNear = savedInstanceState == null && intent.getBooleanExtra("pick", false)
        val page = design.page(null, name, back = true)
        head = design.column(); page.addView(head)
        parts = design.column(); page.addView(parts)
        drawHead()
        loadMeta()
    }

    override fun onSaveInstanceState(out: Bundle) { super.onSaveInstanceState(out); out.putInt("season", season); playing?.let { out.putString("playing", it.toString()) } }
    override fun onResumeUnlocked() = refresh()
    override fun onDestroy() { ui.removeCallbacksAndMessages(null); super.onDestroy() }

    private fun loadMeta() = mediaCall("GET", "discover/meta", mapOf("type" to type, "id" to id)) { r ->
        r.onFailure { metaError = it.text() }
        r.onSuccess {
            meta = it; metaError = null
            year = it.optInt("year", year); name = it.optString("name", name).ifEmpty { name }; poster = it.optString("poster").ifEmpty { poster }
        }
        drawHead(); drawParts()
    }

    /** Reads again what is in the library and what the tracker says. */
    private fun refresh() {
        mediaCall("GET", "library/item", mapOf("type" to type, "id" to id, "name" to name, "year" to year.toString())) { r ->
            owned = r.getOrNull() ?: JSONObject()
            if (!known) { tracked = JSONObject(); return@mediaCall drawParts() }
            mediaCall("GET", "$api/item", mapOf("id" to id)) { t ->
                tracked = t.getOrNull() ?: JSONObject(); drawParts()
                if (showNear) {
                    showNear = false
                    val s = intent.getIntExtra("pick_season", -1).takeIf { it >= 0 } ?: if (series) 1 else null
                    pick(s, intent.getIntExtra("pick_episode", -1).takeIf { it >= 0 } ?: if (series) 1 else null, false, near = true)
                }
            }
        }
    }

    // --- details ----------------------------------------------------------------------------------

    private fun JSONObject.words(key: String) = optString(key).takeIf { it.isNotEmpty() && it != "null" }

    private fun drawHead() {
        val m = meta ?: JSONObject()
        head.removeAllViews()
        m.optString("background").takeIf { it.startsWith("http") }?.let { bg ->
            head.addView(design.poster(bg, 1, 1, design.contentWidth).apply { background = design.shape(p.surfaceHighest, Shape.XL) }, design.lp(h = design.dp(190), top = Space.SM, bottom = Space.LG))
        }
        val top = design.row()
        top.addView(design.poster(poster.ifEmpty { null }, 92, 138), design.lp(design.dp(92), design.dp(138), end = Space.LG))
        val words = design.column()
        val rating = m.words("rating")
        if (rating != null) words.addView(design.text("★ $rating", TypeStyle.TitleLarge).apply { contentDescription = getString(R.string.discover_rating) + " " + rating })
        val line = listOfNotNull(getString(if (series) R.string.discover_show else R.string.discover_movie), year.takeIf { it > 0 }?.toString(), m.words("runtime")?.let { r -> Regex("(\\d+) ?min\\w*\\.?").matchEntire(r)?.let { getString(R.string.title_minutes, it.groupValues[1]) } ?: r })
        words.addView(design.text(line.joinToString(" · "), TypeStyle.BodyMedium), design.lp(top = Space.XXS))
        m.strings("genres").take(3).takeIf { it.isNotEmpty() }?.let { g -> val names = DiscoverUi(this, design); words.addView(design.text(g.joinToString(getString(R.string.list_comma)) { names.genreName(it) }, TypeStyle.BodySmall, p.onSurfaceVariant), design.lp(top = Space.XXS)) }
        for (d in dates(m)) words.addView(design.text(d, TypeStyle.BodySmall, p.onSurfaceVariant), design.lp(top = Space.XXS))
        top.addView(words, design.lp(0, -2, 1f))
        head.addView(top)
        // A few lines, so that what can be done with the title is on the first screen; a tap shows the rest.
        m.words("description")?.let { words ->
            val t = design.text(words, TypeStyle.BodyMedium, p.onSurfaceVariant).apply { maxLines = 4; ellipsize = android.text.TextUtils.TruncateAt.END; contentDescription = words }
            t.setOnClickListener { t.maxLines = if (t.maxLines == 4) Int.MAX_VALUE else 4 }
            head.addView(t, design.lp(top = Space.LG))
        }
        people.removeAllViews()
        val who = listOf(R.string.title_directors to m.strings("directors").take(4).joinToString(", "), R.string.title_cast to m.strings("cast").take(8).joinToString(", "), R.string.title_country to m.words("country").orEmpty())
        for ((label, value) in who) if (value.isNotEmpty()) {
            people.addView(design.text(getString(label), TypeStyle.TitleSmall), design.lp(top = Space.LG))
            people.addView(design.text(value, TypeStyle.BodyMedium, p.onSurfaceVariant))
        }
        if (!known) return
        val later = design.button(getString(if (Config(this).watchLater.any { it.id == id }) R.string.title_later_remove else R.string.title_later_add), ButtonKind.Outlined, Icon.Bookmark) { toggleLater() }
        laterButton = later
        val trailer = m.optString("trailer").takeIf { it.startsWith("https://") }
        val actions = design.row()
        actions.addView(later, design.lp(0, -2, 1f, end = if (trailer != null) Space.SM else 0))
        if (trailer != null) actions.addView(design.button(getString(R.string.title_trailer), ButtonKind.Outlined, Icon.Play) {
            runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(trailer))) }
        }, design.lp(0, -2, 1f))
        head.addView(actions, design.lp(top = Space.LG))
    }

    /** When it came or comes out: of a movie the day in cinemas and the one for the home, when they are known. */
    private fun dates(m: JSONObject): List<String> {
        val cinema = m.optLong("cinema"); val home = m.optLong("home")
        if (series || cinema == 0L && home == 0L) return listOfNotNull(m.words("released")?.let { getString(R.string.title_released, SeriesCore.parseReleased(it)?.let { d -> utcDay(d) } ?: it) })
        return listOfNotNull(cinema.takeIf { it > 0 && (home == 0L || it < home) }?.let { getString(R.string.out_cinema, utcDay(it)) }, home.takeIf { it > 0 }?.let { getString(R.string.out_home, utcDay(it)) })
    }

    private fun toggleLater() {
        val cfg = Config(this)
        val now = DiscoverCore.toggle(cfg.watchLater, StremioCore.MetaPreview(id, type, name, year.takeIf { it > 0 }, poster.takeIf { it.startsWith("http") }, null,
            meta?.words("rating")?.toDoubleOrNull(), meta?.words("background"), meta?.strings("genres").orEmpty()))
        cfg.watchLater = now
        val on = now.any { it.id == id }
        laterButton?.text = getString(if (on) R.string.title_later_remove else R.string.title_later_add)
        design.snackbar(getString(if (on) R.string.title_later_added else R.string.title_later_removed))
    }

    // --- the rest of the page ----------------------------------------------------------------------

    private fun drawParts() {
        parts.removeAllViews()
        val t = tracked
        if (t == null || owned == null) { parts.addView(design.loading(getString(R.string.title_loading)), design.lp(top = Space.LG)); return }
        if (meta == null && metaError != null) parts.addView(design.banner(Tone.Warning, Icon.Info, getString(R.string.title_no_details), metaError, getString(R.string.common_try_again)) {
            metaError = null; drawParts(); loadMeta()
        }.view, design.lp(top = Space.LG))
        if (series) drawSeries(t) else drawMovie(t)
        if (present) drawLibrary()
        if (!series && known) {
            parts.addView(saga)
            if (!askedSaga) { askedSaga = true; askSaga() }
        }
        parts.addView(people); parts.addView(alike)
        if (known && !askedAlike) {
            askedAlike = true
            val titles = DiscoverUi(this, design)
            titles.refresh {}
            mediaCall("GET", "discover/similar", mapOf("type" to type, "id" to id)) { r -> r.onSuccess { o ->
                val list = titles.titles(o).filter { it.id !in titles.hidden }.ifEmpty { return@onSuccess }
                alike.addView(design.shelfHeader(getString(R.string.title_similar)), design.lp(top = Space.LG, bottom = Space.XS))
                alike.addView(design.posterRow(list.map { titles.item(it) }))
                design.enter(alike)
            } }
        }
    }

    /** The series this movie is part of, when it is part of one. */
    private val saga by lazy { design.column() }
    private var askedSaga = false

    private fun askSaga() = mediaCall("GET", "discover/collection", mapOf("id" to id)) { r -> r.onSuccess(::drawSaga) }

    private fun drawSaga(c: JSONObject) {
        saga.removeAllViews()
        val movies = c.objects("parts")
        if (movies.size < 2) return
        val g = design.group(saga, getString(R.string.saga_title))
        g.item(design.listRow(Icon.Layers, c.optString("name"), resources.getQuantityString(R.plurals.saga_movies, movies.size, movies.size),
            value = if (c.optBoolean("followed")) getString(R.string.saga_followed) else null) { sagaSheet(c) }.view)
    }

    /** Its movies, each opening its own page, and following them all: what is missing is fetched, and newcomers join. */
    private fun sagaSheet(c: JSONObject) {
        val followed = c.optBoolean("followed")
        val s = design.sheet(c.optString("name"), getString(if (followed) R.string.saga_followed_body else R.string.saga_follow_body))
        val g = design.group(s.body)
        for (m in c.objects("parts")) {
            val year = m.optInt("year")
            g.item(design.listRow(null, m.optString("name"), if (year > 0) ltr("$year") else null, if (m.optString("id") == id) Trailing.None else Trailing.Chevron,
                action = if (m.optString("id") == id) null else ({ s.close(); openTitle("movie", m.optString("id"), m.optString("name"), year, LibraryIndex.poster(m.optString("id"))) })).view)
        }
        if (followed) s.done() else s.actions(getString(R.string.saga_follow)) {
            val body = JSONObject().put("url", CollectionCore.URL).put("catalog", c.optString("id")).put("name", c.optString("name")).put("monitor", SeriesCore.Monitor.ALL.key).put("limit", 100)
            mediaCall("POST", "movies/lists/add", body = body) { r ->
                r.onSuccess { design.snackbar(getString(R.string.series_import_following, c.optString("name"))); askSaga() }.onFailure { design.snackbar(it.text(), long = true) }
            }
            true
        }
        s.show()
    }

    private val people by lazy { design.column() }
    /** Titles like this one, under everything else. */
    private val alike by lazy { design.column() }
    private var askedAlike = false

    private fun drawMovie(t: JSONObject) {
        val file = owned!!.objects("files").firstOrNull()
        if (file != null) parts.addView(design.button(getString(R.string.title_play), ButtonKind.Filled, Icon.Play, large = true) { play(file) }, design.lp(top = Space.LG))
        if (known || present) {
            val w = design.group(parts)
            (w.layoutParams as LinearLayout.LayoutParams).topMargin = design.dp(Space.MD)
            w.item(design.switchRow(Icon.Eye, getString(R.string.ep_watched), getString(R.string.watched_body), owned!!.optBoolean("watched")) { on -> mark(null, null, on) }.row.view)
        }
        if (!known) return
        // Of a movie that is only in cinemas there are camera recordings and fakes: it can be followed, not downloaded.
        val out = if (t.has("out")) t.optBoolean("out") else meta?.optBoolean("out", true) ?: true
        if (!out && file == null) {
            val o = if (t.has("home")) t else meta!!
            parts.addView(design.banner(Tone.Primary, Icon.Calendar, outText(o.optLong("home"), o.optLong("cinema")), getString(if (isTracked) R.string.add_follow_wait else R.string.err_not_out)).view, design.lp(top = Space.LG))
            if (!isTracked) parts.addView(design.button(getString(R.string.title_follow_until), ButtonKind.Filled, Icon.Plus, large = true) { follow() }, design.lp(top = Space.MD))
            profileRow()
            if (isTracked) monitorEnd(monitorGroup(t, null), t)
            return
        }
        if (file == null) parts.addView(design.button(getString(R.string.title_download_best), ButtonKind.Filled, Icon.Plus, large = true) { best(null, null, false) }, design.lp(top = Space.LG))
        val row = design.row()
        row.addView(design.button(getString(R.string.title_choose_stream), ButtonKind.Tonal, Icon.Tune) { pick(null, null, false) }, design.lp(0, -2, 1f))
        if (!isTracked) row.addView(design.button(getString(R.string.movie_monitor), ButtonKind.Tonal, Icon.Bookmark) { follow() }, design.lp(0, -2, 1f, start = Space.SM))
        parts.addView(row, design.lp(top = Space.SM))
        if (!isTracked) {
            if (file == null) parts.addView(design.text(getString(R.string.movie_monitor_body), TypeStyle.BodySmall, p.onSurfaceVariant), design.lp(top = Space.SM))
            profileRow()
            return
        }
        profileRow()
        val st = t.optString("status")
        val detail = when (st) {
            "wanted" -> listOfNotNull(whyText(t), t.optInt("tries").takeIf { it > 0 }?.let { resources.getQuantityString(R.plurals.search_count, it, it) }).joinToString(" · ")
            else -> null
        }
        val g = monitorGroup(t, null)
        g.item(design.listRow(statusIcon(st) ?: Icon.Bookmark, statusText(st, movie = true), detail, Trailing.None).view)
        if (st != "have" && st != "downloading") g.item(design.listRow(Icon.Search, getString(R.string.series_ep_search), getString(R.string.movie_search_body), Trailing.None) { searchNow(null, null) }.view)
        monitorEnd(g, t)
    }

    /** Which of the user's sorting profiles this title's releases are taken by. */
    private fun profileRow() {
        val cfg = Config(this); val now = cfg.profileOf(id)
        val g = design.group(parts)
        (g.layoutParams as LinearLayout.LayoutParams).topMargin = design.dp(Space.LG)
        g.item(design.listRow(Icon.Tune, now?.let { if (it.name == profileSummary(it).take(40)) null else getString(R.string.profile_title_named, it.name) } ?: getString(R.string.profile_title), now?.let { profileSummary(it) } ?: getString(R.string.profile_none)) {
            design.chooseProfile(cfg, id) { drawParts() }
        }.view)
    }

    /** The monitoring card, the season picker and the episodes of the chosen season. */
    private fun drawSeries(t: JSONObject) {
        if (owned!!.optBoolean("watched")) parts.addView(design.banner(Tone.Primary, Icon.Eye, getString(R.string.series_all_watched)).view, design.lp(top = Space.LG))
        if (known) profileRow()
        if (known && !isTracked) parts.addView(design.button(getString(R.string.series_monitor), ButtonKind.Filled, Icon.Bookmark, large = true) { follow() }, design.lp(top = Space.LG))
        if (isTracked) {
            val c = t.optJSONObject("counts") ?: JSONObject()
            val summary = if (c.optInt("missing") > 0) getString(R.string.series_summary, c.optInt("have"), c.optInt("total"), c.optInt("missing")) else getString(R.string.series_summary_all, c.optInt("have"), c.optInt("total"))
            val next = c.optLong("next").takeIf { it > 0 }?.let { getString(R.string.lib_part_next, listOfNotNull(partText(c.text("nextPart"), it), c.text("nextTitle")).joinToString(" · ")) }
            val g = monitorGroup(t, listOfNotNull(summary, next).joinToString("\n"))
            g.item(design.listRow(Icon.Search, getString(R.string.series_search_missing), getString(R.string.series_search_missing_body), Trailing.None) { searchNow(null, null) }.view)
            monitorEnd(g, t)
            t.optJSONObject("ahead")?.let(::drawAhead)
        }
        val files = owned!!.objects("files").flatMap { f -> f.strings("keys").map { it to f } }.toMap()
        // Without the addons' list, the episodes are the ones in the library.
        val videos = meta?.objects("videos") ?: files.keys.map { k -> JSONObject().put("season", k.substringBefore(':').toIntOrNull() ?: 0).put("episode", k.substringAfter(':').toIntOrNull() ?: 0) }
        val seasons = videos.map { it.optInt("season") }.distinct().sorted().let { all -> all.filter { it > 0 } + all.filter { it == 0 } }
        if (seasons.isEmpty()) return
        if (season !in seasons) season = seasons.first()
        if (seasons.size > 1) {
            val chips = seasons.map { n ->
                val total = videos.count { it.optInt("season") == n }; val have = files.keys.count { it.startsWith("$n:") }
                design.chip(if (n > 0 && have > 0) getString(R.string.title_season_have, n, have, maxOf(total, have)) else seasonName(n), if (have >= total && total > 0) Icon.Check else null, on = n == season) { if (n != season) { season = n; drawParts() } }
            }
            val strip = design.strip(chips) as android.widget.HorizontalScrollView
            parts.addView(strip); (strip.layoutParams as LinearLayout.LayoutParams).topMargin = design.dp(Space.LG)
            // The chosen one in sight.
            strip.post { chips[seasons.indexOf(season)].let { strip.scrollTo(it.left - (strip.width - it.width) / 2, 0) } }
        }
        drawSeason(videos.filter { it.optInt("season") == season }.sortedBy { it.optInt("episode") }, files)
    }

    /** A show that comes a few episodes at a time: why, how it stands, and all of it at once after all. */
    private fun drawAhead(a: JSONObject) {
        val waiting = a.optInt("waiting"); val size = a.optLong("size")
        val now = listOfNotNull(getString(R.string.ahead_ready, a.optInt("ready")), a.optInt("coming").takeIf { it > 0 }?.let { getString(R.string.ahead_coming, it) },
            waiting.takeIf { it > 0 }?.let { getString(R.string.ahead_waiting, it) }).joinToString(" · ")
        val g = design.group(parts, getString(R.string.ahead_title), now)
        (g.layoutParams as LinearLayout.LayoutParams).topMargin = design.dp(Space.LG)
        g.item(design.listRow(Icon.Info, aheadWhy(AheadCore.Why.of(a.optString("why")), a.optLong("bytes"), -1), getString(R.string.ahead_how), Trailing.None).view)
        if (waiting > 0) g.item(design.listRow(Icon.Download, getString(R.string.ahead_all), if (size > 0) getString(R.string.ahead_all_size, sizeLabel(size * waiting)) else null, Trailing.None) {
            design.confirm(getString(R.string.ahead_all), getString(R.string.ahead_all_body), getString(R.string.ahead_all_do)) { post("series/ahead", body().put("whole", true)) }
        }.view)
    }

    private fun seasonName(n: Int) = if (n == 0) getString(R.string.title_specials) else getString(R.string.title_season, n)

    private fun drawSeason(eps: List<JSONObject>, files: Map<String, JSONObject>) {
        val states = tracked!!.objects("episodes").associateBy { "${it.optInt("season")}:${it.optInt("episode")}" }
        val group = design.group(parts, seasonName(season))
        if (known) group.item(design.listRow(Icon.Layers, getString(R.string.title_season_pack), getString(R.string.title_season_pack_body)) { choice(season, null, true) }.view)
        if (isTracked && eps.isNotEmpty()) {
            val all = eps.all { states["$season:${it.optInt("episode")}"]?.optBoolean("monitored") == true }
            group.item(design.switchRow(Icon.Bookmark, getString(R.string.series_season_monitor), null, all) { on -> post("series/monitor", body().put("season", season).put("on", on)) }.row.view)
            group.item(design.listRow(Icon.Search, getString(R.string.series_season_search), null, Trailing.None) { searchNow(season, null) }.view)
        }
        if (files.keys.any { it.startsWith("$season:") }) group.item(design.listRow(Icon.Trash, getString(R.string.title_season_delete), null, Trailing.None) { delete(season, null) }.view)
        val list = design.group(parts)
        (list.layoutParams as LinearLayout.LayoutParams).topMargin = design.dp(Space.SM)
        val marked = owned!!.strings("seen").toSet()
        for (e in eps) {
            val n = e.optInt("episode"); val state = states["$season:$n"]; val file = files["$season:$n"]
            val st = state?.optString("status") ?: if (file != null) "have" else null
            val title = e.words("title") ?: file?.optString("name") ?: getString(R.string.title_episode, n)
            val seen = "$season:$n" in marked || file != null && "$season:$n" in file.strings("watched")
            val later = state?.optBoolean("later") == true
            val followed = state?.optBoolean("monitored") == true
            val why = if (seen) getString(R.string.ep_watched) else if (st == "wanted") state?.takeIf { later || it.text("last") != null }?.let(::whyText) else null
            val now = if (later) getString(R.string.ahead_later_short) else if (isTracked && st != null && file == null && !seen) statusText(st) else null
            val detail = listOfNotNull(e.words("released")?.let { SeriesCore.parseReleased(it) }?.let(::utcDay), now, why, file?.optString("quality")?.ifEmpty { null }).joinToString(" · ")
            val row = design.listRow(if (later) Icon.Clock else if (seen) Icon.Eye else statusIcon(st), "$n · $title", detail.ifEmpty { null }, Trailing.None) { episodeSheet(season, n, st, followed, seen, file) }
            if (known) row.end.addView(design.iconButton(Icon.Bookmark, getString(if (followed) R.string.ep_unfollow_n else R.string.ep_follow_n, n), tonal = followed, color = if (followed) null else p.outline) { followEpisode(season, n, !followed) })
            if (file != null) row.end.addView(design.iconButton(Icon.Play, getString(R.string.title_play_episode, n)) { play(file, "$name ${episodeCode(season, n)}") })
            list.item(row.view)
        }
        if (eps.isEmpty()) list.item(design.listRow(null, getString(R.string.title_no_episodes), null, Trailing.None).view)
    }

    // --- monitoring -------------------------------------------------------------------------------

    private fun body() = JSONObject().put("id", id)

    private fun monitorGroup(t: JSONObject, summary: String?): MobileUi.GroupLayout {
        val g = design.group(parts, getString(R.string.series_monitoring), summary)
        g.item(design.switchRow(Icon.Bookmark, getString(R.string.series_monitored), null, t.optBoolean("monitored")) { on -> post("$api/set", body().put("monitored", on)) }.row.view)
        return g
    }

    private fun monitorEnd(g: MobileUi.GroupLayout, t: JSONObject) {
        g.item(design.listRow(Icon.Tune, getString(R.string.series_quality), null, value = getString(if (t.optBoolean("own")) R.string.series_quality_own else R.string.series_quality_follow)) {
            startActivity(MediaSettingsActivity.titleIntent(this, type, id, name))
        }.view)
        g.item(design.listRow(Icon.Close, getString(R.string.series_stop), null, Trailing.None) {
            design.confirm(getString(R.string.series_stop_title, name), getString(R.string.series_stop_body), getString(R.string.series_stop), destructive = true) {
                mediaCall("POST", "$api/remove", body = body()) { r -> r.onSuccess { refresh() }.onFailure { design.snackbar(it.text()) } }
            }
        }.view)
    }

    private fun post(path: String, body: JSONObject) = mediaCall("POST", path, body = body) { r ->
        r.onSuccess { if (it.has("tracked")) { tracked = it; drawParts() } else refresh() }.onFailure { design.snackbar(it.text(), long = true) }
    }

    /** Marks a movie or an episode as watched or not, whether it is here or not. */
    private fun mark(season: Int?, episode: Int?, on: Boolean) = mediaCall("POST", "library/watched", body = part(season, episode).put("on", on).put("name", name)) { r ->
        r.onSuccess { refresh() }.onFailure { design.snackbar(it.text(), long = true); refresh() }
    }

    /** One episode followed or no longer; a show that is not followed at all is added with nothing else of it. */
    private fun followEpisode(season: Int, episode: Int, on: Boolean) {
        val one = body().put("season", season).put("episode", episode).put("on", on)
        if (isTracked) { post("series/monitor", one); return }
        design.snackbar(getString(R.string.title_looking))
        mediaCall("POST", "series/add", body = body().put("name", name).put("year", year).put("poster", poster).put("monitor", SeriesCore.Monitor.NONE.key)) { r ->
            r.onSuccess { post("series/monitor", one) }.onFailure { design.snackbar(it.text(), long = true) }
        }
    }

    private fun searchNow(season: Int?, episode: Int?) {
        // One movie or episode that is not here yet: searched for right now, so that a miss shows what there is.
        val files = owned?.objects("files").orEmpty()
        val single = if (!series) files.isEmpty() else season != null && episode != null && files.none { "$season:$episode" in it.strings("keys") }
        if (single) return best(season, episode, false, auto = true)
        val b = body()
        season?.let { b.put("season", it) }; episode?.let { b.put("episode", it) }
        mediaCall("POST", "$api/search", body = b) { r ->
            r.onSuccess {
                val n = it.optInt("queued")
                design.snackbar(if (n == 0) getString(R.string.series_nothing_missing) else if (MediaHost.instance == null) getString(R.string.series_server_off) else resources.getQuantityString(R.plurals.searching_for, n, n), long = true)
                ui.postDelayed({ refresh() }, 4000)
            }.onFailure { design.snackbar(it.text(), long = true) }
        }
    }

    private fun follow() = FollowUi(this, design).start(FollowUi.Title(type, id, name, year, poster), meta?.objects("videos")?.map { it.optInt("season") }?.distinct()) { o -> if (o != null) { tracked = o; drawParts() } else refresh() }

    // --- the library ------------------------------------------------------------------------------

    private fun play(file: JSONObject, title: String = name) =
        runCatching {
            val key = file.strings("keys").firstOrNull().orEmpty().ifEmpty { null }
            playing = part(key?.substringBefore(':')?.toIntOrNull(), key?.substringAfter(':')?.toIntOrNull())
            VideoProvider.play(this, File(file.getString("path")), title, PLAY)
            if (key != null) mediaCall("POST", "library/opened", body = playing!!) {}
        }.onFailure { design.snackbar(it.text(), long = true) }

    /** What was last opened in a player, for when it says where it stopped. */
    private var playing: JSONObject? = null

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION") super.onActivityResult(requestCode, resultCode, data)
        val what = playing.takeIf { requestCode == PLAY } ?: return
        val (at, of, end) = VideoProvider.stopped(data) ?: return
        if (AheadCore.finished(at, of, end)) what.put("on", true) else what.put("position", at).put("duration", of)
        mediaCall("POST", "library/watched", body = what) { refresh() }
    }

    private companion object { const val PLAY = 41 }

    private fun drawLibrary() {
        val o = owned!!; val files = o.objects("files")
        val first = files.firstOrNull()
        val subs = files.flatMap { it.strings("subs") }.distinct()
        val detail = listOfNotNull(sizeText(o.optLong("size")), if (series) resources.getQuantityString(R.plurals.file_count, files.size, files.size) else first?.optString("quality")?.ifEmpty { null },
            subs.takeIf { it.isNotEmpty() }?.let { getString(R.string.title_subs, it.joinToString(", ")) }).joinToString(" · ")
        val g = design.group(parts, getString(R.string.title_in_library), detail)
        g.item(design.listRow(Icon.Globe, getString(R.string.title_find_subs), null, Trailing.None) { subtitles(null, null) }.view)
        g.item(design.listRow(Icon.Edit, getString(R.string.title_fix), o.optString("folder")) { fixMatch() }.view)
        if (o.optBoolean("elsewhere")) g.item(design.listRow(Icon.Copy, getString(R.string.move_title), getString(R.string.move_one_body), Trailing.None) {
            MoveUi(this, design) { refresh() }.show(type to o.optString("id"))
        }.view)
        g.item(design.listRow(Icon.Trash, getString(R.string.title_delete), null, Trailing.None) { delete(null, null) }.view)
    }

    private fun subtitles(season: Int?, episode: Int?) {
        design.snackbar(getString(R.string.title_subs_looking))
        mediaCall("POST", "library/subtitles", body = part(season, episode)) { r ->
            r.onSuccess {
                val lacking = it.optInt("lacking")
                design.snackbar(if (lacking == 0) getString(R.string.title_subs_done) else getString(R.string.title_subs_missing, lacking, it.optInt("videos")), long = true); refresh()
            }.onFailure { design.snackbar(it.text(), long = true) }
        }
    }

    /** The library's own id: a folder without an IMDb id has one of its own. */
    private fun part(season: Int?, episode: Int?) = JSONObject().put("type", type).put("id", owned?.optString("id")?.ifEmpty { null } ?: id).apply {
        season?.let { put("season", it) }; episode?.let { put("episode", it) }
    }

    private fun delete(season: Int?, episode: Int?) {
        val what = when { season == null -> name; episode == null -> "$name · ${seasonName(season)}"; else -> "$name ${episodeCode(season, episode)}" }
        design.confirm(getString(R.string.title_delete_ask, what), getString(if (isTracked) R.string.title_delete_body_monitored else R.string.title_delete_body), getString(R.string.title_delete), destructive = true) {
            mediaCall("POST", "library/delete", body = part(season, episode)) { r ->
                r.onSuccess { design.snackbar(getString(R.string.title_deleted, sizeText(it.optLong("freed")))); if (!known && season == null) finish() else refresh() }.onFailure { design.snackbar(it.text(), long = true); refresh() }
            }
        }
    }

    private fun fixMatch() = design.pickTitle(type, name) { m ->
        design.confirm(getString(R.string.title_fix_ask, m.name + m.year?.let { " ($it)" }.orEmpty()), getString(R.string.title_fix_body), getString(R.string.title_fix_do)) {
            val to = JSONObject().put("type", type).put("name", m.name).put("year", m.year ?: 0).put("imdb", m.id)
            mediaCall("POST", "library/rematch", body = part(null, null).put("to", to)) { r ->
                r.onSuccess { finish(); openTitle(type, m.id, m.name, m.year ?: 0, m.poster.orEmpty()) }.onFailure { design.snackbar(it.text(), long = true) }
            }
        }
    }

    // --- downloading by hand ------------------------------------------------------------------------

    /** What to do with one episode: play it, download it now, or let the tracker handle it. */
    private fun episodeSheet(season: Int, episode: Int, st: String?, monitored: Boolean, seen: Boolean, file: JSONObject?) {
        val options = mutableListOf<Pair<String, String?>>(); val actions = mutableListOf<() -> Unit>()
        fun add(label: Int, detail: Int? = null, action: () -> Unit) { options += getString(label) to detail?.let(::getString); actions += action }
        if (file != null) add(R.string.title_play) { play(file, "$name ${episodeCode(season, episode)}") }
        if (known || file != null) add(if (seen) R.string.ep_unwatch else R.string.ep_watch) { mark(season, episode, !seen) }
        if (file == null && tracked?.optJSONObject("ahead") != null && st == "wanted") add(R.string.ahead_from, R.string.ahead_from_body) { post("series/ahead", body().put("season", season).put("episode", episode)) }
        if (known) {
            if (isTracked && (st == "wanted" || st == "unmonitored" || st == "upgradable")) add(R.string.series_ep_search) { searchNow(season, episode) }
            if (file == null) add(R.string.title_download_best, R.string.title_best_body) { best(season, episode, false) }
            add(R.string.title_choose_stream) { pick(season, episode, false) }
        }
        if (known) add(if (monitored) R.string.series_ep_unmonitor else R.string.series_ep_monitor) { followEpisode(season, episode, !monitored) }
        if (file != null) { add(R.string.title_find_subs) { subtitles(season, episode) }; add(R.string.title_delete) { delete(season, episode) } }
        if (options.isNotEmpty()) design.choose(getString(R.string.title_episode_for, season, episode), options, -1, file?.let { "${it.optString("name")} · ${sizeText(it.optLong("size"))}" }) { i -> actions[i]() }
    }

    private fun choice(season: Int, episode: Int?, pack: Boolean) =
        design.choose(getString(R.string.title_season_pack_for, season), listOf(getString(R.string.title_download_best) to getString(R.string.title_best_body), getString(R.string.title_choose_stream) to null, getString(R.string.ahead_title) to getString(R.string.ahead_how)), -1) { i ->
            when (i) { 0 -> best(season, episode, pack); 1 -> pick(season, episode, pack); else -> few(season) }
        }

    /** Only the next episodes of [season], another for each one watched. */
    private fun few(season: Int) {
        design.snackbar(getString(R.string.title_looking), long = true)
        mediaCall("POST", "series/ahead", body = request(season, null, true)) { r -> r.onSuccess { design.snackbar(getString(R.string.ahead_started), long = true); refresh() }.onFailure { design.snackbar(it.text(), long = true) } }
    }

    /** A whole season that is a burden for this phone: how large, how long, and the lighter way. */
    private fun askLarge(season: Int, o: JSONObject, yes: () -> Unit) {
        val s = design.sheet(getString(R.string.large_title), aheadWhy(AheadCore.Why.of(o.optString("why")), o.optLong("bytes"), o.optLong("seconds", -1)))
        val g = design.group(s.body)
        g.item(design.listRow(Icon.Storage, getString(R.string.large_size), null, Trailing.None, value = sizeLabel(o.optLong("bytes"))).view)
        g.item(design.listRow(Icon.Folder, getString(R.string.large_free), null, Trailing.None, value = sizeLabel(o.optLong("free"))).view)
        leftText(o.optLong("seconds", -1))?.let { g.item(design.listRow(Icon.Clock, getString(R.string.large_time), null, Trailing.None, value = it).view) }
        g.item(design.listRow(Icon.Layers, getString(R.string.ahead_title), getString(R.string.ahead_how)) { s.close(); few(season) }.view)
        s.actions(getString(R.string.large_yes)) { yes(); true }
        s.show()
    }

    private fun request(season: Int?, episode: Int?, pack: Boolean) = JSONObject().put("type", type).put("id", id).put("name", name)
        .put("year", year).put("poster", poster).put("pack", pack).apply {
            if (season != null) put("season", season)
            if (episode != null) put("episode", episode)
        }

    private fun added(release: String) {
        design.snackbar(getString(R.string.title_added, release), getString(R.string.nav_downloads)) { openTab(Tab.DOWNLOADS) }
        refresh()
    }

    /** Takes the best release the settings and the profile allow; [auto]: as the tracker would. */
    private fun best(season: Int?, episode: Int?, pack: Boolean, auto: Boolean = false, whole: Boolean = false) {
        design.snackbar(getString(R.string.title_looking), long = true)
        mediaCall("POST", "discover/quick", body = request(season, episode, pack).put("auto", auto).put("whole", whole)) { r ->
            r.onSuccess {
                when {
                    it.optBoolean("near") -> pick(season, episode, pack, near = true)
                    it.optBoolean("large") -> askLarge(season!!, it) { best(season, episode, pack, auto, whole = true) }
                    it.optBoolean("apart") -> { design.snackbar(getString(if (it.optBoolean("few")) R.string.ahead_started else R.string.ahead_started_each), long = true); refresh() }
                    else -> added(it.optString("release"))
                }
            }.onFailure { design.snackbar(it.text(), getString(R.string.title_choose_stream), long = true) { pick(season, episode, pack) } }
        }
    }

    /** The releases there are; [near]: nothing was as asked, so the closest come first. */
    private fun pick(season: Int?, episode: Int?, pack: Boolean, near: Boolean = false) {
        val s = design.sheet(getString(R.string.title_streams))
        s.body.addView(design.loading(getString(R.string.title_looking)))
        s.done(); s.show()
        val q = mutableMapOf("type" to type, "id" to id)
        season?.let { q["season"] = it.toString() }
        episode?.let { q["episode"] = it.toString() }
        if (pack) q["packs"] = "1"
        q["all"] = "1"
        if (near) q["near"] = "1"
        mediaCall("GET", "discover/streams", q) { r ->
            s.body.removeAllViews()
            r.onFailure { s.body.addView(design.text(it.text(), TypeStyle.BodyMedium, p.error)) }
            r.onSuccess { o ->
                if (near && o.objects("streams").isNotEmpty()) {
                    val name = o.optString("profile")
                    s.body.addView(design.banner(Tone.Warning, Icon.Info, if (name.isEmpty()) getString(R.string.near_plain) else getString(R.string.near_title, name), getString(R.string.near_body)).view, design.lp(bottom = Space.MD))
                }
                drawStreams(s, o) { st ->
                s.close()
                fun take(whole: Boolean) {
                    mediaCall("POST", "discover/download", body = request(season, episode, pack).put("stream", st).put("whole", whole).put("count", meta?.objects("videos")?.count { it.optInt("season") == season } ?: 0)) { res ->
                        res.onSuccess { if (it.optBoolean("large")) askLarge(season!!, it) { take(true) } else added(it.optString("release")) }.onFailure { e -> design.snackbar(e.text(), long = true) }
                    }
                }
                take(false)
            } }
        }
    }

    private fun drawStreams(s: MobileUi.Sheet, o: JSONObject, take: (JSONObject) -> Unit) {
        val streams = o.objects("streams"); val failed = o.strings("failed")
        if (streams.isEmpty()) {
            val all = failed.isNotEmpty() && failed.size == o.optInt("addons")
            s.body.addView(design.text(getString(if (o.optInt("addons") == 0) R.string.title_no_addons else if (all) R.string.err_addons_offline else R.string.title_no_streams), TypeStyle.BodyMedium, p.onSurfaceVariant))
            if (all || failed.isEmpty()) return
        } else s.body.addView(design.text(getString(R.string.title_streams_from, streams.size, o.optInt("addons") - failed.size), TypeStyle.BodyMedium, p.onSurfaceVariant), design.lp(bottom = Space.SM))
        o.optInt("fakes").let { n -> if (n > 0) s.body.addView(design.text(resources.getQuantityString(R.plurals.title_fakes, n, n), TypeStyle.BodySmall, p.onSurfaceVariant), design.lp(bottom = Space.SM)) }
        if (failed.isNotEmpty()) s.body.addView(design.text(getString(R.string.title_streams_failed, failed.joinToString(", ")), TypeStyle.BodySmall, p.error), design.lp(bottom = Space.SM))
        val bestAt = o.optInt("best", -1)
        fun row(i: Int): View {
            val st = streams[i]; val ok = st.optBoolean("downloadable")
            val title = st.optString("quality").ifEmpty { st.optString("name").lineSequence().first() }
            val why = st.text("why")?.let(::refusalText)
            val detail = listOfNotNull(why, st.optLong("size", 0).takeIf { it > 0 }?.let(::sizeText), if (st.isNull("seeders")) null else getString(R.string.title_seeders, st.optInt("seeders")), st.optString("addon").ifEmpty { null },
                if (i == bestAt) getString(R.string.title_best) else null, if (!ok) getString(R.string.title_not_downloadable) else null).joinToString(" · ")
            return design.listRow(if (i == bestAt) Icon.Star else null, title, detail + "\n" + st.optString("release"), Trailing.None) {
                if (ok) take(st) else design.snackbar(getString(R.string.title_not_downloadable_body), long = true)
            }.view
        }
        if (streams.isEmpty()) return
        ReleaseFilters(design, streams, s.body) { box, shown, ordered ->
            // In the search's own order: first what the settings allow; the rest can still be picked by hand.
            val (fits, others) = if (ordered) shown to emptyList() else shown.partition { streams[it].optBoolean("fits") }
            if (fits.isNotEmpty()) design.group(box).let { g -> fits.forEach { g.item(row(it)) } }
            if (others.isNotEmpty()) design.group(box, getString(R.string.title_streams_outside)).let { g -> others.forEach { g.item(row(it)) } }
        }
    }
}
