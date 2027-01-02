package com.aurel.home

import android.content.Context
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import org.json.JSONObject
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicReference

/** The library server players connect to, on the phone: the port, the discovery, and what [LinkServer] asks of Android. */
class ServerHost(private val ctx: Context, private val engine: MediaEngine) : ServerDeck, AurelBackend {
    val accounts = accounts(ctx)
    private val server = LinkServer(this, accounts, AurelApi(this, accounts, version) { imdb ->
        Catalog(items()).titles().firstOrNull { it.item?.imdb == imdb }?.id.orEmpty()
    })
    private var http: Http? = null
    val desk get() = server.desk
    private var nsd: NsdManager.RegistrationListener? = null
    private val cfg = Config(ctx)

    /** Null when the port answers; otherwise it is taken. */
    fun start(): String? {
        if (running) return null
        accounts.ensureOwner(Build.MODEL.orEmpty().take(30).ifBlank { "Owner" })
        val open = PortsCore.open(PortsCore.order(LinkServer.PORT, cfg.linkPort, Device.hasAurelServer(ctx))) { p ->
            Http(p, threads = 32, bindAddress = null) { server.handle(it) }.also { it.start() }
        }
        var problem: String? = null
        if (open == null) {
            problem = "No free port for the library server"
            Jobs.line("Library server: every port from ${LinkServer.PORT} on is in use")
        } else {
            http = open.second
            cfg.linkPort = open.first
        }
        announce()
        // The first list a player asks for finds the files already read.
        runCatching { warmer.execute { runCatching { items() } } }
        return problem
    }

    val running get() = http != null
    override val port: Int get() = cfg.linkPort.takeIf { it > 0 } ?: LinkServer.PORT

    fun stop() {
        http?.stop()
        http = null
        nsd?.let { l -> runCatching { ctx.getSystemService(NsdManager::class.java).unregisterService(l) } }
        nsd = null
        warmer.shutdownNow()
    }

