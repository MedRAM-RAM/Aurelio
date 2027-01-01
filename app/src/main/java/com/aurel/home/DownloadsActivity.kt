package com.aurel.home

import android.app.Activity
import android.content.ClipboardManager
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.aurel.home.DownloadsCore.Filter
import com.aurel.home.DownloadsCore.Item
import com.aurel.home.DownloadsCore.Section
import com.aurel.home.DownloadsCore.State

/** The download manager: the speed of the last minutes, every torrent and direct download by what it is doing, and the controls to add and manage them. */
class DownloadsActivity : MobileActivity() {
    private val p get() = design.p
    private val handler = Handler(Looper.getMainLooper())
    /** For what must still happen when the screen is left. */
    private val later = Handler(Looper.getMainLooper())
    private val hub get() = MediaHost.engine(this).downloads

    private lateinit var speed: RollingText
    private lateinit var upload: TextView
    private lateinit var graph: SpeedLine
    private lateinit var panel: LinearLayout
    private lateinit var allButton: UiButton
    private lateinit var limitButton: UiButton
    private lateinit var room: MobileUi.Banner
    private lateinit var notes: LinearLayout
    private lateinit var searchBox: MobileUi.SearchBox
    private lateinit var chips: LinearLayout
    private lateinit var list: LinearLayout
    private lateinit var empty: LinearLayout
    private val rows = LinkedHashMap<String, Row>()
    private val heads = HashMap<Section, TextView>()

    private var all: List<Item> = emptyList()
    private var engineRunning = true
    private var loaded = false
    private var busy = false
    private var running = false
    private var filter = Filter.ALL
    private var sort = DownloadsCore.Sort.QUEUE
    private var query = ""
    private var down = 0L
    private var up = 0L
    private var free = -1L
    private var limit = 0L

    /** The ids of what is selected; not empty: the screen is about them. */
    private val picked = LinkedHashSet<String>()
    /** Taken off the list a moment ago, and still to be brought back. */
    private val leaving = LinkedHashMap<String, Item>()

    private class Row(val swipe: SwipeRow, val card: LinearLayout, val name: TextView, val kind: TextView, val meter: FlowBar, val line: TextView,
                      val rate: TextView, val toggle: FrameLayout, val mark: IconView, var item: Item)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val page = design.page(DownloadsActivity::class.java, getString(R.string.dl_title), "")
        design.topAction(Icon.Search, getString(R.string.dl_search)) { toggleSearch() }
        design.topAction(Icon.Tune, getString(R.string.dl_more)) { menuSheet() }
        design.plateAction(Icon.Plus, getString(R.string.dl_add)) { addSheet() }

        panel = design.card()
        val top = design.row().apply { gravity = Gravity.BOTTOM }
        speed = RollingText(this, TypeStyle.DisplaySmall, TypeStyle.TitleMedium, p.onSurface, p.onSurfaceVariant)
        top.addView(speed, design.lp(0, -2, 1f))
        upload = design.text("", TypeStyle.BodySmall, p.onSurfaceVariant).apply { fontFeatureSettings = "tnum"; textDirection = View.TEXT_DIRECTION_LTR }
        top.addView(upload, design.lp(-2, -2, start = Space.MD, bottom = Space.SM))
        panel.addView(top)
        graph = SpeedLine(this, p)
        panel.addView(graph, design.lp(h = design.dp(56), top = Space.SM))
        val controls = design.row()
        allButton = design.button(getString(R.string.dl_pause_all), ButtonKind.Tonal, Icon.Pause) {
            val pause = all.any { pausable(it) }
            act { if (pause) hub.pauseAll() else hub.resumeAll() }
        }
        limitButton = design.button(getString(R.string.dl_no_limit), ButtonKind.Tonal, Icon.Bolt) { speedSheet() }
        controls.addView(allButton, design.lp(0, -1, 1f, end = Space.SM)); controls.addView(limitButton, design.lp(0, -1, 1f))
        panel.addView(controls, design.lp(top = Space.LG))
        panel.visibility = View.GONE
        page.addView(panel, design.lp(top = Space.SM, bottom = Space.SM))

        notes = design.column(); page.addView(notes)
        room = design.banner(Tone.Warning, Icon.Storage, getString(R.string.dl_room_title))
        room.view.visibility = View.GONE
        page.addView(room.view)

