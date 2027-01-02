package com.aurel.home

import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** Asks the services of the built-in subtitle addon ([SubtitleSourcesCore]) that have a key. */
class SubtitleSources(private val cfg: Config) {
    private val pool = Executors.newCachedThreadPool()

    /** [videoId] is "tt…" or "tt…:season:episode"; [languages] the wanted ones. One that fails gives nothing. */
    fun search(videoId: String, languages: List<String>): List<Stremio.Subtitle> {
        if (!cfg.subtitleSources || languages.isEmpty()) return emptyList()
        val parts = videoId.split(':')
        val imdb = parts[0]
        if (!OrganizerCore.IMDB.matches(imdb)) return emptyList()
        val season = parts.getOrNull(1)?.toIntOrNull(); val episode = parts.getOrNull(2)?.toIntOrNull()
        val jobs = ArrayList<Callable<List<SubtitleSourcesCore.Found>>>()
        cfg.subdlKey.takeIf { it.isNotEmpty() }?.let { key ->
            jobs += Callable { SubtitleSourcesCore.subdl(json(SubtitleSourcesCore.subdlUrl(key, imdb, season, episode, languages))) }
        }
        cfg.wyzieKey.takeIf { it.isNotEmpty() }?.let { key ->
            jobs += Callable { SubtitleSourcesCore.wyzie(JSONArray(String(Stremio.get(SubtitleSourcesCore.wyzieUrl(key, imdb, season, episode, languages))))) }
        }
        cfg.subsourceKey.takeIf { it.isNotEmpty() }?.let { key ->
            val headers = mapOf("X-API-Key" to key)
            jobs += Callable {
                val movie = SubtitleSourcesCore.subsourceMovie(json(SubtitleSourcesCore.subsourceMovieUrl(imdb, season), headers), season) ?: return@Callable emptyList()
                languages.flatMap { lang ->
                    val name = SubtitleSourcesCore.twoOf(lang)?.let(SubtitleSourcesCore::name) ?: return@flatMap emptyList()
                    SubtitleSourcesCore.subsource(json(SubtitleSourcesCore.subsourceListUrl(movie, name), headers), lang)
                }
            }
        }
        cfg.oscomKey.takeIf { it.isNotEmpty() }?.let { key ->
            jobs += Callable { SubtitleSourcesCore.oscom(json(SubtitleSourcesCore.oscomUrl(imdb, season, episode, languages), SubtitleSourcesCore.oscomHeaders(key))) }
        }
        if (jobs.isEmpty()) return emptyList()
        val found = pool.invokeAll(jobs, 20, TimeUnit.SECONDS).map { f -> runCatching { f.get() }.getOrDefault(emptyList()) }
        // One from each service in turn, so the first few tried are not all from one.
        return (0 until (found.maxOfOrNull { it.size } ?: 0)).flatMap { i -> found.mapNotNull { it.getOrNull(i) } }
            .map { f -> Stremio.Subtitle(f.url, f.lang, f.provider) { download(f, season, episode) } }
    }

    private fun json(url: String, headers: Map<String, String> = emptyMap()) = JSONObject(String(Stremio.get(url, headers = headers)))

    /** A paid link of OpenSubtitles.com is asked for only now: the account has a daily number of downloads. */
    private fun download(f: SubtitleSourcesCore.Found, season: Int?, episode: Int?): ByteArray {
        var url = f.url
        var headers = emptyMap<String, String>()
        if (f.provider == SubtitleSourcesCore.OSCOM) {
            url = JSONObject(String(Stremio.get("${SubtitleSourcesCore.OSCOM_API}/download", body = JSONObject().put("file_id", f.url.toLong()).toString(),
                headers = SubtitleSourcesCore.oscomHeaders(cfg.oscomKey)))).getString("link")
        }
        if (f.provider == SubtitleSourcesCore.SUBSOURCE) headers = mapOf("X-API-Key" to cfg.subsourceKey)
        require(url.startsWith("https://"))
        return SubtitleSourcesCore.unpack(Stremio.get(url, 20_000, 10 shl 20, headers = headers), season, episode)
            ?: throw java.io.IOException("No subtitle for this one in the archive")
    }
}
