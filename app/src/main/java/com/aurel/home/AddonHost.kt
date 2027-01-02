package com.aurel.home

import android.content.Context
import android.media.MediaMetadataRetriever
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/** What [LibraryAddon] serves, out of the [MediaEngine] and the user's settings. */
class AddonHost(private val ctx: Context, private val engine: MediaEngine) : AddonDeck {
    private val cfg = Config(ctx)
    private val stremio get() = engine.stremio
    private val sources = SubtitleSources(cfg)
    private val torrents = OnlineTorrents(File(ctx.externalCacheDir ?: ctx.cacheDir, "online")) { cfg.onlineAheadMb.toLong() shl 20 }
    private val torrServer = TorrServer(File(ctx.filesDir, "torrserver-run"), File(ctx.externalCacheDir ?: ctx.cacheDir, "torrserver"),
        { TorrServerInstall.command(ctx) }, { cfg.onlineAheadMb.toLong() shl 20 })
    /** The file each offered torrent's stream named. */
    private val names = ConcurrentHashMap<String, String>()
    private val found = FoundSubtitles({ cfg.addonSubtitles(ctx) }) { known, languages, extra ->
        val own = sources.search(known.videoId, languages)
        own + runCatching { stremio.subtitles(known.type, known.videoId, extra.filterKeys { it in setOf("videoHash", "videoSize", "filename") }) }.getOrDefault(emptyList())
    }

    override val library get() = cfg.libraryAddon
    override val online get() = cfg.onlineAddon
    override val shelves get() = cfg.addonShelves
    override val subtitles get() = cfg.addonSubs
    override val watchedPct get() = cfg.watchedPct

    fun stop() { torrents.stop(); torrServer.stop() }

    /** Gets TorrServer once watching online is on. */
    fun sync() { if (cfg.onlineAddon && cfg.onlineEngine == OnlineCore.Engine.TORRSERVER && cfg.onlineTorrents != OnlineCore.Torrents.APP) TorrServerInstall.fetch(ctx) }

    override fun details(type: String, imdb: String): JSONObject? = stremio.rawMeta(type, imdb)

    private val lookups = ConcurrentHashMap<String, OnlineCore.Known>()

    override fun known(type: String, id: String): OnlineCore.Known? {
        OnlineCore.known(type, id)?.let { return it }
        if (':' !in id) return null
        lookups[id]?.let { return it }
        val parts = id.split(':')
        val answer = if (parts[0] == "tmdb") {
            val number = parts[1].toIntOrNull() ?: return null
            val kind = if (parts.size >= 4) "series" else "movie"
            val imdb = (if (cfg.tmdbKey.isNotBlank()) runCatching { Tmdb.imdb(cfg.tmdbKey, number, kind) }.getOrNull() else null)
                ?: details(kind, "tmdb:$number")?.let { it.text("imdb_id") ?: it.text("id") }
            OnlineCore.known(kind, listOfNotNull(imdb).plus(parts.drop(2)).joinToString(":"))
        } else {
            val title = parts.take(2).joinToString(":")
            listOf(type, "series", "movie").filter { it != StremioCore.ANIME }.distinct().firstNotNullOfOrNull { t -> details(t, title)?.let { OnlineCore.fromDetails(id, it) } }
        }
        return answer?.also { if (lookups.size > 500) lookups.clear(); lookups[id] = it }
    }

    /** The trackers each offered torrent came with. */
    private val trackers = ConcurrentHashMap<String, List<String>>()

    private val usesTorrServer get() = cfg.onlineEngine == OnlineCore.Engine.TORRSERVER && TorrServerInstall.installed(ctx)

    private fun room() = (ctx.externalCacheDir ?: ctx.cacheDir).usableSpace - SPARE

    override fun streams(type: String, id: String, base: String): JSONArray = streams(type, id, base, cfg.onlineTorrents, cfg.onlineMost)

    fun streams(type: String, id: String, base: String, how: OnlineCore.Torrents, most: Int): JSONArray {
        val known = known(type, id)
        if (cfg.onlineSkipOwned && known != null && LibraryIndex.video(engine.library.items(), known.type, known.videoId) != null) return JSONArray()
        // An addon may know the id as it is, others only the IMDb one.
        val asked = listOfNotNull(type to id, known?.let { it.type to it.videoId }).distinctBy { it.second }.filter { (t, v) -> stremio.hasStreams(t, v) }
        val all = asked.flatMap { (t, v) -> stremio.streams(t, v).streams }.filter { !it.fake && it.seeders != 0 }
            // Without its number in the torrent, the wrong episode could play.
            .filter { !it.torrent || it.fileIdx != null || !it.seasonPack || known?.season != null }
        val kind = known?.type ?: if (type == "movie") "movie" else "series"
        val prefs = engine.rulesOf(kind, known?.imdb ?: id).prefs(null)
        val ranked = StremioCore.rank(all, prefs)
        val fits = if (cfg.onlineFits) ranked.filter { prefs.refusal(it) == null } else ranked
        if (trackers.size > 2_000) trackers.clear()
        if (names.size > 5_000) names.clear()
        ranked.forEach { s -> s.infoHash?.let { hash -> trackers[hash] = s.trackers; s.filename?.let { names["$hash/${s.fileIdx ?: -1}"] = it } } }
        // Nothing as wished is no reason to show nothing.
        return OnlineCore.streams(fits.ifEmpty { ranked }, base, known?.videoId ?: id, how, most,
            // TorrServer keeps only a window of the video; the built-in engine needs room for what it fetches.
            if (usesTorrServer) Long.MAX_VALUE else room(), engine.tr(R.string.app_from_phone))
    }

