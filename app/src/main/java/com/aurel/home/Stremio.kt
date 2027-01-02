package com.aurel.home

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Callable

/**
 * The Stremio addons the user installed: Cinemeta finds titles and episodes, stream addons find
 * torrents for them, subtitle addons find subtitles. Kept in addons.json, in the order the user set.
 * Requests go through one [AddonPool]: in parallel, never the same one twice at a time, with answers kept
 * for a while and an addon that keeps failing left alone.
 */
class Stremio(private val paths: Paths) {
    data class Addon(val url: String, val manifest: StremioCore.Manifest, val raw: JSONObject, val enabled: Boolean) {
        fun json(): JSONObject = JSONObject().put("url", url).put("id", manifest.id).put("name", manifest.name)
            .put("version", manifest.version).put("description", manifest.description).put("logo", manifest.logo ?: JSONObject.NULL)
            .put("types", JSONArray(manifest.types)).put("resources", JSONArray(manifest.summary())).put("enabled", enabled)
            .put("kinds", JSONArray(manifest.kinds)).put("catalogs", JSONArray(manifest.catalogs.map { it.name }.distinct()))
            .put("configure", if (manifest.configurable) StremioCore.under(url, "/configure") else JSONObject.NULL)
            .put("needsSetup", manifest.needsSetup)
    }

    private val store = JsonFile.of(File(paths.root, "addons.json"))
    @Volatile private var parsed: Pair<JSONObject, List<Addon>>? = null

    fun list(): List<Addon> {
        val state = store.peek()
        parsed?.takeIf { it.first === state }?.let { return it.second }
        return state.objects(JsonFile.ITEMS).mapNotNull { o ->
            runCatching { Addon(o.getString("url"), StremioCore.parseManifest(o.getJSONObject("manifest")), o.getJSONObject("manifest"), o.optBoolean("enabled", true)) }.getOrNull()
        }.also { parsed = state to it }
    }

    @Synchronized private fun save(list: List<Addon>) = store.save(JSONObject().put(JsonFile.ITEMS,
        JSONArray(list.map { JSONObject().put("url", it.url).put("manifest", it.raw).put("enabled", it.enabled) })))

    fun hasStreams(): Boolean = active().any { "sources" in it.manifest.kinds }

    /** How each addon has been answering, for the addons screen. */
    fun healthJson(url: String): JSONObject = pool.health(url).let { h ->
        JSONObject().put("ms", h.ms).put("fails", h.fails).put("error", h.error ?: JSONObject.NULL).put("resting", !pool.rested(url))
    }

    /** Reads every addon's manifest again, for new catalogs and changed addresses; one that can't be read stays as it is. */
    fun refreshManifests() {
        val fresh = list().mapNotNull { a -> runCatching { manifest(a.url).let { Triple(a.url, StremioCore.parseManifest(it), it) } }.getOrNull() }
        synchronized(this) {
            save(list().map { a -> fresh.firstOrNull { it.first == a.url }?.let { (_, m, raw) -> a.copy(manifest = m, raw = raw) } ?: a })
        }
    }

    /** The addresses of the defaults that were offered, one per line, so an addon the user removes stays removed. Empty: the two of 1.1.3 and older. */
    private val seeded = File(paths.root, ".addons-seeded")

    /**
     * Stremio's own Cinemeta (titles) and OpenSubtitles (subtitles), and Torrentio (releases) as it comes, with nothing filtered:
     * the user's settings decide here what is taken; Streaming Catalogs (what each service shows) and Anime Kitsu (anime); The Movie Database and Cinemeta Live (names, posters, actors); Nami Catalogs (more names of anime). Each is added once; one that can't be reached is tried again later.
     */
    fun ensureDefaults() = synchronized(seeded) {
        val offered = if (seeded.exists()) seeded.readLines().filter { it.isNotBlank() }.ifEmpty { DEFAULTS.take(2) } else emptyList()
        val left = DEFAULTS - offered.toSet(); val now = System.currentTimeMillis()
        if (left.isEmpty() || now - lastOffer < 60_000) return@synchronized
        lastOffer = now
        // One the user set up already, with settings of its own in the address, is not doubled.
        fun here(url: String) = list().any { StremioCore.host(it.url) == StremioCore.host(url) }
        val done = left.filter { url -> runCatching { here(url) || install(url).url.isNotEmpty() }.getOrDefault(false) }
        if (done.isNotEmpty()) seeded.writeText((offered + done).joinToString("\n"))
    }
    private var lastOffer = 0L

