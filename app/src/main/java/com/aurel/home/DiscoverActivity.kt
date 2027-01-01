package com.aurel.home

import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import com.aurel.home.DiscoverCore.Shelf
import com.aurel.home.StremioCore.MetaPreview

/**
 * Something to watch: the addons' catalogs as shelves with the best on top, one search over movies and shows, and what
 * was saved for later. A title opens [TitleActivity], a shelf [CatalogActivity].
 */
class DiscoverActivity : MobileActivity() {
    private val p get() = design.p
    private val ui = Handler(Looper.getMainLooper())
    private lateinit var cfg: Config
    private lateinit var titles: DiscoverUi
    private lateinit var search: MobileUi.SearchBox
    private lateinit var working: FlowBar
    private lateinit var recent: LinearLayout
    private lateinit var modes: MobileUi.Segmented
    private lateinit var body: LinearLayout

    /** [MOVIES], [SHOWS], [ANIME] or [LATER]: saved for later. */
    private var mode = MOVIES
    private val type get() = when (mode) { SHOWS -> "series"; ANIME -> StremioCore.ANIME; else -> "movie" }
    private var query = ""
    /** Counts what was asked for: an answer to an older question is dropped. */
    private var token = 0
    private var filters = DiscoverCore.Filters()
    private var found: List<MetaPreview> = emptyList()
    /** null while they load. */
    private var catalogs: List<Shelf>? = null
    private var trouble: String? = null
    private var savedCount = 0

    /** A part of the page that loads when it comes near the screen. */
    private class Slot(val box: LinearLayout, val load: (LinearLayout) -> Unit) { var started = false }
    private val slots = mutableListOf<Slot>()
    private val loaded = HashMap<String, List<MetaPreview>>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        cfg = Config(this)
        titles = DiscoverUi(this, design).also { it.savedChanged = ::redraw }
        mode = savedInstanceState?.getInt("mode") ?: MOVIES
        val page = design.page(DiscoverActivity::class.java, getString(R.string.discover_say))
        design.topAction(Icon.Sparkle, getString(R.string.discover_surprise)) { surprise() }
        design.topAction(Icon.Tune, getString(R.string.discover_options)) { titles.options(::redraw) }

