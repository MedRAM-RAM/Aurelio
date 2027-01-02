package com.aurel.home

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.view.View
import android.widget.LinearLayout
import org.json.JSONArray
import org.json.JSONObject

/** Movies and shows found anywhere on the phone: what waits for a yes, what nobody recognised, and what joined the library. */
class FoundActivity : MobileActivity() {
    private val p get() = design.p
    private val ui = Handler(Looper.getMainLooper())
    private lateinit var status: LinearLayout
    private lateinit var lists: LinearLayout
    private var signature = ""
    private var loading = false
    private val tick = object : Runnable { override fun run() { refresh() } }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val page = design.page(null, getString(R.string.found_title), back = true)
        design.topAction(Icon.Tune, getString(R.string.found_settings)) { startActivity(MediaSettingsActivity.intent(this, MediaSettingsActivity.FOUND)) }
        status = design.column(); lists = design.column()
        page.addView(status); page.addView(lists)
        lists.addView(design.loading(getString(R.string.title_loading)))
        if (savedInstanceState == null) design.enter(page)
    }

    override fun onResumeUnlocked() { signature = ""; refresh() }
    override fun onPause() { ui.removeCallbacks(tick); super.onPause() }
    override fun onDestroy() { ui.removeCallbacksAndMessages(null); super.onDestroy() }

    private fun scan() {
        if (!Storage.hasAccess(this)) return Storage.requestAccess(this)
        mediaCall("POST", "library/found/scan", body = JSONObject()) { r -> r.onSuccess { refresh() }.onFailure { design.snackbar(it.text(), long = true) } }
    }

    private fun refresh() {
        if (loading) return
        loading = true
        mediaCall("GET", "library/found") { r ->
            loading = false
            ui.removeCallbacks(tick)
            r.onFailure { lists.removeAllViews(); design.snackbar(it.text(), long = true) }
            r.onSuccess { o ->
                drawStatus(o)
                val sig = listOf("ask", "weak", "added", "ignored").joinToString { o.optJSONArray(it).toString() }
                if (sig != signature) { signature = sig; drawLists(o) }
                if (o.optBoolean("running")) ui.postDelayed(tick, 1000)
            }
        }
    }

    /** The look through the phone: how far it is, or when it was and the way to start one. */
    private fun drawStatus(o: JSONObject) {
        status.removeAllViews()
        if (!Storage.hasAccess(this)) {
            status.addView(design.banner(Tone.Warning, Icon.Folder, getString(R.string.steps_files), getString(R.string.found_access), getString(R.string.found_allow)) { Storage.requestAccess(this) }.view, design.lp(top = Space.SM))
            return
        }
        if (o.optBoolean("running")) {
            val names = o.optInt("toName"); val named = o.optInt("named")
            bar.fraction = if (names > 0) named / names.toFloat() else 0f
            status.addView(design.text(if (names > 0) getString(R.string.found_naming, named + 1, names) else getString(R.string.found_walking, o.optInt("seen")), TypeStyle.BodyMedium), design.lp(top = Space.MD, start = Space.SM, end = Space.SM))
            status.addView(bar, design.lp(top = Space.SM, start = Space.SM, end = Space.SM))
            o.text("folder")?.let { status.addView(design.text(it, TypeStyle.BodySmall, p.onSurfaceVariant).apply { setSingleLine(); ellipsize = TextUtils.TruncateAt.MIDDLE }, design.lp(top = Space.SM, start = Space.SM, end = Space.SM)) }
            return
        }
        val last = o.optLong("last")
        val row = design.row()
        row.addView(design.text(if (last == 0L) getString(R.string.found_never) else getString(R.string.found_last, timeText(last)), TypeStyle.BodyMedium, p.onSurfaceVariant), design.lp(0, -2, 1f, end = Space.SM))
        row.addView(design.button(getString(R.string.found_scan), ButtonKind.Tonal, Icon.Search, compact = true) { scan() })
        status.addView(row, design.lp(top = Space.SM, start = Space.SM))
        if (o.optInt("waiting") > 0) status.addView(design.banner(Tone.Warning, Icon.Cloud, getString(R.string.found_offline), getString(R.string.found_offline_body)).view, design.lp(top = Space.SM))
    }
    private val bar by lazy { FlowBar(this, p).apply { alive = true } }

    /** One of three: what waits for a yes, what nobody knew, what joined the library. The first that has something is shown. */
    private var part = -1

    private fun drawLists(o: JSONObject) {
        lists.removeAllViews()
        val parts = listOf("ask", "weak", "added").map(o::objects); val ignored = o.objects("ignored")
        if (parts.all { it.isEmpty() } && ignored.isEmpty()) {
            if (!o.optBoolean("running")) lists.addView(design.state(Icon.Phone, getString(R.string.found_none), getString(R.string.found_none_body)), design.lp(top = Space.LG))
            return
        }
        if (part < 0 || !touched && parts[part].isEmpty()) part = parts.indexOfFirst { it.isNotEmpty() }.coerceAtLeast(0)
        val page = design.column()
        fun show() {
            page.removeAllViews()
            when (part) { 0 -> drawAsk(page, parts[0]); 1 -> drawUnknown(page, parts[1], ignored); else -> drawAdded(page, parts[2]) }
        }
        lists.addView(design.segmented(listOf(R.string.found_tab_ask, R.string.found_tab_unknown, R.string.found_tab_added).mapIndexed { i, t -> getString(t) + if (parts[i].isEmpty()) "" else " " + ltr("${parts[i].size}") }, part) { part = it; touched = true; show() }.view, design.lp(top = Space.LG, bottom = Space.SM))
        lists.addView(page)
        show()
    }
    private var touched = false

    private fun nothing(page: LinearLayout, title: Int) = page.addView(design.text(getString(title), TypeStyle.BodyMedium, p.onSurfaceVariant).apply { gravity = android.view.Gravity.CENTER }, design.lp(top = Space.XXL, bottom = Space.XXL))

    private fun drawAsk(page: LinearLayout, ask: List<JSONObject>) {
        if (ask.isEmpty()) return nothing(page, R.string.found_ask_none)
        page.addView(design.text(getString(R.string.found_ask_title_body), TypeStyle.BodySmall, p.onSurfaceVariant), design.lp(top = Space.SM, start = Space.SM, end = Space.SM))
        val ready = ask.count { it.optBoolean("proposed") }
        if (ready > 1) page.addView(design.button(getString(R.string.found_yes_count, ready), ButtonKind.Filled, Icon.Check, large = true) {
            design.confirm(getString(R.string.found_yes_count, ready), getString(R.string.found_yes_body), getString(R.string.found_yes_all)) { send("confirm", emptyList()) }
        }, design.lp(top = Space.MD))
        val g = design.group(page)
        (g.layoutParams as LinearLayout.LayoutParams).topMargin = design.dp(Space.SM)
        for (e in ask.take(MOST)) g.item(askRow(e))
    }

    private fun drawUnknown(page: LinearLayout, unknown: List<JSONObject>, ignored: List<JSONObject>) {
        if (unknown.isEmpty()) nothing(page, R.string.found_unknown_none)
        else {
            page.addView(design.text(getString(R.string.found_weak_body), TypeStyle.BodySmall, p.onSurfaceVariant), design.lp(top = Space.SM, start = Space.SM, end = Space.SM))
            val g = design.group(page)
            for (e in unknown.take(MOST)) g.item(design.listRow(if (e.optString("type") == "movie") Icon.Video else Icon.Layers, called(e), e.optString("file") + "\n" + place(e), Trailing.None) { correct(e) }.view)
        }
        if (ignored.isNotEmpty()) design.group(page).apply { (layoutParams as LinearLayout.LayoutParams).topMargin = design.dp(Space.LG) }
            .item(design.listRow(Icon.Eye, resources.getQuantityString(R.plurals.found_ignored, ignored.size, ignored.size), getString(R.string.found_ignored_body)) { ignoredSheet(ignored) }.view)
    }

    private fun drawAdded(page: LinearLayout, added: List<JSONObject>) {
        if (added.isEmpty()) return nothing(page, R.string.found_added_none)
        page.addView(design.text(getString(R.string.found_added_body), TypeStyle.BodySmall, p.onSurfaceVariant), design.lp(top = Space.SM, start = Space.SM, end = Space.SM, bottom = Space.MD))
        design.posterGrid(page, added.map { e -> GridItem(e.optString("name"), e.text("parts")?.let(::ltr) ?: e.optInt("year").takeIf { it > 0 }?.toString(), e.text("poster"), more = { addedSheet(e) }) { addedSheet(e) } })
    }

    private fun called(e: JSONObject) = e.optString("name") + (e.optInt("year").takeIf { it > 0 }?.let { " " + ltr("($it)") } ?: "")

    /** Which episodes, where it lies and how much of it there is. */
    private fun place(e: JSONObject): String = listOfNotNull(
        e.text("parts")?.let(::ltr), e.optInt("files").takeIf { it > 1 }?.let { resources.getQuantityString(R.plurals.found_files, it, it) },
        ltr(sizeText(e.optLong("size")).replace(' ', '\u00A0')), e.optString("folder").substringAfterLast('/'),
    ).joinToString(" · ")

    /** One question: the poster and name of what it seems to be, the file it is about, and the answers. */
    private fun askRow(e: JSONObject): View = design.row().apply {
        gravity = android.view.Gravity.TOP
        setPadding(design.dp(Space.SM), design.dp(Space.MD), design.dp(Space.SM), design.dp(Space.MD))
        addView(design.poster(e.text("poster"), 76, 114), design.lp(design.dp(76), design.dp(114), end = Space.LG))
        val words = design.column()
        words.addView(design.text(called(e), TypeStyle.TitleMedium).apply { maxLines = 2; ellipsize = TextUtils.TruncateAt.END })
        words.addView(design.text(getString(if (e.optString("type") == "movie") R.string.discover_movie else R.string.discover_show) + " · " + place(e), TypeStyle.BodySmall, p.onSurfaceVariant), design.lp(top = 2))
        words.addView(design.text(e.optString("file"), TypeStyle.BodySmall, p.onSurfaceVariant).apply { textAlignment = View.TEXT_ALIGNMENT_VIEW_START; setSingleLine(); ellipsize = TextUtils.TruncateAt.MIDDLE }, design.lp(top = Space.XS))
        val does = design.row()
        if (e.optBoolean("proposed")) does.addView(design.button(getString(R.string.found_yes), ButtonKind.Tonal, Icon.Check, compact = true) { send("confirm", listOf(e)) }, design.lp(-2, -2, end = Space.XS))
        does.addView(design.button(getString(R.string.found_correct), if (e.optBoolean("proposed")) ButtonKind.Text else ButtonKind.Tonal, compact = true) { correct(e) })
        does.addView(View(this@FoundActivity), design.lp(0, 1, 1f))
        does.addView(design.iconButton(Icon.Close, getString(R.string.found_no_what, e.optString("name"))) { send("ignore", listOf(e)) })
        words.addView(does, design.lp(top = Space.XS))
        addView(words, design.lp(0, -2, 1f))
    }

    private fun send(what: String, which: List<JSONObject>): Unit = mediaCall("POST", "library/found/$what", body = JSONObject().put("groups", JSONArray(which.map { it.optString("group") }))) { r ->
        r.onSuccess {
            when (what) {
                "confirm" -> design.snackbar(resources.getQuantityString(R.plurals.notice_found, it.optInt("added"), it.optInt("added")))
                "ignore" -> design.snackbar(getString(R.string.found_gone), getString(R.string.lib_undo)) { send("restore", which) }
            }
            refresh()
        }.onFailure { design.snackbar(it.text(), long = true) }
    }

    /** What it is, out of a search for its name; or typed, when no list has it. */
    private fun correct(e: JSONObject) {
        // Many episodes keep the numbers in their names: only the show is asked for.
        val one = e.optInt("files") == 1
        val about = if (one) e.optString("folder").substringAfterLast('/') + "/" + e.optString("file") else place(e)
        design.pickTitle(e.optString("type"), e.optString("name"), about, kinds = true, more = listOf(
            getString(R.string.found_by_hand) to { byHand(e, about, one) }, getString(R.string.found_no) to { send("ignore", listOf(e)) })) { m ->
            val to = JSONObject().put("type", m.type).put("name", m.name).put("year", m.year ?: 0).put("imdb", m.id).put("season", e.optInt("season", -1)).put("episode", e.optInt("episode", -1))
            // An episode needs its number: the name of this file did not give one.
            if (m.type == "series" && e.isNull("episode")) byHand(to, about, one, e) else save(e, to)
        }
    }

    private fun byHand(guess: JSONObject, about: String, one: Boolean, of: JSONObject = guess) =
        design.identitySheet(getString(R.string.found_what), about, guess, getString(R.string.common_save), numbered = one) { save(of, it) }

    private fun save(e: JSONObject, to: JSONObject) = mediaCall("POST", "library/found/correct", body = JSONObject().put("groups", JSONArray().put(e.optString("group"))).put("to", to)) { r ->
        r.onSuccess { design.snackbar(resources.getQuantityString(R.plurals.notice_found, 1, 1)); refresh() }.onFailure { design.snackbar(it.text(), long = true) }
    }

    private fun addedSheet(e: JSONObject) {
        val s = design.sheet(called(e), place(e))
        val g = design.group(s.body)
        e.text("imdb")?.let { id -> g.item(design.listRow(Icon.Play, getString(R.string.found_show)) { s.close(); openTitle(e.optString("type"), id, e.optString("name"), e.optInt("year"), e.optString("poster")) }.view) }
        g.item(design.listRow(Icon.Edit, getString(R.string.title_fix)) { s.close(); correct(e) }.view)
        g.item(design.listRow(Icon.Close, getString(R.string.found_no), getString(R.string.found_no_body), Trailing.None) { s.close(); send("ignore", listOf(e)) }.view)
        s.done(); s.show()
    }

    private fun ignoredSheet(all: List<JSONObject>) {
        val s = design.sheet(getString(R.string.found_ignored_title), getString(R.string.found_ignored_sheet))
        val g = design.group(s.body)
        for (e in all.take(MOST)) g.item(design.listRow(Icon.Undo, e.optString("file"), place(e), Trailing.None) { s.close(); send("restore", listOf(e)) }.view)
        s.done(); s.show()
    }

    /** "Yes to all" on the notification. */
    class Yes : BroadcastReceiver() {
        override fun onReceive(ctx: Context, intent: Intent) {
            val app = ctx.applicationContext; val wait = goAsync()
            Thread {
                try { runCatching { MediaHost.engine(app).confirmFound(emptySet()) }; MediaNotices(app, Config(app)).confirmed(0) } finally { wait.finish() }
            }.start()
        }
    }

    private companion object { const val MOST = 100 }
}