    /** An addon's manifest. Some hosts take long to answer a first request. */
    private fun manifest(url: String) = getJson(StremioCore.under(url, "/manifest.json"), 30_000)

    /** Why [url] could not be read, in words the user can act on. */
    private fun <T> reach(url: String, read: () -> T): T = try { read() } catch (e: HttpError) {
        if (e.code == 404) throw Told(R.string.err_addon_missing, StremioCore.host(url))
        throw Told(R.string.err_addon_refused, StremioCore.host(url), e.code)
    } catch (e: org.json.JSONException) { throw Told(R.string.err_not_addon) }
    // The kind of failure, not its message: that may hold the address, and with it a key.
    catch (e: IOException) { throw Told(R.string.err_addon_unreachable, StremioCore.host(url), e.javaClass.simpleName) }

    /** Fetches the manifest and adds the addon, or refreshes it if it is already there. */
    fun install(input: String): Addon {
        val url = StremioCore.normalizeUrl(input) ?: throw Told(R.string.err_addon_link)
        val raw = reach(url) { manifest(url) }
        val manifest = StremioCore.parseManifest(raw)
        synchronized(this) {
            val list = list()
            // Set up on its page, an addon gets an address of its own: it takes the place of the plain one that came with the app.
            val plain = list.firstOrNull { it.url != url && it.url in DEFAULTS && it.manifest.id == manifest.id }
            val old = list.firstOrNull { it.url == url } ?: plain
            val addon = Addon(url, manifest, raw, old?.enabled ?: true)
            save(if (old == null) list + addon else list.mapNotNull { if (it.url == old.url) addon else it.takeIf { a -> a.url != url } })
            return addon
        }
    }

    /** The addons a list at [input] names (see [RepoCore]). */
    fun repository(input: String): RepoCore.Repo {
        val url = StremioCore.normalizeUrl(input)?.let(RepoCore::raw) ?: throw Told(R.string.err_addon_link)
        val text = reach(url) { String(get(url, 30_000, 4 shl 20), Charsets.UTF_8) }
        return RepoCore.parse(text) ?: throw Told(R.string.err_not_repository)
    }

    /** Puts the addons in the order of [urls]; those not named keep theirs, behind. */
    @Synchronized fun order(urls: List<String>) = save(list().sortedBy { a -> urls.indexOf(a.url).let { if (it < 0) urls.size else it } })

    @Synchronized fun remove(url: String): Boolean {
        val list = list(); if (list.none { it.url == url }) return false
        save(list.filter { it.url != url }); return true
    }

    @Synchronized fun setEnabled(url: String, on: Boolean): Boolean {
        val list = list(); if (list.none { it.url == url }) return false
        save(list.map { if (it.url == url) it.copy(enabled = on) else it }); return true
    }

    @Synchronized fun move(url: String, up: Boolean): Boolean {
        val list = list().toMutableList(); val i = list.indexOfFirst { it.url == url }
        val j = if (up) i - 1 else i + 1
        if (i < 0 || j !in list.indices) return false
        list.add(j, list.removeAt(i)); save(list); return true
    }

    private fun active() = list().filter { it.enabled }

