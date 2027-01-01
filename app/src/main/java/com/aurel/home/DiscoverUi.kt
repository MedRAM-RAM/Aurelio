package com.aurel.home

import android.content.Intent
import android.view.View
import org.json.JSONArray
import org.json.JSONObject

/** What the screens of Discover share: posters with what is known of their titles, what a long press offers, and the filters. */
class DiscoverUi(private val screen: MobileActivity, private val design: MobileUi) {
    private val cfg = Config(screen)
    /** The ids in the library, and those that are monitored. */
    var have: Set<String> = emptySet()
        private set
    private var monitored: Set<String> = emptySet()
    /** Those watched in full, and those begun. */
    private var watched: Set<String> = emptySet()
    private var begun: Set<String> = emptySet()

    fun seen(id: String) = when (id) { in watched -> 2; in begun -> 1; else -> 0 }
    fun follows(id: String) = id in monitored

    /** Titles left out of lists: those in the library, when the user wants it so. */
    val hidden get() = if (cfg.discoverHideOwned) have else emptySet()

    /** Reads again what is in the library; [changed] is called when that makes a difference on the screen. */
    fun refresh(changed: () -> Unit) = screen.mediaCall("GET", "library/known") { r ->
        r.onSuccess { o ->
            val h = o.strings("have").toSet(); val m = o.strings("monitored").toSet()
            val w = o.strings("watched").toSet(); val b = o.strings("begun").toSet()
            if (h != have || m != monitored || w != watched || b != begun) { have = h; monitored = m; watched = w; begun = b; changed() }
        }
    }

    fun titles(o: JSONObject) = StremioCore.parseMetas(JSONObject().put("metas", o.optJSONArray("results") ?: JSONArray()))

    fun open(m: StremioCore.MetaPreview) = screen.openTitle(m.type, m.id, m.name, m.year ?: 0, m.poster.orEmpty())

    /** What stands under a title: on a shelf of what is new or comes next the day, elsewhere its year and rating. */
    fun line(m: StremioCore.MetaPreview) = when {
        m.part == ReleaseCore.CINEMA -> listOfNotNull(screen.getString(R.string.in_cinemas), m.at?.let { screen.whenText(it, short = true) }).joinToString(" · ")
        m.at != null -> screen.partText(m.part, m.at, short = true)
        else -> facts(m)
    }

    fun facts(m: StremioCore.MetaPreview) = listOfNotNull(m.year?.toString(), m.rating?.let { "★ " + String.format(java.util.Locale.ROOT, "%.1f", it) }).joinToString("  ").ifEmpty { null }

    fun item(m: StremioCore.MetaPreview, opened: () -> Unit = {}): GridItem {
        val here = m.id in have; val followed = m.id in monitored
        return GridItem(m.name, line(m), m.poster, Icon.Check.takeIf { here }, if (here) screen.getString(R.string.title_in_library) else null, more = { quick(m) },
            add = if (here || followed || !OrganizerCore.IMDB.matches(m.id)) null else { done -> opened(); follow(m, done) }, followed = followed, seen = seen(m.id)) { opened(); open(m) }
    }

    /** What can be done with a title without opening it. */
    fun quick(m: StremioCore.MetaPreview) {
        val s = design.sheet(m.name, listOfNotNull(screen.getString(if (m.type == "series") R.string.discover_show else R.string.discover_movie), facts(m), m.genres.take(3).joinToString(screen.getString(R.string.list_comma)) { genreName(it) }.ifEmpty { null }).joinToString(" · "))
        m.description?.let { s.body.addView(design.text(it, TypeStyle.BodyMedium, design.p.onSurfaceVariant).apply { maxLines = 4; ellipsize = android.text.TextUtils.TruncateAt.END }, design.lp(bottom = Space.SM)) }
        fun row(icon: Icon, label: Int, body: Int? = null, go: () -> Unit) = s.body.addView(design.listRow(icon, screen.getString(label), body?.let(screen::getString), Trailing.None) { s.close(); go() }.view)
        val known = OrganizerCore.IMDB.matches(m.id); val movie = m.type != "series"
        val waits = movie && (m.part == ReleaseCore.CINEMA || (m.at ?: 0) > System.currentTimeMillis())
        if (known && movie && m.id !in have && !waits) row(Icon.Download, R.string.title_download_best, R.string.title_best_body) { download(m) }
        if (known && m.id !in have && m.id !in monitored) row(Icon.Plus, if (movie) R.string.movie_monitor else R.string.series_monitor, if (waits) R.string.add_follow_wait else if (movie) R.string.add_follow_now else null) {
            follow(m) { savedChanged() }
        }
        val saved = cfg.watchLater.any { it.id == m.id }
        if (known) row(Icon.Bookmark, if (saved) R.string.discover_unsave else R.string.title_later_add) {
            cfg.watchLater = DiscoverCore.toggle(cfg.watchLater, m)
            design.snackbar(screen.getString(if (saved) R.string.title_later_removed else R.string.title_later_added))
            savedChanged()
        }
        row(Icon.Info, R.string.dl_details) { open(m) }
        s.show()
    }

