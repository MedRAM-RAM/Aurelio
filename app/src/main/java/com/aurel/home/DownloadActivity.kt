package com.aurel.home

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.aurel.home.DownloadsCore.Item
import com.aurel.home.DownloadsCore.Kind
import com.aurel.home.DownloadsCore.State

/** One download in full: progress, numbers, queue position, speed limit, files to pick, trackers and sources. */
class DownloadActivity : MobileActivity() {
    private val p get() = design.p
    private val handler = Handler(Looper.getMainLooper())
    private val hub get() = MediaHost.engine(this).downloads

    private lateinit var client: String
    private lateinit var key: String
    private lateinit var body: LinearLayout
    private lateinit var ring: ArcRing
    private lateinit var percent: RollingText
    private lateinit var stateLine: TextView
    private lateinit var graph: SpeedLine
    /** This download's own speeds, as long as it is looked at. */
    private var speeds = SpeedLog()
    private lateinit var alone: LinearLayout
    private lateinit var actions: LinearLayout
    private lateinit var stats: LinearLayout
    private lateinit var more: LinearLayout

    private var item: Item? = null
    private var details: Downloader.Details? = null
    /** What [MediaEngine.movesOn] says of it. */
    private var movesOn: Boolean? = null
    private var running = false
    private var busy = false
    private var switching = false
    private var detailsAt = 0L
    private var shape = ""
    private val picked = mutableSetOf<Int>()
    private var pickedFor: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        client = intent.getStringExtra("client").orEmpty(); key = intent.getStringExtra("key").orEmpty()
        val page = design.page(null, getString(R.string.dl_details), "", back = true)
        body = page
        ring = ArcRing(this, p, 11f)
        percent = RollingText(this, TypeStyle.DisplaySmall, TypeStyle.TitleMedium, p.onSurface, p.onSurfaceVariant, center = true)
        stateLine = design.text("", TypeStyle.BodySmall, p.onSurfaceVariant).apply { gravity = Gravity.CENTER }
        val middle = design.column().apply { gravity = Gravity.CENTER }
        middle.addView(percent, design.lp()); middle.addView(stateLine, design.lp(top = 2))
        val dial = FrameLayout(this)
        dial.addView(ring, FrameLayout.LayoutParams(-1, -1))
        dial.addView(middle, FrameLayout.LayoutParams(-1, -1).apply { val m = design.dp(34); setMargins(m, m, m, m) })
        page.addView(dial, design.lp(design.dp(216), design.dp(216), top = Space.SM).apply { gravity = Gravity.CENTER_HORIZONTAL })
        graph = SpeedLine(this, p).apply { visibility = android.view.View.GONE }
        page.addView(graph, design.lp(h = design.dp(40), top = Space.LG))
        alone = design.column(); page.addView(alone)
        actions = design.column(); page.addView(actions, design.lp(top = Space.MD))
        stats = design.column(); page.addView(stats)
        more = design.column(); page.addView(more)
        if (savedInstanceState == null) design.enter(page)
    }

    override fun onResumeUnlocked() { running = true; poll() }

    override fun onPause() { running = false; handler.removeCallbacksAndMessages(null); super.onPause() }

    private fun poll() {
        if (!running || busy) return
        busy = true
        val wantDetails = System.currentTimeMillis() - detailsAt > 4000
        val asked = key
        background({
            val me = hub.snapshot().items.firstOrNull { it.client == client && it.key == key }
            if (me != null && wantDetails) movesOn = MediaHost.engine(this).movesOn(key)
            me to (if (me != null && wantDetails) runCatching { hub.details(me) }.getOrNull() else null)
        }) { r ->
            busy = false
            r.onSuccess { (me, d) ->
                // Another release is taking its place: the old one leaves the list a moment before this page has the new key.
                if (switching || asked != key) return@onSuccess
                if (me == null) { if (item == null || running) gone(); return@onSuccess }
                item = me
                if (d != null) { details = d; detailsAt = System.currentTimeMillis() }
                draw()
            }
            handler.removeCallbacksAndMessages(null)
            if (running) handler.postDelayed({ poll() }, if (item?.running == true) 1500 else 3500)
        }
    }

    private fun gone() {
        design.headline(getString(R.string.dl_gone)); design.hint(""); ring.set(0f); alone.removeAllViews(); actions.removeAllViews(); stats.removeAllViews(); more.removeAllViews()
        running = false
    }

    private fun draw() {
        val i = item ?: return
        val (name, quality) = DownloadsCore.cleanName(i)
        design.headline(name); design.hint(quality ?: getString(if (i.kind == Kind.TORRENT) R.string.dl_kind_torrent else R.string.dl_kind_http))
        percent.set("${i.percent} %")
        val part = DownloadsCore.sectionOf(i.state)
        ring.lit = when (part) { DownloadsCore.Section.FAILED -> p.error; DownloadsCore.Section.DONE -> p.success; DownloadsCore.Section.NOW -> p.onSurface; else -> p.alpha(p.onSurface, 0.55f) }
        ring.hand = if (part == DownloadsCore.Section.NOW) p.tertiary else ring.lit
        ring.busy = i.state == State.METADATA
        ring.alive = i.state == State.ACTIVE && i.downSpeed > 0
        ring.set(i.fraction.toFloat())
        stateLine.setTextIfChanged(listOfNotNull(stateText(i.state), leftText(i.eta).takeIf { i.state == State.ACTIVE }).joinToString("\n"))
        val moved = speeds.add(System.currentTimeMillis(), i.downSpeed)
        graph.setVisibleIfChanged(speeds.recent(200).any { it > 0 })
        graph.post { graph.set(speeds.recent(graph.room + 1), moved) }
        // The buttons and the file list only change when the state or the files do, so touches are never lost to a redraw.
        val d = details
        val nobody = i.state == State.METADATA && i.connections == 0 && System.currentTimeMillis() / 1000 - i.added > 60
        val signature = "$nobody|$movesOn|${i.state}|${i.kind}|${d?.files?.size}|${d?.trackers?.size}|${d?.sources?.size}|${i.link != null}"
        drawStats(i, d)
        if (signature != shape) {
            shape = signature
            alone.removeAllViews()
            if (nobody) alone.addView(design.banner(Tone.Warning, Icon.Network, getString(R.string.dl_nobody),
                getString(when (movesOn) { true -> R.string.dl_nobody_moves; false -> R.string.dl_nobody_pick; null -> R.string.dl_nobody_link })).view, design.lp(top = Space.MD))
            drawActions(i)
            drawMore(i, d)
        } else d?.let { updateFiles(it) }
    }

    private fun drawStats(i: Item, d: Downloader.Details?) {
        stats.removeAllViews()
        val g = design.group(stats, null)
        fun line(icon: Icon, label: String, value: String?) { if (!value.isNullOrEmpty()) g.item(design.listRow(icon, label, null, Trailing.None, value = value).view) }
        line(Icon.Info, getString(R.string.dl_state), stateText(i.state))
        i.error?.takeIf { i.state == State.ERROR }?.let { line(Icon.Warning, getString(R.string.dl_error_label), it) }
        line(Icon.Storage, getString(R.string.dl_size), if (i.size > 0) sizeLabel(i.size) else null)
        line(Icon.Download, getString(R.string.dl_downloaded), sizeLabel(i.done))
        if (i.running) line(Icon.Bolt, getString(R.string.dl_speed), "${ltr("↓ " + DownloadsCore.speedText(i.downSpeed))}\n${ltr("↑ " + DownloadsCore.speedText(i.upSpeed))}")
        line(Icon.Clock, getString(R.string.dl_eta), leftText(i.eta).takeIf { i.state == State.ACTIVE })
        if (i.kind == Kind.TORRENT) {
            line(Icon.Nodes, getString(R.string.dl_connections_n), if (i.running) (d?.connections ?: i.connections).toString() else null)
            line(Icon.Network, getString(R.string.dl_seeds), if (i.running) (d?.seeds ?: i.seeders).toString() else null)
            if (i.uploaded > 0) line(Icon.Share, getString(R.string.dl_uploaded), "${sizeLabel(i.uploaded)}  (${String.format(java.util.Locale.ROOT, "%.2f", i.ratio)})")
        } else if (i.running) line(Icon.Network, getString(R.string.dl_connections_n), i.connections.toString())
        line(Icon.Folder, getString(R.string.dl_folder_label), i.dir.takeIf { it.isNotEmpty() })
        g.item(design.listRow(Icon.Copy, getString(R.string.dl_file_name), i.name.ifEmpty { i.key }, Trailing.None) { design.copy(getString(R.string.dl_file_name), i.name.ifEmpty { i.key }); design.snackbar(getString(R.string.common_copied, getString(R.string.dl_file_name))) }.view)
        line(Icon.Cloud, getString(if (i.kind == Kind.TORRENT) R.string.dl_kind_torrent else R.string.dl_kind_http), "libtorrent".takeIf { i.kind == Kind.TORRENT } ?: "HTTP")
    }

    private fun drawActions(i: Item) {
        actions.removeAllViews()
        val pausable = i.state == State.ACTIVE || i.state == State.WAITING || i.state == State.CHECKING || i.state == State.METADATA || i.state == State.SEEDING
        val r1 = design.row()
        if (i.state != State.COMPLETE && i.state != State.ERROR) {
            r1.addView(design.button(getString(if (pausable) R.string.dl_pause else R.string.dl_resume), ButtonKind.Filled, if (pausable) Icon.Pause else Icon.Play) {
                act { if (pausable) hub.pause(i) else hub.resume(i) }
            }, design.lp(0, -2, 1f, end = Space.SM))
        }
        if (i.state == State.ERROR) r1.addView(design.button(getString(R.string.dl_retry), ButtonKind.Filled, Icon.Refresh) { act { hub.retry(i); runOnUiThread { finish() } } }, design.lp(0, -2, 1f, end = Space.SM))
        if (i.state == State.PAUSED || i.state == State.WAITING) r1.addView(design.button(getString(R.string.dl_start_now), ButtonKind.Tonal, Icon.Bolt) { act { hub.startNow(i) } }, design.lp(0, -2, 1f, end = Space.SM))
        r1.addView(design.button(getString(R.string.dl_remove), ButtonKind.DangerText, Icon.Trash) { remove(i) }, design.lp(0, -2, 1f))
        actions.addView(r1)
        if (movesOn != null && i.kind == Kind.TORRENT && !i.finished) actions.addView(design.button(getString(R.string.dl_another), ButtonKind.Tonal, Icon.Search) { another() }, design.lp(top = Space.SM))
        if (i.kind == Kind.TORRENT) actions.addView(design.button(getString(R.string.dl_recheck), ButtonKind.Text, Icon.Refresh) { act { hub.recheck(i) } }, design.lp(top = Space.SM))
        if (i.finished) actions.addView(design.button(getString(R.string.dl_to_library), ButtonKind.Tonal, Icon.Video) {
            mediaCall("POST", "library/organize", body = org.json.JSONObject().put("dryRun", false)) { r ->
                r.onFailure { design.snackbar(it.text()) }.onSuccess { design.snackbar(getString(R.string.dl_to_library_started)) }
            }
        }, design.lp(top = Space.SM))
    }

    private val fileSwitches = mutableMapOf<Int, SwitchHolder>()
    private class SwitchHolder(val row: MobileUi.SwitchRow, val info: TextView?)
    private var applyButton: UiButton? = null

    private fun drawMore(i: Item, d: Downloader.Details?) {
        more.removeAllViews(); fileSwitches.clear()
        val queue = design.group(more, getString(R.string.dl_queue))
        if (i.state == State.WAITING || i.state == State.ACTIVE || i.state == State.PAUSED) {
            for ((label, to) in listOf(R.string.dl_move_top to Downloader.Move.TOP, R.string.dl_move_up to Downloader.Move.UP,
                R.string.dl_move_down to Downloader.Move.DOWN, R.string.dl_move_bottom to Downloader.Move.BOTTOM)) {
                queue.item(design.listRow(null, getString(label), null, Trailing.None) { act { hub.move(i, to) } }.view)
            }
        }
        val limit = design.listRow(Icon.Bolt, getString(R.string.dl_this_limit), null, value = d?.downLimit?.takeIf { it > 0 }?.let { speedLabel(it) } ?: getString(R.string.dl_no_limit)) { limitSheet(i, d?.downLimit ?: 0) }
        queue.item(limit.view)
        i.link?.let { link -> queue.item(design.listRow(Icon.Copy, getString(R.string.dl_copy_link), null, Trailing.None) { design.copy(getString(R.string.dl_links), link); design.snackbar(getString(R.string.dl_copied)) }.view) }

        if (d != null && d.files.size > 1) {
            if (pickedFor != i.id) { picked.clear(); picked += d.files.filter { it.selected }.map { it.index }; pickedFor = i.id }
            val fg = design.group(more, getString(R.string.dl_files), null)
            for (f in d.files.take(200)) {
                val s = design.switchRow(null, f.path.substringAfterLast('/'), "${sizeLabel(f.size)} · ${if (f.size > 0) (f.done * 100 / f.size).toInt() else 0}%", f.index in picked) { on ->
                    if (on) picked += f.index else picked -= f.index
                    applyButton?.visibility = android.view.View.VISIBLE
                }
                fileSwitches[f.index] = SwitchHolder(s, null)
                fg.item(s.row.view)
            }
            if (d.files.size > 200) more.addView(design.text(getString(R.string.dl_files_more, d.files.size - 200), TypeStyle.BodySmall, p.onSurfaceVariant), design.lp(top = Space.XS))
            applyButton = design.button(getString(R.string.dl_files_apply), ButtonKind.Tonal, Icon.Check) {
                val sel = picked.toSet(); val count = d.files.size
                act { hub.selectFiles(i, sel) }
                applyButton?.visibility = android.view.View.GONE
            }.apply { visibility = android.view.View.GONE }
            more.addView(applyButton, design.lp(top = Space.SM))
        }
        d?.trackers?.takeIf { it.isNotEmpty() }?.let { t ->
            val g = design.group(more, getString(R.string.dl_trackers))
            t.forEach { g.item(design.listRow(null, it.substringAfter("://").substringBefore('/'), it, Trailing.None).view) }
        }
        d?.sources?.takeIf { it.isNotEmpty() }?.let { t ->
            val g = design.group(more, getString(R.string.dl_sources))
            t.forEach { u -> g.item(design.listRow(null, DownloadsCore.displayName(u), u, Trailing.None) { design.copy(getString(R.string.dl_links), u); design.snackbar(getString(R.string.dl_copied)) }.view) }
        }
    }

    /** Keeps the file rows' progress current without rebuilding them under the user's finger. */
    private fun updateFiles(d: Downloader.Details) {
        for (f in d.files) fileSwitches[f.index]?.row?.row?.setSupporting("${sizeLabel(f.size)} · ${if (f.size > 0) (f.done * 100 / f.size).toInt() else 0}%")
    }

    private fun limitSheet(i: Item, current: Long) {
        val s = design.sheet(getString(R.string.dl_this_limit))
        val f = design.field(s.body, getString(R.string.dl_speed_limit), if (current <= 0) "" else if (current % (1 shl 20) == 0L) "${current shr 20}M" else "${current shr 10}K",
            supporting = getString(R.string.dl_speed_limit_hint))
        s.actions(getString(R.string.common_save)) {
            val r = DownloadsCore.parseRate(f.value) ?: run { f.error(getString(R.string.dl_bad_rate)); return@actions false }
            act { hub.setLimit(i, r) }
            detailsAt = 0; shape = ""
            true
        }
        s.show()
    }

    /** This page goes on with the release that takes its place. */
    private fun another() {
        if (switching) return
        switching = true
        design.snackbar(getString(R.string.dl_another_looking))
        background({ MediaHost.engine(this).another(key) }) { r ->
            switching = false
            r.onFailure { design.snackbar(it.text()) }.onSuccess { fresh ->
                key = fresh; intent.putExtra("key", fresh)
                item = null; details = null; movesOn = null; pickedFor = null; detailsAt = 0; shape = ""; speeds = SpeedLog()
                design.snackbar(getString(R.string.dl_another_found))
                poll()
            }
        }
    }

    private fun remove(i: Item) {
        design.confirm(getString(R.string.dl_remove_title), i.name, getString(R.string.dl_remove), true, listOf(getString(R.string.dl_remove_files))) { checks ->
            background({ hub.remove(i, checks[0]) }) { r -> r.onFailure { design.snackbar(it.text()) }.onSuccess { finish() } }
        }
    }

    private fun act(work: () -> Unit) {
        background(work) { r ->
            r.onFailure { design.snackbar(it.text()) }
            detailsAt = 0; shape = ""; busy = false; poll()
        }
    }

    companion object {
        /** [id] as [Item.id] has it. */
        fun intent(ctx: Context, id: String): Intent = Intent(ctx, DownloadActivity::class.java).putExtra("client", id.substringBefore(':')).putExtra("key", id.substringAfter(':'))
    }
}