    /** One resource of [a]; [keepMs] is how long the answer is good when the addon does not say. 404 means "nothing for this title". */
    private fun <T : Any> ask(a: Addon, resource: String, type: String, id: String, extra: Map<String, String> = emptyMap(), keepMs: Long, timeoutMs: Int = 12_000,
                              fresh: Boolean = false, read: (JSONObject) -> T): T =
        StremioCore.resourceUrl(a.url, resource, type, id, extra).let { url ->
            pool.answer(url, fresh) {
                val o = pool.ask(a.url) { try { getJson(url, timeoutMs, cache = !fresh && (resource == "catalog" || resource == "meta")) } catch (e: HttpError) { if (e.code == 404) JSONObject() else throw e } }
                val said = o.optLong("cacheMaxAge", -1) * 1000
                val value = read(o)
                // Nothing found is asked again soon; an addon's own figure counts within reason.
                value to if (value is Collection<*> && value.isEmpty()) minOf(keepMs, 60_000L) else if (said >= 0) said.coerceIn(minOf(keepMs, 60_000L), 6 * 3_600_000L) else keepMs
            }
        }

    /** The addons to ask: with [background] without those that keep failing, unless that leaves none. */
    private fun answering(list: List<Addon>, background: Boolean) = if (!background) list else list.filter { pool.rested(it.url) }

    /** Searches every catalog that takes a search, movies and series, in parallel. Throws when none could be reached. */
    fun search(query: String, type: String?): List<StremioCore.MetaPreview> {
        val asked = active().flatMap { a ->
            a.manifest.searchCatalogs.filter { it.type == StremioCore.ANIME || (it.type == "movie" || it.type == "series") && (type == null || it.type == type) }.map { a to it }
        }
        val byJapaneseName = asked.indices.filter { asked[it].second.type == StremioCore.ANIME }.toSet()
        val jobs = asked.map { (a, c) ->
            Callable {
                val found = ask(a, "catalog", c.type, c.id, mapOf("search" to query), keepMs = 10 * 60_000) { StremioCore.parseMetas(it) }
                // Anime is found by its Japanese names there.
                if (c.type == StremioCore.ANIME) AnimeCore.titles(found).filter { type == null || it.type == type } else found.map { known(it.copy(type = it.type.ifEmpty { c.type })) }
            }
        }
        // A slow addon does not hold up the others: after four seconds what is there is shown.
        val results = pool.all(jobs, 12_000, softMs = 4_000) { r -> r.sumOf { it.size } >= 10 }
        // No addon knows it, or none can be reached: the public lists know titles by more names.
        if (results.all { it.getOrDefault(emptyList()).isEmpty() } && titleLists())
            runCatching { inLists(query, type).flatten().map { it.preview() }.distinctBy { it.id }.take(20) }.getOrNull()?.takeIf { it.isNotEmpty() }?.let { return it }
        if (results.isNotEmpty() && results.all { it.isFailure }) results.first().getOrThrow()
        // Several addons often return the same titles: keep the first (the user's order). The anime list's finds are added
        // to the others', not cut off behind them.
        val (anime, others) = results.indices.partition { it in byJapaneseName }
        fun found(of: List<Int>, most: Int) = of.flatMap { results[it].getOrDefault(emptyList()) }.distinctBy { it.type + ":" + it.id }.take(most)
        return (found(others, 60) + found(anime, 20)).distinctBy { it.type + ":" + it.id }
    }

    data class CatalogRef(val addon: String, val url: String, val catalog: StremioCore.Catalog) {
        fun json() = JSONObject().put("addon", addon).put("url", url).put("type", catalog.type).put("id", catalog.id).put("name", catalog.name)
            .put("genres", JSONArray(catalog.genres)).put("genreRequired", catalog.genreRequired)
    }

    /** The catalogs of the enabled addons that can be browsed without asking for anything. */
    fun catalogs(): List<CatalogRef> = active().filter { it.url !in SILENT }.flatMap { a -> a.manifest.catalogs.filter { it.browsable }.map { CatalogRef(a.manifest.name, a.url, it) } }

    /** One page (about 100 titles) of a catalog, from [skip]. */
    fun browse(addonUrl: String, type: String, id: String, skip: Int, genre: String?): List<StremioCore.MetaPreview> = page(addonUrl, type, id, skip, genre).first

