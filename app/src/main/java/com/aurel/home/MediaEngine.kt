package com.aurel.home

import android.content.Context
import com.aurel.home.OrganizerCore.Identity
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit

/**
 * Discover and Library: finds titles and streams through Stremio addons, sends the chosen stream to
 * the [Downloader], follows it, and files it with the [Organizer] once it finishes. Every download
 * started here is a request (requests.json) that remembers its IMDb id, title, year and episode, so
 * the organizer never has to guess what it is. A background tick (every 10 s) follows the downloads;
 * the API ([MediaRoutes]) serves its snapshot, so a screen never waits on the network for it.
 */
class MediaEngine(private val ctx: Context, private val paths: Paths) {
    internal val cfg = Config(ctx)
    val stremio = Stremio(paths)
    val releases = ReleaseDates(JsonFile.of(File(paths.root, "releases.json")), { cfg.releaseDates })
    internal val fresh = Fresh(stremio, releases)
    internal val collections = Collections({ cfg.releaseDates })
    private val folders = MediaFolders(ctx, cfg)
    val library = Library(::mediaDirs, JsonFile.of(File(paths.root, "identified.json")), identify = { type, name, year ->
        stremio.identify(name, year, type)?.let { Triple(it.id, it.name, it.year) }?.takeIf { OrganizerCore.IMDB.matches(it.first) }
    }, others = { own -> AurelServerCore.folders(Storage.volumes(ctx).map { it.root }, own) }, anywhere = { finder.items() })
    /** Movies and episodes anywhere else on the phone. */
    val finder: Finder by lazy {
        Finder(JsonFile.of(File(paths.root, "found.json")), { if (Storage.hasAccess(ctx)) Storage.volumes(ctx).map { it.root } else emptyList() }, ::leftToOthers, stremio::match, { playsFor(it) }, { library.changed() })
    }
    val organizer = Organizer(paths, cfg, stremio, ::mediaDirs)
    internal val pictures = Pictures(stremio, JsonFile.of(File(paths.root, "pictures.json"))) { organizer.log.add(it) }
    /** What was watched, also of titles that are not here. */
    val seen = Seen(JsonFile.of(File(paths.root, "seen.json")))
    private val deleted = JsonFile.of(File(paths.root, "deleted.json"))
    /** Monitored series and movies: they find and download what is missing on their own. */
    val series = SeriesTracker(this, cfg, stremio, organizer, paths)
    val movies = MovieTracker(this, cfg, stremio, organizer, paths)
    /** The download manager's engine calls (the Downloads screens run them off the UI thread). */
    internal val downloader = Downloads.of(ctx)
    val downloads = DownloadHub(downloader, ::removedByUser, ::say)
    private val routes = MediaRoutes(this)
    private val requests = JsonFile.of(File(paths.root, "requests.json"))
    private val subtitles by lazy { SubtitleQueue(cfg, organizer, JsonFile.of(File(paths.root, "subtitles.json"))) }
    private var ticker: ScheduledExecutorService? = null
    val traktSync = TraktSync(this, cfg, ctx.filesDir) { ServerHost.accounts(ctx) }
    val traktLists = TraktLists(this, cfg)
    private val scrobbler = Scrobbler(ctx) { traktSync.addKnown(it) }
    private val work = Executors.newSingleThreadExecutor()
    private val notices = MediaNotices(ctx, cfg)
    private val guard = DownloadGuard(ctx, cfg, paths, ::host, { organizer.log.add(it) }, notices::lowSpace)
    @Volatile internal var snapshot: List<Torrent> = emptyList()
        private set
    @Volatile private var lastAuto = 0L
    @Volatile private var organizePending = false
    /** Torrents seen ready at the last tick, so "complete" is notified once; null until the first tick. */
    private var readySeen: Set<String>? = null
    private var lastReview = -1
    private var lastErrors = ""

    /** A text in the app's language: messages the engine gives to screens and notifications. */
    internal fun tr(id: Int, vararg args: Any): String = AppLocale.wrap(ctx, cfg.language).getString(id, *args)

    /** An error in the app's language where it has a text for it. */
    internal fun say(e: Throwable): String = if (e is Told) tr(e.text, *e.args) else e.message ?: e.javaClass.simpleName

    /** Why downloads wait ("wifi", "battery", "heat"), or null. */
    val holdReason: String? get() = guard.reason

    private val trackersFile = File(paths.root, "trackers.txt")
    @Volatile private var trackersFetching = false

    /** Loads the cached tracker list and, weekly, fetches a fresh one (only with [Config.trackersAuto]). */
    private fun refreshTrackers() {
        if (!cfg.trackersAuto) { TrackersCore.fetched = emptyList(); return }
        if (TrackersCore.fetched.isEmpty() && trackersFile.isFile) TrackersCore.fetched = TrackersCore.parse(runCatching { trackersFile.readText() }.getOrDefault(""))
        if (trackersFetching || (trackersFile.isFile && System.currentTimeMillis() - trackersFile.lastModified() < 7L * 86_400_000)) return
        trackersFetching = true
        work.execute {
            try {
                val list = TrackersCore.parse(String(Stremio.get(TrackersCore.LIST_URL, 15_000, 256 shl 10), Charsets.UTF_8))
                if (list.size >= 5) { trackersFile.writeText(list.joinToString("\n")); TrackersCore.fetched = list; organizer.log.add("Tracker list updated (${list.size})") }
                else trackersFile.setLastModified(System.currentTimeMillis())
            } catch (e: Exception) {
                organizer.log.add("Tracker list not updated: ${e.message}")
                // Try again in a day, not every tick.
                runCatching { if (!trackersFile.isFile) trackersFile.writeText(""); trackersFile.setLastModified(System.currentTimeMillis() - 6L * 86_400_000) }
            } finally { trackersFetching = false }
        }
    }

    fun start() {
        if (ticker != null) return
        scrobbler.start()
        stremio.tmdbKey = { cfg.tmdbKey }
        stremio.titleLists = { cfg.titleLists }
        ticker = Executors.newSingleThreadScheduledExecutor().also {
            it.scheduleWithFixedDelay({ runCatching { tick() }.onFailure { e -> organizer.log.add("Tick failed: ${e.message}") } }, 5, 10, TimeUnit.SECONDS)
        }
    }

    fun stop() {
        scrobbler.stop()
        ticker?.shutdownNow(); ticker = null
        work.shutdownNow(); filing.shutdownNow(); seeking.shutdownNow(); series.stop(); movies.stop()
    }

    /** The media folders: Downloads/Movies and Downloads/Shows while torrents run, Movies and Shows once filed (see [MediaDirs]). */
    fun mediaDirs(): MediaDirs = folders.dirs()

    internal fun host(guest: String): String = mediaDirs().hostPath(guest)

    // --- requests -------------------------------------------------------------------------

    /** The requests as saved. Shared: read them, never change them. */
    internal fun requestsSnapshot(): List<JSONObject> = requests.peek().objects(JsonFile.ITEMS)

    private fun updateRequests(block: (MutableList<JSONObject>) -> Unit) = requests.edit { root ->
        val list = root.objects(JsonFile.ITEMS).toMutableList()
        block(list)
        // Finished and removed requests are kept for a while, as history.
        val now = System.currentTimeMillis()
        val (open, past) = list.partition { it.optString("state") in OPEN_STATES }
        val keep = past.filter { now - it.optLong("updated") < 30L * 86_400_000 }.takeLast(300).map { it.optString("id") }.toSet() + open.map { it.optString("id") }
        root.put(JsonFile.ITEMS, JSONArray(list.filter { it.optString("id") in keep }))
    }

    private fun identity(req: JSONObject) = Identity(
        req.optString("type"), req.optString("name"), req.optInt("year", 0).takeIf { it > 0 }, req.optString("imdb").takeIf { OrganizerCore.IMDB.matches(it) },
        req.optInt("season", -1).takeIf { it >= 0 }, req.optInt("episode", -1).takeIf { it >= 0 }?.let { listOf(it) }.orEmpty(), span(req),
    )

    private fun span(req: JSONObject) = if (!req.has("before")) null else AnimeCore.Span(req.optInt("before"), req.optInt("count"), req.optBoolean("absolute"))

    /** Whether [id] is an anime show, by what the addons say of it; anime movies follow the movie settings. */
    internal fun isAnime(type: String, id: String): Boolean = type == "series" && runCatching { stremio.meta(type, id.substringBefore(':'))?.anime }.getOrNull() == true

    /** libtorrent checks every piece as it arrives, so finished is ready. */
    private fun ready(t: Torrent) = t.complete

    internal fun torrentFor(req: JSONObject, list: List<Torrent> = snapshot): Torrent? {
        val hash = req.optString("infoHash").lowercase()
        return list.firstOrNull { it.client == req.optString("client") && ((hash.isNotEmpty() && it.infoHash?.lowercase() == hash) || it.key == req.optString("key")) }
    }

    // --- the tick -------------------------------------------------------------------------