    /** Called when something was saved for later or taken off that list here. */
    var savedChanged: () -> Unit = {}

    private fun body(m: StremioCore.MetaPreview) = JSONObject().put("type", m.type).put("id", m.id).put("name", m.name).put("year", m.year ?: 0).put("poster", m.poster.orEmpty())

    private fun download(m: StremioCore.MetaPreview) {
        design.snackbar(screen.getString(R.string.title_looking), long = true)
        screen.mediaCall("POST", "discover/quick", body = body(m).put("pack", false)) { r ->
            // Nothing as asked: the title's page opens on what there is, nearest first.
            r.onSuccess { if (it.optBoolean("near")) screen.openTitle(m.type, m.id, m.name, m.year ?: 0, m.poster.orEmpty(), pick = true) else design.snackbar(screen.getString(R.string.title_added, it.optString("release")), screen.getString(R.string.nav_downloads)) { screen.openTab(Tab.DOWNLOADS) } }
                .onFailure { e -> design.snackbar(e.text(), screen.getString(R.string.dl_details), long = true) { open(m) } }
        }
    }

    /** [done] hears whether the title is followed now; again when that is undone. */
    private fun follow(m: StremioCore.MetaPreview, done: (Boolean) -> Unit) =
        FollowUi(screen, design).start(FollowUi.Title(m.type, m.id, m.name, m.year ?: 0, m.poster.orEmpty())) { o -> monitored = if (o != null) monitored + m.id else monitored - m.id; done(o != null) }

    // --- filters ----------------------------------------------------------------------------------

    /** The chips that sort and narrow a list down; [change] gets the new choice. */
    fun filters(f: DiscoverCore.Filters, change: (DiscoverCore.Filters) -> Unit): View {
        fun <T> ask(title: Int, all: List<T>, now: T, name: (T) -> String, pick: (T) -> Unit) = design.choose(screen.getString(title), all.map { name(it) to null }, all.indexOf(now)) { pick(all[it]) }
        val chips = mutableListOf<View>()
        chips += design.chip(if (f.sort == DiscoverCore.Sort.DEFAULT) screen.getString(R.string.discover_sort) else sortName(f.sort), Icon.Tune, f.sort != DiscoverCore.Sort.DEFAULT) {
            ask(R.string.discover_sort, DiscoverCore.Sort.values().toList(), f.sort, ::sortName) { change(f.copy(sort = it)) }
        }
        chips += design.chip(if (f.minRating == 0) screen.getString(R.string.discover_rating) else ratingName(f.minRating), Icon.Star, f.minRating > 0) {
            ask(R.string.discover_rating, listOf(0, 6, 7, 8), f.minRating, ::ratingName) { change(f.copy(minRating = it)) }
        }
        chips += design.chip(if (f.era == DiscoverCore.Era.ANY) screen.getString(R.string.discover_era) else eraName(f.era), Icon.Calendar, f.era != DiscoverCore.Era.ANY) {
            ask(R.string.discover_era, DiscoverCore.Era.values().toList(), f.era, ::eraName) { change(f.copy(era = it)) }
        }
        if (f.count > 0) chips += design.chip(screen.getString(R.string.discover_reset), Icon.Close) { change(DiscoverCore.Filters()) }
        return design.strip(chips)
    }