    /** [browse] with how many entries the addon sent: where its next page starts. */
    fun page(addonUrl: String, type: String, id: String, skip: Int, genre: String?): Pair<List<StremioCore.MetaPreview>, Int> {
        val a = active().firstOrNull { it.url == addonUrl } ?: throw Told(R.string.err_addon_off)
        val extra = linkedMapOf<String, String>()
        if (!genre.isNullOrEmpty()) extra["genre"] = genre
        if (skip > 0) extra["skip"] = skip.toString()
        val found = ask(a, "catalog", type, id, extra, keepMs = 30 * 60_000) { StremioCore.parseMetas(it) }
        return (if (type == StremioCore.ANIME) AnimeCore.titles(found) else found.map { known(it.copy(type = it.type.ifEmpty { type })) }) to found.size
    }

    /** One page of a list, for [gather]. */
    class Page(val of: CatalogRef, val skip: Int, val genre: String?)

    /** Many pages at once, in their order; those that can't be read are left out. */
    fun gather(pages: List<Page>): List<StremioCore.MetaPreview> =
        pool.all(pages.map { q -> Callable { browse(q.of.url, q.of.catalog.type, q.of.catalog.id, q.skip, q.genre) } }, 20_000).flatMap { it.getOrDefault(emptyList()) }

    /** The episodes of the last days and the next weeks of many shows, from an addon that has a calendar (Cinemeta does). */
    fun airings(ids: List<String>): Map<String, List<StremioCore.Video>> {
        val a = active().firstOrNull { it.manifest.catalogs.any { c -> c.type == "series" && c.id == CALENDAR } } ?: return emptyMap()
        return pool.all(ids.chunked(80).map { part -> Callable {
            ask(a, "catalog", "series", CALENDAR, mapOf("calendarVideosIds" to part.joinToString(",")), keepMs = 30 * 60_000) { StremioCore.parseCalendar(it).toList() }
        } }, 20_000).flatMap { it.getOrDefault(emptyList()) }.toMap()
    }