    /**
     * Where the episode is among the files of a torrent; null when there is none to ask for or the names say nothing. Files that are
     * all other episodes end it: another one than was asked for never plays.
     */
    private fun episodeIn(files: List<String>, known: OnlineCore.Known?): Int? {
        if (known?.episode == null) return null
        return OnlineCore.episodeIn(files, known.season ?: 1, known.episode) { throw java.io.IOException("The torrent does not have this episode") }
    }

    override fun torrent(hash: String, index: Int?, known: OnlineCore.Known?): TorrentVideo {
        // TorrServer numbers files by name, not as the torrent does: the file is found by what it is called.
        if (usesTorrServer) try {
            val wanted = names["$hash/${index ?: -1}"]
            return torrServer.open(hash, trackers[hash].orEmpty(), pick = { files ->
                files.indexOfFirst { it.first.substringAfterLast('/') == wanted }.takeIf { it >= 0 }
                    ?: episodeIn(files.map { it.first }, known)
            }).also { Jobs.line("Online: TorrServer plays ${it.name}") }
        } catch (e: TorrServer.NotStarted) {
            Jobs.line("${e.message}; the built-in engine plays instead")
        } catch (e: java.io.IOException) {
            Jobs.line("Online: TorrServer: ${e.message}")
            throw e
        }
        sync()
        return try {
            torrents.open(hash, trackers[hash].orEmpty(), index, pick = { files ->
                episodeIn(files, known)
            }).also { if (it.size > room() + torrents.held()) { it.close(); throw java.io.IOException("No room for it") } }
                .also { Jobs.line("Online: the built-in engine plays ${it.name}") }
        } catch (e: java.io.IOException) {
            Jobs.line("Online: built-in engine: ${e.message}")
            throw e
        }
    }

    override fun subtitles(known: OnlineCore.Known, file: File?, extra: Map<String, String>, base: String): JSONArray {
        val own = file?.let(LibraryIndex::subtitles).orEmpty().filter { it.length() <= 3 shl 20 }
            .map { f -> SubtitleText.decode(f.readBytes(), OrganizerCore.subtitleInfo(f.name, file!!.name.substringBeforeLast('.')).lang) }
        return found.list(known, if (file == null) extra else mapOf("filename" to file.name, "videoSize" to file.length().toString()) + extra, own, base)
    }

    override fun subtitle(token: String) = found.text(token)

    // --- who watches what -----------------------------------------------------------------------------

    private val telling = Executors.newSingleThreadExecutor { r -> Thread(r, "addon-watched").apply { isDaemon = true } }
    private val lengths = ConcurrentHashMap<String, Long>()

    private fun length(file: File): Long = lengths.getOrPut(file.path) {
        val m = MediaMetadataRetriever()
        try { m.setDataSource(file.path); m.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0 } catch (_: Exception) { 0 } finally { runCatching { m.release() } }
    }

    override fun watched(known: OnlineCore.Known?, id: String, file: File?, step: WatchCore.Step, app: AppsCore.App?, player: AppsCore.App?) {
        telling.execute { runCatching { tell(known, id, file, step, app, player) } }
    }

    private fun tell(known: OnlineCore.Known?, id: String, file: File?, step: WatchCore.Step, app: AppsCore.App?, player: AppsCore.App?) {
        Players.plays(ctx, app, id)
        if (player != null) Players.plays(ctx, player, id)
        if (!cfg.addonWatched) return
        val items = engine.library.items()
        // A title without an IMDb id is known by the library's own: "aurel:s:abc:1:2".
        val parts = id.split(':'); val local = id.startsWith("aurel:")
        val title = known?.imdb ?: if (local) parts.take(3).joinToString(":") else return
        val season = known?.season ?: if (local) parts.getOrNull(3)?.toIntOrNull() else null
        val episode = known?.episode ?: if (local) parts.getOrNull(4)?.toIntOrNull() else null
        val item = with(LibraryIndex) { items.firstOrNull { it.isCalled(title) } }
        val type = known?.type ?: item?.type ?: return
        val details = if (item == null) details(type, title) else null
        val name = item?.name ?: details?.text("name") ?: return
        val year = item?.year ?: details?.let(StremioCore::year)
        if (known != null) Scrobbler.report("addon:$id", TraktCore.Playing(name, year ?: 0, season ?: -1, episode ?: -1), known.imdb, step.share * 100, step.done)
        if (step.done) engine.watched(type, title, season, episode, 0, 0, true, name)
        else if (file != null && item != null) {
            val length = length(file)
            if (length <= 0) return
            val accounts = ServerHost.accounts(ctx); val person = accounts.ensureOwner(android.os.Build.MODEL.orEmpty().take(30).ifBlank { "Owner" })
            val node = Catalog.id(if (type == "movie") "movie:${item.id}" else "episode:${item.id}:$season:$episode")
            accounts.progress(person.id, node, (step.share * length).toLong() * 10_000, length * 10_000, false)
        }
    }

    private companion object { const val SPARE = 500L shl 20 }
}
