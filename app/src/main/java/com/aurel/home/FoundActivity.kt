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
        design.topAction(Icon.Tune, getString(R.string.found_settings)) { startActivity(MediaSettingsActivity.intent(this, MediaSettingsActivity.LIBRARY)) }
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

    private fun drawStatus(o: JSONObject) {
        status.removeAllViews()
        if (!Storage.hasAccess(this)) {
            status.addView(design.banner(Tone.Warning, Icon.Folder, getString(R.string.steps_files), getString(R.string.found_access), getString(R.string.found_allow)) { Storage.requestAccess(this) }.view, design.lp(top = Space.SM))
            return
        }
        if (o.optBoolean("running")) {
            val names = o.optInt("toName")
            status.addView(design.loading(if (names > 0) getString(R.string.found_naming, o.optInt("named") + 1, names) else getString(R.string.found_walking, o.optInt("seen"))), design.lp(top = Space.SM))
            return
        }
        val last = o.optLong("last")
        val g = design.group(status)
        g.item(design.listRow(Icon.Search, getString(R.string.found_scan), if (last == 0L) getString(R.string.found_never) else getString(R.string.found_last, timeText(last)), Trailing.None) { scan() }.view)
        g.item(design.listRow(Icon.Sparkle, getString(R.string.arrange_title), getString(R.string.arrange_body)) { ArrangeUi(this, design) { signature = ""; refresh() }.show() }.view)
        if (o.optInt("waiting") > 0) status.addView(design.banner(Tone.Warning, Icon.Cloud, getString(R.string.found_offline), getString(R.string.found_offline_body)).view, design.lp(top = Space.SM))
    }

    private fun drawLists(o: JSONObject) {
        lists.removeAllViews()
        val ask = o.objects("ask"); val weak = o.objects("weak"); val added = o.objects("added"); val ignored = o.objects("ignored")
        if (ask.isNotEmpty()) {
            val g = design.group(lists, getString(R.string.found_ask_title), getString(R.string.found_ask_title_body))
            val ready = ask.count { it.optBoolean("proposed") }
            for (e in ask.take(MOST)) g.item(askRow(e))
            if (ready > 1) lists.addView(design.button(getString(R.string.found_yes_count, ready), ButtonKind.Filled, Icon.Check, large = true) {
                design.confirm(getString(R.string.found_yes_count, ready), getString(R.string.found_yes_body), getString(R.string.found_yes_all)) { send("confirm", emptyList()) }
            }, design.lp(top = Space.MD))
        }
        if (weak.isNotEmpty()) {
            val g = design.group(lists, getString(R.string.found_weak), getString(R.string.found_weak_body))
            for (e in weak.take(MOST)) g.item(design.listRow(Icon.Info, e.optString("file"), place(e), Trailing.None) { correct(e) }.view)
        }
        if (added.isNotEmpty()) {
            val g = design.group(lists, getString(R.string.found_added), getString(R.string.found_added_body))
            for (e in added.take(MOST)) g.item(design.listRow(if (e.optString("type") == "movie") Icon.Video else Icon.Layers, called(e), place(e), Trailing.None) { addedSheet(e) }.view)
        }
        if (ignored.isNotEmpty()) design.group(lists).apply { (layoutParams as LinearLayout.LayoutParams).topMargin = design.dp(Space.LG) }.item(design.listRow(Icon.Eye, resources.getQuantityString(R.plurals.found_ignored, ignored.size, ignored.size), getString(R.string.found_ignored_body)) { ignoredSheet(ignored) }.view)
        if (ask.isEmpty() && weak.isEmpty() && added.isEmpty() && ignored.isEmpty())
            lists.addView(design.state(Icon.Phone, getString(R.string.found_none), getString(R.string.found_none_body)), design.lp(top = Space.LG))
    }

    private fun called(e: JSONObject) = e.optString("name") + (e.optInt("year").takeIf { it > 0 }?.let { " " + ltr("($it)") } ?: "")

    /** Where it lies and how much of it there is. */
    private fun place(e: JSONObject): String = listOfNotNull(
        e.optInt("files").takeIf { it > 1 }?.let { resources.getQuantityString(R.plurals.found_files, it, it) },
        ltr(sizeText(e.optLong("size")).replace(' ', '\u00A0')), e.optString("folder").substringAfterLast('/'),
    ).joinToString(" · ")

    /** One question: the poster and name of what it seems to be, the file it is about, and the answers. */
    private fun askRow(e: JSONObject): View = design.column().apply {
        setPadding(design.dp(Space.LG), design.dp(Space.MD), design.dp(Space.LG), design.dp(Space.SM))
        val top = design.row()
        top.addView(design.poster(e.text("poster"), 48, 72), design.lp(design.dp(48), design.dp(72), end = Space.MD))
        val words = design.column()
        words.addView(design.text(called(e), TypeStyle.TitleMedium))
        words.addView(design.text(getString(if (e.optString("type") == "movie") R.string.discover_movie else R.string.discover_show) + " · " + place(e), TypeStyle.BodySmall, p.onSurfaceVariant))
        words.addView(design.text(e.optString("file"), TypeStyle.BodySmall, p.onSurfaceVariant).apply { setSingleLine(); ellipsize = TextUtils.TruncateAt.MIDDLE }, design.lp(top = Space.XS))
        top.addView(words, design.lp(0, -2, 1f))
        addView(top)
        val does = design.row()
        if (e.optBoolean("proposed")) does.addView(design.button(getString(R.string.found_yes), ButtonKind.Tonal, Icon.Check) { send("confirm", listOf(e)) }, design.lp(-2, -2, end = Space.SM))
        does.addView(design.button(getString(R.string.found_correct), ButtonKind.Text) { correct(e) })
        does.addView(View(this@FoundActivity), design.lp(0, 1, 1f))
        does.addView(design.iconButton(Icon.Close, getString(R.string.found_no_what, e.optString("name"))) { send("ignore", listOf(e)) })
        addView(does, design.lp(top = Space.SM))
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

    private fun correct(e: JSONObject) {
        // Many episodes keep the numbers in their names: only the show is asked for.
        val one = e.optInt("files") == 1
        design.identitySheet(getString(R.string.found_what), if (one) e.optString("folder") + "/" + e.optString("file") else place(e), e, getString(R.string.common_save), numbered = one, more = { s ->
            s.body.addView(design.button(getString(R.string.found_no), ButtonKind.DangerText, Icon.Close) { s.close(); send("ignore", listOf(e)) }, design.lp(-2, -2, top = Space.MD))
        }) { to ->
            mediaCall("POST", "library/found/correct", body = JSONObject().put("groups", JSONArray().put(e.optString("group"))).put("to", to)) { r ->
                r.onSuccess { design.snackbar(resources.getQuantityString(R.plurals.notice_found, 1, 1)); refresh() }.onFailure { design.snackbar(it.text(), long = true) }
            }
        }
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