    private fun tick() {
        refreshTrackers()
        val online = downloader.running()
        val all = downloader.list()
        snapshot = all
        ServerWidget.refresh(ctx)
        val now = System.currentTimeMillis()
        // Requests made with the torrent apps of 1.1 and older: nothing will finish them any more.
        if (requestsSnapshot().any { it.optString("state") == "downloading" && it.optString("client") != Downloader.ID })
            updateRequests { list -> list.filter { it.optString("state") == "downloading" && it.optString("client") != Downloader.ID }.forEach { it.put("state", "removed").put("updated", now) } }
        val readyNow = all.filter(::ready).map { it.id }.toSet()
        readySeen?.let { seen -> all.filter { it.id in readyNow && it.id !in seen }.forEach { notices.downloaded(it.name) } }
        readySeen = readyNow
        if (online) guard.run(all, downloader, now)
        measure(all)
        if (online) unmask(all)
        if (online) chooseFiles(all)
        if (online) listen(all)
        val newlyComplete = follow(all, online, now)
        series.tick(now); movies.tick(now)
        housekeeping(now)
        if (newlyComplete && cfg.organizeAuto) organizePending = true
        if (!organizing && (organizePending || (cfg.organizeAuto && now - lastAuto > 10 * 60_000))) {
            organizePending = false; lastAuto = now; organizing = true
            // On a thread of its own: copying a season to a card takes minutes, and downloads must be watched meanwhile.
            filing.execute { try { organizeNow(false) } catch (e: Exception) { organizer.log.add("Organizing failed: ${e.message}") } finally { organizing = false } }
        }
    }

    /** The usual download speed in bytes a second; 0 while it is not known. */
    val speed: Long get() = usual.known
    @Volatile private var usual = AheadCore.Speed.of(cfg.usualSpeed)
    private fun measure(all: List<Torrent>) {
        val now = all.filter { !it.complete && !it.stopped && !it.waiting }.sumOf { it.downSpeed }
        // Stepping back for a video says nothing about the usual speed.
        if (now <= 0 || downloader.yielding) return
        usual = usual.plus(now)
        if (usual.samples < 720 && usual.samples % 12 == 0 || System.currentTimeMillis() - speedSaved > 10 * 60_000L) { speedSaved = System.currentTimeMillis(); cfg.usualSpeed = usual.text() }
    }
    private var speedSaved = 0L

    /** Why [bytes] are too much for this phone and its connection to fetch without asking; null when they are not. */
    internal fun tooLarge(bytes: Long): AheadCore.Why? = AheadCore.tooLarge(bytes, freeForDownloads(), speed)

    /** Room for an episode of [size] beside what the guard keeps free; what was watched of shows that come a few at a time goes for it. */
    internal fun roomFor(size: Long): Boolean {
        fun enough() = freeForDownloads() > (if (size > 0) size else AheadCore.TYPICAL) + AheadCore.RESERVE / 2 + (512L shl 20)
        if (enough()) return true
        cleanup.makeRoom(::enough).let { if (it.isNotEmpty()) notices.cleaned(it) }
        return enough()
    }

    internal fun saysAhead(id: String, name: String, season: Int, why: AheadCore.Why, bytes: Long, ready: Int?, missing: Int) = notices.ahead(id, name, season, why, bytes, if (speed > 0) bytes / speed else -1, ready, missing)
    internal fun saysAheadNext(id: String, name: String, next: List<String>, full: Boolean) = notices.aheadNext(id, name, next, full)

    /** The "s:e" keys of [item] that somebody watched to the end: its files here, or by Trakt. */
    internal fun watchedOf(item: LibraryIndex.Item): Set<String> = ServerHost.accounts(ctx).allWatch().let { all ->
        item.videos.keys.filter { k -> Catalog.id("episode:${item.id}:$k").let { id -> all.any { it[id]?.played == true } } }.toSet()
    } + item.imdb?.let(seen::episodesOf).orEmpty()

    /** Whether somebody finished the film [item], for one without an IMDb number. */
    internal fun movieWatched(item: LibraryIndex.Item): Boolean = Catalog.id("movie:${item.id}").let { id -> ServerHost.accounts(ctx).allWatch().any { it[id]?.played == true } }

    /** What players finished of the library, kept by IMDb number: it is still known when the files are gone. */
    internal fun harvest() {
        val watch = ServerHost.accounts(ctx).allWatch()
        val keys = HashMap<String, Long>(); val names = HashMap<String, String>()
        for (item in library.items()) {
            val imdb = item.imdb ?: continue
            for (k in item.videos.keys) {
                val movie = item.type == "movie"
                val id = Catalog.id(if (movie) "movie:${item.id}" else "episode:${item.id}:$k")
                val at = watch.mapNotNull { it[id] }.filter { it.played }.maxOfOrNull { it.last } ?: continue
                val key = if (movie) TraktSyncCore.movieKey(imdb) else TraktSyncCore.episodeKey(imdb, k.substringBefore(':').toIntOrNull() ?: continue, k.substringAfter(':').toIntOrNull() ?: continue)
                keys[key] = at; names[imdb] = item.name
            }
        }
        seen.mark(keys, names, harvest = true)
    }

    /** Followed titles are brought in line with what was watched. */
    internal fun settleSeen() { series.settle(); movies.settle() }

    /** What was watched, looked up once for a whole list: 2: all of it that has aired, 1: some of it, 0: none. */
    internal inner class SeenNow {
        val keys = seen.keys()
        private val shows = Seen.episodes(keys)
        private val aired by lazy { series.airedEpisodes() }

        fun state(type: String, imdb: String): Int {
            if (type == "movie") return if (TraktSyncCore.movieKey(imdb) in keys) 2 else 0
            val mine = shows[imdb]?.filter { !it.startsWith("0:") }.orEmpty()
            if (mine.isEmpty()) return 0
            val all = aired[imdb]?.takeIf { it.isNotEmpty() }?.let { mine.toSet().containsAll(it) } ?: seen.aired(imdb).let { it > 0 && mine.size >= it }
            return if (all) 2 else 1
        }
    }

    /** A player opened from the app says where it stopped, or the user says that it was watched ([on]; false takes that back). */
    internal fun watched(type: String, id: String, season: Int?, episode: Int?, position: Long, duration: Long, on: Boolean?, name: String = "") {
        val item = library.find(type, id)
        val imdb = item?.imdb ?: id.takeIf { OrganizerCore.IMDB.matches(it) }
        val key = imdb?.let { if (type == "movie") TraktSyncCore.movieKey(it) else if (season != null && episode != null) TraktSyncCore.episodeKey(it, season, episode) else null }
        if (item != null && (item.type == "movie" || season != null && episode != null)) {
            val accounts = ServerHost.accounts(ctx); val person = accounts.ensureOwner(android.os.Build.MODEL.orEmpty().take(30).ifBlank { "Owner" })
            val file = Catalog.id(if (type == "movie") "movie:${item.id}" else "episode:${item.id}:$season:$episode")
            if (on == null) accounts.progress(person.id, file, position * 10_000, duration * 10_000, true)
            else accounts.mark(person.id, listOf(file)) { if (on) it.copy(played = true, playCount = it.playCount + 1, positionTicks = 0, last = System.currentTimeMillis()) else it.copy(played = false, playCount = 0, positionTicks = 0) }
        }
        if (key != null && on == false) seen.unmark(listOf(key))
        else if (key != null && on == true) seen.mark(mapOf(key to System.currentTimeMillis()), mapOf(imdb to (item?.name ?: name)))
        else if (on == null) harvest()
        settleSeen()
        if (type == "series") series.wake()
    }

    /** Trakt was asked since the app started, or is not asked at all. */
    internal fun watchedKnown(): Boolean = traktTried || !cfg.traktPull || !Trakt(cfg).connected
    @Volatile private var traktTried = false

    private val filing = Executors.newSingleThreadExecutor()
    @Volatile private var organizing = false

    /** The phone is online again, or on another network: what failed without it is tried again now. */
    fun online() { downloader.online(); Stremio.forgive(); series.wake(); movies.wake(); if (foundOffline) { foundOffline = false; foundAgain = true; lastFind = 0 } }

    @Volatile private var lastFind = 0L
    private var lastSaved = 0L
    private var lastTrakt = 0L
    private var lastSubtitles = 0L
    private var lastPictures = 0L
    private var lastCleanup = 0L
    private var lastDefaults = 0L
    private var lastManifests = System.currentTimeMillis() - 23 * SeriesCore.HOUR

