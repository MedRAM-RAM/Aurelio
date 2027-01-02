package com.aurel.home

import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.zip.ZipInputStream

/**
 * The subtitle addon that comes inside the app: SubDL, SubSource, Wyzie and OpenSubtitles.com, each with the user's own
 * key. Their questions and answers; [SubtitleSources] asks. Keys go only to the service they belong to. Pure Kotlin,
 * unit tested.
 */
object SubtitleSourcesCore {
    /** One subtitle a service has. [url] is where to get it; for OpenSubtitles.com the file's number. */
    data class Found(val provider: String, val lang: String, val url: String,
                     /** The release it was made for, and whether it is for the hearing impaired. */
                     val name: String = "", val hi: Boolean = false,
                     /** What else the service says about it, under the names the player reads: format, downloads, rating, fps, author, forced, exact. */
                     val facts: Map<String, Any> = emptyMap())

    const val SUBDL = "SubDL"
    const val SUBSOURCE = "SubSource"
    const val WYZIE = "Wyzie"
    const val OSCOM = "OpenSubtitles.com"

    const val SUBDL_API = "https://api.subdl.com/api/v1/subtitles"
    const val SUBSOURCE_API = "https://api.subsource.net/api/v1"
    const val WYZIE_API = "https://sub.wyzie.io"
    const val OSCOM_API = "https://api.opensubtitles.com/api/v1"

    /** OpenSubtitles.com wants the app named with its version. */
    fun oscomHeaders(key: String) = mapOf("Api-Key" to key, "User-Agent" to "Aurelio v1.1")

    /** The server a sign-in names ("vip-api.opensubtitles.com"); anything that is not theirs is not given the token. */
    fun oscomHost(named: String): String {
        val host = named.removePrefix("https://").substringBefore('/').lowercase()
        return if (Regex("""([a-z0-9-]+\.)?api\.opensubtitles\.com|vip-api\.opensubtitles\.com""").matches(host)) host else "api.opensubtitles.com"
    }

    /** SubSource names languages in English. */
    private val NAMES = mapOf(
        "ar" to "arabic", "en" to "english", "fr" to "french", "es" to "spanish", "de" to "german", "it" to "italian", "pt" to "portuguese",
        "tr" to "turkish", "ru" to "russian", "fa" to "persian", "he" to "hebrew", "hi" to "hindi", "id" to "indonesian", "zh" to "chinese",
        "ja" to "japanese", "ko" to "korean", "nl" to "dutch", "pl" to "polish", "sv" to "swedish", "el" to "greek", "ro" to "romanian",
        "hu" to "hungarian", "cs" to "czech", "uk" to "ukrainian", "vi" to "vietnamese", "th" to "thai", "bn" to "bengali", "ur" to "urdu",
        "bg" to "bulgarian", "sr" to "serbian", "hr" to "croatian", "no" to "norwegian", "da" to "danish", "fi" to "finnish", "ku" to "kurdish",
    )

    fun name(two: String): String? = NAMES[two]

    private fun query(vararg pairs: Pair<String, Any?>) =
        pairs.filter { it.second != null }.joinToString("&") { "${it.first}=${URLEncoder.encode(it.second.toString(), "UTF-8")}" }

    /** [languages] are three-letter codes as the settings keep them; the services take two letters. */
    fun twoOf(language: String): String? = OrganizerCore.languages.firstOrNull { it.first == language }?.second

    private fun two(languages: List<String>) = languages.mapNotNull(::twoOf)

    fun subdlUrl(key: String, imdb: String, season: Int?, episode: Int?, languages: List<String>) = SUBDL_API + "?" + query(
        "api_key" to key, "imdb_id" to imdb, "subs_per_page" to 30, "type" to if (season == null) "movie" else "tv",
        "languages" to two(languages).joinToString(",") { it.uppercase() }, "season_number" to season, "episode_number" to episode)

    fun subdl(body: JSONObject): List<Found> = body.optJSONArray("subtitles").objectsOrNone().mapNotNull { s ->
        val path = s.optString("url").substringBefore('?')
        val lang = OrganizerCore.languageCode(s.optString("language").ifEmpty { s.optString("lang") })
        if (lang == null || !SUBDL_PATH.matches(path)) null else Found(SUBDL, lang, "https://dl.subdl.com$path", s.text("release_name") ?: s.text("name").orEmpty(), s.optBoolean("hi"),
            facts(author = s.text("author")))
    }

    fun wyzieUrl(key: String, imdb: String, season: Int?, episode: Int?, languages: List<String>) = "$WYZIE_API/search?" + query(
        "id" to imdb, "format" to "srt", "key" to key, "language" to two(languages).joinToString(","), "season" to season, "episode" to episode)

    fun wyzie(body: JSONArray): List<Found> = body.objectsOrNone().mapNotNull { s ->
        val url = s.optString("url")
        val lang = OrganizerCore.languageCode(s.optString("language"))
        if (lang == null || !url.startsWith("$WYZIE_API/") || s.optBoolean("machine") || s.optBoolean("ai")) null else Found(WYZIE, lang, url, s.text("release") ?: s.text("fileName").orEmpty(), s.optBoolean("isHearingImpaired"),
            facts(format = s.text("format"), downloads = s.optLong("downloadCount")))
    }

    fun subsourceMovieUrl(imdb: String, season: Int?) = "$SUBSOURCE_API/movies/search?" + query("searchType" to "imdb", "imdb" to imdb, "season" to season)