    /** How the posters are shown; [changed] draws them again. */
    fun options(changed: () -> Unit) {
        val s = design.sheet(screen.getString(R.string.discover_options))
        s.body.addView(design.text(screen.getString(R.string.discover_poster_size), TypeStyle.LabelMedium, design.p.onSurfaceVariant), design.lp(top = Space.SM, bottom = Space.SM))
        s.body.addView(design.segmented(listOf(R.string.size_small, R.string.size_medium, R.string.size_large).map(screen::getString), cfg.posterSize) { cfg.posterSize = it; changed() }.view)
        s.body.addView(design.switchRow(Icon.Eye, screen.getString(R.string.discover_hide_owned), screen.getString(R.string.discover_hide_owned_body), cfg.discoverHideOwned) { cfg.discoverHideOwned = it; changed() }.row.view, design.lp(top = Space.MD))
        s.body.addView(design.listRow(Icon.Plug, screen.getString(R.string.addons_title), screen.getString(R.string.settings_addons_body)) { s.close(); screen.startActivity(Intent(screen, AddonsActivity::class.java)) }.view)
        s.done(); s.show()
    }

    private fun ratingName(n: Int) = if (n == 0) screen.getString(R.string.discover_rating_any) else screen.getString(R.string.discover_rating_from, n)

    private fun sortName(s: DiscoverCore.Sort) = screen.getString(when (s) {
        DiscoverCore.Sort.DEFAULT -> R.string.discover_sort_default; DiscoverCore.Sort.RATING -> R.string.discover_sort_rating; DiscoverCore.Sort.NEWEST -> R.string.discover_sort_newest
        DiscoverCore.Sort.OLDEST -> R.string.discover_sort_oldest; DiscoverCore.Sort.NAME -> R.string.discover_sort_name
    })

    private fun eraName(e: DiscoverCore.Era) = screen.getString(when (e) {
        DiscoverCore.Era.ANY -> R.string.discover_era_any; DiscoverCore.Era.NEW -> R.string.discover_era_new; DiscoverCore.Era.TENS -> R.string.discover_era_tens
        DiscoverCore.Era.NOUGHTS -> R.string.discover_era_noughts; DiscoverCore.Era.OLDER -> R.string.discover_era_older
    })

    /** What a row is called: its genre, or the catalog's own name; the usual ones in the app's language. */
    fun shelfName(s: DiscoverCore.Shelf) = s.genre?.takeIf { !s.genreRequired }?.let(::genreName) ?: (catalogName(s.name) + if (s.genreRequired) s.genre?.let { " · " + genreName(it) }.orEmpty() else "")

    private fun catalogName(name: String) = when (name.lowercase()) {
        "popular", "top", "kitsu most popular" -> R.string.cat_popular; "new" -> R.string.cat_new; "featured" -> R.string.cat_featured
        "trending on trakt" -> R.string.cat_trending; "your watchlist" -> R.string.cat_watchlist; "kitsu trending" -> R.string.cat_anime_trending; "kitsu top airing" -> R.string.cat_airing; "kitsu highest rated" -> R.string.cat_rated; "coming soon" -> R.string.cat_soon; "recommended for you" -> R.string.cat_recommended;
        "new digital releases" -> R.string.cat_digital; "new episodes" -> R.string.cat_episodes; else -> null
    }?.let(screen::getString) ?: name

    fun genreName(g: String) = when (g.lowercase()) {
        "action" -> R.string.genre_action; "adventure" -> R.string.genre_adventure; "animation" -> R.string.genre_animation; "biography" -> R.string.genre_biography
        "comedy" -> R.string.genre_comedy; "crime" -> R.string.genre_crime; "documentary" -> R.string.genre_documentary; "drama" -> R.string.genre_drama
        "family" -> R.string.genre_family; "fantasy" -> R.string.genre_fantasy; "history" -> R.string.genre_history; "horror" -> R.string.genre_horror
        "mystery" -> R.string.genre_mystery; "romance" -> R.string.genre_romance; "sci-fi", "science fiction" -> R.string.genre_scifi; "sport" -> R.string.genre_sport
        "thriller" -> R.string.genre_thriller; "war" -> R.string.genre_war; "western" -> R.string.genre_western; "music" -> R.string.genre_music; else -> null
    }?.let(screen::getString) ?: g
}