    /** What is done now and then, on the engine's own background thread. */
    private fun housekeeping(now: Long) {
        fun every(last: Long, ms: Long, name: String, block: () -> Unit): Long {
            if (now - last < ms) return last
            work.execute { runCatching(block).onFailure { organizer.log.add("$name failed: ${it.message}") } }
            return now
        }
        lastTrakt = every(lastTrakt, 5 * 60_000L, "Trakt") {
            // What was watched comes first: the lists and the trackers go by it.
            try {
                if ((cfg.traktPush || cfg.traktPull) && Trakt(cfg).connected) traktSync.run() else harvest()
            } finally { traktTried = true }
            traktLists.tick()
        }
        lastSubtitles = every(lastSubtitles, 10 * 60_000L, "Subtitles") { subtitles.run() }
        lastPictures = every(lastPictures, 5 * 60_000L, "Preview pictures") {
            SeekPictures.kick(ctx, library.items().flatMap { it.videos.values }.distinct().sortedByDescending { it.lastModified() })
        }
        // Not in the first minute: the phone may just have started.
        if (cfg.findMode != "manual" && Storage.hasAccess(ctx) && now - startedAt > 60_000 && now - lastFind > 10 * 60_000L && (foundAgain || now - finder.lastRun > cfg.findHours * SeriesCore.HOUR)) { lastFind = now; foundAgain = false; findNow() }
        if (cfg.savePictures) lastSaved = every(lastSaved, 10 * 60_000L, "Pictures") { for (i in pictures.lacking(ownTitles()).take(6)) pictures.save(i) }
        lastCleanup = every(lastCleanup, 6 * SeriesCore.HOUR, "Delete watched") { cleanWatched() }
        lastDefaults = every(lastDefaults, SeriesCore.HOUR, "Built-in addons") { stremio.ensureDefaults() }
        lastManifests = every(lastManifests, SeriesCore.DAY, "Addon refresh") { stremio.refreshManifests() }
    }

    // --- torrents that are not what they say ------------------------------------------------------

    /** Those looked at: their file lists never change, and neither do the finished files. */
    private val looked = HashSet<String>()

    /**
     * Looks at what each torrent really holds, as soon as it says so and again when it is finished. A fake that was
     * fetched for a title goes with everything it brought, whoever picked it, and its release is never taken again;
     * one added by hand is only stopped, for the user to decide.
     */
    private fun unmask(all: List<Torrent>) {
        looked.retainAll(all.flatMap { listOf(it.key, it.key + "!") }.toSet())
        for (t in all) {
            if (!t.hasMetadata || t.files.isEmpty()) continue
            val mark = if (ready(t)) t.key + "!" else t.key
            if (mark in looked) continue
            val reqs = requestsSnapshot().filter { it.optString("state") in OPEN_STATES && torrentFor(it, listOf(t)) != null }
            val trick = FakeCore.trick(t.files.map { it.path to it.size }, reqs.firstOrNull()?.optString("name"), asked = reqs.isNotEmpty())
                ?: if (ready(t) && t.files.any { f -> f.selected && MediaNameCore.isVideo(f.path) && FakeCore.disguised(f.path, head(File(host(f.path)))) }) FakeCore.Trick.DISGUISE else null
            looked += mark
            if (trick == null) continue
            organizer.log.add("Fake torrent (${trick.name.lowercase()}): ${t.name}")
            if (reqs.isEmpty()) { if (downloader.stopAs(t.key, tr(R.string.dl_fake))) notices.failed(t.name, tr(R.string.dl_fake)); continue }
            val ids = reqs.map { it.optString("id") }.toSet(); val now = System.currentTimeMillis()
            updateRequests { list -> list.filter { it.optString("id") in ids }.forEach { it.put("state", "failed").put("reason", "fake").put("updated", now) } }
            for (r in reqs) giveUp(JSONObject(r.toString()).put("state", "failed").put("reason", "fake"), t)
        }
    }

    private fun head(f: File): ByteArray = runCatching { f.inputStream().use { s -> ByteArray(16).let { b -> b.copyOf(maxOf(0, s.read(b))) } } }.getOrDefault(ByteArray(0))

    // --- what is spoken in it ------------------------------------------------------------------------

    /**
     * A title whose profile asks for a sound: the file's own audio tracks are read as soon as its first piece is here.
     * A release the app chose that has none of the wanted ones goes, and the next one is looked for; one the user picked
     * is theirs, and they are only told.
     */
    private fun listen(all: List<Torrent>) {
        for (req in requestsSnapshot()) {
            if (req.optString("state") != "downloading" || req.has("sound")) continue
            val wanted = cfg.profileOf(req.optString("imdb"))?.audio?.takeIf { it.isNotEmpty() } ?: continue
            val t = torrentFor(req, all) ?: continue
            if (!t.hasMetadata) continue
            val videos = t.files.filter { it.selected && MediaNameCore.isVideo(it.path) }
            val file = videos.firstOrNull { it.index == req.optInt("fileIdx", -2) }
                ?: (if (req.optBoolean("pack")) videos.minByOrNull { it.path } else videos.maxByOrNull { it.size }) ?: continue
            val index = file.index.coerceAtLeast(0)
            val tracks = try {
                TrackCore.audio(file.size) { offset, length -> downloader.peek(t.key, index, offset, length) }
            } catch (_: TrackCore.NotYet) { continue }
            // Right after a piece arrives it may not be on the disk yet: only a whole file is given up on.
            if (tracks == null && !file.done) continue
            val has = TrackCore.speaks(tracks, wanted)
            val id = req.optString("id")
            updateRequests { list -> list.filter { it.optString("id") == id }.forEach { it.put("sound", when (has) { true -> "ok"; false -> "wrong"; null -> "unknown" }) } }
            if (has != false) continue
            val heard = tracks.orEmpty().mapNotNull { it.lang }.distinct()
            organizer.log.add("Sound is ${heard.joinToString()}, not ${wanted.joinToString()}: ${req.optString("release")}")
            notices.sound(req.optString("imdb"), req.optString("name"), req.optString("type") == "series", req.optInt("season", -1).takeIf { it >= 0 },
                req.optInt("episode", -1).takeIf { it >= 0 }, req.optString("release"), heard, wanted, replaced = ours(req))
            if (!ours(req)) continue
            val now = System.currentTimeMillis()
            updateRequests { list -> list.filter { it.optString("id") == id }.forEach { it.put("state", "failed").put("reason", "sound").put("updated", now) } }
            giveUp(JSONObject(req.toString()).put("state", "failed").put("reason", "sound"), t)
        }
    }

    // --- what a season's torrent holds -------------------------------------------------------------

    /**
     * Once a season's torrent has told its files: notes which episodes it brings, and leaves out those nobody asked for
     * (another season, or what the library has). An episode it doesn't have is looked for on its own again, and
     * one that was coming slowly by itself comes with the season instead.
     */
    private fun chooseFiles(all: List<Torrent>) {
        for (req in requestsSnapshot()) {
            if (!req.optBoolean("pack") || req.has("eps") || req.optString("state") != "downloading") continue
            val t = torrentFor(req, all) ?: continue
            if (!t.hasMetadata || t.files.isEmpty() || t.files.any { it.index < 0 }) continue
            val season = req.optInt("season", -1).takeIf { it >= 0 }
            val files = t.files.map { Triple(it.index, it.path, it.size) }
            // An anime season's torrent may count its episodes from the show's first one: its numbers tell.
            val span = span(req)?.let { s ->
                s.copy(absolute = AnimeCore.absolute(files.filter { MediaNameCore.isVideo(it.second) }.flatMap { MediaNameCore.parse(it.second.substringAfterLast('/')).absolute }, s))
            }
            val any = SeriesCore.episodesIn(files, season, span)
            val held = any.filterKeys { season == null || it.substringBefore(':') == "$season" }
            val mine = if (req.optBoolean("auto") && season != null) {
                val wanted = series.wantedOf(req.optString("imdb"), season, req.optString("id")) { r -> (torrentFor(r, all)?.progress ?: 0.0) < SLOW_PROGRESS }
                val got = held.filterKeys { it in wanted.keys }
                if (got.size < wanted.size) series.notWhole(req.optString("imdb"), season, req.optString("infoHash").lowercase())
                for (single in wanted.values.filterNotNull().filter { SeriesCore.key(season, it.optInt("episode")) in got }) withdraw(single, all)
                got
            } else held
            if (any.isNotEmpty() && mine.isEmpty() && req.optBoolean("auto")) {
                organizer.log.add("Not the season it says: ${req.optString("release")}")
                withdraw(req, all); continue
            }
            updateRequests { list -> list.filter { it.optString("id") == req.optString("id") }.forEach { it.put("eps", JSONArray(mine.keys.toList())).put("idx", JSONArray(mine.values.toList()))
                if (span?.absolute == true) it.put("absolute", true) } }
            select(t)
        }
    }

    /** Leaves out the videos of [t] that no request wants; everything stays when one of them doesn't say what it wants. */
    private fun select(t: Torrent) {
        val on = requestsSnapshot().filter { it.optString("state") in OPEN_STATES && torrentFor(it, listOf(t)) != null }
        val wanted = on.flatMap { r -> indexes(r).ifEmpty { return } }.toSet()
        val keep = t.files.filter { it.index in wanted || !MediaNameCore.isVideo(it.path) && !FakeCore.runs(it.path) }.map { it.index }.toSet()
        if (keep.size < t.files.size || t.files.any { !it.selected }) runCatching { downloader.select(t.key, keep) }
    }

