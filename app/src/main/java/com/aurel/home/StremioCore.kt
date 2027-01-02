package com.aurel.home

import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.Locale

/**
 * The Stremio addon protocol (https://github.com/Stremio/stremio-addon-sdk/blob/master/docs/protocol.md),
 * the parts Aurel uses: manifests, catalog search, meta, streams and subtitles. Pure Kotlin, unit tested;
 * [Stremio] does the network calls.
 */
object StremioCore {
    /** The catalog type of anime addons; what is in them are movies and shows. */
    const val ANIME = "anime"

    data class Catalog(
        val type: String, val id: String, val name: String, val search: Boolean, val searchRequired: Boolean,
        /** Genre filter options, and whether one must be given. */
        val genres: List<String> = emptyList(), val genreRequired: Boolean = false,
        /** Some other extra (not search, genre or skip) is required: the catalog can't be browsed plainly. */
        val otherRequired: Boolean = false,
    ) {
        val browsable get() = (type == "movie" || type == "series" || type == ANIME) && !searchRequired && !otherRequired && (!genreRequired || genres.isNotEmpty())
    }

    data class Resource(val name: String, val types: List<String>?, val idPrefixes: List<String>?)

    data class Manifest(
        val id: String,
        val name: String,
        val version: String,
        val description: String,
        val logo: String?,
        val types: List<String>,
        val idPrefixes: List<String>?,
        val resources: List<Resource>,
        val catalogs: List<Catalog>,
        /** The addon has a page for its own settings, at <address>/configure. */
        val configurable: Boolean = false,
        /** It gives nothing until it has been set up on that page. */
        val needsSetup: Boolean = false,
    ) {
        /** Whether this addon answers [resource] requests for [type] and [id]. */
        fun supports(resource: String, type: String, id: String? = null): Boolean {
            val r = resources.firstOrNull { it.name == resource } ?: return false
            if (type !in (r.types ?: types)) return false
            val prefixes = r.idPrefixes ?: idPrefixes
            return id == null || prefixes == null || prefixes.any { id.startsWith(it) }
        }

        val searchCatalogs get() = catalogs.filter { it.search }

        /** What an addon offers, for sorting: sources (streams), subtitles, catalogs and metadata. */
        val kinds get() = listOfNotNull(
            "sources".takeIf { resources.any { it.name == "stream" } },
            "subtitles".takeIf { resources.any { it.name == "subtitles" } },
            "catalogs".takeIf { catalogs.isNotEmpty() || resources.any { it.name == "meta" || it.name == "catalog" } },
        )

        fun summary() = listOf(
            "catalog" to (catalogs.isNotEmpty()), "meta" to resources.any { it.name == "meta" },
            "stream" to resources.any { it.name == "stream" }, "subtitles" to resources.any { it.name == "subtitles" },
        ).filter { it.second }.map { it.first }
    }

    /**
     * The base URL of an addon from what a user pastes: a manifest link, a stremio:// link, the base itself, or the
     * address of its settings page. A message around the link and a missing "https://" are forgiven. Null if there
     * is no http(s) address in it.
     */
    fun normalizeUrl(input: String): String? {
        var s = input.trim()
        if (s.any(Char::isWhitespace)) s = s.split(SPACES).firstOrNull { "://" in it || "/manifest.json" in it } ?: return null
        for (scheme in listOf("stremio://", "nuvio://")) if (s.startsWith(scheme, ignoreCase = true)) s = "https://" + s.substring(scheme.length)
        // A number is a machine at home, which has no certificate.
        if ("://" !in s && BARE.matches(s)) s = (if (NUMBER.containsMatchIn(s)) "http://" else "https://") + s
        if (!Regex("""(?i)^https?://[^\s/?#]+[^\s]*$""").matches(s)) return null
        s = s.substringBefore('#')
        val path = s.substringBefore('?').removeSuffix("/").removeSuffix("/manifest.json").removeSuffix("/configure").removeSuffix("/")
        return if ('?' in s) path + "?" + s.substringAfter('?') else path
    }