    /** The last details of each title, however old: shown when no addon can be reached. */
    private val lastMeta = object : LinkedHashMap<String, StremioCore.Meta>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, StremioCore.Meta>?) = size > 200
    }

    /** A title's details from the first addon that has them; [fresh] skips the kept ones (the trackers read episode lists that way). */
    fun meta(type: String, id: String, fresh: Boolean = false): StremioCore.Meta? {
        var error: Throwable? = null
        for (a in active().filter { details(it, type, id) }.sortedBy { !pool.rested(it.url) }) {
            val m = runCatching { ask(a, "meta", type, id, keepMs = 30 * 60_000, fresh = fresh) { java.util.Optional.ofNullable(StremioCore.parseMeta(it)) } }
                .onFailure { error = it }.getOrNull()?.orElse(null) ?: continue
            synchronized(lastMeta) { lastMeta["$type:$id"] = m }
            return m
        }
        error?.let { e -> if (fresh) throw e else synchronized(lastMeta) { lastMeta["$type:$id"] }?.let { return it } ?: throw e }
        return null
    }

    /** A title's details as the addon sent them, for apps that ask Aurelio for them ([LibraryAddon]); null when none has them. */
    fun rawMeta(type: String, id: String): JSONObject? = active().filter { details(it, type, id) && pool.rested(it.url) }.firstNotNullOfOrNull { raw(it, type, id) }

    private fun raw(a: Addon, type: String, id: String): JSONObject? {
        val url = StremioCore.resourceUrl(a.url, "meta", type, id)
        return runCatching { pool.answer("raw $url") {
            val meta = pool.ask(a.url) { try { getJson(url, 8_000, cache = true) } catch (e: HttpError) { if (e.code == 404) JSONObject() else throw e } }.optJSONObject("meta")
            java.util.Optional.ofNullable(meta) to if (meta == null) 60_000L else 30 * 60_000L
        } }.getOrNull()?.orElse(null)
    }

    fun hasStreams(type: String, videoId: String) = active().any { it.manifest.supports("stream", type, videoId) }

    data class StreamResult(val streams: List<StremioCore.Stream>, val addons: Int, val failed: List<String>)

    /**
     * Streams from every stream addon that answers for [videoId], in parallel. A screen gets what is there after
     * eight seconds; the trackers ([background]) wait for all of them, but skip the ones that keep failing.
     */
    fun streams(type: String, videoId: String, background: Boolean = false): StreamResult {
        val all = active().filter { it.manifest.supports("stream", type, videoId) }
        val asked = answering(all, background)
        val results = pool.all(asked.map { a ->
            Callable { ask(a, "stream", type, videoId, keepMs = 5 * 60_000, timeoutMs = 20_000) { StremioCore.parseStreams(it, a.manifest.name) } }
        }, 25_000, softMs = if (background) 25_000 else 8_000) { r -> r.sumOf { it.size } > 0 }
        val failed = all.filter { it !in asked } + asked.filterIndexed { i, _ -> results[i].isFailure }
        return StreamResult(results.flatMap { it.getOrDefault(emptyList()) }, all.size, failed.map { it.manifest.name })
    }

    /** [load] gets the file: addons give a plain address, the built-in services need more. */
    data class Subtitle(val url: String, val lang: String, val from: String = "", val name: String = "", val hi: Boolean = false,
                        val facts: Map<String, Any> = emptyMap(),
                        val load: () -> ByteArray = { get(url, 20_000, 3 shl 20) })

    /** Subtitles from every subtitle addon. Throws when none could be reached. */
    fun subtitles(type: String, videoId: String, extra: Map<String, String>): List<Subtitle> {
        val results = pool.all(answering(active().filter { it.manifest.supports("subtitles", type, videoId) }, background = true).map { a ->
            Callable {
                ask(a, "subtitles", type, videoId, extra, keepMs = 10 * 60_000) { o ->
                    o.objects("subtitles").mapNotNull { s ->
                        s.optString("url").takeIf { it.startsWith("https://") || it.startsWith("http://") }?.let {
                            // The protocol asks only for a url and a language; many addons also say which release it is for.
                            val release = listOf("title", "name", "SubFileName", "MovieReleaseName", "filename").firstNotNullOfOrNull(s::text)
                            Subtitle(it, s.optString("lang"), a.manifest.name, release.orEmpty())
                        }
                    }
                }
            }
        }, 15_000)
        if (results.isNotEmpty() && results.all { it.isFailure }) results.first().getOrThrow()
        return results.flatMap { it.getOrDefault(emptyList()) }
    }

    /** The user's TMDB key, if any: tried before Cinemeta. */
    @Volatile var tmdbKey: () -> String = { "" }

    /** Whether the public lists of [TitleListsCore] are asked for what the addons do not know. */
    @Volatile var titleLists: () -> Boolean = { false }

    /**
     * Finds the IMDb entry for a title read from a file name: same normalized title, year within one. TMDB first when there is
     * a key, then the addons, then the public lists. Null when nobody knows it; throws when nobody could be asked.
     */
    fun identify(name: String, year: Int?, type: String): StremioCore.MetaPreview? = match(name, year, type).exact

    /** [identify] with the title that comes nearest when none has the very name, to propose it. [minutes]: how long the movie's file is. */
    fun match(name: String, year: Int?, type: String, minutes: Int? = null): FoundCore.Match {
        val key = tmdbKey(); val names = FoundCore.names(name); val wanted = names.map(FoundCore::key).toSet()
        if (key.isNotBlank()) names.firstNotNullOfOrNull { runCatching { Tmdb.identify(key, it, year, type) }.getOrNull() }?.let { return FoundCore.Match(it, null) }
        fun exact(hits: List<StremioCore.MetaPreview>) = hits.filter { it.type == type && it.id.startsWith("tt") && FoundCore.key(it.name) in wanted }
            .let { l -> l.firstOrNull { year != null && it.year == year } ?: l.firstOrNull { year == null || it.year == null || kotlin.math.abs(it.year - year) <= 1 } }
        var error: Throwable? = null; var answered = false
        val lists by lazy {
            if (!titleLists()) null else runCatching { TitleListsCore.match(names.take(3).flatMap { inLists(it, type) }, names, year, type, minutes) }.onFailure { error = it }.onSuccess { answered = true }.getOrNull()
        }
        // Of several movies with this name only the lists can say which one is as long as the file.
        if (minutes != null) lists?.takeIf { it.certain }?.let { return it }
        val seen = mutableListOf<StremioCore.MetaPreview>()
        val searches = listOfNotNull(if (year != null) ({ search("${names[0]} $year", type) }) else null) + names.take(3).map { n -> { search(n, type) } } +
            // The lists in English know no Arabic name; The Movie Database does, when it is asked in Arabic.
            with(FoundCore) { names.filter { it.arabic } }.takeLast(1).map { n -> { inArabic(n, type) } }
        for (ask in searches) {
            val hits = runCatching(ask).onFailure { error = it }.onSuccess { answered = true }.getOrDefault(emptyList())
            exact(hits)?.let { return FoundCore.Match(it, null) }
            seen += hits
        }
        lists?.exact?.let { return FoundCore.Match(it, null) }
        if (!answered) throw error ?: IOException("No addon answered")
        return FoundCore.Match(null, names.firstNotNullOfOrNull { FoundCore.near(seen, it, year, type) } ?: lists?.near)
    }

    /** What each public list that holds [type] (null: all of them) finds for [name]. Throws when none could be reached. */
    private fun inLists(name: String, type: String?): List<List<TitleListsCore.Hit>> {
        val results = pool.all(TitleListsCore.SOURCES.filter { (type == null || type in it.types) && pool.rested(it.site) }.map { s ->
            Callable {
                val url = s.url(name)
                pool.answer(url, false) { pool.ask(s.site) { s.read(String(try { get(url, 10_000) } catch (e: HttpError) { if (e.code == 404) "[]".toByteArray() else throw e }, Charsets.UTF_8)) }.let { it to if (it.isEmpty()) 60_000L else 30 * 60_000L } }
            }
        }, 12_000)
        if (results.isEmpty()) throw IOException("No list can be asked now")
        if (results.all { it.isFailure }) results.first().getOrThrow()
        return results.map { it.getOrDefault(emptyList()) }
    }

    private fun inArabic(name: String, type: String): List<StremioCore.MetaPreview> {
        val a = active().firstOrNull { it.url.startsWith(TMDB) } ?: return emptyList()
        return ask(a.copy(url = "$TMDB/%7B%22language%22%3A%22ar-SA%22%7D"), "catalog", type, "tmdb.search", mapOf("search" to name), keepMs = 10 * 60_000) { StremioCore.parseMetas(it) }.map(::known)
    }

    /** An addon with numbers of its own says the IMDb one beside them: that is what everything here goes by. */
    private fun known(m: StremioCore.MetaPreview) = if (m.imdb != null && m.type != StremioCore.ANIME && !m.id.startsWith("tt") && OrganizerCore.IMDB.matches(m.imdb)) m.copy(id = m.imdb) else m

    /** Whether [a] has details for [id]: The Movie Database answers for IMDb numbers too, though it does not say so. */
    private fun details(a: Addon, type: String, id: String) = a.manifest.supports("meta", type, id) || a.url.startsWith(TMDB) && type != StremioCore.ANIME && OrganizerCore.IMDB.matches(id)

    /** Who plays in a title, with pictures; empty when no addon knows. Cinemeta itself only has names. */
    fun people(type: String, id: String): List<StremioCore.Person> =
        active().filter { details(it, type, id) && pool.rested(it.url) }.sortedBy { a -> PEOPLE.none(a.url::startsWith) }.firstNotNullOfOrNull { a -> raw(a, type, id)?.let(StremioCore::people)?.takeIf { l -> l.any { it.photo != null } } }.orEmpty()

    class HttpError(val code: Int, host: String) : IOException("$code from $host")

    companion object {
        /** Posters and catalogs stay on the phone between visits, as long as the sites that sent them allow. */
        fun keepCopies(ctx: android.content.Context) { copies = File(ctx.cacheDir, "http") }
        @Volatile private var copies: File? = null
        private val copying by lazy { copies?.let { runCatching { android.net.http.HttpResponseCache.install(it, 80L shl 20) }.isSuccess } ?: false }

        /** Shared by every engine of the process, so a screen and the server know the same answers. */
        private val pool = AddonPool()

        fun forgive() = pool.forgive()

        private const val CALENDAR = "calendar-videos"

        private const val TMDB = "https://tmdb.elfhosted.com"
        private const val LIVE = "https://cinemeta-live.strem.io"
        private val PEOPLE = setOf(LIVE, TMDB)
        private const val NAMI = "https://nami-catalogs.onrender.com"
        /** They are there for searches and details: the one's lists name titles by numbers only it knows, the other's are those of Anime Kitsu. */
        private val SILENT = setOf(TMDB, NAMI)

        val DEFAULTS = listOf("https://v3-cinemeta.strem.io", "https://opensubtitles-v3.strem.io", "https://torrentio.strem.fun",
            // What each streaming service shows now: the lists of Discover beside Cinemeta's.
            "https://7a82163c306e-stremio-netflix-catalog-addon.baby-beamup.club",
            // Lists of anime, and a search that knows the Japanese names.
            "https://anime-kitsu.strem.fun",
            // Names in other languages, posters, and the pictures of who plays in it.
            TMDB, LIVE,
            // Anime by the names AniList and MyAnimeList have, with the IMDb number of each.
            NAMI)

        fun getJson(url: String, timeoutMs: Int = 12_000, cache: Boolean = false): JSONObject = JSONObject(String(get(url, timeoutMs, 4 shl 20, cache), Charsets.UTF_8))

        /** A GET with a size cap; follows redirects within http(s). With [cache] the phone's own copy serves for as long as the site allows; with a [body] it is a POST of JSON. */
        fun get(url: String, timeoutMs: Int = 12_000, max: Int = 4 shl 20, cache: Boolean = false, body: String? = null,
                headers: Map<String, String> = emptyMap()): ByteArray {
            // Opening the store reads the disk: the first request does it, on its own thread.
            if (cache && copies != null) copying
            var target = URL(url)
            repeat(5) {
                require(target.protocol == "https" || target.protocol == "http") { "Only http and https addons are supported" }
                val c = target.openConnection() as HttpURLConnection
                c.connectTimeout = minOf(timeoutMs, 10_000); c.readTimeout = timeoutMs; c.instanceFollowRedirects = false; c.useCaches = cache
                // Some hosts hold a client they don't know for twenty seconds before answering.
                c.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android) Aurelio")
                c.setRequestProperty("Accept", "application/json, */*")
                // A key goes to the host it was meant for, never along a redirect to another.
                if (target.host == URL(url).host) headers.forEach { (name, value) -> c.setRequestProperty(name, value) }
                // A connection whose answer was read to the end is used again for the next request: closing it would cost a new handshake.
                var done = false
                try {
                    // A posted body (it may hold a password) stays with the host it was meant for.
                    if (body != null && target.host == URL(url).host) { c.doOutput = true; c.setRequestProperty("Content-Type", "application/json"); c.outputStream.use { it.write(body.toByteArray()) } }
                    val code = c.responseCode
                    if (code in 300..399) { target = URL(target, c.getHeaderField("Location") ?: throw IOException("Bad redirect")); return@repeat }
                    if (code != 200) throw HttpError(code, target.host)
                    val input = if ("gzip".equals(c.contentEncoding, true)) java.util.zip.GZIPInputStream(c.inputStream) else c.inputStream
                    input.use { s ->
                        val out = java.io.ByteArrayOutputStream(); val buf = ByteArray(16384)
                        while (true) { val n = s.read(buf); if (n < 0) break; out.write(buf, 0, n); if (out.size() > max) throw IOException("Answer too large from ${target.host}") }
                        done = true
                        return out.toByteArray()
                    }
                } finally { if (!done) c.disconnect() }
            }
            throw IOException("Too many redirects")
        }
    }
}