    /** The files of its torrent that belong to [req]; empty: it doesn't say, or all of them. */
    private fun indexes(req: JSONObject): List<Int> = req.optJSONArray("idx")?.let { a -> (0 until a.length()).map(a::getInt) }
        ?: if (req.has("fileIdx")) listOf(req.optInt("fileIdx")) else emptyList()

    /** Ends a download the tracker started, without holding anything against its release. */
    private fun withdraw(req: JSONObject, all: List<Torrent>) {
        torrentFor(req, all)?.let { discard(it, req) }
        updateRequests { list -> list.filter { it.optString("id") == req.optString("id") }.forEach { it.put("state", "removed").put("updated", System.currentTimeMillis()) } }
    }

    /** When a torrent last received anything: without that, one that doesn't begin says nothing about its release. */
    private var lastMoving = 0L

    /** Brings the requests up to date with the clients; true when one of them has just finished. */
    private fun follow(all: List<Torrent>, answering: Boolean, now: Long): Boolean {
        if (requestsSnapshot().none { it.optString("state") in OPEN_STATES }) return false
        if (all.any { it.infoHash != null && it.downSpeed > SLOW_SPEED }) lastMoving = now
        var newlyComplete = false
        val failed = mutableListOf<Pair<JSONObject, Torrent?>>()
        updateRequests { reqs ->
            for (req in reqs) {
                val state = req.optString("state")
                if (state != "downloading" && state != "downloaded") continue
                val t = torrentFor(req, all)
                fun fail(reason: String) { req.put("state", "failed").put("reason", reason).put("updated", now); failed += JSONObject(req.toString()) to t }
                if (state == "downloading") {
                    // Written now and then only: it changes every tick while a download moves.
                    // A trickle is not moving: at that speed an episode takes days.
                    val moved = t != null && (t.progress > req.optDouble("lastProgress", -1.0) + 0.01 || t.downSpeed > SLOW_SPEED || t.stallExempt || guard.holds(t))
                    if ((!answering || moved) && now - req.optLong("progressAt") > 60_000) { req.put("progressAt", now); if (t != null) req.put("lastProgress", t.progress) }
                    val verdict = SeriesCore.verdict(now, req.optLong("added"), req.optLong("progressAt", req.optLong("added")), t != null, answering, cfg.seriesStallHours * SeriesCore.HOUR,
                        broken = t?.state == "error" && diskFine(), empty = t != null && t.progress == 0.0 && (t.asked || now - lastMoving < 2 * SeriesCore.HOUR),
                        nobody = t != null && !t.hasMetadata && t.peers == 0)
                    // One the user picked is theirs to give up on: only a torrent that is gone from its client ends it.
                    if (verdict == SeriesCore.Verdict.MISSING || (verdict != SeriesCore.Verdict.OK && ours(req))) { fail(verdict.name.lowercase()); continue }
                }
                if (t == null) {
                    // Finished, then taken out of the client by hand before it was filed: its files are found like any others.
                    if (state == "downloaded" && !organizing && answering && now - req.optLong("updated") > 30 * 60_000) req.put("state", "removed").put("updated", now)
                    continue
                }
                if (req.optString("key").isEmpty()) req.put("key", t.key)
                if (state == "downloading" && ready(t)) {
                    if (t.files.none { it.selected && MediaNameCore.isVideo(it.path) }) fail("novideo")
                    else { req.put("state", "downloaded").put("updated", now); newlyComplete = true }
                }
            }
        }
        for ((req, t) in failed) giveUp(req, t)
        return newlyComplete
    }

    /** The download folder is there and has room: a torrent in error is then the torrent's fault. */
    private fun diskFine() = mediaDirs().let { d -> listOf(d.downloadsShows, d.downloadsMovies).all { (it.isDirectory || it.mkdirs()) && guard.freeAt(it) > 1L shl 30 } }

    internal fun tracker(type: String): Tracker = if (type == "series") series else movies

    /** A download that failed: its release is blocked, its remains go (unless the user picked it), and the next one is looked for if the title is monitored. */
    private fun giveUp(req: JSONObject, t: Torrent?) {
        val reason = req.optString("reason")
        organizer.log.add("Download failed ($reason): ${req.optString("release")}")
        if (t != null && (ours(req) || reason == "fake")) discard(t, req)
        val tracker = tracker(req.optString("type"))
        if (req.optBoolean("quick") && reason != "missing") {
            tracker.block(req, reason, retryNow = false)
            // Several in a row with the wrong sound: the names are not to be trusted here, the user chooses.
            if (reason == "sound" && req.strings("tried").size >= MOST_WRONG_SOUND) return nothingAsked(req)
            work.execute { runCatching { if (again(req).let { it.optBoolean("near") || it.optBoolean("large") }) nothingAsked(req) }.onFailure { notices.failed(req.optString("name"), tr(reasonText(reason))) } }
            return
        }
        tracker.block(req, reason)
        // Of a wrong sound the user has been told already.
        if (reason != "sound" && !tracker.tracks(req.optString("imdb"))) notices.failed(req.optString("name"), tr(reasonText(reason)))
    }

    private fun nothingAsked(req: JSONObject) {
        val imdb = req.optString("imdb"); val profile = cfg.profileOf(imdb) ?: return
        val videoId = if (req.isNull("season") || req.isNull("episode")) imdb else StremioCore.videoId(imdb, req.optInt("season"), req.optInt("episode"))
        noFit(req.optString("type"), imdb, req.optString("name"), videoId, profile.name)
    }

    /** Whether the app chose the release, so that it may also give it up for another. */
    private fun ours(req: JSONObject) = req.optBoolean("auto") || req.optBoolean("quick")

    /** Starts the next best release of what [req] was for, leaving out all that were tried. */
    private fun again(req: JSONObject, whole: Boolean = req.optBoolean("whole")): JSONObject {
        val tried = req.strings("tried") + req.optString("infoHash").lowercase()
        val b = JSONObject().put("type", req.optString("type")).put("id", req.optString("imdb")).put("name", req.optString("name")).put("year", req.optInt("year", 0))
            .put("poster", req.optString("poster")).put("pack", req.optBoolean("pack")).put("auto", req.optBoolean("auto")).put("tried", JSONArray(tried.filter { it.isNotEmpty() }.distinct()))
        for (k in listOf("season", "episode")) if (!req.isNull(k)) b.put(k, req.getInt(k))
        return quick(b.put("whole", whole))
    }

    /** The open request that download [key] serves; null for one the user added by a link. */
    private fun requestOf(key: String): JSONObject? = snapshot.firstOrNull { it.key == key }?.let { t -> requestsSnapshot().firstOrNull { it.optString("state") in OPEN_STATES && torrentFor(it, listOf(t)) != null } }

    /** For the page of one download: null when it belongs to no title, else whether the app moves on by itself when nobody shares it. */
    fun movesOn(key: String): Boolean? = requestOf(key)?.let(::ours)

    /** Another release instead of download [key], which goes only once the other one has begun. The key of the new one. */
    fun another(key: String): String {
        val req = requestOf(key) ?: throw ApiError(404, tr(R.string.dl_gone))
        // Another one of the same: the season stays whole.
        val next = again(req, whole = true)
        if (next.optBoolean("near")) throw ApiError(404, tr(R.string.err_nothing_fits))
        dropRequest(req.optString("id"), again = false)
        return next.optString("key")
    }

    /** A player gives up a download: the torrent goes with its files; with [again] its release is blocked and the next one looked for. */
    internal fun dropRequest(id: String, again: Boolean): Boolean {
        val req = requestsSnapshot().firstOrNull { it.optString("id") == id && it.optString("state") in OPEN_STATES } ?: return false
        val t = torrentFor(req)
        if (t != null) discard(t, req)
        updateRequests { list -> list.filter { it.optString("id") == id }.forEach { it.put("state", "removed").put("updated", System.currentTimeMillis()) } }
        tracker(req.optString("type")).block(req, "removed", retryNow = again)
        return true
    }

    /** Takes a download off the list with everything it downloaded, unless another request still wants it. */
    private fun discard(t: Torrent, req: JSONObject) {
        if (requestsSnapshot().any { it.optString("id") != req.optString("id") && it.optString("state") in OPEN_STATES && torrentFor(it, listOf(t)) != null }) return
        runCatching { downloader.remove(t.key, deleteFiles = true) }
    }

