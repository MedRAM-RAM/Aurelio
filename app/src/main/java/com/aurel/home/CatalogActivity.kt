package com.aurel.home

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import com.aurel.home.DiscoverCore.Shelf
import com.aurel.home.StremioCore.MetaPreview
import org.json.JSONObject

/** All of one shelf: its genres to choose from, filters, and more titles as long as one goes on scrolling. */
class CatalogActivity : MobileActivity() {
    private lateinit var titles: DiscoverUi
    private lateinit var shelf: Shelf
    private lateinit var genres: LinearLayout
    private lateinit var bar: LinearLayout
    private lateinit var body: LinearLayout
    private lateinit var wall: PosterWall
    private lateinit var foot: FlowBar
    private var filters = DiscoverCore.Filters()
    private val items = mutableListOf<MetaPreview>()
    private var skip = 0
    private var token = 0
    private var loading = false
    private var more = true

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        shelf = DiscoverCore.shelf(JSONObject(savedInstanceState?.getString("shelf") ?: intent.getStringExtra("shelf") ?: "{}"))
        titles = DiscoverUi(this, design)
        val page = design.page(null, titles.shelfName(shelf), subtitle(), back = true)
        design.topAction(Icon.Tune, getString(R.string.discover_options)) { titles.options { wall = PosterWall(design); drawAll() } }
        genres = design.column(); page.addView(genres)
        bar = design.column(); page.addView(bar)
        body = design.column(); page.addView(body)
        foot = FlowBar(this, design.p).apply { fraction = null; visibility = View.INVISIBLE }
        page.addView(foot, design.lp(top = Space.XL, bottom = Space.LG))
        wall = PosterWall(design)
        design.scroll?.onScroll { near() }
        drawGenres(); drawBar(); restart()
    }

    override fun onSaveInstanceState(out: Bundle) { super.onSaveInstanceState(out); out.putString("shelf", shelf.json().toString()) }
    override fun onResumeUnlocked() = titles.refresh { if (items.isNotEmpty()) drawAll() }

    private fun subtitle() = getString(when (shelf.type) { "series" -> R.string.discover_shows; StremioCore.ANIME -> R.string.discover_anime; else -> R.string.discover_movies }) + " · " + shelf.addon

    private fun drawGenres() {
        genres.removeAllViews()
        if (shelf.genres.isEmpty()) return
        val choices = (if (shelf.genreRequired) emptyList() else listOf<String?>(null)) + shelf.genres
        val chips = choices.map { g ->
            design.chip(g?.let(titles::genreName) ?: getString(R.string.discover_all_genres), on = g == shelf.genre) {
                if (g == shelf.genre) return@chip
                shelf = shelf.copy(genre = g)
                design.headline(titles.shelfName(shelf)); drawGenres(); restart()
            }
        }
        val strip = design.strip(chips) as HorizontalScrollView
        genres.addView(strip)
        // The chosen one in sight.
        strip.post { chips.getOrNull(choices.indexOf(shelf.genre))?.let { strip.scrollTo(it.left - (strip.width - it.width) / 2, 0) } }
    }

    private fun drawBar() { bar.removeAllViews(); bar.addView(titles.filters(filters) { filters = it; drawBar(); drawAll(); near() }) }

    private fun restart() {
        token++; items.clear(); skip = 0; more = true; loading = false
        body.removeAllViews(); body.addView(wall.view); wall.wait()
        design.scroll?.scrollTo(0, 0)
        load()
    }

    private fun shown() = DiscoverCore.refine(items, filters, titles.hidden)

    private fun drawAll() {
        body.removeAllViews()
        val list = shown()
        if (list.isEmpty() && !more) {
            body.addView(design.state(Icon.Tune, getString(if (items.isEmpty()) R.string.discover_empty_catalog else R.string.discover_filter_empty), if (items.isEmpty()) "" else getString(R.string.discover_filter_empty_body),
                if (filters.count > 0) getString(R.string.discover_reset) else null) { filters = DiscoverCore.Filters(); drawBar(); drawAll() }, design.lp(top = Space.LG))
            return
        }
        body.addView(wall.view); wall.set(list.map { titles.item(it) })
        body.post(::near)
    }

    /** The end is in sight: fetch the next page. */
    private fun near() {
        val s = design.scroll ?: return
        if (more && !loading && s.height > 0 && s.below(foot) < s.height) load()
    }

    private fun load() {
        val mine = token; val first = skip == 0
        loading = true
        foot.visibility = if (first) View.INVISIBLE else View.VISIBLE
        mediaCall("GET", "discover/browse", buildMap {
            put("url", shelf.url); put("type", shelf.type); put("id", shelf.id); put("skip", skip.toString()); shelf.genre?.let { put("genre", it) }
        }) { r ->
            if (mine != token) return@mediaCall
            loading = false; foot.visibility = View.INVISIBLE
            r.onFailure {
                if (first) { body.removeAllViews(); body.addView(design.state(Icon.Alert, getString(R.string.discover_failed), it.text(), getString(R.string.common_try_again), Tone.Error, ::restart), design.lp(top = Space.LG)) }
                else { more = false; design.snackbar(it.text(), getString(R.string.common_try_again), long = true) { more = true; load() } }
            }
            r.onSuccess { o ->
                val page = titles.titles(o); val before = items.size
                skip = o.optInt("next", skip + page.size)
                val added = DiscoverCore.appendPage(items, page)
                // A page of an anime list can hold only seasons of shows that are here already.
                more = (added || o.has("next")) && (if (o.has("more")) o.optBoolean("more") else page.size >= 20)
                if (first || filters.sort != DiscoverCore.Sort.DEFAULT || !more && shown().isEmpty()) { drawAll(); if (first) design.enter(wall.view) }
                else { wall.add(DiscoverCore.refine(items.subList(before, items.size), filters, titles.hidden).map { titles.item(it) }); body.post(::near) }
            }
        }
    }

    companion object {
        fun intent(ctx: Context, shelf: Shelf): Intent = Intent(ctx, CatalogActivity::class.java).putExtra("shelf", shelf.json().toString())
    }
}