    private val SPACES = Regex("""\s+""")
    private val BARE = Regex("""(?i)^([a-z0-9-]+(\.[a-z0-9-]+)*\.[a-z]{2,}|\d{1,3}(\.\d{1,3}){3})(:\d+)?/\S*$""")
    private val NUMBER = Regex("""^\d{1,3}(\.\d{1,3}){3}[:/]""")

    /** [path] under an addon's address; what comes after "?" in it stays at the end. */
    fun under(base: String, path: String) = if ('?' !in base) base + path else base.substringBefore('?') + path + "?" + base.substringAfter('?')

    /** The site of an address. Not java.net.URI: settings written into addon addresses hold signs it refuses. */
    fun host(url: String) = url.substringAfter("://").substringBefore('/').substringBefore('?').lowercase(Locale.ROOT)

    fun parseManifest(o: JSONObject): Manifest {
        val types = o.optJSONArray("types").strings()
        val resources = o.optJSONArray("resources")?.let { arr ->
            (0 until arr.length()).mapNotNull { i ->
                when (val r = arr.get(i)) {
                    is String -> Resource(r, null, null)
                    is JSONObject -> Resource(r.optString("name"), r.optJSONArray("types")?.strings(), r.optJSONArray("idPrefixes")?.strings())
                    else -> null
                }
            }
        }.orEmpty()
        val catalogs = o.optJSONArray("catalogs")?.let { arr ->
            (0 until arr.length()).map { i ->
                val c = arr.getJSONObject(i)
                val extra = c.optJSONArray("extra")
                val searchExtra = extra?.let { e -> (0 until e.length()).map(e::getJSONObject).firstOrNull { it.optString("name") == "search" } }
                val legacy = c.optJSONArray("extraSupported")?.strings().orEmpty()
                val required = c.optJSONArray("extraRequired")?.strings().orEmpty()
                val extras = extra?.let { e -> (0 until e.length()).map(e::getJSONObject) }.orEmpty()
                val genre = extras.firstOrNull { it.optString("name") == "genre" }
                // An anime list's adult genre is not offered.
                val genreOptions = genre?.optJSONArray("options")?.strings().orEmpty().filter { c.optString("type") != ANIME || !it.equals("Hentai", true) }
                val genreRequired = genre?.optBoolean("isRequired") == true || "genre" in required
                val otherRequired = extras.any { it.optBoolean("isRequired") && it.optString("name") !in setOf("search", "genre", "skip") } ||
                    required.any { it !in setOf("search", "genre", "skip") }
                Catalog(
                    c.optString("type"), c.optString("id"), c.optString("name", c.optString("id")),
                    search = searchExtra != null || "search" in legacy,
                    searchRequired = searchExtra?.optBoolean("isRequired") == true || "search" in required,
                    genres = genreOptions, genreRequired = genreRequired, otherRequired = otherRequired,
                )
            }
        }.orEmpty()
        val id = o.optString("id")
        if (o.has("scrapers") && !o.has("resources")) throw Told(R.string.err_nuvio_plugin)
        if (id.isEmpty() || !o.has("name")) throw Told(R.string.err_not_addon)
        return Manifest(
            id, o.optString("name"), o.optString("version"), o.optString("description"),
            o.optString("logo").takeIf { it.startsWith("https://") || it.startsWith("http://") },
            types, o.optJSONArray("idPrefixes")?.strings(), resources, catalogs,
            o.optJSONObject("behaviorHints")?.let { it.optBoolean("configurable") || it.optBoolean("configurationRequired") } == true,
            o.optJSONObject("behaviorHints")?.optBoolean("configurationRequired") == true,
        )
    }

