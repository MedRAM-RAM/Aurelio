package com.aurel.home

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.LinearLayout
import org.json.JSONObject
import java.io.File
import java.util.Locale

/**
 * The media settings, one page per subject ([intent]): what is taken, when it is looked for and downloaded, the library and
 * what is found on the phone, and how it is watched. A setting is in one place only and applies at once.
 */
class MediaSettingsActivity : MobileActivity() {
    private lateinit var cfg: Config
    private lateinit var content: LinearLayout
    private val p get() = design.p
    private val section by lazy { intent.getStringExtra("section") ?: LIBRARY }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        cfg = Config(this)
        kind = savedInstanceState?.getString("kind") ?: kind
        val page = design.page(null, getString(titleOf(section)), back = true)
        content = design.column(); page.addView(content)
        draw()
        if (savedInstanceState == null) design.enter(page)
    }

    override fun onSaveInstanceState(out: Bundle) { super.onSaveInstanceState(out); out.putString("kind", kind) }

    override fun onResumeUnlocked() {
        applyPendingFolder(); draw()
        if (section != DEVICES) return
        ui.removeCallbacks(watch); ui.postDelayed(watch, 1_500)
        // The notification of a player that waits was tapped.
        intent.getStringExtra("pair")?.let { code ->
            intent.removeExtra("pair")
            val ask = MediaHost.instance?.server?.desk?.waiting()?.firstOrNull { it.code == code }
            if (ask != null) admit(ask) else design.snackbar(getString(R.string.pair_gone))
        }
    }

    private fun draw() {
        content.removeAllViews()
        when (section) {
            QUALITY -> drawQuality()
            SEARCH -> drawSearch()
            FOUND -> drawFound()
            NAMES -> drawNames()
            CLEAN -> drawClean()
            PLAYBACK -> drawPlayback()
            PROFILES -> drawProfiles()
            TITLE -> drawTitle()
            DOWNLOADS -> drawDownloads()
            SUBTITLES -> drawSubtitles()
            DEVICES -> drawDevices()
            APPS -> drawApps()
            else -> drawLibrary()
        }
    }

    // --- rows ---------------------------------------------------------------------------------------

    private fun MobileUi.GroupLayout.switch(icon: Icon, title: Int, body: Int, on: Boolean, set: (Boolean) -> Unit) =
        item(design.switchRow(icon, getString(title), getString(body), on, set).row.view)

    private fun <T> MobileUi.GroupLayout.pick(icon: Icon, title: Int, body: Int?, options: List<Pair<T, String>>, now: T, details: List<Int>? = null, set: (T) -> Unit) {
        val at = options.indexOfFirst { it.first == now }
        item(design.listRow(icon, getString(title), body?.let(::getString), value = options.getOrNull(at)?.second ?: now.toString()) {
            design.choose(getString(title), options.mapIndexed { i, o -> o.second to details?.get(i)?.let(::getString) }, at) { i -> set(options[i].first); draw() }
        }.view)
    }

    private fun MobileUi.GroupLayout.words(icon: Icon, title: Int, body: Int, hint: String, now: String, set: (String) -> Unit) =
        item(design.listRow(icon, getString(title), now.ifEmpty { getString(body) }) {
            val s = design.sheet(getString(title), getString(body))
            val f = design.field(s.body, getString(R.string.set_words), now, hint = hint)
            s.actions(getString(R.string.common_save)) { set(StremioCore.Taste.parse(f.value).joinToString(", ")); draw(); true }
            s.show()
        }.view)

    // --- quality and search ----------------------------------------------------------------------

    /** Movies and shows each have their choice of releases; anime shows only their own teams and sites. */
    private var kind = "movie"

    private fun drawQuality() {
        val kinds = listOf("movie", "series")
        content.addView(design.segmented(listOf(R.string.discover_movies, R.string.discover_shows).map(::getString), kinds.indexOf(kind)) {
            kind = kinds[it]; draw()
        }.view, design.lp(top = Space.SM))
        val sources = if (kind == "series") PickEditor.AnimeSources(cfg.choice(StremioCore.ANIME)) { cfg.setChoice(StremioCore.ANIME, it) } else null
        val e = PickEditor(design, kind == "movie", cfg.choice(kind), { cfg.rules(kind) }, seen = cfg.animeGroups, animeSources = sources, custom = cfg.customChoice(kind)) { cfg.setChoice(kind, it) }
        content.addView(e.view, design.lp())
        content.addView(design.button(getString(R.string.lib_suggest), ButtonKind.Tonal, Icon.Phone) { suggest() }, design.lp(-2, -2, top = Space.LG))

        val taste = design.group(content, getString(R.string.set_taste), getString(R.string.set_taste_body))
        taste.switch(Icon.Contrast, R.string.set_no_hdr, R.string.set_no_hdr_body, cfg.releaseNoHdr) { cfg.releaseNoHdr = it; e.draw() }
        taste.switch(Icon.Headphones, R.string.set_original, R.string.set_original_body, cfg.releaseOriginal) { cfg.releaseOriginal = it; e.draw() }
        taste.words(Icon.Star, R.string.set_preferred, R.string.set_preferred_body, "remux, atmos", cfg.releasePreferred) { cfg.releasePreferred = it }
        taste.words(Icon.Stop, R.string.set_blocked, R.string.set_blocked_body, "3d, hindi", cfg.releaseBlocked) { cfg.releaseBlocked = it }

        val more = design.group(content)
        (more.layoutParams as LinearLayout.LayoutParams).topMargin = design.dp(Space.LG)
        more.item(design.listRow(Icon.Sparkle, getString(R.string.profiles_title), getString(R.string.profiles_body)) { startActivity(intent(this, PROFILES)) }.view)
    }

    // --- the automatic search -----------------------------------------------------------------------

    private fun drawSearch() {
        val auto = design.group(content)
        auto.switch(Icon.Search, R.string.series_set_auto, R.string.series_set_auto_body, cfg.seriesAuto) { cfg.seriesAuto = it }
        auto.pick(Icon.Network, R.string.series_set_seeders, R.string.series_set_seeders_body, listOf(1, 2, 5, 10, 25).map { it to "$it" }, cfg.seriesMinSeeders) { cfg.seriesMinSeeders = it }
        val seasons = design.group(content, getString(R.string.series_set_seasons))
        seasons.switch(Icon.Layers, R.string.series_set_packs, R.string.series_set_packs_body, cfg.seriesPacks) { cfg.seriesPacks = it; draw() }
        if (cfg.seriesPacks) seasons.pick(Icon.Network, R.string.series_set_pack_seeders, R.string.series_set_pack_seeders_body, listOf(1, 3, 5, 10, 25, 50).map { it to "$it" }, cfg.seriesPackMinSeeders) { cfg.seriesPackMinSeeders = it }
    }

    /** Suggests a resolution and size limit from the screen and the free space, and applies them if the user agrees. */
    private fun suggest() {
        val m = resources.displayMetrics; val type = kind
        background({ MediaHost.engine(this).freeForDownloads() }) { r ->
            val s = QualityCore.suggest(minOf(m.widthPixels, m.heightPixels), r.getOrDefault(0L))
            val gb = if (type == "movie") s.maxGb else s.episodeGb
            design.confirm(getString(R.string.lib_suggest), getString(R.string.lib_suggest_result, if (s.resolution >= 2160) "4K" else "${s.resolution}p", gigabytes(gb)), getString(R.string.lib_suggest_apply)) {
                cfg.setChoice(type, cfg.choice(type).copy(resolutions = PickCore.upTo(s.resolution), cutoff = s.resolution).upToGb(gb)); draw()
            }
        }
    }

    // --- one title's own choice -------------------------------------------------------------------

    private val titleType by lazy { intent.getStringExtra("type").orEmpty() }
    private val titleApi get() = if (titleType == "series") "series" else "movies"
    private var title: JSONObject? = null

    private fun drawTitle() {
        content.addView(design.text(intent.getStringExtra("name").orEmpty(), TypeStyle.TitleMedium, p.onSurfaceVariant))
        val t = title
        if (t == null) {
            content.addView(design.loading(getString(R.string.title_looking)), design.lp(top = Space.LG))
            mediaCall("GET", "$titleApi/item", mapOf("id" to intent.getStringExtra("id").orEmpty())) { r ->
                r.onSuccess { if (it.optBoolean("tracked")) { title = it; draw() } else finish() }.onFailure { content.removeAllViews(); content.addView(design.text(it.text(), TypeStyle.BodyMedium, p.error)) }
            }
            return
        }
        val own = t.optBoolean("own"); val choice = t.optJSONObject("pick")?.let { PickCore.parse(it, titleType == "movie") } ?: cfg.choice(if (t.optBoolean("anime")) StremioCore.ANIME else titleType)
        val g = design.group(content)
        (g.layoutParams as LinearLayout.LayoutParams).topMargin = design.dp(Space.LG)
        g.switch(Icon.Tune, R.string.pick_own, R.string.pick_own_body, own) { on -> saveTitle(if (on) choice else null, redraw = true) }
        val anime = t.optBoolean("anime")
        if (own) content.addView(PickEditor(design, titleType == "movie", choice, { cfg.rules(titleType, anime) }, anime, cfg.animeGroups, custom = cfg.customChoice(titleType)) { saveTitle(it, redraw = false) }.view, design.lp())
    }

    /** Saved one after the other: the last change is the one that stays, also when the page is left at once. */
    private fun saveTitle(c: PickCore.Choice?, redraw: Boolean) {
        val body = JSONObject().put("id", intent.getStringExtra("id").orEmpty()).put("pick", c?.json() ?: JSONObject.NULL)
        val app = applicationContext; val path = "$titleApi/set"
        saves.execute {
            val r = runCatching { MediaHost.call(app, "POST", path, body = body) }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                r.onSuccess { title = it; if (redraw) draw() }.onFailure { design.snackbar(it.text(), long = true); draw() }
            }
        }
    }

    // --- downloads ----------------------------------------------------------------------------------

    private fun drawDownloads() {
        val wait = design.group(content, getString(R.string.set_wait), getString(R.string.set_wait_body))
        wait.switch(Icon.Wifi, R.string.set_wifi, R.string.set_wifi_body, cfg.downloadsWifiOnly) { cfg.downloadsWifiOnly = it }
        wait.pick(Icon.Battery, R.string.set_battery, R.string.set_battery_body, listOf(0 to getString(R.string.lib_off)) + listOf(15, 20, 30, 50).map { it to "$it%" }, cfg.downloadsMinBattery) { cfg.downloadsMinBattery = it }
        wait.switch(Icon.Thermometer, R.string.set_heat, R.string.set_heat_body, cfg.downloadsPauseHot) { cfg.downloadsPauseHot = it }
        wait.switch(Icon.Play, R.string.set_yield, R.string.set_yield_body, cfg.downloadsYield) { cfg.downloadsYield = it }

        val torrents = design.group(content, getString(R.string.set_torrents))
        torrents.switch(Icon.Network, R.string.lib_trackers_auto, R.string.lib_trackers_auto_body, cfg.trackersAuto) { cfg.trackersAuto = it }
        torrents.pick(Icon.Clock, R.string.series_set_stall, R.string.series_set_stall_body, listOf(2, 6, 12, 24, 48).map { it to getString(R.string.series_hours, it) }, cfg.seriesStallHours) { cfg.seriesStallHours = it }
        // Moving a file already takes its torrent away.
        if (cfg.organizeMethod == "link") torrents.switch(Icon.Trash, R.string.lib_remove_finished, R.string.lib_remove_finished_body, cfg.removeFinished) { cfg.removeFinished = it }
    }

    // --- sorting profiles ------------------------------------------------------------------------------

    private fun drawProfiles() {
        val all = cfg.profiles
        content.addView(design.text(getString(R.string.profiles_body), TypeStyle.BodyMedium, design.p.onSurfaceVariant), design.lp(bottom = Space.MD))
        if (all.isNotEmpty()) {
            val g = design.group(content)
            for (p in all) g.item(design.listRow(Icon.Tune, p.name, profileSummary(p)) { design.editProfile(cfg, p) { draw() } }.view)
        }
        if (all.size < ProfileCore.MOST) content.addView(design.button(getString(R.string.profile_new), ButtonKind.Filled, Icon.Plus, large = true) { design.editProfile(cfg, null) { draw() } }, design.lp(top = Space.LG))
    }

    // --- subtitles ------------------------------------------------------------------------------------

    private fun drawSubtitles() {
        val chosen = cfg.subtitleLangs.split(',').filter { it.isNotEmpty() }
        if (chosen.isNotEmpty()) {
            val scan = design.group(content)
            scan.item(design.listRow(Icon.Search, getString(R.string.subs_scan), getString(R.string.subs_scan_body), Trailing.None) {
                background({ MediaHost.engine(this).scanSubtitles() }) { r ->
                    r.onSuccess { design.snackbar(if (it == 0) getString(R.string.subs_scan_none) else resources.getQuantityString(R.plurals.subs_scan_found, it, it), long = true) }
                        .onFailure { design.snackbar(it.text(), long = true) }
                }
            }.view)
        }
        val how = design.group(content, getString(R.string.subs_how), getString(R.string.subs_how_body))
        how.switch(Icon.Refresh, R.string.subs_auto, R.string.subs_auto_body, cfg.subtitleAuto) { cfg.subtitleAuto = it }
        how.pick(Icon.Layers, R.string.subs_count, R.string.subs_count_body, (1..5).map { it.toString() to it.toString() }, cfg.subtitleCount.toString()) { cfg.subtitleCount = it.toInt() }
        how.switch(Icon.Tune, R.string.subs_timing, R.string.subs_timing_body, cfg.subtitleTiming) { cfg.subtitleTiming = it }
        val g = design.group(content, getString(R.string.lib_subtitles), getString(R.string.lib_subtitles_sheet))
        val here = resources.configuration.locales[0]
        fun name(two: String) = Locale.forLanguageTag(two).getDisplayLanguage(here).replaceFirstChar { it.titlecase(here) }
        val all = OrganizerCore.languages.map { (code, two) -> code to name(two) }.sortedWith(compareBy({ it.first !in chosen }, { it.second }))
        for ((code, label) in all) g.item(design.switchRow(null, label, null, code in chosen) { on ->
            val now = cfg.subtitleLangs.split(',').filter { it.isNotEmpty() && it != code }
            cfg.subtitleLangs = (if (on) now + code else now).joinToString(",")
            // The search across the library, above, is there while a language is chosen.
            if (cfg.subtitleLangs.isEmpty() || (on && now.isEmpty())) draw()
        }.row.view)
    }

    // --- the library and its folders ------------------------------------------------------------------

    private fun drawLibrary() {
        val f = design.group(content, getString(R.string.lib_folders), getString(R.string.lib_folders_body))
        for (k in MediaFolders.Kind.values())
            f.item(design.listRow(if (k == MediaFolders.Kind.DL_MOVIES || k == MediaFolders.Kind.DL_SHOWS) Icon.Download else Icon.Folder, folderTitle(k), folders.current(k).path) { chooseFolder(k) }.view)
        val g = design.group(content, getString(R.string.lib_organizer))
        g.pick(Icon.Link, R.string.lib_method, null, listOf("move" to getString(R.string.lib_method_move), "link" to getString(R.string.lib_method_link)), cfg.organizeMethod,
            listOf(R.string.lib_method_move_body, R.string.lib_method_link_body)) { cfg.organizeMethod = it }
        g.switch(Icon.Refresh, R.string.lib_auto, R.string.lib_auto_body, cfg.organizeAuto) { cfg.organizeAuto = it }
        val tidy = design.group(content, getString(R.string.tidy_title))
        tidy.pick(Icon.Layers, R.string.tidy_layout, null, listOf(true to getString(R.string.tidy_folders), false to getString(R.string.tidy_beside)), cfg.tidyFolders, listOf(R.string.tidy_folders_body, R.string.tidy_beside_body)) { cfg.tidyFolders = it }
        tidy.switch(Icon.Image, R.string.tidy_pictures, R.string.tidy_pictures_body, cfg.savePictures) { cfg.savePictures = it }
    }

    // --- videos found on the phone --------------------------------------------------------------------

    private fun drawFound() {
        val look = design.group(content)
        look.item(design.listRow(Icon.Phone, getString(R.string.found_open), getString(R.string.found_open_body)) { startActivity(Intent(this, FoundActivity::class.java)) }.view)
        val found = design.group(content, getString(R.string.found_how))
        found.pick(Icon.Search, R.string.found_mode, null, listOf("auto" to getString(R.string.found_auto), "ask" to getString(R.string.found_ask), "manual" to getString(R.string.found_manual)), cfg.findMode,
            listOf(R.string.found_auto_body, R.string.found_ask_body, R.string.found_manual_body)) { cfg.findMode = it }
        if (cfg.findMode != "manual") found.pick(Icon.Clock, R.string.found_every, null, listOf(6, 12, 24, 72, 168).map { it to if (it < 24) resources.getQuantityString(R.plurals.found_hours, it, it) else resources.getQuantityString(R.plurals.found_days, it / 24, it / 24) }, cfg.findHours) { cfg.findHours = it }
        found.pick(Icon.Folder, R.string.found_after, null, listOf(false to getString(R.string.found_stay), true to getString(R.string.found_move)), cfg.findMove, listOf(R.string.found_stay_body, R.string.found_move_body)) { cfg.findMove = it }
    }

    // --- recognizing titles ---------------------------------------------------------------------------

    /** Everything that is asked what a name means, in the order it is asked. */
    private fun drawNames() {
        val g = design.group(content, getString(R.string.names_where), getString(R.string.names_where_body))
        g.item(design.listRow(Icon.Key, getString(R.string.lib_tmdb), getString(R.string.lib_tmdb_body), value = getString(if (cfg.tmdbKey.isBlank()) R.string.lib_off else R.string.lib_tmdb_on)) { tmdbSheet() }.view)
        val addons = MediaHost.engine(this).stremio.list().filter { it.enabled && it.manifest.searchCatalogs.isNotEmpty() }.map { it.manifest.name }
        g.item(design.listRow(Icon.Plug, getString(R.string.addons_title), addons.joinToString(getString(R.string.list_comma)) { ltr(it) }.ifEmpty { getString(R.string.names_no_addon) }, value = addons.size.takeIf { it > 0 }?.toString()) { startActivity(Intent(this, AddonsActivity::class.java)) }.view)
        g.switch(Icon.Globe, R.string.names_lists, R.string.names_lists_body, cfg.titleLists) { cfg.titleLists = it }
        val more = design.group(content, getString(R.string.names_what))
        more.switch(Icon.Download, R.string.lib_lookup, R.string.lib_lookup_body, cfg.organizeLookup) { cfg.organizeLookup = it }
        more.switch(Icon.Calendar, R.string.dates_title, R.string.dates_body, cfg.releaseDates) { cfg.releaseDates = it }
    }

    // --- deleting what was watched --------------------------------------------------------------------

    private fun drawClean() {
        val watched = design.group(content, getString(R.string.clean_when), getString(R.string.clean_body))
        watched.cleanAfter(Icon.Video, R.string.discover_movies, cfg.cleanMovieDays) { cfg.cleanMovieDays = it }
        watched.cleanAfter(Icon.Layers, R.string.clean_episodes, cfg.cleanEpisodeDays) { cfg.cleanEpisodeDays = it }
        watched.switch(Icon.Storage, R.string.clean_ahead, R.string.clean_ahead_body, cfg.cleanAhead) { cfg.cleanAhead = it }
        val log = design.group(content)
        (log.layoutParams as LinearLayout.LayoutParams).topMargin = design.dp(Space.LG)
        log.item(design.listRow(Icon.Eye, getString(R.string.watches_title), getString(R.string.watches_body)) { startActivity(Intent(this, WatchesActivity::class.java)) }.view)
    }

    // --- playback -------------------------------------------------------------------------------------

    private fun drawPlayback() {
        val g = design.group(content)
        g.switch(Icon.Next, R.string.addons_skip, R.string.addons_skip_body, cfg.skipSegments) { cfg.skipSegments = it }
        g.switch(Icon.Image, R.string.addons_previews, R.string.addons_previews_body, cfg.seekPictures) { cfg.seekPictures = it }
    }

    /** How long a watched file is kept. Turning it on says first what would go at once. */
    private fun MobileUi.GroupLayout.cleanAfter(icon: Icon, title: Int, now: Int, set: (Int) -> Unit) {
        fun label(days: Int) = if (days == 0) getString(R.string.clean_keep) else resources.getQuantityString(R.plurals.clean_after, days, days)
        val options = listOf(0, 1, 3, 7, 14, 30, 90)
        item(design.listRow(icon, getString(title), value = label(now)) {
            design.choose(getString(title), options.map { label(it) to null }, options.indexOf(now)) { i -> confirmClean(title, options[i], set) }
        }.view)
    }

    private fun confirmClean(title: Int, days: Int, set: (Int) -> Unit) {
        val movies = title == R.string.discover_movies
        fun save() { set(days); draw(); if (days > 0) background({ MediaHost.engine(this).cleanWatched() }) {} }
        if (days == 0) return save()
        background({ MediaHost.engine(this).cleanup.plan(if (movies) days else 0, if (movies) 0 else days).let { due -> due.size to due.distinctBy { it.file }.sumOf { it.file.length() } } }) { r ->
            val (count, bytes) = r.getOrElse { design.snackbar(it.text(), long = true); return@background }
            if (count == 0) return@background save()
            design.confirm(getString(R.string.clean_confirm), resources.getQuantityString(R.plurals.clean_confirm_body, count, count, ltr(DownloadsCore.sizeText(bytes))), getString(R.string.clean_delete), destructive = true) { save() }
        }
    }

    // A folder picked before file access was granted, applied once it is.
    private var pendingFolder: Pair<MediaFolders.Kind, File>? = null
    private val folders by lazy { MediaFolders(this, cfg) }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<String>, grantResults: IntArray) {
        if (requestCode == Storage.REQUEST_CODE) applyPendingFolder()
    }

    private fun applyPendingFolder() {
        val (k, dir) = pendingFolder ?: return
        if (!Storage.hasAccess(this)) return
        pendingFolder = null
        setFolder(k, dir)
    }

    private fun folderTitle(k: MediaFolders.Kind) = getString(when (k) {
        MediaFolders.Kind.DL_MOVIES -> R.string.lib_folder_dl_movies; MediaFolders.Kind.DL_SHOWS -> R.string.lib_folder_dl_shows
        MediaFolders.Kind.MOVIES -> R.string.lib_folder_movies; MediaFolders.Kind.SHOWS -> R.string.lib_folder_shows
    })

    private fun chooseFolder(k: MediaFolders.Kind) {
        val volumes = Storage.volumes(this)
        val def = folders.default(k)
        val dirs = listOf(def) + volumes.map { v -> if (v.appDirOnly) File(v.appDir, "${MediaFoldersCore.BASE}/${k.sub}") else MediaFoldersCore.onVolume(v.root, k.sub) }
        val options = listOf(getString(R.string.lib_folder_default) to def.path) + volumes.mapIndexed { i, v ->
            v.label to dirs[i + 1].path + " · " + sizeText(v.free) + if (v.appDirOnly) " · " + getString(R.string.lib_folder_app_only) else ""
        }
        val current = folders.current(k).path
        design.choose(folderTitle(k), options, dirs.indexOfFirst { it.path == current }, getString(R.string.lib_folder_note)) { i ->
            val dir = dirs[i]
            val needs = getExternalFilesDirs(null).filterNotNull().none { dir.path.startsWith(it.path) }
            if (!needs || Storage.hasAccess(this)) setFolder(k, if (i == 0) null else dir)
            else { pendingFolder = k to dir; design.snackbar(getString(R.string.lib_folder_access, dir.path), long = true); Storage.requestAccess(this) }
        }
    }

    /** [dir] null: back to the default. */
    private fun setFolder(k: MediaFolders.Kind, dir: File?) {
        val target = dir ?: folders.default(k)
        if (!target.isDirectory && !target.mkdirs()) { design.snackbar(getString(R.string.lib_folder_cant, target.path), long = true); return }
        val before = cfg.mediaFolder(k.key)
        cfg.setMediaFolder(k.key, dir?.path)
        if (folders.dirs().conflict() != null) {
            cfg.setMediaFolder(k.key, before)
            design.snackbar(getString(R.string.lib_folder_clash), long = true); return
        }
        if (ServerService.running) ServerService.restart(this)
        design.snackbar(getString(R.string.lib_folder_set, target.path), long = true)
        draw()
    }

    private fun tmdbSheet() {
        val s = design.sheet(getString(R.string.lib_tmdb), getString(R.string.lib_tmdb_sheet))
        val f = design.field(s.body, getString(R.string.lib_tmdb_key), cfg.tmdbKey, secret = true, mono = true)
        keyHelp(design, s.body, f, ApiKeys.Tmdb)
        s.actions(getString(R.string.common_save)) {
            val key = f.value.trim()
            cfg.tmdbKey = key
            draw()
            if (key.isNotEmpty()) background({ Tmdb.test(key) }) { r ->
                r.onSuccess { design.snackbar(getString(R.string.lib_tmdb_works, it)) }
                r.onFailure { design.snackbar(getString(R.string.lib_tmdb_failed, it.message ?: it.javaClass.simpleName), long = true) }
            }
            true
        }
        s.show()
    }

    // --- watching on other devices -------------------------------------------------------------------

    private val ui = Handler(Looper.getMainLooper())
    private var drawn: List<Any?> = emptyList()

    /** What this page shows of the running server: drawn again when it changes, unless a sheet is open over it. */
    private fun state(): List<Any?> = MediaHost.instance.let { h ->
        listOf(ServerService.active, h?.server?.running, h?.serverProblem, h?.addonRunning, h?.server?.desk?.waiting(), Device.localIps().firstOrNull())
    }

    private val watch = object : Runnable {
        override fun run() {
            if (design.openSheets == 0 && state() != drawn) draw()
            ui.postDelayed(this, 1_500)
        }
    }

    override fun onPause() { ui.removeCallbacks(watch); super.onPause() }

    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); setIntent(intent) }

    private fun drawDevices() {
        drawn = state()
        val host = MediaHost.instance
        val waiting = host?.server?.desk?.waiting().orEmpty()
        if (waiting.isNotEmpty()) {
            val g = design.group(content, getString(R.string.pair_channel), getString(R.string.pair_waiting_body))
            for (a in waiting) g.item(design.listRow(Icon.Key, a.device, PairDesk.spaced(a.code)) { admit(a) }.view)
        }
        if (host?.server?.running != true) {
            val g = design.group(content)
            val why = when { host?.serverProblem != null -> R.string.dev_no_port; ServerService.active -> R.string.state_starting; else -> R.string.dev_server_start }
            g.item(design.listRow(Icon.Power, getString(R.string.lib_server_off), getString(why), Trailing.None) { startServer() }.view)
        }
        drawPlayers()
    }

    private fun startServer() { if (MediaHost.instance == null) ServerService.start(this) else ServerService.restart(this) }

    /** Lets the player that shows this number in, as the account the owner picks. */
    private fun admit(ask: PairDesk.Ask) {
        val desk = MediaHost.instance?.server?.desk ?: return
        val people = ServerHost.accounts(this).people()
        design.choose(getString(R.string.pair_title, ask.device),
            people.map { getString(R.string.pair_as, it.name) to null } + (getString(R.string.pair_refuse) to null), -1,
            getString(R.string.pair_choose, PairDesk.spaced(ask.code))) { i ->
            val person = people.getOrNull(i)
            if (person == null) desk.refuse(ask.code)
            else design.snackbar(getString(if (desk.allow(ask.code, person.id)) R.string.pair_done else R.string.pair_gone))
            MediaNotices(this, cfg).signInDone()
            draw()
        }
    }

    private fun MobileUi.GroupLayout.address(title: Int, url: String?, shown: String?, secret: Boolean) =
        item(design.listRow(Icon.Copy, getString(title), shown ?: getString(R.string.home_connect_wifi), Trailing.None) {
            url?.let { design.copy(getString(title), it, sensitive = secret) }
        }.view)

    /** Asks the server the way a player does, on this phone's own address and on the one for other devices. */
    private fun MobileUi.GroupLayout.check(path: String, port: Int) =
        item(design.listRow(Icon.Refresh, getString(R.string.dev_check), getString(R.string.dev_check_body), Trailing.None) {
            val lan = Device.localIps().firstOrNull()
            fun answers(host: String) = runCatching { Stremio.getJson("http://$host:$port/$path", 4_000) }.isSuccess
            background({ answers("127.0.0.1") to (lan != null && answers(lan)) }) { r ->
                val (here, there) = r.getOrDefault(false to false)
                design.snackbar(getString(when { !here -> R.string.dev_check_none; lan == null -> R.string.dev_check_no_wifi; !there -> R.string.dev_check_local; else -> R.string.dev_check_ok }), long = true)
            }
        }.view)

    /** Aurel Player: the way in on this phone, where other devices find the server, and who may watch. */
    private fun drawPlayers() {
        val accounts = ServerHost.accounts(this)
        accounts.ensureOwner(android.os.Build.MODEL.orEmpty().take(30).ifBlank { "Owner" })
        val port = MediaHost.instance?.server?.port ?: cfg.linkPort.takeIf { it > 0 } ?: LinkServer.PORT
        val g = design.group(content, "Aurel Player", getString(R.string.dev_player_body))
        val player = packageManager.getLaunchIntentForPackage(PlayerProvider.PLAYER_PACKAGE)
        if (player != null) g.item(design.listRow(Icon.Play, getString(R.string.dev_player_open), getString(R.string.dev_player_open_body), Trailing.External) {
            if (!ServerService.active) ServerService.start(this)
            startActivity(player.putExtra("link_here", true).putExtra("link_server", packageName))
        }.view)
        else g.item(design.listRow(Icon.Download, getString(R.string.dev_player_get), getString(R.string.dev_player_get_body), Trailing.External) {
            runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/MedRAM-RAM/AurelPlayer/releases"))) }.onFailure { design.snackbar(it.text()) }
        }.view)
        g.item(design.listRow(Icon.Phone, Device.name(this), getString(R.string.dev_server_name), Trailing.None).view)
        val address = Device.localIps().firstOrNull()?.let { "$it:$port" }
        g.address(R.string.dev_player_address, address?.let { "http://$it" }, address, secret = false)
        g.check("${LinkServer.ROOT}/aurel/hello", port)

        val people = design.group(content, getString(R.string.dev_people), getString(R.string.dev_people_body))
        for (p in accounts.people()) people.item(design.listRow(Icon.Key, p.name, getString(if (p.hasPassword) R.string.dev_person_password else R.string.dev_person_link)) { person(accounts, p, port) }.view)
        people.item(design.listRow(Icon.Plus, getString(R.string.dev_person_add), null, Trailing.None) {
            val s = design.sheet(getString(R.string.dev_person_add), getString(R.string.dev_person_add_body))
            val name = design.field(s.body, getString(R.string.dev_person_name), "")
            val word = design.field(s.body, getString(R.string.dev_password), "", secret = true)
            s.actions(getString(R.string.common_save)) {
                if (accounts.add(name.value, word.value) == null) { name.error(getString(R.string.dev_person_taken)); return@actions false }
                draw(); true
            }
            s.show()
        }.view)
    }

    private fun person(accounts: ServerAccounts, p: ServerAccounts.Person, port: Int) {
        val link = Device.localIps().firstOrNull()?.let { "http://$it:$port/${LinkServer.ROOT}/k/${p.key}" }
        val rows = buildList<Pair<String, () -> Unit>> {
            link?.let {
                add(getString(R.string.dev_link_copy) to { design.copy(getString(R.string.dev_link_copy), it, sensitive = true) })
                add(getString(R.string.dev_link_share) to {
                    startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, it), getString(R.string.dev_link_share)))
                })
            }
            add(getString(R.string.dev_password_set) to {
                val s = design.sheet(getString(R.string.dev_password_set), getString(R.string.dev_password_body))
                val word = design.field(s.body, getString(R.string.dev_password), "", secret = true)
                s.actions(getString(R.string.common_save)) { accounts.setPassword(p.id, word.value); draw(); true }
                s.show()
            })
            add(getString(R.string.dev_link_new) to { design.confirm(getString(R.string.dev_link_new), getString(R.string.dev_link_new_body), getString(R.string.dev_link_new)) { accounts.newKey(p.id); draw() } })
            if (p != accounts.people().first()) add(getString(R.string.dev_person_remove) to {
                design.confirm(getString(R.string.dev_person_remove), getString(R.string.dev_person_remove_body, p.name), getString(R.string.dev_person_remove)) { accounts.remove(p.id); draw() }
            })
        }
        design.choose(p.name, rows.map { it.first to null }, -1) { i -> rows[i].second() }
    }

    // --- Stremio, Nuvio and others -------------------------------------------------------------------

    /** The two addons for the apps that take Stremio's, and how each behaves. */
    private fun drawApps() {
        fun switched() { MediaHost.instance?.let { host -> background({ host.addonSwitched() }) { draw() } } ?: draw() }
        if (MediaHost.instance == null && (cfg.libraryAddon || cfg.onlineAddon))
            design.group(content).item(design.listRow(Icon.Power, getString(R.string.lib_server_off), getString(if (ServerService.active) R.string.state_starting else R.string.dev_server_start), Trailing.None) { startServer() }.view)
        if (MediaHost.instance?.addonProblem != null) design.group(content).item(design.listRow(Icon.Warning, getString(R.string.dev_no_port), null, Trailing.None).view)

        val lib = design.group(content, getString(R.string.apps_library), getString(R.string.apps_library_body))
        lib.item(design.switchRow(Icon.Folder, getString(R.string.lib_stremio_on), null, cfg.libraryAddon) { cfg.libraryAddon = it; switched() }.row.view)
        if (cfg.libraryAddon) {
            lib.item(design.listRow(Icon.OpenExternal, getString(R.string.apps_add), getString(R.string.apps_add_body), Trailing.External) { addTo("") }.view)
            lib.switch(Icon.Home, R.string.apps_shelves, R.string.apps_shelves_body, cfg.addonShelves) { cfg.addonShelves = it }
        }

        val on = design.group(content, getString(R.string.apps_online), getString(R.string.apps_online_body))
        on.item(design.switchRow(Icon.Cloud, getString(R.string.lib_stremio_on), null, cfg.onlineAddon) { cfg.onlineAddon = it; switched() }.row.view)
        if (cfg.onlineAddon) {
            on.item(design.listRow(Icon.OpenExternal, getString(R.string.apps_add), getString(R.string.apps_add_body), Trailing.External) { addTo("${LibraryAddon.ONLINE}/") }.view)
            on.pick(Icon.Network, R.string.apps_torrents, null, listOf(OnlineCore.Torrents.PHONE to getString(R.string.apps_torrents_phone), OnlineCore.Torrents.APP to getString(R.string.apps_torrents_app), OnlineCore.Torrents.BOTH to getString(R.string.apps_torrents_both)),
                cfg.onlineTorrents, listOf(R.string.apps_torrents_phone_body, R.string.apps_torrents_app_body, R.string.apps_torrents_both_body)) { cfg.onlineTorrents = it }
            on.pick(Icon.Layers, R.string.apps_most, R.string.apps_most_body, listOf(5, 10, 15, 20, 30, 50, 100).map { it to "$it" }, cfg.onlineMost) { cfg.onlineMost = it }
            on.switch(Icon.Tune, R.string.apps_fits, R.string.apps_fits_body, cfg.onlineFits) { cfg.onlineFits = it }
            on.switch(Icon.Check, R.string.apps_skip, R.string.apps_skip_body, cfg.onlineSkipOwned) { cfg.onlineSkipOwned = it }
            if (cfg.onlineTorrents != OnlineCore.Torrents.APP) {
                on.pick(Icon.Cpu, R.string.apps_engine, null, listOf(OnlineCore.Engine.TORRSERVER to "TorrServer", OnlineCore.Engine.BUILTIN to getString(R.string.apps_engine_builtin)),
                    cfg.onlineEngine, listOf(R.string.apps_engine_ts_body, R.string.apps_engine_builtin_body)) { cfg.onlineEngine = it; switched() }
                if (cfg.onlineEngine == OnlineCore.Engine.TORRSERVER) drawTorrServer(on)
            }
            if (cfg.onlineTorrents != OnlineCore.Torrents.APP) on.pick(Icon.Storage, R.string.apps_ahead, R.string.apps_ahead_body, listOf(50, 100, 150, 300, 600, 1000).map { it to ltr("$it MB") }, cfg.onlineAheadMb) { cfg.onlineAheadMb = it }
        }
        if (!cfg.libraryAddon && !cfg.onlineAddon) return

        val o = cfg.addonSubtitles(this)
        fun set(n: FoundSubtitles.Options) = cfg.setAddonSubtitles(n)
        val subs = design.group(content, getString(R.string.apps_subs), getString(R.string.apps_subs_body))
        subs.item(design.switchRow(Icon.Chat, getString(R.string.lib_stremio_on), null, cfg.addonSubs) { cfg.addonSubs = it; draw() }.row.view)
        if (cfg.addonSubs) {
            subs.pick(Icon.Layers, R.string.apps_subs_most, R.string.apps_subs_most_body, listOf(1, 2, 3, 5, 8, 10, 15, 20, 30, 40).map { it to "$it" }, o.most) { set(o.copy(most = it)) }
            subs.pick(Icon.Refresh, R.string.apps_subs_sync, null, listOf(FoundSubtitles.Sync.APPLY to getString(R.string.apps_sync_apply), FoundSubtitles.Sync.CHECK to getString(R.string.apps_sync_check), FoundSubtitles.Sync.OFF to getString(R.string.lib_off)),
                o.sync, listOf(R.string.apps_sync_apply_body, R.string.apps_sync_check_body, R.string.apps_sync_off_body)) { set(o.copy(sync = it)) }
            if (o.sync != FoundSubtitles.Sync.OFF) {
                subs.pick(Icon.Search, R.string.apps_subs_check, R.string.apps_subs_check_body, listOf(0, 2, 4, 6, 8, 10, 12).map { it to "$it" }, o.check) { set(o.copy(check = it)) }
                subs.pick(Icon.Eye, R.string.apps_subs_least, R.string.apps_subs_least_body, listOf(0, 30, 40, 50, 60, 70, 80, 90).map { it to if (it == 0) getString(R.string.apps_subs_all) else "$it%" }, o.least) { set(o.copy(least = it)) }
                if (cfg.subtitleSources) subs.switch(Icon.Key, R.string.apps_subs_paid, R.string.apps_subs_paid_body, o.checkPaid) { set(cfg.addonSubtitles(this).copy(checkPaid = it)) }
            }
            subs.pick(Icon.Clock, R.string.apps_subs_wait, R.string.apps_subs_wait_body, listOf(3, 5, 8, 12, 20, 30, 40).map { it to resources.getQuantityString(R.plurals.apps_seconds, it, it) }, o.waitSeconds) { set(o.copy(waitSeconds = it)) }
            subs.pick(Icon.Headphones, R.string.apps_hearing, null, listOf(FoundSubtitles.Hearing.ANY to getString(R.string.apps_hearing_any), FoundSubtitles.Hearing.HIDE to getString(R.string.apps_hearing_hide), FoundSubtitles.Hearing.PREFER to getString(R.string.apps_hearing_prefer)), o.hearing) { set(o.copy(hearing = it)) }
            subs.switch(Icon.Info, R.string.apps_subs_titles, R.string.apps_subs_titles_body, o.titles) { set(cfg.addonSubtitles(this).copy(titles = it)) }
        }

        val watch = design.group(content, getString(R.string.apps_watching))
        watch.switch(Icon.Eye, R.string.apps_watched, R.string.apps_watched_body, cfg.addonWatched) { cfg.addonWatched = it }
        watch.item(design.listRow(Icon.Play, getString(R.string.apps_players), Players.list(this).take(3).joinToString(getString(R.string.list_comma)) { playerName(it) }.ifEmpty { getString(R.string.apps_players_none) }) { showPlayers() }.view)

        val link = design.group(content, getString(R.string.apps_address))
        link.check("${cfg.libraryAddonKey}/" + (if (cfg.libraryAddon) "" else "${LibraryAddon.ONLINE}/") + "manifest.json", addonPort)
        link.item(design.listRow(Icon.Key, getString(R.string.lib_stremio_newkey), getString(R.string.lib_stremio_newkey_body), Trailing.None) {
            design.confirm(getString(R.string.lib_stremio_newkey), getString(R.string.lib_stremio_newkey_body), getString(R.string.lib_stremio_newkey_do)) {
                cfg.libraryAddonKey = cfg.randomKey(); draw()
            }
        }.view)
    }

    /** Whether TorrServer is here, on its way, or why not. The page draws itself again while it is on its way. */
    private fun drawTorrServer(g: MobileUi.GroupLayout) {
        val percent = TorrServerInstall.percent
        val here = TorrServerInstall.installed(this)
        val size = ltr("%.0f MB".format(Locale.ROOT, TorrServerInstall.SIZE / 1e6))
        val state = when {
            percent != null -> getString(R.string.apps_ts_downloading, ltr("$percent%"))
            here -> getString(R.string.apps_ts_installed, ltr(TorrServerInstall.VERSION))
            TorrServerInstall.problem != null -> getString(R.string.apps_ts_failed, ltr(TorrServerInstall.problem.orEmpty()))
            else -> getString(R.string.apps_ts_get, size)
        }
        g.item(design.listRow(if (here) Icon.Check else Icon.Download, "TorrServer", state, Trailing.None) {
            if (here) design.confirm("TorrServer", getString(R.string.apps_ts_remove_body), getString(R.string.apps_ts_remove)) { TorrServerInstall.remove(this); draw() }
            else { TorrServerInstall.fetch(this); draw() }
        }.view)
        if (percent != null) { content.removeCallbacks(redraw); content.postDelayed(redraw, 1_000) }
    }

    private val redraw = Runnable { if (!isFinishing && !isDestroyed) draw() }

    private val addonPort get() = cfg.addonPort.takeIf { it > 0 } ?: LibraryAddon.PORT

    private fun playerName(c: AppsCore.Count) = c.label.ifEmpty { getString(R.string.apps_player_other) }

    private fun showPlayers() {
        val s = design.sheet(getString(R.string.apps_players), getString(R.string.apps_players_body))
        val list = Players.list(this)
        if (list.isEmpty()) s.body.addView(design.text(getString(R.string.apps_players_none), TypeStyle.BodyMedium, p.onSurfaceVariant))
        else design.group(s.body).let { g ->
            for (c in list) g.item(design.listRow(Icon.Play, playerName(c), android.text.format.DateUtils.getRelativeTimeSpanString(c.last, System.currentTimeMillis(), android.text.format.DateUtils.MINUTE_IN_MILLIS).toString(),
                Trailing.None, value = resources.getQuantityString(R.plurals.apps_opened, c.opened, c.opened)).view)
        }
        if (list.isEmpty()) s.done() else s.actions(getString(R.string.apps_players_forget)) { Players.forget(this); draw(); true }
        s.show()
    }

    /**
     * Copies an addon's address and opens the app to paste it. A stremio:// link would not do for Stremio: it turns such a
     * link into https, which a phone at home does not answer. An app's own address says who it is for, so Aurelio knows
     * later who plays.
     */
    private fun addTo(addon: String) {
        fun address(host: String, app: AppsCore.App?) = "http://$host:$addonPort/${cfg.libraryAddonKey}/" + (app?.let { "${AppsCore.TAG}${it.id}/" } ?: "") + addon + "manifest.json"
        val takers = packageManager.queryIntentActivities(Intent(Intent.ACTION_VIEW, Uri.parse("stremio://addon/manifest.json")).addCategory(Intent.CATEGORY_BROWSABLE), 0).map { it.activityInfo.packageName }
        val rows = (takers + STREMIO_APPS).distinct().filter { it != packageName }.mapNotNull { pkg ->
            val launch = packageManager.getLaunchIntentForPackage(pkg) ?: return@mapNotNull null
            val name = packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString()
            Triple(name, getString(R.string.lib_stremio_open_body)) {
                design.copy(name, address("127.0.0.1", AppsCore.byPackage(pkg)), sensitive = true)
                android.widget.Toast.makeText(this, R.string.lib_stremio_paste, android.widget.Toast.LENGTH_LONG).show()
                runCatching { startActivity(launch) }.onFailure { design.snackbar(it.text()) }; Unit
            }
        } + Triple(getString(R.string.lib_stremio_here), getString(R.string.apps_here_body)) { design.copy(getString(R.string.lib_stremio_here), address("127.0.0.1", null), sensitive = true) } +
            listOfNotNull(Device.localIps().firstOrNull()?.let { ip -> Triple(getString(R.string.lib_stremio_lan), ltr("$ip:$addonPort") + " · " + getString(R.string.lib_stremio_lan_body)) { design.copy(getString(R.string.lib_stremio_lan), address(ip, null), sensitive = true) } })
        design.choose(getString(R.string.apps_add), rows.map { it.first to it.second }, -1) { i -> rows[i].third() }
    }

    companion object {
        private val saves by lazy { java.util.concurrent.Executors.newSingleThreadExecutor { r -> Thread(r, "title-choice").apply { isDaemon = true } } }
        const val LIBRARY = "library"; const val SEARCH = "search"; const val FOUND = "found"; const val NAMES = "names"; const val CLEAN = "clean"; const val PLAYBACK = "playback"; const val QUALITY = "quality"; const val TITLE = "title"; const val DOWNLOADS = "downloads"; const val SUBTITLES = "subtitles"; const val DEVICES = "devices"; const val PROFILES = "profiles"; const val APPS = "apps"
        private val STREMIO_APPS = listOf("com.stremio.one", "com.nuvio.app")

        fun titleOf(section: String) = when (section) {
            QUALITY -> R.string.set_quality; SEARCH -> R.string.series_set_title; FOUND -> R.string.found_title; NAMES -> R.string.set_names; CLEAN -> R.string.clean_title; PLAYBACK -> R.string.addons_playback
            PROFILES -> R.string.profiles_title; TITLE -> R.string.series_quality; DOWNLOADS -> R.string.nav_downloads; SUBTITLES -> R.string.set_subtitles; DEVICES -> R.string.set_devices; APPS -> R.string.apps_title; else -> R.string.set_library
        }

        /** The page of one monitored title's own choice of releases. */
        fun titleIntent(ctx: Context, type: String, id: String, name: String): Intent = intent(ctx, TITLE).putExtra("type", type).putExtra("id", id).putExtra("name", name)

        fun intent(ctx: Context, section: String): Intent = Intent(ctx, MediaSettingsActivity::class.java).putExtra("section", section)
    }
}
