package com.aurel.home

import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import com.aurel.home.LibraryCore.Entry
import com.aurel.home.LibraryCore.Part
import org.json.JSONObject

/** Every movie and show that is here or followed, with how it stands: what is missing, what comes next and when. */
class LibraryActivity : MobileActivity() {
    private lateinit var cfg: Config
    private lateinit var content: LinearLayout
    private lateinit var chips: LinearLayout
    private lateinit var notices: LinearLayout
    private lateinit var tools: LinearLayout
    private lateinit var field: MobileUi.Field
    private var subtitle: TextView? = null
    private var filter = 0
    private var look = LibraryCore.View.ALL
    private var query = ""
    /** Only titles of this genre; null: all. */
    private var genre: String? = null
    private var items: List<Entry>? = null
    /** The day the page was drawn on: "Tomorrow" is not true for long. */
    private var drawnOn = 0L
    private val type get() = when (filter) { 1 -> "movie"; 2 -> "series"; else -> null }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        cfg = Config(this)
        filter = (savedInstanceState?.getInt("filter") ?: 0).coerceIn(0, 2)
        look = LibraryCore.View.entries[savedInstanceState?.getInt("look") ?: 0]
        genre = savedInstanceState?.getString("genre")
        val page = design.page(LibraryActivity::class.java, getString(R.string.nav_library), " ")
        subtitle = page.findViewWithTag("subtitle")
        design.topAction(Icon.Search, getString(R.string.lib_search)) { toggleSearch() }
        design.topAction(Icon.More, getString(R.string.dl_more_one)) { menu() }
        notices = design.column(); page.addView(notices)
        page.addView(design.segmented(listOf(R.string.discover_all, R.string.discover_movies, R.string.discover_shows).map(::getString), filter) { filter = it; draw(true) }.view, design.lp(bottom = Space.SM))
        tools = design.column().apply { visibility = View.GONE }
        field = design.field(tools, getString(R.string.lib_search), "")
        field.edit.setSingleLine()
        field.edit.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: android.text.Editable?) { query = s?.toString()?.trim().orEmpty(); draw() }
        })
        page.addView(tools, design.lp(bottom = Space.SM))
        chips = design.column(); page.addView(chips)
        content = design.column(); page.addView(content)
        content.addView(design.loading(getString(R.string.title_loading)))
        if (savedInstanceState == null) design.enter(page)
    }

    override fun onSaveInstanceState(out: Bundle) { super.onSaveInstanceState(out); out.putInt("filter", filter); out.putInt("look", look.ordinal); out.putString("genre", genre) }
    override fun onResumeUnlocked() { load(); loadNotices() }

    private fun toggleSearch() {
        val show = tools.visibility != View.VISIBLE
        tools.visibility = if (show) View.VISIBLE else View.GONE
        if (show) field.edit.requestFocus() else if (query.isNotEmpty()) field.edit.setText("")
    }

    private fun monitored(tab: Int) = startActivity(Intent(this, MonitoredActivity::class.java).putExtra("tab", tab))

    private fun load(): Unit = mediaCall("GET", "library/overview") { r ->
        r.onFailure { if (items == null) { content.removeAllViews(); content.addView(design.state(Icon.Alert, getString(R.string.discover_failed), it.text(), getString(R.string.common_try_again), Tone.Error) { load() }) } }
        r.onSuccess { o ->
            val now = o.objects("items").map(LibraryCore::read); val today = System.currentTimeMillis() / SeriesCore.DAY
            // The same as before: the page stays as it is, and where it is.
            if (now == items && today == drawnOn) return@onSuccess
            items = now; draw()
        }
    }

    private val sorts = listOf("added" to R.string.lib_sort_added, "next" to R.string.lib_sort_next, "name" to R.string.discover_sort_name, "year" to R.string.discover_sort_newest, "rating" to R.string.lib_sort_rating)

    /** What is done less often than looking. */
    private fun menu() {
        val s = design.sheet(getString(R.string.nav_library))
        fun row(icon: Icon, label: Int, value: String? = null, go: () -> Unit) = s.body.addView(design.listRow(icon, getString(label), null, if (value == null) Trailing.Chevron else Trailing.None, value) { s.close(); go() }.view)
        val at = sorts.indexOfFirst { it.first == cfg.librarySort }.coerceAtLeast(0)
        row(Icon.Tune, R.string.discover_sort, getString(sorts[at].second)) {
            design.choose(getString(R.string.discover_sort), sorts.map { getString(it.second) to null }, at) { i -> cfg.librarySort = sorts[i].first; draw(true) }
        }
        row(Icon.Refresh, R.string.lib_reverse, getString(if (cfg.libraryReverse) R.string.notices_on else R.string.notices_off)) { cfg.libraryReverse = !cfg.libraryReverse; draw(true) }
        val kinds = items?.let { LibraryCore.genres(it, type) }.orEmpty()
        if (kinds.isNotEmpty()) row(Icon.Layers, R.string.lib_genre, genre?.let(::genreName) ?: getString(R.string.lib_genre_any)) { pickGenre(kinds) }
        if (items.orEmpty().any { it.lacks }) row(Icon.Search, R.string.lib_search_missing) { searchMissing() }
        row(Icon.Layers, if (cfg.libraryLines) R.string.lib_as_wall else R.string.lib_as_list, "") { cfg.libraryLines = !cfg.libraryLines; draw(true) }
        row(Icon.Folder, R.string.org_title) { startActivity(Intent(this, OrganizerActivity::class.java)) }
        row(Icon.Phone, R.string.found_title) { startActivity(Intent(this, FoundActivity::class.java)) }
        row(Icon.Layers, R.string.arrange_title) { ArrangeUi(this, design) { load() }.show() }
        row(Icon.Copy, R.string.move_title) { MoveUi(this, design) { load() }.show() }
        row(Icon.Eye, R.string.watches_title) { startActivity(Intent(this, WatchesActivity::class.java)) }
        row(Icon.Calendar, R.string.series_chip_calendar) { monitored(0) }
        row(Icon.Search, R.string.series_chip_wanted) { monitored(1) }
        row(Icon.Clock, R.string.series_chip_history) { monitored(2) }
        row(Icon.Plus, R.string.lib_follow_more) { monitored(3) }
        s.show()
    }

    private fun pickGenre(kinds: List<Pair<String, Int>>) {
        val options = listOf(getString(R.string.lib_genre_any) to null) + kinds.map { (g, n) -> genreName(g) to n.toString() }
        design.choose(getString(R.string.lib_genre), options, kinds.indexOfFirst { it.first == genre } + 1) { i -> genre = kinds.getOrNull(i - 1)?.first; draw(true) }
    }

    private val names by lazy { DiscoverUi(this, design) }
    private fun genreName(g: String) = names.genreName(g)

    /** Both trackers look for all that is missing at once. */
    private fun searchMissing() = mediaCall("POST", "monitored/search", body = JSONObject()) { r ->
        r.onSuccess { o ->
            val n = o.optInt("queued")
            design.snackbar(if (n == 0) getString(R.string.series_nothing_missing) else if (MediaHost.instance == null) getString(R.string.series_server_off) else resources.getQuantityString(R.plurals.searching_for, n, n), long = true)
            load()
        }.onFailure { design.snackbar(it.text(), long = true) }
    }

    // --- the page ---------------------------------------------------------------------------------

    private fun draw(fresh: Boolean = false) {
        val all = items ?: return
        val now = System.currentTimeMillis(); drawnOn = now / SeriesCore.DAY
        subtitle?.text = getString(R.string.lib_counts_short, all.count { it.movie }, all.count { !it.movie })
        content.removeAllViews()
        drawChips(all)
        if (all.isEmpty()) {
            content.addView(design.state(Icon.Video, getString(R.string.lib_empty), getString(R.string.series_empty_body), getString(R.string.lib_go_discover)) { openTab(Tab.DISCOVER) }, design.lp(top = Space.LG))
            return
        }
        if (MediaHost.instance == null && all.any { it.tracked }) content.addView(design.banner(Tone.Warning, Icon.Server, getString(R.string.series_server_off)).view, design.lp(top = Space.SM, bottom = Space.SM))
        val shown = LibraryCore.show(all, type, look, query, cfg.librarySort, cfg.libraryReverse, genre)
        when {
            shown.isEmpty() && genre != null -> content.addView(design.state(Icon.Layers, getString(R.string.discover_filter_empty), getString(R.string.discover_filter_empty_body), getString(R.string.discover_reset)) { genre = null; draw(true) }, design.lp(top = Space.LG))
            shown.isEmpty() && query.isNotEmpty() -> content.addView(design.state(Icon.Search, getString(R.string.discover_nothing, query), getString(R.string.lib_search_none)), design.lp(top = Space.LG))
            shown.isEmpty() && look == LibraryCore.View.SOON -> content.addView(design.state(Icon.Calendar, getString(R.string.lib_soon_empty), getString(R.string.lib_soon_empty_body)), design.lp(top = Space.LG))
            shown.isEmpty() && look == LibraryCore.View.MISSING -> content.addView(design.state(Icon.Check, getString(R.string.series_nothing_missing), getString(R.string.series_wanted_empty_body)), design.lp(top = Space.LG))
            shown.isEmpty() -> content.addView(design.state(Icon.Video, getString(R.string.lib_empty), getString(R.string.series_empty_body), getString(R.string.lib_go_discover)) { openTab(Tab.DISCOVER) }, design.lp(top = Space.LG))
            look == LibraryCore.View.SOON -> for ((part, list) in LibraryCore.agenda(shown, now)) {
                content.addView(design.header(getString(PARTS.getValue(part))))
                titles(list, now, dated = true)
            }
            else -> titles(shown, now)
        }
        if (fresh) design.appear(content)
    }

    private fun drawChips(all: List<Entry>) {
        chips.removeAllViews()
        if (all.isEmpty()) return
        val n = LibraryCore.counts(all, type)
        // A view with nothing in it is only there while it is the chosen one.
        chips.addView(design.strip(VIEWS.filter { (v, _) -> v == look || v == LibraryCore.View.ALL || v == LibraryCore.View.SOON || n.getValue(v) > 0 }.map { (v, label) ->
            design.chip("${getString(label)}  ${n.getValue(v)}", on = v == look) { if (v != look) { look = v; draw(true) } }
        } + listOfNotNull(genre?.let { g -> design.chip(genreName(g), Icon.Close, on = true) { genre = null; draw(true) } })))
    }

    private fun titles(list: List<Entry>, now: Long, dated: Boolean = false) =
        if (cfg.libraryLines) design.titleLines(content, list.map { line(it, now, dated) })
        else design.posterGrid(content, list.map { e -> line(e, now, true).let { l -> GridItem(e.name, l.state, e.poster.ifEmpty { null }, l.icon.takeIf { e.here && l.tone == Tone.Success }, more = l.more, followed = e.tracked && e.active, seen = e.seen, onClick = l.onClick) } })

    private fun line(e: Entry, now: Long, dated: Boolean): TitleItem {
        val minutes = Regex("(\\d+) ?min\\w*\\.?").matchEntire(e.runtime)?.let { getString(R.string.title_minutes, it.groupValues[1]) }
        val about = listOfNotNull(if (type == null) getString(if (e.movie) R.string.discover_movie else R.string.discover_show) else null, e.year.takeIf { it > 0 }?.toString(), minutes, e.rating.takeIf { it.isNotEmpty() }?.let { "★ $it" },
            getString(R.string.mark_followed).takeIf { e.tracked && e.active }, if (e.seen == 0) null else getString(if (e.seen == 2) R.string.ep_watched else R.string.mark_begun)).joinToString(" · ")
        val value = when { dated -> inDays(e.day, now); !e.movie && e.total > 0 -> "${e.have}/${e.total}"; else -> inDays(e.day, now).takeIf { e.waiting } }
        val (icon, state, tone) = if (e.movie) movieState(e, now) else showState(e, now, !dated)
        return TitleItem(e.name, about, icon, state, tone, e.poster.ifEmpty { null }, if (!e.movie && e.total > 0 && !dated) e.have.toFloat() / e.total else null, e.coming, value, { actions(e) }) { openTitle(e.type, e.id, e.name, e.year, e.poster) }
    }

    private fun movieState(e: Entry, now: Long): Triple<Icon?, String, Tone?> = when {
        e.status == "downloading" -> Triple(Icon.Download, statusText("downloading"), Tone.Primary)
        e.here -> Triple(Icon.Check, getString(R.string.series_st_have), Tone.Success)
        !e.active -> Triple(Icon.Pause, getString(R.string.lib_paused), null)
        !e.out -> Triple(Icon.Calendar, outText(e.home, e.cinema, now), if (e.home > 0) Tone.Primary else null)
        else -> Triple(Icon.Search, statusText("wanted"), Tone.Warning)
    }

    private fun showState(e: Entry, now: Long, all: Boolean): Triple<Icon?, String, Tone?> {
        if (!e.tracked) return Triple(Icon.Check, resources.getQuantityString(R.plurals.lib_episodes_n, e.have, e.have), Tone.Success)
        if (!e.active) return Triple(Icon.Pause, getString(R.string.lib_paused), null)
        if (e.downloading > 0) return Triple(Icon.Download, resources.getQuantityString(R.plurals.home_downloading, e.downloading, e.downloading), Tone.Primary)
        val missing = e.missing.takeIf { it > 0 && (all || e.next == 0L) }?.let { resources.getQuantityString(R.plurals.lib_missing_n, it, it) }
        val next = e.next.takeIf { it > 0 }?.let { partText(e.nextPart, it, short = true) }
        return when {
            next != null -> Triple(Icon.Calendar, listOfNotNull(next, missing).joinToString(" · "), Tone.Primary)
            missing != null -> Triple(Icon.Search, missing, Tone.Warning)
            e.ended -> Triple(Icon.Check, getString(R.string.lib_ended), Tone.Success)
            else -> Triple(Icon.Clock, getString(R.string.lib_no_next), null)
        }
    }

    /** What can be done with a title without opening it. */
    private fun actions(e: Entry) {
        val s = design.sheet(e.name, listOfNotNull(if (e.nextTitle != null) getString(R.string.lib_part_next, "${e.nextPart} · ${e.nextTitle}") else null, line(e, System.currentTimeMillis(), true).state).joinToString("\n"))
        val api = if (e.movie) "movies" else "series"; val id = JSONObject().put("id", e.id)
        fun row(icon: Icon, label: Int, go: () -> Unit) = s.body.addView(design.listRow(icon, getString(label), null, Trailing.None) { s.close(); go() }.view)
        fun call(path: String, body: JSONObject, done: (JSONObject) -> Unit = {}) = mediaCall("POST", "$api/$path", body = body) { r -> r.onFailure { design.snackbar(it.text(), long = true) }.onSuccess { done(it); load() } }
        if (e.lacks) row(Icon.Search, R.string.series_ep_search) { call("search", id) { o ->
            val n = o.optInt("queued")
            design.snackbar(if (n == 0) getString(R.string.series_nothing_missing) else if (MediaHost.instance == null) getString(R.string.series_server_off) else resources.getQuantityString(R.plurals.searching_for, n, n), long = true)
        } }
        if (e.tracked) {
            row(if (e.active) Icon.Pause else Icon.Play, if (e.active) R.string.lib_pause else R.string.lib_resume) { call("set", id.put("monitored", !e.active)) }
            row(Icon.Close, R.string.series_stop) { design.confirm(getString(R.string.series_stop_title, e.name), getString(R.string.series_stop_body), getString(R.string.series_stop), destructive = true) { call("remove", id) } }
        } else if (OrganizerCore.IMDB.matches(e.id)) row(Icon.Bookmark, if (e.movie) R.string.movie_monitor else R.string.series_monitor) {
            FollowUi(this, design).start(FollowUi.Title(e.type, e.id, e.name, e.year, e.poster)) { load() }
        }
        row(Icon.Info, R.string.dl_details) { openTitle(e.type, e.id, e.name, e.year, e.poster) }
        s.show()
    }

    /** Lines for what goes on: files waiting for the user, and downloads. */
    private fun loadNotices() = mediaCall("GET", "library") { r ->
        notices.removeAllViews()
        val o = r.getOrNull() ?: return@mediaCall
        val waiting = o.optJSONObject("organizer")?.objects("review")?.size ?: 0
        if (waiting > 0) notices.addView(design.banner(Tone.Warning, Icon.Info, resources.getQuantityString(R.plurals.notice_review_body, waiting, waiting), null, getString(R.string.lib_show)) {
            startActivity(Intent(this, OrganizerActivity::class.java))
        }.view, design.lp(bottom = Space.SM))
        val active = o.objects("requests").count { it.optString("state") in setOf("downloading", "downloaded") }
        if (active > 0) notices.addView(design.banner(Tone.Primary, Icon.Download, getString(R.string.lib_downloading_n, active), o.text("hold")?.let { getString(holdText(it)) }, getString(R.string.lib_show)) {
            openTab(Tab.DOWNLOADS)
        }.view, design.lp(bottom = Space.MD))
    }

    private companion object {
        val VIEWS = listOf(LibraryCore.View.ALL to R.string.discover_all, LibraryCore.View.SOON to R.string.lib_view_soon, LibraryCore.View.FOLLOWED to R.string.lib_view_followed,
            LibraryCore.View.MISSING to R.string.lib_view_missing, LibraryCore.View.HERE to R.string.lib_view_here)
        val PARTS = mapOf(Part.TODAY to R.string.home_today, Part.TOMORROW to R.string.home_tomorrow, Part.WEEK to R.string.part_week, Part.MONTH to R.string.part_month, Part.LATER to R.string.part_later, Part.NO_DAY to R.string.part_no_day)
    }
}