    /** Runs the organizer against the current downloads; files subtitles and updates requests afterwards. */
    fun organizeNow(dryRun: Boolean): Organizer.Result {
        val all = snapshot
        val busy = HashSet<String>()
        val reqs = requestsSnapshot().filter { it.optString("state") in OPEN_STATES }
        for (t in all) {
            if (!ready(t)) {
                t.files.forEach { busy += host(it.path) }
                if (!t.hasMetadata && t.name.isNotEmpty()) for (g in listOf(MediaFoldersCore.GUEST_DL_MOVIES, MediaFoldersCore.GUEST_DL_SHOWS, MediaFoldersCore.GUEST_DOWNLOADS)) busy += host("$g/${t.name}")
            } else t.files.filter { !it.selected }.forEach { busy += host(it.path) }
        }
        val tracked = HashMap<String, Organizer.Tracked>()
        for (req in reqs) {
            val t = torrentFor(req, all)
            if (t != null && !ready(t)) continue
            // Files left over from a request that was filed only in part still belong to it.
            val own = indexes(req).toSet()
            val files = t?.files?.filter { it.selected && (own.isEmpty() || it.index < 0 || it.index in own || !MediaNameCore.isVideo(it.path)) }?.map { host(it.path) } ?: req.optJSONArray("waiting")?.let { a -> (0 until a.length()).map(a::getString).filter { File(it).isFile } }.orEmpty()
            val identity = identity(req).copy(single = files.count { MediaNameCore.isVideo(it) } == 1)
            for (f in files) tracked[f] = Organizer.Tracked(identity, req.getString("id"), req.optBoolean("auto"))
        }
        val takenAway = HashSet<String>()
        // Without the engine's answer an untracked file cannot be known to be safe to move.
        val completeSnapshot = downloader.running() && all.none { it.hasMetadata && it.files.isEmpty() }
        val result = organizer.run(dryRun, busy, tracked, allowUntracked = completeSnapshot) { file -> detach(file, all, takenAway) }
        if (dryRun) return result
        if (result.imported.isNotEmpty()) library.changed()
        notices.filed(result.imported)
        val errs = result.errors.joinToString("\n")
        if (errs.isNotEmpty() && errs != lastErrors) notices.error(errs)
        lastErrors = errs
        val review = organizer.reviewCount()
        if (lastReview >= 0 && review > lastReview) notices.review(review)
        lastReview = review
        if (reqs.isNotEmpty()) settle(tracked, result, all, takenAway)
        for (p in result.plans.filter { it.destination in result.imported }) p.identity?.let { wantSubtitles(mediaDirs().lib(p.destination!!), it) }
        return result
    }

    /** Moving a file that is being seeded would break the torrent: take it off the list first, keeping its files. */
    private fun detach(file: File, all: List<Torrent>, takenAway: MutableSet<String>) {
        val t = all.firstOrNull { t -> t.files.any { host(it.path) == file.path } } ?: return
        if (t.id in takenAway) return
        downloader.remove(t.key, deleteFiles = false)
        takenAway += t.id
    }

    /**
     * Brings each request in line with what the organizer did with its videos: all dealt with means done (and
     * the torrent and its remains may go), some waiting for the user means "partial" until they decide.
     */
    private fun settle(tracked: Map<String, Organizer.Tracked>, result: Organizer.Result, all: List<Torrent>, takenAway: Set<String>) {
        val now = System.currentTimeMillis()
        val inReview = organizer.waiting()
        val failed = mutableListOf<Pair<JSONObject, Torrent?>>()
        val after = mutableListOf<() -> Unit>()
        updateRequests { list ->
            for (req in list) {
                if (req.optString("state") !in OPEN_STATES) continue
                val videos = tracked.filter { it.value.requestId == req.getString("id") }.keys.filter { MediaNameCore.isVideo(it) }
                if (videos.isEmpty()) {
                    // What was left to place is gone: the user dealt with it outside Aurel.
                    if (req.optString("state") == "partial" && torrentFor(req, all) == null) req.drop("waiting").put("state", if (req.has("files")) "organized" else "removed").put("updated", now)
                    continue
                }
                val dests = videos.mapNotNull { result.bySource[it] }
                val left = videos.filter { it !in result.bySource && it !in result.skipped }
                val t = torrentFor(req, all)
                val filed = (0 until (req.optJSONArray("files")?.length() ?: 0)).map { req.getJSONArray("files").getString(it) }
                if (dests.isNotEmpty()) req.put("files", JSONArray((filed + dests).distinct()))
                if (left.isNotEmpty()) {
                    // Not placed and not in review: an error (no space) that the next run may get past.
                    if (left.any { it in inReview } || t == null || t.id in takenAway) req.put("state", "partial").put("updated", now).put("waiting", JSONArray(left))
                    continue
                }
                req.drop("waiting").put("updated", now)
                if (dests.isEmpty() && filed.isEmpty() && result.skipped.filterKeys { it in videos }.values.all { it == "sample" }) {
                    req.put("state", "failed").put("reason", "sample"); failed += JSONObject(req.toString()) to t
                    continue
                }
                req.put("state", "organized")
                if (dests.isEmpty()) result.skipped[videos.first()]?.let { req.put("reason", it) }
                if (t != null) { val done = JSONObject(req.toString()); after += { cleanUp(done, t, t.id in takenAway, dests.isNotEmpty(), result.bySource.keys) } }
            }
        }
        after.forEach { it() }
        for ((req, t) in failed) giveUp(req, t)
    }

    /** What stays of a filed download: in move mode nothing (samples and copies the library did not need go too), in link mode it keeps seeding unless the user said otherwise. */
    private fun cleanUp(req: JSONObject, t: Torrent, takenAway: Boolean, filed: Boolean, sources: Set<String>) {
        if (cfg.organizeMethod == "move") {
            // Another request may want other files of the same torrent (one episode each, out of a season).
            if (requestsSnapshot().any { it.optString("id") != req.optString("id") && it.optString("state") in OPEN_STATES && torrentFor(it, listOf(t)) != null }) return
            if (!takenAway) { if (!filed && req.optBoolean("auto")) discard(t, req); return }
            val roots = mediaDirs().scanRoots().map { it.first.absoluteFile.normalize() }.toSet()
            for (f in t.files.map { File(host(it.path)) }) if (f.isFile && f.path !in sources && f.delete()) LibraryFiles.pruneParents(f, roots)
            return
        }
        if (!cfg.removeFinished || takenAway) return
        val delete = t.safeToDelete(t.files.filter { host(it.path) in sources }.map { it.path }.toSet())
        if (delete) discard(t, req) else runCatching { downloader.remove(t.key, deleteFiles = false) }
    }

    /** Files a review entry as the user identified it. */
    internal fun resolveReview(id: String, identity: Identity, replace: Boolean): String {
        val all = downloader.list()
        val r = organizer.resolve(id, identity, replace) { file -> detach(file, all, HashSet()) }
        library.changed()
        dealtWith(r.source, r.destination)
        wantSubtitles(mediaDirs().lib(r.destination), identity)
        return r.destination
    }

    internal fun ignoreReview(id: String): Boolean = organizer.ignore(id)?.also { dealtWith(it, null) } != null

    /** A waiting file of a request was filed ([dest]) or ignored by the user: with the last one, the request is done. */
    private fun dealtWith(source: String, dest: String?) = updateRequests { list ->
        for (req in list) {
            val waiting = req.optJSONArray("waiting")?.let { a -> (0 until a.length()).map(a::getString) } ?: continue
            if (req.optString("state") != "partial" || source !in waiting) continue
            val left = waiting - source
            if (dest != null) req.put("files", req.array("files").put(dest))
            if (left.isEmpty()) req.drop("waiting").put("state", "organized") else req.put("waiting", JSONArray(left))
            req.put("updated", System.currentTimeMillis())
        }
    }

    // --- subtitles -----------------------------------------------------------------------------

    private fun wantSubtitles(video: File, id: Identity) {
        val imdb = id.imdb ?: return
        if (!cfg.subtitleAuto || cfg.subtitleLangsFor(imdb).isEmpty()) return
        subtitles.want(video, id.type, if (id.series) StremioCore.videoId(imdb, id.season, id.episodes.firstOrNull()) else imdb)
        lastSubtitles = 0
    }

    /** Looks for the wanted languages across the whole library, over the next hours. Returns how many videos lack one. */
    internal fun scanSubtitles(): Int {
        if (cfg.subtitleLangs.isBlank()) throw ApiError(409, tr(R.string.err_no_subtitle_langs))
        // Another server's files are left as they are.
        val own = library.items(0).filter { runCatching { library.requireOwn(it) }.isSuccess }
        return subtitles.wantMissing(own).also { lastSubtitles = 0 }
    }

    /** Looks for subtitles now, for a movie, a show, a season or an episode. Returns how many videos still lack one. */
    internal fun findSubtitles(type: String, id: String, season: Int?, episode: Int?): Pair<Int, Int> {
        val item = library.find(type, id) ?: throw ApiError(404, tr(R.string.err_not_in_library))
        if (cfg.subtitleLangsFor(item.imdb ?: id).isEmpty()) throw ApiError(409, tr(R.string.err_no_subtitle_langs))
        val videos = item.videos.filterKeys { k -> season == null || (k.substringBefore(':') == "$season" && (episode == null || k.substringAfter(':') == "$episode")) }
            .entries.distinctBy { it.value }.take(60)
        val lacking = videos.count { (k, f) ->
            organizer.fetchSubtitles(f, type, if (k.isEmpty()) id else "$id:$k")
            organizer.missingSubtitles(f, item.imdb ?: id, atLeast = 1).isNotEmpty()
        }
        return videos.size to lacking
    }