    fun subsourceMovie(body: JSONObject, season: Int?): Long? = body.optJSONArray("data").objectsOrNone()
        .firstOrNull { season == null || !it.has("season") || it.isNull("season") || it.optInt("season") == season }?.optLong("movieId")?.takeIf { it > 0 }

    fun subsourceListUrl(movie: Long, language: String) = "$SUBSOURCE_API/subtitles?" + query("movieId" to movie, "limit" to 30, "language" to language)

    fun subsource(body: JSONObject, lang: String): List<Found> = body.optJSONArray("data").objectsOrNone().mapNotNull { s ->
        val id = s.optLong("subtitleId")
        if (id <= 0 || s.optBoolean("foreignParts")) null else Found(SUBSOURCE, lang, "$SUBSOURCE_API/subtitles/$id/download",
            s.strings("releaseInfo").firstOrNull().orEmpty(), s.optBoolean("hearingImpaired"),
            s.optJSONObject("rating").let { r ->
                val votes = r?.optInt("total") ?: 0
                facts(downloads = s.optLong("downloads"), fps = s.optDouble("framerate", 0.0), rating = if (votes > 0) 10.0 * r!!.optInt("good") / votes else 0.0)
            })
    }

    fun oscomUrl(imdb: String, season: Int?, episode: Int?, languages: List<String>): String {
        // The service redirects anything but this order of the parameters.
        val all = if (season == null) listOf("imdb_id" to imdb.removePrefix("tt"), "type" to "movie")
        else listOf("episode_number" to episode, "parent_imdb_id" to imdb.removePrefix("tt"), "season_number" to season, "type" to "episode")
        return "$OSCOM_API/subtitles?" + query(*(all + ("languages" to two(languages).sorted().joinToString(","))).sortedBy { it.first }.toTypedArray())
    }

    fun oscom(body: JSONObject): List<Found> = body.optJSONArray("data").objectsOrNone().mapNotNull { row ->
        val a = row.optJSONObject("attributes") ?: return@mapNotNull null
        val lang = OrganizerCore.languageCode(a.optString("language"))
        val file = a.optJSONArray("files").objectsOrNone().firstOrNull()?.optLong("file_id") ?: 0
        if (lang == null || file <= 0 || a.optBoolean("machine_translated") || a.optBoolean("ai_translated") || a.optBoolean("foreign_parts_only")) null
        else Found(OSCOM, lang, file.toString(), a.text("release").orEmpty(), a.optBoolean("hearing_impaired"),
            facts(downloads = a.optLong("download_count"), rating = a.optDouble("ratings", 0.0), fps = a.optDouble("fps", 0.0),
                author = a.optJSONObject("uploader")?.text("name"), exact = a.optBoolean("moviehash_match")))
    }

    /** Only what is known: a service's empty field or zero says nothing. */
    private fun facts(format: String? = null, downloads: Long = 0, rating: Double = 0.0, fps: Double = 0.0, author: String? = null, exact: Boolean = false): Map<String, Any> = buildMap {
        format?.let { put("format", it) }
        if (downloads > 0) put("downloads", downloads)
        if (rating > 0) put("rating", Math.round(rating * 10) / 10.0)
        if (fps > 0) put("fps", Math.round(fps * 1000) / 1000.0)
        author?.let { put("author", it) }
        if (exact) put("exact", true)
    }

    private fun JSONArray?.objectsOrNone(): List<JSONObject> = if (this == null) emptyList() else (0 until length()).mapNotNull { optJSONObject(it) }

    private val SUBDL_PATH = Regex("""/subtitle/[0-9]{1,12}-[0-9]{1,12}\.zip""")

    private val NUMBERED = Regex("""(?i)s(\d+)[ ._-]?e(\d+)|(?:^|\D)(\d+)x(\d+)(?!\d)""")

    /**
     * The subtitle inside a zip: for an episode the file that names it (a single file that names no episode will do),
     * for a movie the largest. Bytes that are no zip come back as they are; null when the zip has nothing that fits.
     */
    fun unpack(bytes: ByteArray, season: Int?, episode: Int?, most: Int = 3 shl 20): ByteArray? {
        if (bytes.size < 4 || bytes[0] != 'P'.code.toByte() || bytes[1] != 'K'.code.toByte()) return bytes
        val files = ArrayList<Pair<String, ByteArray>>()
        ZipInputStream(bytes.inputStream()).use { zip ->
            while (files.size < 100) {
                val entry = zip.nextEntry ?: break
                if (entry.isDirectory || !entry.name.substringAfterLast('.').lowercase().let { it == "srt" || it == "ass" || it == "vtt" }) continue
                val out = java.io.ByteArrayOutputStream(); val buf = ByteArray(16384)
                while (out.size() <= most) { val n = zip.read(buf); if (n < 0) break; out.write(buf, 0, n) }
                if (out.size() in 1..most) files += entry.name to out.toByteArray()
            }
        }
        if (season == null || episode == null) return files.maxByOrNull { it.second.size }?.second
        val numbers = files.map { (name, data) ->
            val m = NUMBERED.find(name.substringAfterLast('/'))
            m?.groupValues?.drop(1)?.filter { it.isNotEmpty() }?.map { it.toInt() } to data
        }
        return (numbers.firstOrNull { it.first == listOf(season, episode) } ?: numbers.singleOrNull()?.takeIf { it.first == null })?.second
    }
}
