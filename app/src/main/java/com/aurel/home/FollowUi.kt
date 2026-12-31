package com.aurel.home

import org.json.JSONObject

/** Adding a title so that Aurel gets it on its own, the same way from every screen: a movie at once, a show after asking which episodes. */
class FollowUi(private val screen: MobileActivity, private val design: MobileUi) {
    class Title(val type: String, val id: String, val name: String, val year: Int, val poster: String) {
        val series get() = type == "series"
        internal val api get() = if (series) "series" else "movies"
    }

    /** [done] gets the tracker's answer, and null when it is undone. [seasons] of a show, when they are known already. */
    fun start(t: Title, seasons: List<Int>? = null, done: (JSONObject?) -> Unit) {
        if (!t.series) return add(t, "all", null, done)
        val s = design.sheet(screen.getString(R.string.series_monitor_title, t.name), screen.getString(R.string.series_monitor_ask))
        fun row(icon: Icon, title: Int, body: Int, trailing: Trailing = Trailing.None, go: () -> Unit) =
            s.body.addView(design.listRow(icon, screen.getString(title), screen.getString(body), trailing) { s.close(); go() }.view)
        row(Icon.Layers, R.string.series_mode_all, R.string.series_mode_all_body) { add(t, "all", null, done) }
        row(Icon.Clock, R.string.series_mode_future, R.string.series_mode_future_body) { add(t, "future", null, done) }
        row(Icon.Star, R.string.series_mode_last, R.string.series_mode_last_body) { add(t, "last", null, done) }
        row(Icon.Calendar, R.string.add_seasons, R.string.add_seasons_body, Trailing.Chevron) { seasons(t, seasons, done) }
        row(Icon.Tune, R.string.add_more, R.string.add_more_body, Trailing.Chevron) { design.chooseMonitor(screen.getString(R.string.series_monitor_title, t.name)) { add(t, it, null, done) } }
        s.show()
    }

    private fun seasons(t: Title, known: List<Int>?, done: (JSONObject?) -> Unit) {
        val s = design.sheet(screen.getString(R.string.add_seasons), t.name)
        val picked = sortedSetOf<Int>()
        val grid = design.column(); s.body.addView(grid)
        val ok = design.button(screen.getString(R.string.add_follow), ButtonKind.Filled, Icon.Plus, large = true) { s.close(); add(t, null, picked.toList(), done) }
        fun draw(all: List<Int>) {
            grid.removeAllViews()
            for (line in all.chunked(5)) {
                val row = design.row()
                line.forEachIndexed { i, n -> row.addView(design.chip(String.format(java.util.Locale.ROOT, "%d", n), on = n in picked) { if (!picked.remove(n)) picked += n; draw(all) }.apply {
                    gravity = android.view.Gravity.CENTER; contentDescription = screen.getString(R.string.title_season, n)
                }, design.lp(0, -2, 1f, start = if (i > 0) Space.SM else 0)) }
                // The last line's chips are as wide as the others.
                repeat(5 - line.size) { row.addView(android.view.View(screen), design.lp(0, 1, 1f, start = Space.SM)) }
                grid.addView(row, design.lp(top = Space.SM))
            }
            ok.isEnabled = picked.isNotEmpty()
        }
        fun ready(all: List<Int>) {
            if (all.isEmpty()) { grid.removeAllViews(); grid.addView(design.text(screen.getString(R.string.title_no_episodes), TypeStyle.BodyMedium, design.p.onSurfaceVariant)); return }
            picked += all.last(); draw(all); s.body.addView(ok, design.lp(top = Space.XL))
        }
        s.show()
        if (known != null) return ready(known.filter { it > 0 }.sorted())
        grid.addView(design.loading(screen.getString(R.string.title_loading)))
        screen.mediaCall("GET", "discover/meta", mapOf("type" to t.type, "id" to t.id)) { r ->
            r.onFailure { grid.removeAllViews(); grid.addView(design.text(it.text(), TypeStyle.BodyMedium, design.p.error)) }
            r.onSuccess { o -> ready(o.objects("videos").map { it.optInt("season") }.filter { it > 0 }.distinct().sorted()) }
        }
    }

    private fun add(t: Title, mode: String?, seasons: List<Int>?, done: (JSONObject?) -> Unit) {
        val body = JSONObject().put("id", t.id).put("name", t.name).put("year", t.year).put("poster", t.poster)
        mode?.let { body.put("monitor", it) }; seasons?.let { body.put("seasons", org.json.JSONArray(it)) }
        screen.mediaCall("POST", t.api + "/add", body = body) { r ->
            r.onFailure { design.snackbar(it.text(), long = true) }
            r.onSuccess { o ->
                done(o)
                val home = o.optLong("home")
                val say = when {
                    MediaHost.instance == null -> screen.getString(R.string.series_server_off)
                    !t.series && !o.optBoolean("out", true) && home > 0 -> screen.getString(R.string.add_done_until, t.name, screen.whenText(home))
                    else -> screen.getString(R.string.series_now_monitoring, t.name)
                }
                design.snackbar(say, screen.getString(R.string.common_undo), long = true) {
                    screen.mediaCall("POST", t.api + "/remove", body = JSONObject().put("id", t.id)) { u -> u.onSuccess { done(null) }.onFailure { design.snackbar(it.text()) } }
                }
            }
        }
    }
}