    /** What a player was offered, so that it can ask for one of them by its number. */
    private class Offer(val video: File, val lang: String, val sub: Stremio.Subtitle)
    private val offers = LinkedHashMap<String, Offer>()

    /** Subtitles to pick from for one video, as the player lists them. */
    internal fun subtitleOffers(video: File, type: String, videoId: String, language: String): JSONArray {
        val lang = OrganizerCore.languageCode(language) ?: return JSONArray()
        val found = organizer.offers(video, type, videoId, lang).take(40)
        return JSONArray(found.mapIndexed { i, sub ->
            val id = java.util.UUID.randomUUID().toString().replace("-", "")
            synchronized(offers) {
                offers[id] = Offer(video, lang, sub)
                while (offers.size > 300) offers.remove(offers.keys.first())
            }
            val from = sub.from.ifEmpty { "Aurelio" }
            // The release it was made for tells the subtitles apart; a number only when a service names none.
            val offer = JSONObject().put("id", id).put("name", sub.name.ifEmpty { "$from ${i + 1}" }).put("provider", from).put("language", lang).put("hearingImpaired", sub.hi)
            sub.facts.forEach { (key, value) -> offer.put(key, value) }
            offer
        })
    }

    internal fun addSubtitle(video: File, id: String): Boolean {
        val offer = synchronized(offers) { offers[id] }?.takeIf { it.video == video } ?: return false
        return runCatching { organizer.add(video, offer.lang, offer.sub) }.isSuccess
    }

    // --- downloads from Discover -----------------------------------------------------------

    internal fun startDownload(body: JSONObject, stream: StremioCore.Stream, pack: Boolean): JSONObject {
        if (!downloader.running()) throw ApiError(409, tr(R.string.err_server_off))
        if (stream.fake) throw ApiError(409, tr(R.string.err_fake))
        if (body.optString("type") == "movie") requireOut(body)
        val called = if (pack) stream.packName else stream.release
        val link = stream.magnet(called) ?: stream.url ?: throw ApiError(400, tr(R.string.err_nothing_to_download))
        val hash = stream.infoHash
        // One torrent can serve several requests: other episodes of it, or its next season.
        fun same(r: JSONObject) = if (pack) r.optBoolean("pack") && r.optInt("season", -1) == body.optInt("season", -1)
            else indexes(r).let { it.isEmpty() || stream.fileIdx == null || stream.fileIdx in it }
        requestsSnapshot().firstOrNull { hash != null && it.optString("infoHash") == hash && it.optString("state") in OPEN_STATES && same(it) }
            ?.let { throw ApiError(409, tr(R.string.err_already_downloading, it.optString("release"))) }
        val type = body.optString("type")
        val episode = body.optInt("episode", -1).takeIf { it >= 0 && !pack && type == "series" }
        val fileIdx = if (type == "series" && !pack) stream.fileIdx else stream.fileIdx?.takeIf { type == "movie" }
        // Decided before it downloads: a movie goes to Downloads/Movies, an episode or a season to Downloads/Shows.
        val target = mediaDirs().let { if (type == "series") it.downloadsShows else it.downloadsMovies }
        // One episode picked from a season pack: the pack's size says nothing about it.
        // Of a season an addon gives the size of one episode when it names a file.
        val need = if (type == "series" && fileIdx != null) 0L else (stream.sizeBytes ?: 0L) * if (pack && stream.fileIdx != null) body.optInt("count", 1).coerceAtLeast(1) else 1
        val free = guard.freeAt(target)
        if (need > 0 && free < need + (512L shl 20))
            throw ApiError(507, tr(R.string.notice_no_space, target.path, DownloadsCore.sizeText(need), DownloadsCore.sizeText(free)))
        val key = try { downloader.add(link, fileIdx, MediaFoldersCore.guestFor(if (type == "series") "series" else "movie")) }
            catch (e: java.io.IOException) { throw ApiError(502, say(e)) }
        val now = System.currentTimeMillis()
        val req = JSONObject().put("id", now.toString(36) + (hash?.take(6) ?: "")).put("type", type).put("imdb", body.optString("id").substringBefore(':'))
            .put("name", body.optString("name")).put("year", body.optInt("year", 0)).put("poster", body.optString("poster"))
            .put("season", body.optInt("season", -1).takeIf { type == "series" && it >= 0 } ?: JSONObject.NULL)
            .put("episode", episode ?: JSONObject.NULL)
            .put("pack", pack).put("infoHash", hash ?: JSONObject.NULL).put("client", Downloader.ID).put("key", key)
            .put("release", called).put("quality", stream.quality.label).put("size", stream.sizeBytes ?: 0)
            .put("addon", stream.addon).put("state", "downloading").put("added", now).put("updated", now)
            .put("score", stream.quality.score).put("auto", body.optBoolean("auto")).put("progressAt", now)
        if (fileIdx != null) req.put("fileIdx", fileIdx)
        val season = body.optInt("season", -1)
        if (season > 0 && isAnime(type, body.optString("id")))
            runCatching { stremio.meta(type, body.optString("id").substringBefore(':')) }.getOrNull()
                ?.let { m -> AnimeCore.span(m.videos.map { it.season to it.episode }, season) }
                ?.let { req.put("before", it.before).put("count", it.count) }
        if (body.optBoolean("quick")) req.put("quick", true)
        if (body.optBoolean("whole")) req.put("whole", true)
        body.optJSONArray("tried")?.let { req.put("tried", it) }
        updateRequests { it += req }
        organizer.log.add("Downloading $called")
        return req
    }

    /** What is known of a movie's release. [out]: it can be had at home. */
    class Outlook(val dates: ReleaseCore.Dates, val out: Boolean)

    /** [first] is the addon's own date, when it was read already. */
    internal fun outlook(id: String, year: Int?, first: String? = null): Outlook {
        val d = releases.of(id) ?: ReleaseCore.Dates()
        val cinema = d.cinema ?: SeriesCore.parseReleased(first ?: runCatching { stremio.meta("movie", id)?.released }.getOrNull())
        return d.copy(cinema = cinema).let { Outlook(it, ReleaseCore.isOut(it.home, cinema, year, System.currentTimeMillis())) }
    }

    /** A movie that is only in cinemas has camera recordings and fakes: nothing of it is downloaded, by hand neither. */
    private fun requireOut(b: JSONObject) {
        val id = b.optString("id"); if (!OrganizerCore.IMDB.matches(id)) return
        val o = outlook(id, b.optInt("year", 0).takeIf { it > 0 })
        if (!o.out) throw ApiError(409, o.dates.home?.let { tr(R.string.err_not_out_until, AppLocale.wrap(ctx, cfg.language).utcDay(it)) } ?: tr(R.string.err_not_out))
    }

    /** Finds the best stream for a title (or its season pack) that the settings allow, and starts it. */
    internal fun quick(b: JSONObject): JSONObject {
        val pack = b.optBoolean("pack")
        val type = b.optString("type"); val id = b.optString("id")
        val videoId = if (type == "series") StremioCore.videoId(id, b.optInt("season", 1), if (pack) 1 else b.optInt("episode", 1)) else id
        if (type == "movie") requireOut(b)
        val found = stremio.streams(type, videoId)
        if (found.addons == 0) throw ApiError(404, tr(R.string.title_no_addons))
        if (found.streams.isEmpty() && found.failed.size == found.addons) throw ApiError(502, tr(R.string.err_addons_offline))
        val anime = isAnime(type, id)
        val rules = rulesOf(type, id, anime)
        if (found.streams.isEmpty()) throw ApiError(404, tr(R.string.title_no_streams))
        val season = b.optInt("season", 1)
        val missing = if (pack && season > 0 && OrganizerCore.IMDB.matches(id)) series.missingOf(id, b.optString("name"), b.optInt("year", 0).takeIf { it > 0 }, season) else emptyList()
        val episodes = if (pack) maxOf(series.episodes(id, season), missing.maxOrNull() ?: 0) else 0
        if (pack) b.put("count", episodes)
        val fit = SeriesCore.acceptable(found.streams, rules, tracker(type).blocked(id) + b.strings("tried"), pack = if (pack) SeriesCore.Season(season, episodes) else null).filter { it.seeders != 0 }
        // Of the seasons that fit, one this phone can take goes first.
        val best = (if (pack) fit.firstOrNull { tooLarge(SeriesCore.packBytes(it, episodes, episodes)) == null } else null) ?: fit.firstOrNull()
        if (pack && !b.optBoolean("whole")) {
            // A season that is too much for this phone, or that nobody has as asked: its episodes, all or a few at a time.
            val bytes = best?.let { SeriesCore.packBytes(it, episodes, episodes) } ?: 0L
            val why = if (best == null) AheadCore.Why.NOFIT else tooLarge(bytes)
            if (why != null && series.apart(id, b.optString("name"), b.optInt("year", 0).takeIf { it > 0 }, b.text("poster"), season, why, bytes, missing, tell = true))
                return JSONObject().put("apart", true).put("few", id in series.ahead())
            if (best != null && why != null) return asks(why, bytes)
        }
        // Nothing is as asked: the screen shows what there is, nearest first.
        if (best == null) return JSONObject().put("near", true)
        return startDownload(b.put("quick", !b.optBoolean("auto")), best, pack).also { if (pack && b.optBoolean("whole")) series.whole(id) }
    }