        searchBox = design.searchBox(getString(R.string.dl_search), { query = it; if (::list.isInitialized) render() }) { searchBox.hideKeyboard() }
        searchBox.view.visibility = View.GONE
        page.addView(searchBox.view, design.lp(bottom = Space.SM))
        chips = design.column(); page.addView(chips)
        list = design.column(); page.addView(list)
        empty = design.column(); page.addView(empty)
        if (savedInstanceState == null) design.enter(page)
    }

    override fun onResumeUnlocked() {
        running = true
        poll()
        mediaLimits()
        if (intent.getBooleanExtra(ADD, false)) { intent.removeExtra(ADD); addSheet(); return }
        // Never enqueue something sent by another app without confirmation.
        if (intent.action == Intent.ACTION_SEND) {
            val shared = intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString().orEmpty()
            intent.removeExtra(Intent.EXTRA_TEXT)
            if (shared.isNotBlank()) addSheet(shared)
        } else intent.data?.let { d ->
            intent.data = null
            if (d.scheme == "content" || d.scheme == "file") {
                design.confirm(getString(R.string.dl_add), getString(R.string.dl_confirm_file), getString(R.string.dl_add)) {
                    importUri(d, d.lastPathSegment.orEmpty())
                }
            } else addSheet(d.toString())
        }
    }

    override fun onPause() { running = false; handler.removeCallbacksAndMessages(null); takeAway(); super.onPause() }

    override fun onBack(): Boolean = when {
        picked.isNotEmpty() -> { picked.clear(); selectionChanged(); true }
        searchBox.view.visibility == View.VISIBLE -> { toggleSearch(); true }
        else -> false
    }

    private fun toggleSearch() {
        val show = searchBox.view.visibility != View.VISIBLE
        searchBox.view.visibility = if (show) View.VISIBLE else View.GONE
        if (show) { design.appear(searchBox.view); searchBox.edit.requestFocus(); (getSystemService(INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager).showSoftInput(searchBox.edit, 0) }
        else { searchBox.edit.text.clear(); searchBox.hideKeyboard() }
    }

    private fun mediaLimits() = background({ hub.limits() }) { r -> r.onSuccess { limit = it.down; render() } }

    private fun poll() {
        if (!running || busy) return
        busy = true
        background({ hub.snapshot() to runCatching { MediaHost.engine(this).freeForDownloads() }.getOrDefault(-1L) }) { r ->
            busy = false
            r.onSuccess { (s, room) ->
                all = s.items; engineRunning = s.running; down = s.down; up = s.up; free = room; loaded = true
                val moved = SpeedLog.shared.add(System.currentTimeMillis(), s.down)
                render()
                graph.post { graph.set(SpeedLog.shared.recent(graph.room + 1), moved) }
            }
            r.onFailure { loaded = true; render() }
            // An action polls at once; the round already waiting would run beside it for good.
            handler.removeCallbacksAndMessages(null)
            if (running) handler.postDelayed({ poll() }, if (all.any { it.running }) 1500 else 3500)
        }
    }

    // --- drawing ------------------------------------------------------------------------------

    private fun pausable(i: Item) = i.state == State.ACTIVE || i.state == State.WAITING || i.state == State.CHECKING || i.state == State.METADATA || i.state == State.SEEDING

    private fun render() {
        val items = all.filter { it.id !in leaving }
        val whole = DownloadsCore.overall(items)
        val waiting = items.count { it.state == State.WAITING }; val paused = items.count { it.state == State.PAUSED }
        design.headline(when {
            !loaded || !engineRunning -> getString(R.string.dl_title)
            whole.count > 0 -> resources.getQuantityString(R.plurals.dl_say_now, whole.count, whole.count)
            waiting > 0 -> resources.getQuantityString(R.plurals.dl_say_waiting, waiting, waiting)
            paused > 0 -> getString(R.string.dl_say_paused)
            else -> getString(R.string.dl_say_none)
        })
        design.hint(listOfNotNull(leftText(whole.eta)?.let { getString(R.string.dl_left, it) }, free.takeIf { it >= 0 }?.let { getString(R.string.dl_free, sizeLabel(it)) }).joinToString(" · "))
        panel.setVisibleIfChanged(engineRunning && items.any { !it.finished })
        speed.set(DownloadsCore.speedText(down)); upload.setTextIfChanged("↑ ${speedLabel(up)}")
        val pause = items.any { pausable(it) }
        allButton.setTextIfChanged(getString(if (pause) R.string.dl_pause_all else R.string.dl_resume_all))
        (if (pause) Icon.Pause else Icon.Play).let { if (allButton.icon != it) allButton.icon = it }
        limitButton.setTextIfChanged(if (limit > 0) getString(R.string.dl_limited, speedLabel(limit)) else getString(R.string.dl_no_limit))
        val missing = if (free >= 0) DownloadsCore.missingRoom(items, free) else 0
        if (missing > 0) room.set(Tone.Warning, Icon.Storage, getString(R.string.dl_room_title), getString(R.string.dl_room_body, sizeLabel(missing)))
        room.view.setVisibleIfChanged(missing > 0)
        drawNotes(); drawChips(items)

        val shown = DownloadsCore.sort(DownloadsCore.filter(items, filter, query), sort)
        val parts = DownloadsCore.sections(shown)
        val order = parts.flatMap { (s, l) -> listOf("#$s") + l.map { it.id } }
        val keep = order.toSet()
        rows.keys.filter { it !in keep }.forEach { rows.remove(it) }
        if (picked.retainAll(items.map { it.id }.toSet())) selectionChanged()
        if ((0 until list.childCount).map { list.getChildAt(it).tag as? String } != order) {
            val known = (0 until list.childCount).mapNotNull { list.getChildAt(it).tag as? String }.toSet()
            list.removeAllViews()
            var fresh = 0
            for ((s, l) in parts) {
                val head = heads.getOrPut(s) { design.text("", TypeStyle.TitleSmall).apply { isAccessibilityHeading = true; tag = "#$s"; setPadding(design.dp(Space.SM), 0, design.dp(Space.SM), 0) } }
                list.addView(head, design.lp(top = Space.XL, bottom = Space.XS))
                for (i in l) {
                    val row = rows.getOrPut(i.id) { newRow(i) }
                    list.addView(row.swipe, design.lp(top = Space.XS, bottom = Space.XS))
                    // Only what was not there before comes in.
                    if (i.id !in known && known.isNotEmpty()) design.appear(row.swipe, fresh++)
                }
            }
        }
        for ((s, l) in parts) heads[s]?.setTextIfChanged("${sectionName(s)} · ${l.size}")
        for (i in shown) rows[i.id]?.let { bind(it, i) }
        drawEmpty(shown.isEmpty(), items.isEmpty())
    }

    private fun sectionName(s: Section) = getString(when (s) {
        Section.NOW -> R.string.dl_st_active; Section.FAILED -> R.string.dl_f_failed; Section.NEXT -> R.string.dl_st_waiting; Section.PAUSED -> R.string.dl_f_paused; Section.DONE -> R.string.dl_f_done
    })

    private fun drawChips(items: List<Item>) {
        val n = DownloadsCore.counts(items)
        val signature = "$n$filter$sort"
        if (chips.tag == signature) return
        chips.tag = signature
        chips.removeAllViews()
        if (items.size < 2) { filter = Filter.ALL; return }
        val names = listOf(R.string.dl_f_all, R.string.dl_f_active, R.string.dl_f_paused, R.string.dl_f_done, R.string.dl_f_failed)
        val views = Filter.values().filter { it == Filter.ALL || it == filter || (n[it] ?: 0) > 0 }.map { f ->
            design.chip("${getString(names[f.ordinal])}  ${n[f] ?: 0}", on = f == filter) { filter = f; render() }
        } + design.chip(sortLabel(sort), Icon.Tune) { sortSheet() }
        chips.addView(design.strip(views))
    }

    private fun drawNotes() {
        val why = MediaHost.instance?.engine?.holdReason
        val back = MediaHost.instance?.engine?.downloader?.yielding == true
        val signature = "$engineRunning$loaded$why$back"
        if (notes.tag == signature) return
        notes.tag = signature
        notes.removeAllViews()
        if (!loaded) return
        if (why != null) notes.addView(design.banner(Tone.Warning, Icon.Pause, getString(holdText(why)), null, getString(R.string.nav_settings)) {
            startActivity(MediaSettingsActivity.intent(this, MediaSettingsActivity.DOWNLOADS))
        }.view)
        else if (back) notes.addView(design.banner(Tone.Primary, Icon.Play, getString(R.string.dl_yielding), null, getString(R.string.nav_settings)) {
            startActivity(MediaSettingsActivity.intent(this, MediaSettingsActivity.DOWNLOADS))
        }.view)
        if (!engineRunning) notes.addView(design.banner(Tone.Warning, Icon.Plug, getString(R.string.err_server_off), null, getString(R.string.home_start_server)) { ServerService.start(this) }.view)
    }

    private fun drawEmpty(isEmpty: Boolean, nothing: Boolean) {
        val signature = "$isEmpty$loaded$nothing"
        if (empty.tag == signature) return
        empty.tag = signature
        empty.removeAllViews()
        if (!isEmpty) return
        empty.addView(when {
            !loaded -> design.loading(getString(R.string.dl_connecting))
            nothing -> design.state(Icon.Download, getString(R.string.dl_empty), getString(R.string.dl_empty_body), getString(R.string.dl_find)) { openTab(Tab.DISCOVER) }
            else -> design.state(Icon.Search, getString(R.string.dl_empty_filter), "")
        }, design.lp(top = Space.LG))
    }

    private fun newRow(i: Item): Row {
        val card = design.column().apply {
            background = design.ripple(design.shape(design.containerColor, Shape.LG), design.shape(android.graphics.Color.WHITE, Shape.LG))
            setPaddingRelative(design.dp(Space.LG), design.dp(Space.SM), design.dp(Space.XS), design.dp(Space.MD)); isClickable = true; isFocusable = true
        }
        val top = design.row()
        val mark = design.icon(Icon.Check, p.onSurface, 22)
        mark.visibility = View.GONE
        top.addView(mark, design.lp(design.dp(22), design.dp(22), end = Space.MD))
        val words = design.column()
        val name = design.text("", TypeStyle.BodyLarge).apply { maxLines = 2; ellipsize = TextUtils.TruncateAt.MIDDLE }
        val kind = design.text("", TypeStyle.LabelSmall, p.onSurfaceVariant).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }
        words.addView(name); words.addView(kind)
        top.addView(words, design.lp(0, -2, 1f))
        val toggle = design.iconButton(Icon.Pause, getString(R.string.dl_pause), color = p.onSurface) {}
        top.addView(toggle)
        card.addView(top, design.lp().apply { height = -2 }); top.minimumHeight = design.dp(48)
        val meter = FlowBar(this, p)
        card.addView(meter, design.lp(top = Space.SM, end = Space.MD))
        val foot = design.row()
        val line = design.text("", TypeStyle.LabelSmall, p.onSurfaceVariant).apply { maxLines = 2; ellipsize = TextUtils.TruncateAt.END; fontFeatureSettings = "tnum" }
        val rate = design.text("", TypeStyle.LabelSmall).apply {
            maxLines = 1; fontFeatureSettings = "tnum"
            // A speed alone is Latin in an isolated part: the line cannot tell its direction from its own text.
            textDirection = if (design.rtl) View.TEXT_DIRECTION_RTL else View.TEXT_DIRECTION_LTR
        }
        foot.addView(line, design.lp(0, -2, 1f)); foot.addView(rate, design.lp(-2, -2, start = Space.MD))
        card.addView(foot, design.lp(top = Space.SM, end = Space.MD))
        lateinit var row: Row
        val swipe = SwipeRow(this, p, card, getString(R.string.dl_remove), { picked.isEmpty() }) { removed(row.item) }
        swipe.tag = i.id
        row = Row(swipe, card, name, kind, meter, line, rate, toggle, mark, i)
        card.setOnClickListener { if (picked.isEmpty()) startActivity(DownloadActivity.intent(this, row.item.id)) else pick(row.item) }
        card.setOnLongClickListener { design.haptic(it, Haptic.Confirm); pick(row.item); true }
        return row
    }

    private fun bind(r: Row, i: Item) {
        r.item = i
        val (name, kind) = DownloadsCore.cleanName(i)
        r.name.setTextIfChanged(name); r.kind.setVisibleIfChanged(kind != null); r.kind.setTextIfChanged(kind.orEmpty())
        design.paintBar(r.meter, i)
        val size = if (i.size > 0 && !i.finished) getString(R.string.dl_of, sizeLabel(i.done), sizeLabel(i.size)) else sizeLabel(maxOf(i.size, i.done))
        val failed = i.state == State.ERROR
        r.line.setTextIfChanged(when {
            failed && !i.error.isNullOrEmpty() -> i.error
            // Its section says the rest.
            i.finished || i.state == State.ACTIVE || i.state == State.PAUSED -> if (i.finished) size else "${i.percent}% · $size"
            else -> if (i.size > 0) "${stateText(i.state)} · $size" else stateText(i.state)
        })
        r.line.setTextColor(if (failed) p.error else p.onSurfaceVariant)
        r.rate.setTextIfChanged(when {
            i.state == State.ACTIVE -> listOfNotNull(speedLabel(i.downSpeed).takeIf { i.downSpeed > 0 }, leftText(i.eta)).joinToString(" · ")
            i.upSpeed > 0 -> ltr("↑ " + DownloadsCore.speedText(i.upSpeed))
            else -> ""
        })
        val pause = pausable(i)
        r.toggle.setVisibleIfChanged(i.state != State.COMPLETE && picked.isEmpty())
        (r.toggle.getChildAt(0) as? IconView)?.setIcon(if (pause) Icon.Pause else if (failed) Icon.Refresh else Icon.Play)
        r.toggle.contentDescription = getString(if (pause) R.string.dl_pause else if (failed) R.string.dl_retry else R.string.dl_resume)
        r.toggle.setOnClickListener { design.haptic(it, Haptic.Tick); act { if (pause) hub.pause(i) else hub.resume(i) } }
        mark(r)
    }

    private fun mark(r: Row) {
        val on = r.item.id in picked
        r.mark.setVisibleIfChanged(picked.isNotEmpty())
        r.mark.alpha = if (on) 1f else 0.2f
        r.card.setTag(R.id.checked_state, if (picked.isEmpty()) null else on)
        if (r.card.isActivated != on) {
            r.card.isActivated = on
            r.card.background = design.ripple(if (on) design.shape(p.surfaceHighest, Shape.LG, p.primary, 1.5f) else design.shape(design.containerColor, Shape.LG), design.shape(android.graphics.Color.WHITE, Shape.LG))
        }
        r.toggle.setVisibleIfChanged(r.item.state != State.COMPLETE && picked.isEmpty())
    }

    /** Runs one engine action off the UI thread, then refreshes. */
    private fun act(work: () -> Unit) {
        background(work) { r ->
            r.onFailure { design.snackbar(it.text()) }
            busy = false; poll()
        }
    }

    // --- several at once ----------------------------------------------------------------------

    private var dockTitle: TextView? = null
    private var dockMore: View? = null

    private fun pick(i: Item) {
        if (!picked.remove(i.id)) picked += i.id
        selectionChanged()
    }

    private fun selected() = all.filter { it.id in picked }

    private fun selectionChanged() {
        rows.values.forEach(::mark)
        if (picked.isEmpty()) { design.dock(null); dockTitle = null; return }
        if (dockTitle == null) {
            val bar = design.row().apply { background = design.shape(p.surfaceLow, Shape.LG, p.outlineVariant); elevation = design.dpf(8f); setPaddingRelative(design.dp(4), design.dp(4), design.dp(4), design.dp(4)); isClickable = true }
            fun tool(icon: Icon, label: Int, color: Int = p.onSurface, work: () -> Unit) = design.iconButton(icon, getString(label), color = color) { work() }.also { bar.addView(it) }
            fun each(work: (Item) -> Unit) { val l = selected(); picked.clear(); selectionChanged(); act { l.forEach(work) } }
            tool(Icon.Close, R.string.common_cancel) { picked.clear(); selectionChanged() }
            dockTitle = design.text("", TypeStyle.TitleSmall).apply { accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE }
            bar.addView(dockTitle, design.lp(0, -2, 1f, start = Space.XS))
            tool(Icon.Pause, R.string.dl_pause) { each { if (pausable(it)) hub.pause(it) } }
            tool(Icon.Play, R.string.dl_resume) { each { if (it.state == State.PAUSED || it.state == State.ERROR) hub.resume(it) } }
            tool(Icon.Bolt, R.string.dl_start_now) { each { if (!it.finished) hub.startNow(it) } }
            tool(Icon.Trash, R.string.dl_remove, p.error) { confirmRemove(selected()) }
            dockMore = tool(Icon.Info, R.string.dl_more_one) { selected().firstOrNull()?.let(::quickSheet) }
            design.dock(bar)
        }
        dockTitle?.text = picked.size.toString()
        dockTitle?.contentDescription = resources.getQuantityString(R.plurals.dl_selected, picked.size, picked.size)
        dockMore?.visibility = if (picked.size == 1) View.VISIBLE else View.GONE
    }

    // --- taking away --------------------------------------------------------------------------

    /** Pushed aside: what is done goes at once and can be brought back, a download under way is asked about. */
    private fun removed(i: Item) {
        if (!i.finished && i.state != State.ERROR) { confirmRemove(listOf(i)) { rows[i.id]?.swipe?.reset() }; return }
        takeAway()
        leaving[i.id] = i
        rows.remove(i.id)
        render()
        later.postDelayed(::takeAway, 6000)
        design.snackbar(getString(R.string.dl_taken_off), getString(R.string.common_undo)) {
            later.removeCallbacksAndMessages(null)
            leaving.clear(); render()
        }
    }

    /** What was pushed aside is really removed now; the files stay. */
    private fun takeAway() {
        later.removeCallbacksAndMessages(null)
        if (leaving.isEmpty()) return
        val gone = leaving.values.toList()
        val hub = hub
        background({ gone.forEach { hub.remove(it, false) } }) { r ->
            r.onFailure { design.snackbar(it.text()) }
            gone.forEach { leaving.remove(it.id) }
            busy = false; poll()
        }
    }

    private fun confirmRemove(items: List<Item>, closed: () -> Unit = {}) {
        if (items.isEmpty()) return
        design.confirm(if (items.size == 1) getString(R.string.dl_remove_title) else resources.getQuantityString(R.plurals.dl_remove_n, items.size, items.size), items.take(5).joinToString("\n") { DownloadsCore.cleanName(it).first },
            getString(R.string.dl_remove), true, listOf(getString(R.string.dl_remove_files))) { checks ->
            picked.clear(); selectionChanged()
            act { items.forEach { hub.remove(it, checks[0]) } }
        }.onClosed = closed
    }

    // --- sheets -------------------------------------------------------------------------------

    private fun quickSheet(i: Item) {
        val s = design.sheet(DownloadsCore.cleanName(i).first, stateText(i.state))
        fun row(icon: Icon, label: Int, work: () -> Unit) = s.body.addView(design.listRow(icon, getString(label), trailing = Trailing.None) { s.close(); picked.clear(); selectionChanged(); work() }.view)
        if (i.state == State.ERROR) row(Icon.Refresh, R.string.dl_retry) { act { hub.retry(i) } }
        if (!i.finished) {
            row(Icon.Bolt, R.string.dl_start_now) { act { hub.startNow(i) } }
            row(Icon.Layers, R.string.dl_move_top) { act { hub.move(i, Downloader.Move.TOP) } }
            row(Icon.ChevronDown, R.string.dl_move_bottom) { act { hub.move(i, Downloader.Move.BOTTOM) } }
        }
        i.link?.let { link -> row(Icon.Copy, R.string.dl_copy_link) { design.copy(getString(R.string.dl_links), link); design.snackbar(getString(R.string.dl_copied)) } }
        row(Icon.Info, R.string.dl_details) { startActivity(DownloadActivity.intent(this, i.id)) }
        s.show()
    }

    private fun menuSheet() {
        val s = design.sheet(getString(R.string.dl_more))
        fun row(icon: Icon, label: String, supporting: String? = null, work: () -> Unit) =
            s.body.addView(design.listRow(icon, label, supporting, Trailing.None) { s.close(); work() }.view)
        row(Icon.Check, getString(R.string.dl_clear), getString(R.string.dl_clear_body)) { act { hub.clearFinished(all) } }
        row(Icon.Tune, getString(R.string.dl_limits)) { limitsSheet() }
        row(Icon.Layers, getString(R.string.dl_sort), sortLabel(sort)) { sortSheet() }
        row(Icon.Clock, getString(R.string.series_chip_history), getString(R.string.dl_history_body)) { startActivity(Intent(this, MonitoredActivity::class.java).putExtra("tab", 2)) }
        row(Icon.Video, getString(R.string.dl_to_library)) {
            mediaCall("POST", "library/organize", body = org.json.JSONObject().put("dryRun", false)) { r ->
                r.onFailure { design.snackbar(it.text()) }.onSuccess { design.snackbar(getString(R.string.dl_to_library_started)) }
            }
        }
        row(Icon.Settings, getString(R.string.nav_settings), getString(R.string.set_downloads_body)) { startActivity(MediaSettingsActivity.intent(this, MediaSettingsActivity.DOWNLOADS)) }
        s.show()
    }

    private fun sortLabel(s: DownloadsCore.Sort) = getString(when (s) {
        DownloadsCore.Sort.QUEUE -> R.string.dl_sort_queue; DownloadsCore.Sort.NAME -> R.string.dl_sort_name; DownloadsCore.Sort.PROGRESS -> R.string.dl_sort_progress
        DownloadsCore.Sort.SIZE -> R.string.dl_sort_size; DownloadsCore.Sort.SPEED -> R.string.dl_sort_speed
    })

    private fun sortSheet() {
        val all = DownloadsCore.Sort.values().toList()
        design.choose(getString(R.string.dl_sort), all.map { sortLabel(it) to null }, all.indexOf(sort)) { sort = all[it]; render() }
    }

    /** The usual limits, one tap each. */
    private fun speedSheet() {
        val steps = listOf(0L, 1L, 2L, 5L, 10L, 20L).map { it shl 20 }
        design.choose(getString(R.string.dl_limit_down), steps.map { (if (it == 0L) getString(R.string.dl_no_limit) else speedLabel(it)) to null } + (getString(R.string.dl_limit_other) to null), steps.indexOf(limit)) { n ->
            val to = steps.getOrNull(n) ?: return@choose limitsSheet()
            limit = to; render()
            act { hub.limits().let { hub.setLimits(Downloader.Limits(to, it.up, it.concurrent)) } }
        }
    }

    private fun limitsSheet() {
        background({ hub.limits() }) { r ->
            val cur = r.getOrNull() ?: Downloader.Limits(0, 0, 3)
            val s = design.sheet(getString(R.string.dl_limits))
            val d = design.field(s.body, getString(R.string.dl_limit_down), rateText(cur.down), supporting = getString(R.string.dl_speed_limit_hint))
            val u = design.field(s.body, getString(R.string.dl_limit_up), rateText(cur.up))
            val c = design.field(s.body, getString(R.string.dl_concurrent), cur.concurrent.toString(), numeric = true)
            s.actions(getString(R.string.common_save)) {
                val dr = DownloadsCore.parseRate(d.value); val ur = DownloadsCore.parseRate(u.value)
                if (dr == null) { d.error(getString(R.string.dl_bad_rate)); return@actions false }
                if (ur == null) { u.error(getString(R.string.dl_bad_rate)); return@actions false }
                val limits = Downloader.Limits(dr, ur, c.value.toIntOrNull()?.coerceIn(1, 20) ?: 3)
                limit = dr
                act { hub.setLimits(limits) }
                design.snackbar(getString(R.string.dl_saved))
                true
            }
            s.show()
        }
    }

    // --- adding -------------------------------------------------------------------------------

    private var pickedOptions: DownloadsCore.AddOptions = DownloadsCore.AddOptions()

    private fun rateText(bytes: Long) = if (bytes <= 0) "" else if (bytes % (1 shl 20) == 0L) "${bytes shr 20}M" else "${bytes shr 10}K"

    private fun addSheet(prefill: String? = null) {
        val s = design.sheet(getString(R.string.dl_add))
        val links = design.field(s.body, getString(R.string.dl_links), prefill.orEmpty(), multiline = true, supporting = getString(R.string.dl_links_help), mono = true)
        links.edit.minLines = 3; links.edit.gravity = android.view.Gravity.TOP
        // A torrent copied a moment ago is most likely what is to be added. Android lets the window read it once it is in front.
        if (prefill == null) links.edit.postDelayed({
            if (links.value.isBlank()) DownloadsCore.copiedLink(clipboard())?.let { links.edit.setText(it); design.appear(links.view) }
        }, 350)
        val tools = design.row()
        tools.addView(design.button(getString(R.string.dl_paste), ButtonKind.Tonal, Icon.Paste) {
            val text = clipboard().orEmpty().trim()
            if (text.isEmpty()) design.snackbar(getString(R.string.dl_paste_empty))
            else links.edit.append(if (links.value.isBlank()) text else "\n$text")
        }, design.lp(0, -1, 1f, end = Space.SM))
        tools.addView(design.button(getString(R.string.dl_file), ButtonKind.Tonal, Icon.Folder) { s.close(); pickFile() }, design.lp(0, -1, 1f))
        s.body.addView(tools, design.lp(top = Space.MD, bottom = Space.MD))

        var dir = pickedOptions.dir
        var connections = pickedOptions.connections
        var paused = pickedOptions.paused
        val folders = DownloadsCore.FOLDERS
        val folderNames = listOf(R.string.dl_folder_auto, R.string.dl_folder_movies, R.string.dl_folder_series, R.string.dl_folder_downloads, R.string.dl_folder_files, R.string.dl_folder_music).map(::getString)
        val group = design.group(s.body, null)
        val folderRow = design.listRow(Icon.Folder, getString(R.string.dl_folder), null, value = folderNames[folders.indexOf(dir).coerceAtLeast(0)].substringBefore(" ("))
        group.item(folderRow.view)
        folderRow.view.setOnClickListener {
            design.choose(getString(R.string.dl_folder), folderNames.map { it to null }, folders.indexOf(dir).coerceAtLeast(0)) { dir = folders[it]; folderRow.setValue(folderNames[it].substringBefore(" (")) }
        }
        val connRow = design.listRow(Icon.Network, getString(R.string.dl_connections), null, value = connections.toString())
        group.item(connRow.view)
        connRow.view.setOnClickListener {
            val opts = listOf(1, 2, 4, 8, 16)
            design.choose(getString(R.string.dl_connections), opts.map { it.toString() to null }, opts.indexOf(connections).coerceAtLeast(0)) { connections = opts[it]; connRow.setValue(connections.toString()) }
        }
        val limit = design.field(s.body, getString(R.string.dl_speed_limit), rateText(pickedOptions.maxSpeed), supporting = getString(R.string.dl_speed_limit_hint))
        val group2 = design.group(s.body, null)
        (group2.layoutParams as? LinearLayout.LayoutParams)?.topMargin = design.dp(Space.LG)
        group2.item(design.switchRow(Icon.Pause, getString(R.string.dl_paused_start), getString(R.string.dl_paused_start_body), paused) { paused = it }.row.view)
        val advanced = design.column()
        val out = design.field(advanced, getString(R.string.dl_out), "")
        val referer = design.field(advanced, getString(R.string.dl_referer), "")
        val agent = design.field(advanced, getString(R.string.dl_user_agent), "")
        val cookie = design.field(advanced, getString(R.string.dl_cookie), "")
        val user = design.field(advanced, getString(R.string.dl_username), "")
        val pass = design.field(advanced, getString(R.string.dl_password), "", secret = true)
        val headers = design.field(advanced, getString(R.string.dl_headers), "", multiline = true, mono = true)
        advanced.visibility = View.GONE
        val adv = design.listRow(Icon.Settings, getString(R.string.dl_advanced), getString(R.string.dl_advanced_body))
        adv.view.setOnClickListener { advanced.visibility = if (advanced.visibility == View.GONE) View.VISIBLE else View.GONE }
        group2.item(adv.view)
        s.body.addView(advanced)

        s.actions(getString(R.string.dl_add)) {
            val parsed = DownloadsCore.parseLinks(links.value)
            if (parsed.links.isEmpty()) { links.error(getString(R.string.dl_no_links)); return@actions false }
            val rate = DownloadsCore.parseRate(limit.value)
            if (rate == null) { limit.error(getString(R.string.dl_bad_rate)); return@actions false }
            val options = DownloadsCore.AddOptions(dir, out.value, connections, rate, paused, referer.value, agent.value, cookie.value, user.value, pass.value, headers.value)
            pickedOptions = options.copy(out = "", referer = "", userAgent = "", cookie = "", user = "", password = "", headers = "")
            if (parsed.rejected.isNotEmpty()) design.snackbar(getString(R.string.dl_not_links, parsed.rejected.take(3).joinToString(" ")))
            background({ hub.add(parsed.links, options) }) { r -> reportAdd(r.getOrNull(), r.exceptionOrNull()) }
            true
        }
        s.show()
    }

    private fun clipboard(): String? = runCatching { getSystemService(ClipboardManager::class.java)?.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text?.toString() }.getOrNull()

    private fun reportAdd(res: DownloadHub.AddResult?, error: Throwable?) {
        when {
            error != null -> design.snackbar(error.text())
            res == null -> {}
            res.failed.isEmpty() -> design.snackbar(getString(R.string.dl_added_n, res.added), long = false)
            res.added == 0 -> design.snackbar(getString(R.string.dl_none_added, res.failed.joinToString("; ")), long = true)
            else -> design.snackbar(getString(R.string.dl_added_failed, res.added, res.failed.joinToString("; ")), long = true)
        }
        busy = false; poll()
    }

    private fun pickFile() {
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
        @Suppress("DEPRECATION") startActivityForResult(i, PICK)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION") super.onActivityResult(requestCode, resultCode, data)
        val uri = data?.data ?: return
        if (requestCode != PICK || resultCode != Activity.RESULT_OK) return
        importUri(uri, uri.lastPathSegment.orEmpty())
    }

    /** A .torrent or .metalink file the user picked or opened from another app. */
    private fun importUri(uri: android.net.Uri, fallbackName: String) {
        val options = pickedOptions
        background({
            val name = runCatching {
                contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)
                    ?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
            }.getOrNull() ?: fallbackName
            val bytes = contentResolver.openInputStream(uri)?.use { ImportCore.read(it, 8 shl 20) }
                ?: error(getString(R.string.dl_bad_file))
            hub.addFile(name, bytes, options)
        }) { r -> reportAdd(r.getOrNull(), r.exceptionOrNull()) }
    }

    companion object {
        private const val PICK = 41
        /** Opens the sheet to add something. */
        const val ADD = "add"
    }
}