    /** "…/stream/series/tt0944947%3A1%3A2.json", with extra arguments as in the protocol ("search=the%20wire"). */
    fun resourceUrl(base: String, resource: String, type: String, id: String, extra: Map<String, String> = emptyMap()): String {
        val e = if (extra.isEmpty()) "" else "/" + extra.entries.joinToString("&") { "${enc(it.key)}=${enc(it.value)}" }
        return under(base, "/$resource/${enc(type)}/${enc(id)}$e.json")
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8").replace("+", "%20")

    data class MetaPreview(val id: String, val type: String, val name: String, val year: Int?, val poster: String?, val description: String?,
                           /** Out of ten, as IMDb has it. */
                           val rating: Double? = null, val background: String? = null, val genres: List<String> = emptyList(), val tmdb: Int? = null,
                           /** On a shelf of what is new or comes next: the day, and which episode it is (or [ReleaseCore.CINEMA]). */
                           val at: Long? = null, val part: String? = null,
                           /** The IMDb id an addon with ids of its own gives beside them (see [AnimeCore.titles]). */
                           val imdb: String? = null) {
        fun json(): JSONObject = JSONObject().put("id", id).put("type", type).put("name", name)
            .put("year", year ?: JSONObject.NULL).put("poster", poster ?: JSONObject.NULL).put("description", description ?: JSONObject.NULL)
            .put("imdbRating", rating ?: JSONObject.NULL).put("background", background ?: JSONObject.NULL).put("genres", JSONArray(genres))
            .apply { tmdb?.let { put("moviedb_id", it) }; at?.let { put("at", it) }; part?.let { put("part", it) } }
    }

    data class Video(val id: String, val season: Int, val episode: Int, val title: String, val released: String?)

    data class Meta(
        val id: String, val type: String, val name: String, val year: Int?, val poster: String?, val background: String?,
        val description: String?, val genres: List<String>, val runtime: String?, val videos: List<Video>,
        val rating: String? = null, val released: String? = null, val cast: List<String> = emptyList(),
        val directors: List<String> = emptyList(), val country: String? = null, val trailer: String? = null,
        /** Of a show: "Continuing", "Ended". */
        val status: String? = null,
    ) {
        val anime get() = AnimeCore.isAnime(genres, country)

        fun json(): JSONObject = JSONObject().put("id", id).put("type", type).put("name", name)
            .put("year", year ?: JSONObject.NULL).put("poster", poster ?: JSONObject.NULL).put("background", background ?: JSONObject.NULL)
            .put("description", description ?: JSONObject.NULL).put("genres", JSONArray(genres)).put("runtime", runtime ?: JSONObject.NULL)
            .put("rating", rating ?: JSONObject.NULL).put("released", released ?: JSONObject.NULL).put("cast", JSONArray(cast))
            .put("directors", JSONArray(directors)).put("country", country ?: JSONObject.NULL).put("trailer", trailer ?: JSONObject.NULL)
            .put("seasons", JSONArray(videos.map { it.season }.filter { it > 0 }.distinct().sorted().let { s -> if (s.isEmpty()) videos.map { it.season }.distinct() else s }))
            .put("videos", JSONArray(videos.map {
                JSONObject().put("id", it.id).put("season", it.season).put("episode", it.episode).put("title", it.title).put("released", it.released ?: JSONObject.NULL)
            }))
    }

    /** First year in "2008", "2008–2013" or "2019-". */
    fun year(o: JSONObject): Int? =
        o.optInt("year", 0).takeIf { it in 1870..2200 }
            ?: Regex("""(18|19|20|21)\d{2}""").find(o.optString("releaseInfo").ifEmpty { o.optString("year") })?.value?.toInt()

    private fun httpsOrNull(s: String?) = s?.takeIf { it.startsWith("https://") || it.startsWith("http://") }

    fun parseMetas(o: JSONObject): List<MetaPreview> = o.optJSONArray("metas")?.let { arr ->
        (0 until arr.length()).mapNotNull { i ->
            val m = arr.optJSONObject(i) ?: return@mapNotNull null
            val id = m.optString("id").ifEmpty { m.optString("imdb_id") }
            if (id.isEmpty() || m.optString("name").isEmpty()) return@mapNotNull null
            MetaPreview(id, m.optString("type"), m.optString("name"), year(m), httpsOrNull(m.optString("poster")), m.text("description"),
                m.optString("imdbRating").toDoubleOrNull()?.takeIf { it > 0 && it <= 10 }, httpsOrNull(m.optString("background")),
                (m.optJSONArray("genres") ?: m.optJSONArray("genre"))?.strings().orEmpty(), m.optInt("moviedb_id").takeIf { it > 0 },
                m.optLong("at").takeIf { it > 0 }, m.text("part"), m.text("imdb_id"))
        }
    }.orEmpty()

    private fun videos(m: JSONObject): List<Video> = m.objects("videos").mapNotNull { v ->
        val season = v.optInt("season", -1); val ep = v.optInt("episode", v.optInt("number", -1))
        if (season < 0 || ep < 0) return@mapNotNull null
        Video(v.optString("id"), season, ep, v.optString("name", v.optString("title")).ifEmpty { "Episode $ep" }, v.optString("released").ifEmpty { null })
    }.sortedWith(compareBy({ it.season }, { it.episode }))

    /** An addon's calendar: the episodes of each show by its id. */
    fun parseCalendar(o: JSONObject): Map<String, List<Video>> =
        o.objects("metasDetailed").ifEmpty { o.objects("metas") }.associate { m -> m.optString("id").ifEmpty { m.optString("imdb_id") } to videos(m) }

    data class Person(val name: String, val role: String?, val photo: String?) {
        fun json(): JSONObject = JSONObject().put("name", name).put("role", role.orEmpty()).put("photo", photo.orEmpty())
    }

    /** Who plays in a title, as the addons write it: Cinemeta Live's "credits_cast" and The Movie Database's "app_extras". */
    fun people(meta: JSONObject): List<Person> = (meta.objects("credits_cast").ifEmpty { meta.optJSONObject("app_extras")?.objects("cast").orEmpty() }).mapNotNull { c ->
        val photo = c.text("photo") ?: c.text("profile_path")
        Person(c.text("name") ?: return@mapNotNull null, c.text("character"), if (photo != null && photo.startsWith("/")) "https://image.tmdb.org/t/p/w185$photo" else httpsOrNull(photo))
    }.distinctBy { it.name }

    fun parseMeta(o: JSONObject): Meta? {
        val m = o.optJSONObject("meta") ?: return null
        val videos = videos(m)
        return Meta(
            m.optString("id"), m.optString("type"), m.optString("name"), year(m), httpsOrNull(m.optString("poster")),
            httpsOrNull(m.optString("background")), m.optString("description").ifEmpty { null },
            (m.optJSONArray("genres") ?: m.optJSONArray("genre"))?.strings().orEmpty(), m.optString("runtime").ifEmpty { null }, videos,
            m.optString("imdbRating").ifEmpty { null }, m.optString("released").ifEmpty { null }?.take(10),
            (m.optJSONArray("cast") ?: m.optJSONObject("app_extras")?.optJSONArray("cast"))?.strings().orEmpty().ifEmpty { people(m).map { it.name } },
            (m.optJSONArray("director") ?: m.optJSONArray("directors"))?.strings().orEmpty(), m.optString("country").ifEmpty { null }, DiscoverCore.trailerUrl(m), m.text("status"),
        )
    }

    data class Stream(
        val addon: String,
        val name: String,
        val title: String,
        val infoHash: String?,
        val fileIdx: Int?,
        val url: String?,
        val filename: String?,
        val trackers: List<String>,
        val seeders: Int?,
        val sizeBytes: Long?,
        val quality: MediaNameCore.Quality,
        /** What the addon says of playing a direct link (the headers it needs), for the app that plays it. */
        val hints: JSONObject? = null,
    ) {
        val torrent get() = infoHash != null
        /** The release name: the filename hint, else the stream title's first line. */
        val release get() = filename ?: title.lineSequence().firstOrNull { it.isNotBlank() }?.trim().orEmpty()
        /** The torrent's own name, which an addon gives on the title's first line. */
        private val torrentName get() = title.lineSequence().firstOrNull { it.isNotBlank() }?.trim { !it.isLetterOrDigit() && it !in "[]()" }.orEmpty()

        /** Several episodes in one torrent, and which; null for one episode or a movie. */
        val pack: MediaNameCore.Pack? by lazy { MediaNameCore.pack(torrentName) ?: MediaNameCore.pack(release) ?: if (guessedPack) MediaNameCore.Pack(null) else null }

        /** The name says nothing of an episode, but the file in it is one: most likely the whole season. */
        val guessedPack: Boolean by lazy {
            fileIdx != null && filename != null && torrentName != filename && MediaNameCore.pack(torrentName) == null &&
                MediaNameCore.parse(filename).episodes.size == 1 && !MediaNameCore.parse(torrentName).isEpisode
        }
        val seasonPack get() = pack != null

        /** It only poses as the title (see [FakeCore]). */
        val fake: Boolean by lazy { FakeCore.suspect(title, filename) }

        /** What to call a download of the whole torrent: the file an addon names is one episode of it. */
        val packName get() = torrentName.takeIf { MediaNameCore.pack(it) != null || guessedPack } ?: release

        /** Who released it, by its names (see [MediaNameCore.groups]). */
        val groups: Set<String> by lazy { MediaNameCore.groups(torrentName) + filename?.let(MediaNameCore::groups).orEmpty() }

        /** The site the torrent is from, when the addon says. */
        val site: String? by lazy { SITE.find(title)?.groupValues?.get(1)?.trim()?.takeIf { it.isNotEmpty() } }

        fun magnet(called: String = release): String? = infoHash?.let { h ->
            "magnet:?xt=urn:btih:$h" + (if (called.isNotEmpty()) "&dn=${enc(called)}" else "") +
                trackers.joinToString("") { "&tr=${enc(it)}" }
        }

        fun json(rank: Int): JSONObject = JSONObject().put("addon", addon).put("name", name).put("title", title)
            .put("infoHash", infoHash ?: JSONObject.NULL).put("fileIdx", fileIdx ?: JSONObject.NULL).put("url", url ?: JSONObject.NULL)
            .put("filename", filename ?: JSONObject.NULL).put("trackers", JSONArray(trackers)).put("seeders", seeders ?: JSONObject.NULL)
            .put("size", sizeBytes ?: JSONObject.NULL).put("quality", quality.label).put("resolution", quality.resolution)
            .put("score", quality.score).put("seasonPack", seasonPack).put("site", site ?: JSONObject.NULL).put("rank", rank).put("release", release)
    }

    private val SEEDERS = Regex("""(?:👤|seeders?:?|seeds?:?|S:)\s*(\d{1,7})""", RegexOption.IGNORE_CASE)
    // "⚙️ YTS" (Torrentio), "🔎 1337x" (Comet), "🔗 EZTV" (MediaFusion)
    private val SITE = Regex("""(?:⚙|🔎|🔗|🌐)\uFE0F?\s*([^\n👤💾🌐🔗]{2,30})""")
    private val SIZE = Regex("""(\d+(?:[.,]\d+)?)\s*(TB|GB|MB|GiB|MiB|TiB)\b""", RegexOption.IGNORE_CASE)
    private val HASH = Regex("""^[0-9a-fA-F]{40}$""")

    fun size(text: String): Long? = SIZE.findAll(text).lastOrNull()?.let { m ->
        val n = m.groupValues[1].replace(',', '.').toDoubleOrNull() ?: return null
        val mul = when (m.groupValues[2].uppercase(Locale.ROOT)) { "TB", "TIB" -> 1L shl 40; "GB", "GIB" -> 1L shl 30; else -> 1L shl 20 }
        (n * mul).toLong()
    }

    fun parseStreams(o: JSONObject, addon: String): List<Stream> = o.optJSONArray("streams")?.let { arr ->
        (0 until arr.length()).mapNotNull { i ->
            val s = arr.optJSONObject(i) ?: return@mapNotNull null
            val hash = s.optString("infoHash").takeIf { HASH.matches(it) }?.lowercase(Locale.ROOT)
            val url = s.optString("url").takeIf { it.startsWith("http://") || it.startsWith("https://") || it.startsWith("magnet:") }
            if (hash == null && url == null) return@mapNotNull null
            val magnetHash = url?.takeIf { it.startsWith("magnet:") }?.let { Regex("""btih:([0-9a-fA-F]{40})""").find(it)?.groupValues?.get(1)?.lowercase(Locale.ROOT) }
            val title = s.optString("title").ifEmpty { s.optString("description") }
            val name = s.optString("name")
            val hints = s.optJSONObject("behaviorHints")
            val filename = hints?.optString("filename")?.ifEmpty { null }
            val trackers = s.optJSONArray("sources")?.strings().orEmpty()
                .filter { it.startsWith("tracker:") }.map { it.removePrefix("tracker:") }
            val text = "$name\n$title"
            Stream(
                addon, name, title, hash ?: magnetHash, s.optInt("fileIdx", -1).takeIf { it >= 0 },
                url?.takeUnless { it.startsWith("magnet:") }, filename, trackers,
                SEEDERS.find(title)?.groupValues?.get(1)?.toIntOrNull(),
                hints?.optLong("videoSize", 0)?.takeIf { it > 0 } ?: size(title),
                MediaNameCore.quality(listOfNotNull(filename, text).joinToString(" ")), hints,
            )
        }
    }.orEmpty()

    /** A stream as [Stream.json] gave it to a screen, sent back to download. */
    fun streamFromJson(o: JSONObject): Stream? {
        val hash = o.optString("infoHash").takeIf { HASH.matches(it) }?.lowercase(Locale.ROOT)
        val url = o.optString("url").takeIf { it.startsWith("http://") || it.startsWith("https://") }
        if (hash == null && url == null) return null
        val filename = o.optString("filename").takeIf { it.isNotEmpty() && it != "null" }
        val title = o.optString("title")
        return Stream(
            o.optString("addon", "Addon"), o.optString("name"), title, hash, o.optInt("fileIdx", -1).takeIf { it >= 0 && !o.isNull("fileIdx") }, url,
            filename, o.optJSONArray("trackers").strings().filter { it.startsWith("udp://") || it.startsWith("http://") || it.startsWith("https://") || it.startsWith("wss://") }.take(30),
            o.optInt("seeders", -1).takeIf { it >= 0 && !o.isNull("seeders") }, o.optLong("size", 0).takeIf { it > 0 },
            MediaNameCore.quality(listOfNotNull(filename, o.optString("name"), title).joinToString(" ")),
        )
    }

    /** What the user wants in, or out of, a release besides its resolution, codec and size. */
    data class Taste(
        /** Words that rule a release out, and words that put it first; matched as whole words, case ignored. */
        val blocked: List<String> = emptyList(), val preferred: List<String> = emptyList(),
        val noHdr: Boolean = false,
        /** No releases that name a dubbing language, unless they also carry the original one ("MULTI"). */
        val originalOnly: Boolean = false,
    ) {
        private fun words(s: Stream) = " " + MediaNameCore.spaced("${s.release} ${s.name} ${s.title}").lowercase(Locale.ROOT).replace(NOT_WORD, " ") + " "
        private fun String.has(word: String) = contains(" " + word.lowercase(Locale.ROOT).replace(NOT_WORD, " ").trim() + " ")

        /** Why the user does not want [s], or null. */
        fun refusal(s: Stream): PickCore.Refusal? {
            if (noHdr && s.quality.hdr) return PickCore.Refusal.HDR
            if (originalOnly) MediaNameCore.parse(s.release).languages.let { l -> if ("multi" !in l && l.any { it in DUBS }) return PickCore.Refusal.DUBBED }
            if (blocked.isEmpty()) return null
            val w = words(s)
            return if (blocked.any { w.has(it) }) PickCore.Refusal.WORD else null
        }

        /** How many of the words that put a release first it has. */
        fun bonus(s: Stream): Int {
            if (preferred.isEmpty()) return 0
            val w = words(s)
            return preferred.count { w.has(it) }
        }

        companion object {
            private val NOT_WORD = Regex("""[^\p{L}\p{N}]+""")
            private val DUBS = setOf("french", "truefrench", "vff", "vfq", "german", "spanish", "latino", "castellano", "italian", "russian", "hindi", "arabic")

            /** "cam, 3d,  hindi " → its words. */
            fun parse(s: String): List<String> = s.split(',', '،', '\n').map { it.trim() }.filter { it.isNotEmpty() }.distinctBy { it.lowercase(Locale.ROOT) }.take(40)
        }
    }

    data class Prefs(val choice: PickCore.Choice = PickCore.Choice(), val torrentOnly: Boolean = false, val taste: Taste = Taste(),
        /** Looking for a season of this many episodes: a torrent's whole size is then shared between them. */
        val episodes: Int = 0,
        /** The languages of the title's profile ([ProfileCore]); null: any. */
        val need: ProfileCore.Need? = null) {
        /** The size of the movie or of one episode. */
        fun size(s: Stream): Long? = if (episodes > 1 && s.fileIdx == null && s.seasonPack) s.sizeBytes?.div(episodes) else s.sizeBytes

        /** Why the user's settings do not allow [s], or null: never a fake or a camera recording, nothing left out, nothing outside the sizes. */
        fun refusal(s: Stream): PickCore.Refusal? = when {
            s.fake -> PickCore.Refusal.FAKE
            s.quality.source == "CAM" -> PickCore.Refusal.CAMERA
            choice.rank(s.quality) == Int.MAX_VALUE -> PickCore.Refusal.RESOLUTION
            choice.codecRank(s.quality) == Int.MAX_VALUE -> PickCore.Refusal.CODEC
            else -> need?.refusal(s) ?: choice.size(s.quality).refusal(size(s)) ?: taste.refusal(s)
        }
    }

    /**
     * Best first: what the settings do not allow goes last, by its quality alone (a screen still shows it), and dead torrents after live ones.
     * Then the user's order: the resolution, and within one the codec, the words, the group and the site, after which the
     * size, the source and the seeders decide. A release that hardly anyone shares, by itself or next to the others of
     * its resolution, goes behind them: the best name is no use when it doesn't download.
     */
    fun rank(streams: List<Stream>, prefs: Prefs): List<Stream> {
        class Ranked(val s: Stream, val fits: Boolean) {
            val place = if (fits) prefs.choice.rank(s.quality) else 0
            val codec = if (fits) prefs.choice.codecRank(s.quality) else 0
            val words = if (fits) prefs.taste.bonus(s) else 0
            val subs = if (fits) prefs.need?.subs(s) ?: 0 else 0
            val sound = if (fits) prefs.need?.sound(s) ?: 0 else 0
            val group = if (fits) prefs.choice.groupRank(s) else 0
            val site = if (fits) prefs.choice.siteRank(s) else 0
            var score = 0
        }
        fun seedScore(s: Stream) = when (val n = s.seeders) { null -> 0; 0 -> -400; else -> minOf(60, (Math.log10(n.toDouble() + 1) * 25).toInt()) }
        val c = prefs.choice
        val all = streams.filter { !prefs.torrentOnly || it.torrent }.distinctBy { it.infoHash?.let { h -> "$h:${it.fileIdx}" } ?: it.url }.map { s ->
            Ranked(s, prefs.refusal(s) == null).apply {
                score = s.quality.score + seedScore(s) - (if (fits) c.size(s.quality).distance(prefs.size(s)) else 0) + if (c.fixedFirst && s.quality.proper) FIXED else 0
            }
        }
        val most = all.filter { it.fits }.groupBy { it.place }.mapValues { (_, r) -> r.maxOf { it.s.seeders ?: 0 } }
        fun thin(r: Ranked) = r.s.seeders != null && r.s.seeders <= maxOf(THIN, minOf(THIN_NEXT_TO_MANY, (most[r.place] ?: 0) / 4))
        return all.sortedWith(
            compareByDescending<Ranked> { it.fits }.thenByDescending { if (it.s.seeders == 0) 0 else 1 }
                // A wanted sound the release names, before one it only may have.
                .thenByDescending { it.sound }.thenBy { it.place }.thenBy { if (thin(it)) 1 else 0 }.thenByDescending { it.subs }.thenBy { it.codec }.thenByDescending { it.words }.thenBy { it.group }.thenBy { it.site }
                .thenByDescending { it.score }.thenByDescending { it.s.seeders ?: 0 }
        ).map { it.s }
    }

    /** More than any difference of source and seeders. */
    private const val FIXED = 200
    private const val THIN = 4
    /** One with a quarter of the seeders of the most shared is slow next to it, but never one with more than this. */
    private const val THIN_NEXT_TO_MANY = 19

    /** "tt0944947:1:2" for an episode, "tt0133093" for a movie. */
    fun videoId(id: String, season: Int?, episode: Int?) = if (season != null && episode != null) "$id:$season:$episode" else id

    private fun JSONArray?.strings(): List<String> = this?.let { a -> (0 until a.length()).mapNotNull { a.opt(it) as? String } }.orEmpty()
}