    /** The answer for a season too large to fetch before the user says so. */
    private fun asks(why: AheadCore.Why, bytes: Long) = JSONObject().put("large", true).put("why", why.key).put("bytes", bytes).put("seconds", if (speed > 0) bytes / speed else -1).put("free", freeForDownloads())

    /** A release picked by hand; of a season that is too large, the question instead, until the user said yes ("whole"). */
    internal fun take(b: JSONObject, stream: StremioCore.Stream): JSONObject {
        val pack = b.optBoolean("pack")
        if (pack && !b.optBoolean("whole")) {
            val n = maxOf(series.episodes(b.optString("id"), b.optInt("season", 1)), b.optInt("count"))
            b.put("count", n)
            val bytes = SeriesCore.packBytes(stream, n, n)
            tooLarge(bytes)?.let { return asks(it, bytes) }
        }
        return startDownload(b, stream, pack).also { if (pack && b.optBoolean("whole")) series.whole(b.optString("id")) }
    }

    /** What is allowed of a title, followed or not. Asked for by hand, a season's torrent needs no more seeders than anything else. */
    internal fun rulesOf(type: String, id: String, anime: Boolean = isAnime(type, id)): SeriesCore.Rules =
        (tracker(type).rulesFor(id) ?: cfg.withProfile(cfg.rules(type, anime), id, anime)).let { it.copy(packMinSeeders = it.minSeeders) }

    /** What a backup keeps of the monitored titles, by type. */
    fun backupMonitored(): JSONObject = JSONObject().put("series", series.backup()).put("movies", movies.backup())

    fun restoreMonitored(b: JSONObject): Int =
        (b.optJSONObject("series")?.let(series::restore) ?: 0) + (b.optJSONObject("movies")?.let(movies::restore) ?: 0)

    /** Whether an enabled addon gives streams. */
    fun hasSource(): Boolean = stremio.hasStreams()

    /** The free space where shows download to. */
    fun freeForDownloads(): Long = guard.freeAt(mediaDirs().downloadsShows)

    /** How many downloads are running and their total speed, from the last tick. */
    fun downloadSummary(): Pair<Int, Long> = snapshot.filter { !it.complete }.let { it.size to it.sumOf { t -> t.downSpeed } }

    /** The user took a download off the Downloads screen: it is not a failure, and the same release is not fetched again. */
    private fun removedByUser(key: String) = markRemoved { (it.optString("key") == key || it.optString("infoHash").equals(key, true)) }

    private fun markRemoved(which: (JSONObject) -> Boolean) {
        val hit = mutableListOf<JSONObject>()
        updateRequests { list -> for (req in list) if (req.optString("state") in OPEN_STATES && which(req)) { req.put("state", "removed").put("updated", System.currentTimeMillis()); hit += JSONObject(req.toString()) } }
        for (req in hit) if (req.optBoolean("auto")) tracker(req.optString("type")).block(req, "removed", retryNow = false)
    }

    /** Asks for a run of the organizer on the next tick, now; false when the server (and so the clock) is off. */
    internal fun organizeSoon(): Boolean {
        val t = ticker ?: return false
        organizePending = true
        t.execute { runCatching { tick() } }
        return true
    }

    // --- library ---------------------------------------------------------------------------------

    /** Deletes from the library, and stops monitoring what was deleted so it does not come back. */
    internal fun deleteFromLibrary(type: String, id: String, season: Int?, episode: Int?, why: String = "you"): Long {
        val item = library.find(type, id) ?: throw ApiError(404, tr(R.string.err_not_in_library))
        harvest()
        if (season == null) tracker(type).set(id, JSONObject().put("monitored", false)) else series.monitor(id, season, episode, false)
        val freed = library.delete(item, season, episode)
        logDeleted(item, season, episode, freed, why)
        organizer.log.add("Deleted ${item.name}${season?.let { s -> " " + (episode?.let { episodeCode(s, it) } ?: "season $s") }.orEmpty()} (${DownloadsCore.sizeText(freed)})")
        return freed
    }

    internal fun logDeleted(item: LibraryIndex.Item, season: Int?, episode: Int?, bytes: Long, why: String) = deleted.edit { r ->
        val one = JSONObject().put("type", item.type).put("id", item.imdb ?: item.id).put("name", item.name).put("year", item.year ?: 0)
            .put("season", season ?: JSONObject.NULL).put("episode", episode ?: JSONObject.NULL).put("bytes", bytes).put("at", System.currentTimeMillis()).put("why", why)
        r.put(JsonFile.ITEMS, JSONArray((r.objects(JsonFile.ITEMS) + one).takeLast(500)))
    }

    /** What was deleted, newest first. */
    internal fun deletedLog(): List<JSONObject> = deleted.peek().objects(JsonFile.ITEMS).asReversed()

    // --- found anywhere on the phone -------------------------------------------------------------------

    private val seeking = Executors.newSingleThreadExecutor()
    private val startedAt = System.currentTimeMillis()
    /** Some names could not be asked for: they are again as soon as there is a network. */
    @Volatile private var foundOffline = false
    @Volatile private var foundAgain = false

    /** Folders the search leaves to others: Aurelio's own, those of the libraries, and what Aurel Server still downloads. */
    private fun leftToOthers(): Set<File> = mediaDirs().let { d ->
        setOf(d.base, d.downloads, d.downloadsMovies, d.downloadsShows, d.movies, d.shows) + library.otherFolders() + Storage.volumes(ctx).map { File(it.root, "${AurelServerCore.BASE}/Downloads") }
    }

    private fun playsFor(f: File): Int? = runCatching {
        val r = android.media.MediaMetadataRetriever()
        try { r.setDataSource(f.path); r.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()?.let { (it / 60_000).toInt() } } finally { r.release() }
    }.getOrNull()

    /** Looks through the phone now; false when it is being done already. [again]: what nobody knew is asked about once more. */
    internal fun findNow(again: Boolean = false): Boolean {
        if (finder.progress.running) return false
        seeking.execute {
            runCatching {
                val r = finder.run(askAll = cfg.findMode == "ask", again) ?: return@runCatching
                foundOffline = r.offline
                library.changed()
                organizer.log.add("Looked through the phone: ${r.added.size} files added, ${r.ask.size} to confirm")
                val names = r.added.distinctBy { it.group }.map { it.identity.name + (it.identity.year?.let { y -> " ($y)" } ?: "") }
                if (names.isNotEmpty()) notices.found(names)
                asks(r.ask)
                if (cfg.findMove && r.added.isNotEmpty()) bringFound(r.added)
            }.onFailure { organizer.log.add("Looking through the phone failed: ${it.message}") }
        }
        return true
    }

    private fun asks(new: List<FoundCore.Entry>) {
        if (new.isEmpty()) return
        val all = finder.listJson { it.state == FoundCore.State.ASK && !it.weak }
        notices.confirm(new.distinctBy { it.group }.map { if (it.proposed) it.identity.name + (it.identity.year?.let { y -> " ($y)" } ?: "") else it.file.name }, all.size, all.any { it.optBoolean("proposed") })
    }

    /** The user's yes to the proposals of [groups] (empty: all of them). */
    internal fun confirmFound(groups: Set<String>): Int = finder.confirm(groups).let { taken -> settled(taken); taken.distinctBy { it.group }.size }

    internal fun correctFound(group: String, to: Identity) = settled(finder.correct(group, to))

    /** What the user decided shows at once, and the notification about it goes when nothing is left to decide. */
    private fun settled(taken: List<FoundCore.Entry>) {
        library.changed()
        notices.confirmed(finder.entries().count { it.state == FoundCore.State.ASK && !it.weak && it.gone == 0L })
        if (cfg.findMove && taken.isNotEmpty()) bringFound(taken)
    }

    internal fun ignoreFound(groups: Set<String>) { finder.ignore(groups); settled(emptyList()) }

    private fun bringFound(files: List<FoundCore.Entry>) = filing.execute {
        val run = organizer.newRun()
        // Title by title, so that what was moved is written down should the phone stop in between.
        for (one in files.groupBy { it.group }.values) runCatching { adopt(one.map { it.file to it.identity }, run) }.onFailure { organizer.log.add("Could not bring in ${one.first().file.name}: ${it.message}") }
    }

    /** Moves files into the library; returns why the last of those that stayed did. */
    private fun adopt(files: List<Pair<File, Identity>>, run: String): Pair<Int, String?> {
        // A folder right under a volume stays when it is empty ("Download", "Movies").
        val keep = Storage.volumes(ctx).map { it.root.absoluteFile.normalize() }.flatMap { v -> listOf(v) + v.listFiles { f -> f.isDirectory }.orEmpty() }.toSet() +
            (library.otherFolders() + mediaDirs().let { listOf(it.movies, it.shows) }).map { it.absoluteFile.normalize() }
        val r = organizer.adopt(files, keep, run)
        finder.moved(r.moved.keys); library.changed()
        for ((f, id) in files) r.moved[f.path]?.let { wantSubtitles(File(it), id) }
        return r.left.size to r.left.values.lastOrNull()
    }

