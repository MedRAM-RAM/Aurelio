package com.aurel.home

import android.content.Intent
import android.os.Bundle
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONObject

/** The movies and shows in your library. Downloads, the organizer and the Stremio addon are under Settings. */
class LibraryActivity : MobileActivity() {
    private lateinit var content: LinearLayout
    private lateinit var downloads: LinearLayout
    private var subtitle: TextView? = null
    private var filter = 0
    private var generation = 0
    private var query = ""
    private var index: List<LibraryIndex.Item>? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val page = design.page(LibraryActivity::class.java, getString(R.string.nav_library), " ")
        subtitle = page.findViewWithTag("subtitle")
        design.topAction(Icon.Tune, getString(R.string.org_title)) { startActivity(Intent(this, OrganizerActivity::class.java)) }
        downloads = design.column(); page.addView(downloads)
        val search=design.search(page,getString(R.string.media_filter_library))
        search.edit.addTextChangedListener(object: android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?,start:Int,count:Int,after:Int) {}
            override fun afterTextChanged(s: android.text.Editable?) {}
            override fun onTextChanged(s: CharSequence?,start:Int,before:Int,count:Int) {
                query=s.toString().trim()
                if (::content.isInitialized) load()
            }
        })
        val seg = design.segmented(listOf(getString(R.string.discover_all), getString(R.string.discover_movies), getString(R.string.discover_shows), getString(R.string.series_tab)), 0) { filter = it; search.view.setVisibleIfChanged(it != 3); load() }
        page.addView(seg.view, design.lp(top = Space.MD, bottom = Space.SM))
        content = design.column(); page.addView(content)
        if (savedInstanceState == null) design.enter(page)
    }

    override fun onResumeUnlocked() { index=null; load(); checkDownloads() }

    private fun load() {
        val mine=++generation
        if (filter == 3) return loadSeries(mine)
        index?.let { display(it); return }
        background({ LibraryIndex.scan(MediaHost.dirs(this)) }) { r ->
            if(mine!=generation) return@background
            content.removeAllViews()
            r.onFailure { content.addView(design.state(Icon.Alert, getString(R.string.discover_failed), it.text(), tone = Tone.Error)) }
            r.onSuccess { all -> index=all; display(all) }
        }
    }

    private fun display(all: List<LibraryIndex.Item>) {
        content.removeAllViews()
        val movies = all.count { it.type == "movie" }; val shows = all.count { it.type == "series" }
        subtitle?.text = getString(R.string.lib_counts_short, movies, shows)
        val items = all.filter {
            (filter == 0 || (filter == 1 && it.type == "movie") || (filter == 2 && it.type == "series")) &&
                (it.name.contains(query,ignoreCase=true) || it.year?.toString()==query)
        }
        if (items.isEmpty() && query.isNotEmpty()) {
            content.addView(design.state(Icon.Search,getString(R.string.media_empty_matches),query))
            return
        }
        if (items.isEmpty()) {
            val panel=android.widget.FrameLayout(this)
            panel.background=design.shape(design.p.surfaceContainer,Shape.XL)
            panel.clipToOutline=true
            panel.addView(Horizon(this))
            panel.addView(design.fade(0x11000000,0x00000000,0x66000000,0xf2090912.toInt()))
            val words=design.column().apply {
                gravity=android.view.Gravity.CENTER_HORIZONTAL
                setPadding(design.dp(16),design.dp(110),design.dp(16),design.dp(18))
            }
            words.addView(design.text(getString(R.string.lib_empty),TypeStyle.TitleLarge,android.graphics.Color.WHITE).apply {
                gravity=android.view.Gravity.CENTER
            })
            words.addView(design.text(getString(R.string.lib_empty_body),TypeStyle.BodyMedium,android.graphics.Color.WHITE).apply {
                gravity=android.view.Gravity.CENTER
            },design.lp(top=4))
            words.addView(design.button(getString(R.string.lib_go_discover),icon=Icon.Search) {
                startActivity(Intent(this, DiscoverActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP))
            }.apply { paint(android.graphics.Color.WHITE,android.graphics.Color.BLACK) },design.lp(-2,-2,top=14))
            panel.addView(words,android.widget.FrameLayout.LayoutParams(-1,-2,android.view.Gravity.BOTTOM))
            content.addView(panel,design.lp(top=12))
            content.addView(design.listRow(Icon.Folder,getString(R.string.org_title),getString(R.string.org_body)) {
                startActivity(Intent(this, OrganizerActivity::class.java))
            }.view,design.lp(top=12))
            return
        }
        design.posterGrid(content, items.map { i ->
            GridItem(i.name, i.year?.toString(), LibraryIndex.poster(i)) { open(i) }
        })
    }

    /** The monitored shows: quick links to the calendar, what is wanted, the history and imports, then the shows with how many episodes are in. */
    private fun loadSeries(mine: Int) {
        content.removeAllViews()
        content.addView(design.loading(getString(R.string.title_loading)))
        mediaCall("GET", "series/list") { r ->
            if(mine!=generation) return@mediaCall
            content.removeAllViews()
            r.onFailure { content.addView(design.state(Icon.Alert, getString(R.string.discover_failed), it.text(), tone = Tone.Error)) }
            r.onSuccess { o ->
                val list = o.getJSONArray("series").let { a -> (0 until a.length()).map { a.getJSONObject(it) } }
                subtitle?.text = getString(R.string.series_counts, list.size, list.sumOf { it.getJSONObject("counts").optInt("missing") })
                val chips = android.widget.HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
                val row = design.row()
                listOf(R.string.series_chip_calendar to Icon.Calendar, R.string.series_chip_wanted to Icon.Search, R.string.series_chip_history to Icon.Clock, R.string.series_chip_import to Icon.Plus)
                    .forEachIndexed { i, (label, icon) -> row.addView(design.chip(getString(label), icon) { startActivity(Intent(this, SeriesActivity::class.java).putExtra("tab", i)) }, design.lp(-2, -2, end = Space.SM)) }
                chips.addView(row); content.addView(chips)
                if (MediaHost.instance == null) content.addView(design.banner(Tone.Warning, Icon.Server, getString(R.string.series_server_off)).view, design.lp(bottom = Space.SM))
                if (list.isEmpty()) {
                    content.addView(design.state(Icon.Bookmark, getString(R.string.series_empty), getString(R.string.series_empty_body), getString(R.string.lib_go_discover)) {
                        startActivity(Intent(this, DiscoverActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP))
                    }, design.lp(top = Space.LG))
                    return@onSuccess
                }
                design.posterGrid(content, list.map { s ->
                    val c = s.getJSONObject("counts")
                    GridItem(s.optString("name"), getString(R.string.series_card_have, c.optInt("have"), c.optInt("total")), s.optString("poster").ifEmpty { null }) {
                        startActivity(Intent(this, TitleActivity::class.java).putExtra("type", "series").putExtra("id", s.optString("id"))
                            .putExtra("name", s.optString("name")).putExtra("year", s.optInt("year", 0)).putExtra("poster", s.optString("poster")))
                    }
                })
            }
        }
    }

    private fun open(i: LibraryIndex.Item) {
        val files = i.orderedFiles()
        val choices = files.map { it.nameWithoutExtension to null } + if (i.imdb != null) listOf(getString(R.string.title_choose_stream) to "") else emptyList()
        design.choose(i.name, choices, -1) { index ->
            if (index == files.size) details(i) else CinemaActivity.local(this, files, index)
        }
    }

    private fun details(i: LibraryIndex.Item) {
        if (i.imdb == null) return design.snackbar(getString(R.string.lib_no_details))
        startActivity(Intent(this, TitleActivity::class.java).putExtra("type", i.type).putExtra("id", i.imdb)
            .putExtra("name", i.name).putExtra("year", i.year ?: 0).putExtra("poster", LibraryIndex.poster(i).orEmpty()))
    }

    /** A line when something is downloading, leading to the downloads list. */
    private fun checkDownloads() {
        mediaCall("GET", "library") { r ->
            downloads.removeAllViews()
            val reqs = r.getOrNull()?.optJSONArray("requests") ?: return@mediaCall
            val active = (0 until reqs.length()).count { reqs.getJSONObject(it).optString("state") in setOf("downloading", "downloaded") }
            if (active > 0) downloads.addView(design.banner(Tone.Primary, Icon.Download, getString(R.string.lib_downloading_n, active), null, getString(R.string.lib_show)) {
                startActivity(Intent(this, DownloadsActivity::class.java))
            }.view, design.lp(bottom = Space.MD))
        }
    }
}


fun LibraryIndex.Item.orderedFiles() = videos.entries.sortedWith(
    compareBy({ it.key.substringBefore(":").toIntOrNull() ?: 0 }, { it.key.substringAfter(":").toIntOrNull() ?: 0 })
).map { it.value }.distinct()