    /** How Aurel Player finds the server without an address being typed. */
    @Synchronized fun announce() {
        if (!running || nsd != null) return
        val port = port
        val info = NsdServiceInfo().apply { serviceName = name; serviceType = "_ytstor._tcp"; this.port = port }
        val listener = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(info: NsdServiceInfo) {}
            override fun onRegistrationFailed(info: NsdServiceInfo, errorCode: Int) { nsd = null }
            override fun onServiceUnregistered(info: NsdServiceInfo) {}
            override fun onUnregistrationFailed(info: NsdServiceInfo, errorCode: Int) {}
        }
        runCatching { ctx.getSystemService(NsdManager::class.java).registerService(info, NsdManager.PROTOCOL_DNS_SD, listener); nsd = listener }
    }

    // --- ServerDeck --------------------------------------------------------------------------------

    override val name: String get() = Device.name(ctx)
    override val version: String get() = runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull().orEmpty()

    @Volatile private var listed: Pair<Long, List<LibraryIndex.Item>>? = null

    override fun playing(title: Catalog.Node, percent: Double, stopped: Boolean) {
        Players.plays(ctx, AppsCore.App.AUREL, title.id)
        val imdb = title.item?.imdb ?: return
        Scrobbler.report(title.id, TraktCore.Playing(title.item.name, title.item.year ?: 0, title.season ?: -1, title.episode ?: -1), imdb, percent, stopped)
    }

    override fun chapters(file: File): List<TrackCore.Chapter> = runCatching {
        java.io.RandomAccessFile(file, "r").use { raf ->
            TrackCore.chapters(file.length()) { at, length -> ByteArray(length).also { raf.seek(at); raf.readFully(it) } }
        }
    }.getOrDefault(emptyList())

    override fun segments(imdb: String, season: Int, episode: Int): org.json.JSONArray? {
        if (!cfg.skipSegments || !OrganizerCore.IMDB.matches(imdb)) return null
        val saved = File(ctx.filesDir, "server/segments/$imdb-$season-$episode.json")
        fun ask() {
            val raw = Stremio.get("$SEGMENTS?imdb_id=$imdb&season=$season&episode=$episode", 8_000, 64 shl 10)
            saved.parentFile?.mkdirs()
            saved.writeText(PlaybackCore.segments(JSONObject(String(raw))).toString())
        }
        // The episode is opened by this answer: it does not wait for a site that is slow or blocked.
        if (!saved.isFile) extras.wait("segments:${saved.name}", SEGMENTS_MS, ::ask)
        // New episodes get their times in the days after: an old answer is asked again, and serves meanwhile.
        else if (System.currentTimeMillis() - saved.lastModified() > SeriesCore.DAY) extras.start("segments:${saved.name}", ::ask)
        return runCatching { org.json.JSONArray(saved.readText()) }.getOrNull()?.takeIf { it.length() > 0 }
    }

    override fun offers(file: File, type: String, videoId: String, language: String) = engine.subtitleOffers(file, type, videoId, language)

    override fun addOffer(file: File, id: String) = engine.addSubtitle(file, id)

    override fun trickplay(file: File): JSONObject? = if (cfg.seekPictures) SeekPictures.info(ctx, file) else null

    override fun tile(file: File, n: Int): File? = SeekPictures.tile(ctx, file, n)

    override fun items(): List<LibraryIndex.Item> {
        val now = System.currentTimeMillis()
        listed?.takeIf { now - it.first < 30_000 }?.let { return it.second }
        val found = engine.library.items()
        // The same list object while nothing changed, so the catalog is built once.
        val kept = listed?.second?.takeIf { it == found } ?: found
        listed = now to kept
        warm(kept)
        return kept
    }

    private val extras = Soon(4)
    private val posters = Soon(8)
    private val infos = ConcurrentHashMap<String, TitleInfo>()

    private val infoDir = File(ctx.filesDir, "server/info")

    override fun info(item: LibraryIndex.Item): TitleInfo? {
        val id = item.imdb ?: return null
        val saved = File(infoDir, "$id.json")
        val known = infos[id] ?: if (saved.isFile) runCatching { read(JSONObject(saved.readText())) }.getOrNull()?.also { infos[id] = it } else null
        // A show gets new episodes: its details are read again now and then, and the old ones serve meanwhile.
        if (known == null || (item.type == "series" && System.currentTimeMillis() - saved.lastModified() > INFO_MS)) extras.start("info:$id") {
            val meta = engine.stremio.meta(item.type, id) ?: return@start
            infoDir.mkdirs()
            saved.writeText(meta.json().toString())
            infos[id] = read(meta.json())
        }
        return known
    }

    private fun read(m: JSONObject) = TitleInfo(
        m.text("description"), m.strings("genres"), m.text("rating")?.toDoubleOrNull(), m.optInt("year").takeIf { it > 0 },
        m.objects("videos").associate { "${it.optInt("season")}:${it.optInt("episode")}" to it.optString("title") },
        m.strings("cast").take(12), m.strings("directors"),
    )

    private val probes = ConcurrentHashMap<String, Probe>()

    private val probeStore = JsonFile.of(File(ctx.filesDir, "server/probes.json").also { it.parentFile?.mkdirs() })
    private val warmed = AtomicReference<List<LibraryIndex.Item>>()
    private val warmer = Executors.newSingleThreadExecutor { r -> Thread(r, "probes").apply { priority = Thread.MIN_PRIORITY } }

    private fun probeKey(file: File) = "${file.path}|${file.length()}|${file.lastModified()}"

    override fun known(file: File): Probe? = probes[probeKey(file)]

    override fun probe(file: File): Probe = probes.getOrPut(probeKey(file)) { readProbe(file) }

    /** Opens each new file of the library once, in the background, and remembers what is in it across restarts. */
    private fun warm(items: List<LibraryIndex.Item>) {
        if (warmed.getAndSet(items) === items) return
        runCatching {
            warmer.execute {
                runCatching {
                    if (probes.isEmpty()) probeStore.peek().let { s -> for (k in s.keys()) probes.putIfAbsent(k, Probe.of(s.getJSONObject(k))) }
                    val files = items.flatMap { it.videos.values }.distinct()
                    for (f in files) { if (warmed.get() !== items || Thread.currentThread().isInterrupted) return@execute; probe(f) }
                    val keep = files.map(::probeKey).toSet()
                    probes.keys.retainAll(keep)
                    probeStore.save(JSONObject().apply { for ((k, p) in probes) if (p.tracks.isNotEmpty()) put(k, p.json()) })
                }
            }
        }
    }

    private fun readProbe(file: File): Probe {
        val x = MediaExtractor()
        return try {
            x.setDataSource(file.path)
            var runtime = 0L
            val tracks = (0 until x.trackCount).mapNotNull { i ->
                val f = x.getTrackFormat(i)
                val mime = f.getString(MediaFormat.KEY_MIME).orEmpty()
                if (f.containsKey(MediaFormat.KEY_DURATION)) runtime = maxOf(runtime, f.getLong(MediaFormat.KEY_DURATION) / 1000)
                val language = if (f.containsKey(MediaFormat.KEY_LANGUAGE)) f.getString(MediaFormat.KEY_LANGUAGE)?.takeIf { it != "und" } else null
                fun int(key: String) = if (f.containsKey(key)) f.getInteger(key) else 0
                when {
                    mime.startsWith("video/") -> Track(i, "Video", codec(mime), language, int(MediaFormat.KEY_WIDTH), int(MediaFormat.KEY_HEIGHT))
                    mime.startsWith("audio/") -> Track(i, "Audio", codec(mime), language, channels = int(MediaFormat.KEY_CHANNEL_COUNT))
                    else -> null
                }
            }
            Probe(runtime, tracks)
        } catch (_: Exception) {
            // A container the phone cannot read still plays in a player that can.
            Probe()
        } finally {
            x.release()
        }
    }

    private fun codec(mime: String) = when (val c = mime.substringAfter('/')) {
        "avc" -> "h264"; "x-vnd.on2.vp9" -> "vp9"; "x-vnd.on2.vp8" -> "vp8"; "av01" -> "av1"; "mp4a-latm" -> "aac"
        "mpeg" -> "mp3"; "vnd.dts" -> "dts"; "vnd.dts.hd" -> "dts"; "true-hd" -> "truehd"; "eac3-joc" -> "eac3"; else -> c
    }

    private val pictures = File(ctx.filesDir, "server/pictures")

    override fun picture(item: LibraryIndex.Item, type: String): File? {
        val id = item.imdb ?: return null
        val file = File(pictures, "$id-$type.jpg")
        if (file.isFile) return file
        val kind = if (type == "Backdrop") "background/medium" else "poster/medium"
        // The player waits for it, all episodes of a show for the same one: it is fetched once, and nobody waits for long.
        posters.wait(file.name, PICTURE_MS) {
            val bytes = Stremio.get("https://images.metahub.space/$kind/$id/img", 8_000, 2 shl 20)
            pictures.mkdirs()
            val part = File.createTempFile(id, ".part", pictures)
            part.writeBytes(bytes)
            part.renameTo(file)
        }
        return file.takeIf { it.isFile }
    }

    override fun delete(item: LibraryIndex.Item) {
        engine.deleteFromLibrary(item.type, item.id, null, null)
        listed = null
    }

    // --- AurelBackend ------------------------------------------------------------------------------

    override fun call(method: String, path: String, query: Map<String, String>, body: JSONObject?) = MediaHost.call(ctx, method, path, query, body)

    override fun drop(id: String, again: Boolean) = engine.dropRequest(id, again)

    override fun status(): Triple<List<Pair<String, Boolean>>, Long, Long> {
        val clients = listOf("libtorrent" to engine.downloader.running())
        val dir = engine.mediaDirs().downloadsMovies.let { generateSequence(it) { f -> f.parentFile }.first { f -> f.exists() } }
        return Triple(clients, dir.usableSpace, dir.totalSpace)
    }

    override fun asked(ask: PairDesk.Ask) = MediaNotices(ctx, cfg).signIn(ask)

    override fun seen() { if (!cfg.playerSeen) cfg.playerSeen = true }

    override fun wake() { extras.forget(); posters.forget(); engine.online() }

    companion object {
        private const val SEGMENTS = "https://api.introdb.app/segments"
        private const val SEGMENTS_MS = 1_200L
        private const val PICTURE_MS = 5_000L
        private const val INFO_MS = 24 * 3_600_000L

        fun accounts(ctx: Context) = ServerAccounts(JsonFile.of(File(ctx.filesDir, "server.json"))) { Config(ctx).watchedPct }
    }
}