    // --- into Aurelio's own folders, and tidying them ----------------------------------------------------

    @Volatile internal var moving = Moving()
        private set
    /** [step]: "move", "tidy" or "pictures". */
    class Moving(val running: Boolean = false, val done: Int = 0, val total: Int = 0, val failed: Int = 0, val name: String = "", val error: String = "", val step: String = "move")

    /** The titles with files outside Aurelio's own folders. */
    internal fun elsewhere(): List<LibraryIndex.Item> = library.items().filter(library::elsewhere)
    internal fun ownTitles(): List<LibraryIndex.Item> = library.items().filter { !library.elsewhere(it) }

    /** Aurelio's own titles that share a folder with others, or lie in none: each is to have its own. */
    internal fun crowded(): List<LibraryIndex.Item> = ownTitles().filter { i -> i.sharedFolder(i.folder) && (i.imdb != null || i.year != null || i.type == "series") }

    /** Brings one title into its own folder; null, or why some of it stayed. */
    private fun bring(item: LibraryIndex.Item, run: String): String? {
        val (imdb, _, year) = OrganizerCore.readFolder(item.folder.name)
        val release = MediaNameCore.parse(item.folder.name).quality.let { it.resolution > 0 || it.source != null }
        // A folder of its own moves as it is, with all that is in it. Anything else gets a folder made for it.
        if (!item.found && item.shared.isEmpty() && !release && (imdb != null || year != null || item.imdb == null)) return if (library.moveToOwn(item) > 0) tr(R.string.move_left, item.name) else null
        val files = if (item.found) finder.groupsOf(item).let { g -> finder.entries().filter { it.group in g && it.state.listed && it.gone == 0L }.map { it.file to it.identity } }
            else item.videos.entries.groupBy({ it.value }, { it.key }).map { (f, keys) ->
                f to if (item.type == "movie") item.identity else item.identity.copy(season = keys.first().substringBefore(':').toInt(), episodes = keys.map { it.substringAfter(':').toInt() })
            }
        val (left, why) = adopt(files, run)
        return if (left > 0) "${item.name}: ${why.orEmpty()}" else null
    }

    /** Moves [picks] (type to id; empty: all) into Aurelio's folders, one after another, on the organizer's thread. */
    internal fun moveToMain(picks: List<Pair<String, String>>): Int =
        arrange(elsewhere().filter { i -> picks.isEmpty() || picks.any { (type, id) -> i.type == type && (i.id == id || i.imdb == id) } }, tidy = false, images = false)

    /** Brings [items] in, then puts every title's subtitles and pictures in folders of their own, then fetches pictures. */
    @Synchronized internal fun arrange(items: List<LibraryIndex.Item>, tidy: Boolean, images: Boolean): Int {
        if (moving.running) throw ApiError(409, tr(R.string.move_running))
        if (items.isEmpty() && !tidy && !images) return 0
        moving = Moving(running = true, total = items.size)
        filing.execute {
            var done = 0; var failed = 0; var error = ""
            val moved = mutableListOf<String>(); val run = organizer.newRun()
            fun at(step: String, name: String, total: Int) { moving = Moving(true, done, total, failed, name, error, step); notices.working(tr(stepText(step)), name, done, total) }
            try {
                for (item in items) {
                    at("move", item.name, items.size)
                    runCatching { bring(item, run) }.onSuccess { why -> if (why != null) { failed++; error = why } else moved += item.name }.onFailure { failed++; error = "${item.name}: ${say(it)}" }
                    done++
                }
                library.changed()
                if (tidy) { at("tidy", "", 0); 
                    for (i in crowded()) runCatching { bring(i, run) }.onSuccess { it?.let { why -> error = why } }.onFailure { error = say(it) }
                    runCatching { organizer.tidy(ownTitles(), run) }.onFailure { error = say(it) }; library.changed() }
                if (images) {
                    val all = pictures.lacking(ownTitles()); done = 0
                    for (i in all) {
                        at("pictures", i.name, all.size)
                        // Without a network the rest comes by itself later.
                        if (runCatching { pictures.save(i) }.isFailure) break
                        done++
                    }
                }
            } finally {
                moving = Moving(false, items.size, items.size, failed, "", error)
                notices.worked()
            }
            organizer.log.add("Moved ${moved.size} titles into Aurelio's folders")
            if (moved.isNotEmpty()) notices.moved(moved)
        }
        return items.size
    }

    private fun stepText(step: String) = when (step) { "tidy" -> R.string.arrange_tidying; "pictures" -> R.string.arrange_pictures; else -> R.string.arrange_moving }

    /** Tells the library which title a folder really is. */
    internal fun rematch(type: String, id: String, to: Identity): String {
        val item = library.find(type, id) ?: throw ApiError(404, tr(R.string.err_not_in_library))
        if (item.found) { finder.groupsOf(item).forEach { correctFound(it, to.copy(season = null, episodes = emptyList())) }; return to.name }
        // Files of another server, and folders of several titles, keep their names: only what the library calls them changes.
        if (library.elsewhere(item) || item.shared.isNotEmpty()) { library.name(item, to); return to.name }
        val dir = library.rename(item, to)
        organizer.renamed(item.folder, dir)
        organizer.log.add("Renamed ${item.folder.name} to ${dir.name}")
        return dir.name
    }

    /** Says once in a while that a title with a profile finds nothing as asked. */
    internal fun noFit(type: String, imdb: String, name: String, videoId: String, profile: String) {
        val at = videoId.split(':')
        notices.noFit(imdb, name, type == "series", at.getOrNull(1)?.toIntOrNull(), at.getOrNull(2)?.toIntOrNull(), profile)
    }

    // --- watched and done with --------------------------------------------------------------------

    val cleanup by lazy { Cleanup(this, cfg, ServerHost.accounts(ctx)) }

    /** Deletes what was watched long enough ago, and says so. */
    internal fun cleanWatched() {
        val gone = cleanup.run()
        if (gone.isNotEmpty()) notices.cleaned(gone)
    }

    // --- catalogs ----------------------------------------------------------------------------

    internal val trakt by lazy { TraktFeeds(cfg) }

    /** One page of a catalog of an addon, or of a Trakt list. */
    internal fun browse(url: String, type: String, id: String, skip: Int, genre: String?): List<StremioCore.MetaPreview> {
        if (url == Fresh.URL) return if (skip > 0) emptyList() else fresh.browse(type, id)
        if (url == CollectionCore.URL) return if (skip > 0 || type != "movie") emptyList()
            else collections.get(id.toInt()).parts.map { StremioCore.MetaPreview(it.imdb, "movie", it.name, it.year, LibraryIndex.poster(it.imdb), null) }
        if (url != TRAKT) return stremio.browse(url, type, id, skip, genre)
        return trakt.page(id, type, skip)
    }

    /** Titles that share the genres of this one, out of the addons' lists. */
    internal fun similar(type: String, id: String): List<StremioCore.MetaPreview> {
        val genres = stremio.meta(type, id)?.genres.orEmpty()
        val rows = DiscoverCore.genreShelves(stremio.catalogs().map { DiscoverCore.shelf(it.json()) }, type, genres)
        if (rows.isEmpty()) return emptyList()
        val pool = java.util.concurrent.Executors.newFixedThreadPool(rows.size)
        try {
            val lists = rows.map { s -> pool.submit(java.util.concurrent.Callable { runCatching { stremio.browse(s.url, s.type, s.id, 0, s.genre) }.getOrDefault(emptyList()) }) }.map { it.get() }
            return DiscoverCore.similar(id, genres, lists)
        } finally { pool.shutdown() }
    }

    class ApiError(val status: Int, message: String) : Exception(message)

    /** One call of the API (see [MediaRoutes]). */
    fun handle(r: Request, seg: List<String>): Response = routes.handle(r, seg)

    companion object {
        /** Requests that are not finished: running, waiting to be filed, or partly waiting for the user. */
        private const val MOST_WRONG_SOUND = 5
        val OPEN_STATES = setOf("downloading", "downloaded", "partial")
        const val TRAKT = "trakt:"
        private const val SLOW_SPEED = 5_000L
        /** An episode that has less than this gives way to its season. */
        const val SLOW_PROGRESS = 0.5

        fun reasonText(reason: String): Int = when (reason) {
            "nobody" -> R.string.series_reason_nobody; "stalled" -> R.string.series_reason_stalled; "error" -> R.string.series_reason_error; "sound" -> R.string.reason_sound; "missing" -> R.string.series_reason_missing; "novideo" -> R.string.reason_novideo
            "sample" -> R.string.reason_sample; "fake" -> R.string.reason_fake; "lower" -> R.string.reason_lower; "duplicate" -> R.string.reason_duplicate; else -> R.string.series_reason_removed
        }
    }
}