        search = design.searchBox(getString(R.string.discover_search_hint), ::typed) { ui.removeCallbacksAndMessages(null); remember(); search.hideKeyboard(); look() }
        search.edit.setOnFocusChangeListener { _, on -> search.view.isActivated = on; drawRecent() }
        page.addView(search.view, design.lp(top = Space.MD))
        working = FlowBar(this, p).apply { fraction = null; visibility = View.INVISIBLE }
        page.addView(working, design.lp(top = Space.XS, bottom = Space.XS))
        recent = design.column(); page.addView(recent)
        modes = design.segmented(listOf(R.string.discover_movies, R.string.discover_shows, R.string.discover_anime, R.string.discover_later).map(::getString), mode) { i ->
            mode = i; filters = DiscoverCore.Filters()
            search.edit.hint = getString(if (i == LATER) R.string.discover_saved_search else R.string.discover_search_hint)
            draw()
        }
        page.addView(modes.view, design.lp(bottom = Space.SM))
        body = design.column(); page.addView(body)
        design.scroll?.onScroll { wake() }
        if (savedInstanceState == null) design.enter(page)
        draw()
    }

    override fun onSaveInstanceState(out: Bundle) { super.onSaveInstanceState(out); out.putInt("mode", mode) }
    override fun onDestroy() { ui.removeCallbacksAndMessages(null); super.onDestroy() }

    /** Coming back from the addons, a title or the settings: only what changed there is drawn again. */
    override fun onResumeUnlocked() {
        val saved = cfg.watchLater.size
        if (saved != savedCount) { savedCount = saved; redraw() }
        mediaCall("GET", "discover/catalogs") { r ->
            r.onFailure { if (catalogs == null) { catalogs = emptyList(); trouble = it.text(); if (atHome) draw() } }
            r.onSuccess { o ->
                val fresh = o.objects("catalogs").map(DiscoverCore::shelf)
                if (fresh == catalogs && trouble == null) return@onSuccess
                catalogs = fresh; trouble = null
                if (atHome) draw()
            }
        }
        titles.refresh(::redraw)
    }

    override fun onBack(): Boolean {
        if (query.isEmpty() && search.value.isEmpty()) return false
        search.edit.text.clear(); search.hideKeyboard()
        return true
    }

    private val atHome get() = mode != LATER && query.isEmpty()

    // --- search -----------------------------------------------------------------------------------

    private fun typed(text: String) {
        if (!::body.isInitialized) return
        drawRecent()
        ui.removeCallbacksAndMessages(null)
        when {
            mode == LATER -> { query = text; draw() }
            text.length < 2 -> { working.visibility = View.INVISIBLE; if (query.isNotEmpty()) { query = ""; token++; draw() } }
            else -> ui.postDelayed(::look, 450)
        }
    }

    private fun remember() { if (mode != LATER && search.value.isNotEmpty()) cfg.searchHistory = DiscoverCore.remember(cfg.searchHistory, search.value); drawRecent() }

    /** Asks for movies and shows at once; until the answer is there the page stays as it is. */
    private fun look() {
        val q = search.value
        if (mode == LATER || q.isEmpty()) return
        if (query.isEmpty()) filters = DiscoverCore.Filters()
        query = q
        val mine = ++token
        working.visibility = View.VISIBLE
        mediaCall("GET", "discover/search", mapOf("q" to q)) { r ->
            if (mine != token) return@mediaCall
            working.visibility = View.INVISIBLE
            r.onFailure { say(getString(R.string.discover_failed), it.text(), getString(R.string.common_try_again), ::look) }
            r.onSuccess { o ->
                found = DiscoverCore.rank(titles.titles(o), q)
                when {
                    found.isNotEmpty() -> { drawFound(); design.enter(body) }
                    !o.optBoolean("searchable", true) -> noAddon()
                    else -> say(getString(R.string.discover_nothing, q), getString(R.string.discover_nothing_body))
                }
            }
        }
    }

    private fun drawFound() {
        clear()
        body.addView(titles.filters(filters) { filters = it; drawFound() })
        val shown = DiscoverCore.refine(found, filters)
        if (shown.isEmpty()) return nothingLeft { drawFound() }
        val parts = listOf("movie" to R.string.discover_movies, "series" to R.string.discover_shows).let { if (mode == SHOWS || mode == ANIME) it.reversed() else it }
        for ((t, name) in parts) {
            val list = shown.filter { it.type == t }
            if (list.isEmpty()) continue
            body.addView(design.header("${getString(name)} · ${list.size}"))
            design.posterGrid(body, list.map { titles.item(it, ::remember) })
        }
    }

    /** The last searches, while the field waits for words. */
    private fun drawRecent() {
        recent.removeAllViews()
        val history = cfg.searchHistory
        if (mode == LATER || history.isEmpty() || !search.edit.hasFocus() || search.value.isNotEmpty()) return
        val chips = history.map { q -> design.chip(q, Icon.Clock) { search.set(q); ui.removeCallbacksAndMessages(null); search.hideKeyboard(); look() } } +
            design.chip(getString(R.string.discover_clear_history), Icon.Close) { cfg.searchHistory = emptyList(); drawRecent() }
        recent.addView(design.strip(chips))
        recent.addView(View(this), design.lp(h = design.dp(Space.SM)))
    }

    // --- the page ---------------------------------------------------------------------------------

    private fun clear() { body.removeAllViews(); slots.clear() }

    private fun draw() {
        if (mode != LATER && query.isNotEmpty()) { if (found.isNotEmpty()) drawFound() else look(); return }
        token++
        working.visibility = View.INVISIBLE
        if (mode == LATER) drawSaved() else drawHome()
    }

    /** The same again, where the user is. */
    private fun redraw() {
        savedCount = cfg.watchLater.size
        if (!atHome && mode != LATER) { if (found.isNotEmpty()) drawFound(); return }
        val scroll = design.scroll ?: return
        val y = scroll.scrollY
        draw()
        body.viewTreeObserver.addOnPreDrawListener(object : android.view.ViewTreeObserver.OnPreDrawListener {
            override fun onPreDraw(): Boolean { body.viewTreeObserver.removeOnPreDrawListener(this); scroll.scrollTo(0, y); return true }
        })
    }

    private fun say(title: String, text: String, action: String? = null, go: (() -> Unit)? = null) {
        clear(); body.addView(design.state(Icon.Search, title, text, action, action = go), design.lp(top = Space.LG))
    }

    private fun noAddon() = say(getString(R.string.discover_no_catalog), getString(R.string.discover_no_catalog_body), getString(R.string.addons_title)) { startActivity(Intent(this, AddonsActivity::class.java)) }

    private fun nothingLeft(again: () -> Unit) {
        body.addView(design.state(Icon.Tune, getString(R.string.discover_filter_empty), getString(R.string.discover_filter_empty_body), getString(R.string.discover_reset)) { filters = DiscoverCore.Filters(); again() }, design.lp(top = Space.LG))
    }

    private fun drawSaved() {
        clear()
        val saved = cfg.watchLater
        if (saved.isEmpty()) return say(getString(R.string.discover_later_empty), getString(R.string.discover_later_empty_body))
        body.addView(titles.filters(filters) { filters = it; drawSaved() })
        val shown = DiscoverCore.refine(DiscoverCore.searchSaved(saved, query), filters)
        if (shown.isEmpty()) return if (query.isEmpty()) nothingLeft(::drawSaved) else say(getString(R.string.discover_nothing, query), getString(R.string.discover_nothing_body))
        design.posterGrid(body, shown.map { titles.item(it) })
    }

    private fun drawHome() {
        clear()
        val all = catalogs
        if (all == null) {
            body.addView(Skeleton(this, p, Shape.LG), design.lp(h = design.dp(HERO), top = Space.SM, bottom = Space.XXL))
            repeat(2) { body.addView(design.posterRowWait(), design.lp(top = Space.LG, start = -Space.GUTTER, end = -Space.GUTTER)) }
            return
        }
        trouble?.let { return say(getString(R.string.discover_failed), it, getString(R.string.common_try_again)) { trouble = null; catalogs = null; draw(); onResumeUnlocked() } }
        val saved = cfg.watchLater
        val liked = (saved + loaded.values.flatten().filter { it.id in titles.have }).filter { it.type == type }.flatMap { it.genres }
        val rows = DiscoverCore.shelves(all, type, liked)
        if (rows.isEmpty()) return noAddon()
        val mine = token
        // Every genre one tap away, as the addon has them.
        val genres = DiscoverCore.genreChoices(all, type, liked)
        if (genres.isNotEmpty()) {
            body.addView(design.strip(genres.map { g -> design.chip(titles.genreName(g.genre!!)) { startActivity(CatalogActivity.intent(this, g)) } }), design.lp(bottom = Space.XS))
        }

        val first = rows.first()
        slot { box ->
            box.addView(Skeleton(this, p, Shape.LG), design.lp(h = design.dp(HERO), top = Space.SM, bottom = Space.XL))
            box.addView(design.posterRowWait())
            titlesOf(first) { r ->
                if (mine != token) return@titlesOf
                r.onFailure { say(getString(R.string.discover_failed), it.text(), getString(R.string.common_try_again), ::draw) }
                r.onSuccess { list ->
                    box.removeAllViews()
                    val best = DiscoverCore.heroes(list, titles.have)
                    if (best.isNotEmpty()) box.addView(hero(best))
                    shelf(box, titles.shelfName(first), list.filter { it !in best }) { startActivity(CatalogActivity.intent(this, first)) }
                }
            }
        }
        val later = saved.filter { it.type == type && it.id !in titles.have }
        if (later.isNotEmpty()) slot { box -> shelf(box, getString(R.string.discover_later), later) { modes.select(LATER, notify = true) } }
        slot { box -> because(box, mine) }
        for (s in rows.drop(1)) slot { box ->
            val head = design.shelfHeader(titles.shelfName(s)) { startActivity(CatalogActivity.intent(this, s)) }
            box.addView(head, design.lp(top = Space.LG)); box.addView(design.posterRowWait())
            titlesOf(s) { r ->
                if (mine != token) return@titlesOf
                box.removeAllViews()
                shelf(box, titles.shelfName(s), r.getOrDefault(emptyList())) { startActivity(CatalogActivity.intent(this, s)) }
                body.post(::wake)
            }
        }
        body.post(::wake)
    }

    private fun slot(load: (LinearLayout) -> Unit) { val box = design.column(); body.addView(box); slots += Slot(box, load) }

    /** Loads the parts that are on the screen or about to be. */
    private fun wake() {
        val scroll = design.scroll ?: return
        if (scroll.height == 0) { if (slots.any { !it.started }) body.postDelayed(::wakeOnce, 60); return }
        for (s in slots.toList()) if (!s.started && s.box.parent != null && scroll.below(s.box) < scroll.height / 2) { s.started = true; s.load(s.box) }
    }
    private fun wakeOnce() = wake()

    private fun titlesOf(s: Shelf, done: (Result<List<MetaPreview>>) -> Unit) {
        loaded[s.key]?.let { return done(Result.success(it)) }
        mediaCall("GET", "discover/browse", buildMap { put("url", s.url); put("type", s.type); put("id", s.id); s.genre?.let { put("genre", it) } }) { r ->
            done(r.map { o -> titles.titles(o).also { if (it.isNotEmpty()) loaded[s.key] = it } })
        }
    }

    private fun shelf(box: LinearLayout, name: String, list: List<MetaPreview>, all: (() -> Unit)?) {
        val shown = list.filter { it.id !in titles.hidden }.take(20)
        if (shown.isEmpty()) return
        box.addView(design.shelfHeader(name, if (all != null) getString(R.string.discover_all) else null, all), design.lp(top = Space.LG, bottom = Space.XS))
        val row = design.posterRow(shown.map { titles.item(it) })
        box.addView(row)
        design.appear(row)
    }

    /** Titles like one that is in the library: another one each time the app starts. */
    private fun because(box: LinearLayout, mine: Int) = background({
        val own = MediaHost.engine(this).library.items(5 * 60_000).filter { it.type == type && it.imdb != null }.sortedByDescending { it.added }.take(12)
        own.getOrNull(PICK % own.size.coerceAtLeast(1))
    }) { r ->
        val like = r.getOrNull() ?: return@background
        val key = "like|${like.imdb}"
        fun show(list: List<MetaPreview>) { if (mine == token) shelf(box, getString(R.string.discover_because, like.name), list.filter { it.id !in titles.have }, null) }
        loaded[key]?.let { return@background show(it) }
        mediaCall("GET", "discover/similar", mapOf("type" to like.type, "id" to like.imdb!!)) { s -> s.onSuccess { o -> val l = titles.titles(o); loaded[key] = l; show(l) } }
    }

    // --- the best of it -----------------------------------------------------------------------------

    private fun hero(list: List<MetaPreview>): View {
        val box = design.column()
        val marks = PageDots(this, p, list.size)
        val w = design.contentWidth - design.dp(if (list.size > 1) 28 else 0)
        val row = SnapRow(this, design.dp(Space.MD)) { marks.go(it) }
        for (m in list) row.add(heroCard(m, w), w, design.dp(HERO))
        box.addView(row); design.bleed(row)
        if (list.size > 1) box.addView(marks, design.lp(-2, -2, top = Space.SM).apply { gravity = Gravity.CENTER_HORIZONTAL })
        design.appear(row)
        return box
    }

    private fun heroCard(m: MetaPreview, w: Int): View = FrameLayout(this).apply {
        background = design.shape(p.surfaceHighest, Shape.XL); outlineProvider = android.view.ViewOutlineProvider.BACKGROUND; clipToOutline = true
        // Wider than its card, for it moves a little when the cards are pushed along.
        addView(ImageView(this@DiscoverActivity).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP; scaleX = 1.14f; scaleY = 1.14f; importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            Posters.load(m.background, this, w)
        }, FrameLayout.LayoutParams(-1, -1))
        addView(View(this@DiscoverActivity).apply {
            background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(Color.TRANSPARENT, 0x59000000, 0xD9000000.toInt()))
        }, FrameLayout.LayoutParams(-1, -1))
        val words = design.column().apply { setPadding(design.dp(Space.XL), 0, design.dp(Space.XL), design.dp(Space.LG)) }
        words.addView(design.text(m.name, TypeStyle.HeadlineSmall, Color.WHITE).apply { maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END })
        words.addView(design.text(listOfNotNull(titles.line(m), m.genres.take(2).joinToString(getString(R.string.list_comma)) { titles.genreName(it) }.ifEmpty { null }).joinToString(" · "), TypeStyle.BodySmall, 0xE6FFFFFF.toInt()).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }, design.lp(top = 2))
        addView(words, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
        foreground = design.ripple(null, design.shape(Color.WHITE, Shape.XL), Color.WHITE)
        contentDescription = listOfNotNull(m.name, titles.line(m)).joinToString(", ")
        words.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        isClickable = true; isFocusable = true; design.role(this, "android.widget.Button"); design.pressScale(this)
        setOnClickListener { titles.open(m) }
        setOnLongClickListener { design.haptic(it, Haptic.Confirm); titles.quick(m); true }
    }

    /** One title for someone who can't decide. */
    private fun surprise() {
        val pool = (when (mode) {
            LATER -> cfg.watchLater
            ANIME -> loaded.filterKeys { "|${StremioCore.ANIME}|" in it }.values.flatten()
            else -> loaded.values.flatten().filter { it.type == type }
        }).distinctBy { it.id }
        val m = DiscoverCore.surprise(pool, titles.have, kotlin.random.Random.Default) ?: return design.snackbar(getString(R.string.discover_surprise_none))
        design.haptic(body, Haptic.Confirm)
        titles.open(m)
    }

    private companion object { const val MOVIES = 0; const val SHOWS = 1; const val ANIME = 2; const val LATER = 3; const val HERO = 212; val PICK = kotlin.random.Random.nextInt(1000) }
}
