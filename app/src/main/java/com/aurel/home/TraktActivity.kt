package com.aurel.home

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.text.format.DateUtils
import android.widget.LinearLayout
import org.json.JSONObject

/** Trakt in three parts: the account, the watched history, and the lists whose titles are monitored here. */
class TraktActivity : MobileActivity() {
    private lateinit var cfg: Config
    private lateinit var body: LinearLayout
    private var tab = 0
    private val lists get() = MediaHost.engine(this).traktLists

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        cfg = Config(this)
        tab = savedInstanceState?.getInt("tab") ?: 0
        val page = design.page(null, getString(R.string.trakt_title), back = true)
        page.addView(design.segmented(listOf(R.string.trakt_account, R.string.trakt_history, R.string.trakt_lists).map(::getString), tab) { tab = it; draw() }.view)
        body = design.column()
        page.addView(body)
        if (savedInstanceState == null) design.enter(page)
        draw()
    }

    override fun onSaveInstanceState(outState: Bundle) { super.onSaveInstanceState(outState); outState.putInt("tab", tab) }

    override fun onResume() {
        super.onResume()
        if (::body.isInitialized) draw()
    }

    private fun draw() {
        body.removeAllViews()
        val trakt = Trakt(cfg)
        when (tab) { 0 -> account(trakt); 1 -> history(trakt); else -> listsPage(trakt) }
    }

    // --- account --------------------------------------------------------------------------------------

    private fun account(trakt: Trakt) {
        body.addView(design.text(getString(R.string.trakt_intro), TypeStyle.BodyMedium, design.p.onSurfaceVariant), design.lp(top = Space.MD))
        val account = design.group(body, getString(R.string.trakt_account))
        account.item(design.listRow(Icon.Globe, getString(R.string.trakt_new_app), null, Trailing.External) {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(TraktCore.NEW_APP_PAGE)))
        }.view)
        for (uri in listOf(TraktCore.REDIRECT, TraktCore.REDIRECT_OOB))
            account.item(design.listRow(Icon.Link, getString(R.string.trakt_redirect), getString(R.string.trakt_redirect_body), Trailing.None, value = uri) {
                design.copy(getString(R.string.trakt_redirect), uri)
            }.view)
        account.item(design.listRow(Icon.Key, getString(R.string.trakt_client_id), getString(R.string.trakt_client_id_body),
            value = cfg.traktClientId.ifEmpty { getString(R.string.trakt_not_set) }) { editClientId() }.view)

        if (trakt.connected) {
            body.addView(design.banner(Tone.Success, Icon.Check, getString(R.string.trakt_connected, cfg.traktUser.ifEmpty { "Trakt" })).view, design.lp(top = Space.LG))
            body.addView(design.button(getString(R.string.trakt_disconnect), ButtonKind.Outlined, Icon.Close) {
                design.confirm(getString(R.string.trakt_disconnect), getString(R.string.trakt_disconnect_body), getString(R.string.trakt_disconnect), destructive = true) {
                    trakt.disconnect(); draw()
                }
            }, design.lp(top = Space.LG))
        } else if (trakt.hasClientId) {
            body.addView(design.button(getString(R.string.trakt_connect), ButtonKind.Filled, Icon.Link, large = true) { connect(trakt) }, design.lp(top = Space.LG))
            body.addView(design.button(getString(R.string.trakt_paste), ButtonKind.Text, Icon.Paste) { paste(trakt) }, design.lp(top = Space.SM))
        }

        val discover = design.group(body, getString(R.string.trakt_discover))
        discover.item(design.switchRow(Icon.Sparkle, getString(R.string.trakt_shelves), getString(R.string.trakt_shelves_body), cfg.traktShelves) { cfg.traktShelves = it }.view)
    }

    private fun editClientId() {
        val s = design.sheet(getString(R.string.trakt_client_id), getString(R.string.trakt_client_id_sheet))
        val field = design.field(s.body, getString(R.string.trakt_client_id), cfg.traktClientId, mono = true)
        s.actions(getString(R.string.common_save)) {
            val v = field.value.trim()
            if (v != cfg.traktClientId) { Trakt(cfg).disconnect(); cfg.traktClientId = v }
            draw(); true
        }
        s.show()
    }

    private fun connect(trakt: Trakt) {
        try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(trakt.authorizeUrl(TraktCore.REDIRECT)))) }
        catch (e: Exception) { design.snackbar(e.text(), long = true) }
    }

    /** For a phone whose browser cannot hand the address back: Trakt shows a code on its page. */
    private fun paste(trakt: Trakt) {
        val url = try { trakt.authorizeUrl(TraktCore.REDIRECT_OOB) } catch (e: Exception) { return design.snackbar(e.text(), long = true) }
        runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
        val s = design.sheet(getString(R.string.trakt_paste), getString(R.string.trakt_paste_body))
        val field = design.field(s.body, getString(R.string.trakt_code), "", mono = true)
        s.actions(getString(R.string.trakt_connect)) {
            val code = field.value
            background({ trakt.finishFromPaste(code) }) { r ->
                val err = r.getOrNull()
                if (r.isSuccess && err == null) { design.snackbar(getString(R.string.trakt_connected_short)); draw() } else design.snackbar(err ?: r.exceptionOrNull()?.text().orEmpty(), long = true)
            }
            true
        }
        s.show()
    }

    // --- watched history ------------------------------------------------------------------------------

    private fun ago(at: Long) = DateUtils.getRelativeTimeSpanString(at, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS).toString()

    private fun history(trakt: Trakt) {
        val status = when {
            !trakt.connected -> getString(R.string.trakt_connect_first)
            cfg.traktSyncAt == 0L -> getString(R.string.trakt_not_synced)
            else -> ago(cfg.traktSyncAt) + " · " + cfg.traktSyncResult
        }
        body.addView(design.text(status, TypeStyle.BodyMedium, design.p.onSurfaceVariant), design.lp(top = Space.LG))
        if (trakt.connected) body.addView(design.button(getString(R.string.trakt_sync_now), ButtonKind.Tonal, Icon.Refresh) {
            design.snackbar(getString(R.string.trakt_syncing))
            background({ MediaHost.engine(this).traktSync.run(force = true) }) { r -> design.snackbar(r.getOrNull() ?: r.exceptionOrNull()?.text().orEmpty(), long = true); draw() }
        }, design.lp(top = Space.SM))

        val share = design.group(body, getString(R.string.trakt_shared))
        share.item(design.switchRow(Icon.Share, getString(R.string.trakt_push), getString(R.string.trakt_push_body), cfg.traktPush) { cfg.traktPush = it }.view)
        share.item(design.switchRow(Icon.Download, getString(R.string.trakt_pull), getString(R.string.trakt_pull_body), cfg.traktPull) { cfg.traktPull = it }.view)
        share.item(design.switchRow(Icon.Eye, getString(R.string.trakt_scrobble), getString(R.string.trakt_scrobble_body), cfg.traktScrobble) { cfg.traktScrobble = it }.view)
        share.item(design.switchRow(Icon.Phone, getString(R.string.trakt_external), getString(R.string.trakt_external_body), cfg.traktExternal) { cfg.traktExternal = it; draw() }.view)
        if (cfg.traktExternal) share.item(design.listRow(Icon.Bell, getString(R.string.trakt_access), getString(R.string.trakt_access_body), Trailing.External,
            value = getString(if (Scrobbler.hasAccess(this)) R.string.trakt_access_on else R.string.trakt_access_off)) {
            runCatching { startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
        }.view)

        val watched = design.group(body, getString(R.string.trakt_watched_when))
        val values = (50..100 step 5).toList()
        watched.item(design.listRow(Icon.Check, getString(R.string.trakt_watched_pct), getString(R.string.trakt_watched_pct_body), value = "${cfg.watchedPct}%") {
            design.choose(getString(R.string.trakt_watched_pct), values.map { "$it%" to null }, values.indexOf(cfg.watchedPct)) { cfg.watchedPct = values[it]; draw() }
        }.view)
    }

    // --- lists ----------------------------------------------------------------------------------------

    private fun listsPage(trakt: Trakt) {
        body.addView(design.text(getString(R.string.trakt_lists_intro), TypeStyle.BodyMedium, design.p.onSurfaceVariant), design.lp(top = Space.MD))
        if (!trakt.connected) {
            body.addView(design.banner(Tone.Neutral, Icon.Info, getString(R.string.trakt_connect_first)).view, design.lp(top = Space.LG))
            return
        }
        lists.migrate()
        val all = lists.all()
        if (all.isNotEmpty()) {
            val g = design.group(body, getString(R.string.trakt_lists))
            for (l in all) {
                val off = if (l.optBoolean("enabled", true)) "" else getString(R.string.trakt_off) + " · "
                val result = l.optJSONObject("state")?.let { s -> s.optString("result").takeIf { it.isNotEmpty() }?.let { " · ${ago(s.optLong("at"))}: $it" } }.orEmpty()
                g.item(design.listRow(Icon.Layers, l.optString("name"), off + sourceName(l.optString("source")) + result) { listMenu(l) }.view)
            }
        }
        body.addView(design.button(getString(R.string.trakt_list_add), ButtonKind.Filled, Icon.Plus) { edit(TraktListsCore.newList(), true) }, design.lp(top = Space.LG))
        body.addView(design.button(getString(R.string.trakt_list_download), ButtonKind.Tonal, Icon.Download) {
            background({ lists.makeDownloadList() }) { r ->
                r.onSuccess { design.snackbar(getString(if (it) R.string.trakt_list_ready else R.string.trakt_list_exists), long = true); draw() }
                r.onFailure { design.snackbar(it.text(), long = true) }
            }
        }, design.lp(top = Space.SM))
        body.addView(design.text(getString(R.string.trakt_list_download_body), TypeStyle.BodySmall, design.p.onSurfaceVariant), design.lp(top = Space.XS))
    }

    private fun listMenu(l: JSONObject) {
        val id = l.optString("id")
        val options = listOf(R.string.trakt_list_run, R.string.trakt_list_preview_action, R.string.trakt_list_edit, R.string.trakt_list_log)
        design.choose(l.optString("name"), options.map { getString(it) to null }, -1) { i ->
            when (i) {
                0 -> run(id, false)
                1 -> run(id, true)
                2 -> edit(JSONObject(l.toString()), false)
                else -> report(l.optString("name"), l.optJSONObject("state")?.optJSONArray("log")?.let { a -> (0 until a.length()).map { a.optString(it) } }.orEmpty())
            }
        }
    }

    private fun run(id: String, preview: Boolean) {
        design.snackbar(getString(R.string.trakt_syncing))
        background({ lists.run(id, preview) }) { r ->
            r.onSuccess { report(getString(if (preview) R.string.trakt_list_preview_action else R.string.trakt_list_run), it); draw() }
            r.onFailure { design.snackbar(it.text(), long = true) }
        }
    }

    private fun report(title: String, lines: List<String>) {
        val s = design.sheet(title)
        s.body.addView(design.text(lines.joinToString("\n").ifEmpty { getString(R.string.trakt_list_log_empty) }, TypeStyle.BodyMedium), design.lp(top = Space.SM))
        s.done()
        s.show()
    }

    private fun sourceName(source: String) = resources.getStringArray(R.array.trakt_sources).getOrElse(TraktListsCore.SOURCES.indexOf(source)) { source }

    /** The editor of one list. Rows change [w]; the typed fields are read when it is saved. */
    private fun edit(w: JSONObject, isNew: Boolean) {
        val s = design.sheet(getString(if (isNew) R.string.trakt_list_add else R.string.trakt_list_edit))
        val rows = design.column()
        val typed = ArrayList<() -> Unit>()
        fun keepTyped() = typed.forEach { it() }

        fun form() {
            rows.removeAllViews(); typed.clear()
            fun field(label: Int, key: String, number: Boolean = false) {
                val now = if (number) w.optInt(key).takeIf { it > 0 }?.toString().orEmpty() else w.optString(key)
                val f = design.field(rows, getString(label), now, numeric = number)
                typed += { w.put(key, if (number) f.value.trim().toIntOrNull() ?: 0 else f.value.trim()) }
            }
            fun toggle(label: Int, key: String) =
                rows.addView(design.switchRow(null, getString(label), null, w.optBoolean(key, true)) { w.put(key, it) }.view)
            fun choice(label: Int, values: List<Any>, names: List<String>, key: String) {
                val at = values.indexOfFirst { it.toString() == w.opt(key)?.toString().orEmpty() }.coerceAtLeast(0)
                rows.addView(design.listRow(null, getString(label), value = names[at]) {
                    design.choose(getString(label), names.map { it to null }, at) { keepTyped(); w.put(key, values[it]); form() }
                }.view)
            }
            fun names(array: Int) = resources.getStringArray(array).toList()

            field(R.string.trakt_list_name, "name")
            toggle(R.string.trakt_list_on, "enabled")
            choice(R.string.trakt_list_source, TraktListsCore.SOURCES, names(R.array.trakt_sources), "source")
            val source = w.optString("source")
            when (source) {
                "personal", "liked" -> rows.addView(design.listRow(null, getString(R.string.trakt_list_choose), value = w.optString("list_name").ifEmpty { getString(R.string.trakt_not_set) }) {
                    chooseList(source == "liked", w) { keepTyped(); form() }
                }.view)
                "url" -> field(R.string.trakt_list_address, "list_url")
                "watched" -> choice(R.string.trakt_list_period, TraktListsCore.PERIODS, names(R.array.trakt_periods), "period")
            }
            if (source !in listOf("watchlist", "personal", "liked", "url")) field(R.string.trakt_list_limit, "limit", true)
            choice(R.string.trakt_list_kind, TraktListsCore.KINDS, names(R.array.trakt_kinds), "kind")

            rows.addView(design.text(getString(R.string.trakt_list_filters), TypeStyle.TitleMedium), design.lp(top = Space.LG))
            field(R.string.trakt_list_from, "year_from", true)
            field(R.string.trakt_list_to, "year_to", true)
            field(R.string.trakt_list_rating, "min_rating", true)
            field(R.string.trakt_list_genres, "genres_in")
            field(R.string.trakt_list_genres_out, "genres_out")
            field(R.string.trakt_list_languages, "languages")
            toggle(R.string.trakt_list_skip_watched, "skip_watched")

            rows.addView(design.text(getString(R.string.trakt_list_adding), TypeStyle.TitleMedium), design.lp(top = Space.LG))
            toggle(R.string.trakt_list_monitored, "monitored")
            choice(R.string.trakt_list_episodes, SeriesCore.Monitor.entries.map { it.key }, names(R.array.trakt_monitor), "monitor")
            val profiles = cfg.profiles
            choice(R.string.trakt_list_profile, listOf("") + profiles.map { it.id }, listOf(getString(R.string.trakt_list_profile_default)) + profiles.map { it.name }, "profile")
            choice(R.string.trakt_list_interval, TraktListsCore.INTERVALS, names(R.array.trakt_intervals), "interval")
            choice(R.string.trakt_list_removed, TraktListsCore.ON_REMOVE, names(R.array.trakt_on_remove), "on_remove")
            if (w.optJSONObject("state") == null) choice(R.string.trakt_list_first, TraktListsCore.FIRST_RUN, names(R.array.trakt_first_run), "first_run")
        }
        form()
        s.body.addView(rows)
        if (!isNew) s.body.addView(design.button(getString(R.string.trakt_list_delete), ButtonKind.DangerText, Icon.Trash) {
            lists.delete(w.optString("id")); s.close(); draw()
        }, design.lp(top = Space.LG))
        s.actions(getString(R.string.common_save)) { keepTyped(); lists.save(w); draw(); true }
        s.show()
    }

    private fun chooseList(liked: Boolean, w: JSONObject, done: () -> Unit) {
        // (name, owner, slug)
        background({ if (liked) lists.liked() else lists.mine().map { Triple(it.first, "me", it.second) } }) { r ->
            r.onFailure { design.snackbar(it.text(), long = true) }
            r.onSuccess { found ->
                if (found.isEmpty()) return@onSuccess design.snackbar(getString(R.string.trakt_list_none))
                design.choose(getString(R.string.trakt_list_choose), found.map { it.first to if (liked) "@${it.second}" else null }, -1) { i ->
                    val (name, owner, slug) = found[i]
                    w.put("list_name", name).put("list_user", owner).put("list_slug", slug)
                    done()
                }
            }
        }
    }
}

/** Receives aurelio://trakt?code=… after the user allowed the app on Trakt, finishes the sign-in and goes back to the Trakt screen. */
class TraktCallbackActivity : android.app.Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val uri = intent?.data
        val app = applicationContext
        Thread({
            val err = Trakt(Config(app)).finishFromRedirect(uri)
            runOnUiThread {
                android.widget.Toast.makeText(app, err ?: app.getString(R.string.trakt_connected_short), android.widget.Toast.LENGTH_LONG).show()
                startActivity(Intent(app, TraktActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP))
                finish()
            }
        }, "trakt-signin").start()
    }
}
