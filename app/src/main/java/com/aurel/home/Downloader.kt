package com.aurel.home

import org.json.JSONArray
import org.json.JSONObject
import org.libtorrent4j.AddTorrentParams
import org.libtorrent4j.AlertListener
import org.libtorrent4j.AnnounceEntry
import org.libtorrent4j.ErrorCode
import org.libtorrent4j.Priority
import org.libtorrent4j.SessionHandle
import org.libtorrent4j.SessionManager
import org.libtorrent4j.SessionParams
import org.libtorrent4j.SettingsPack
import org.libtorrent4j.Sha1Hash
import org.libtorrent4j.TorrentFlags
import org.libtorrent4j.TorrentHandle
import org.libtorrent4j.TorrentInfo
import org.libtorrent4j.TorrentStatus
import org.libtorrent4j.Vectors
import org.libtorrent4j.alerts.Alert
import org.libtorrent4j.alerts.AlertType
import org.libtorrent4j.alerts.MetadataReceivedAlert
import org.libtorrent4j.alerts.SaveResumeDataAlert
import org.libtorrent4j.alerts.TorrentFinishedAlert
import org.libtorrent4j.swig.error_code
import org.libtorrent4j.swig.libtorrent
import org.libtorrent4j.swig.settings_pack
import java.io.File
import java.io.IOException
import java.util.UUID

/** [index] is its place in the torrent. */
data class TorrentFile(val path: String, val size: Long, val done: Boolean, val selected: Boolean, val index: Int = -1)

/** One download as the media engine sees it; a direct download is one with a single file and no info hash. */
data class Torrent(
    val client: String,
    val key: String,
    val infoHash: String?,
    val name: String,
    val progress: Double,
    /** "metaDL", "checking", "active", "waiting", "paused", "uploading" (seeding), "pausedUP" (finished) or "error". */
    val state: String,
    val size: Long,
    val downSpeed: Long,
    val eta: Long,
    val files: List<TorrentFile>,
    val hasMetadata: Boolean,
    /** Connections now, of a torrent. */
    val peers: Int = 0,
    /** A tracker has answered for it: with nobody connected, that is because nobody shares it. */
    val asked: Boolean = false,
) {
    val id get() = "$client:$key"
    val checking get() = state.startsWith("checking")
    val paused get() = state == "paused"
    /** Stopped, whether it was still downloading or already seeding. */
    val stopped get() = paused || state == "pausedUP"
    val seeding get() = complete && state == "uploading"
    val waiting get() = state == "waiting"
    val unavailable get() = state == "error"
    val complete get() = hasMetadata && !checking && !unavailable &&
        files.any { it.selected } && files.none { it.selected && !it.done }

    /** Waiting for the queue, a user or a disk check is not evidence of a stalled release. */
    val stallExempt get() = paused || waiting || checking || complete

    /** Deleting a torrent can erase even deselected files. Only delete fully accounted-for packs. */
    fun safeToDelete(filed: Set<String>) = complete && files.all { it.selected && it.path in filed }

    fun json(): JSONObject = JSONObject().put("client", client).put("key", key).put("infoHash", infoHash ?: JSONObject.NULL)
        .put("name", name).put("progress", progress).put("state", state).put("size", size).put("speed", downSpeed)
        .put("eta", eta).put("complete", complete)
}

/**
 * The download engine inside the app: libtorrent for torrents and magnets, [HttpDownload] for direct
 * links, one queue over both. What was added is kept in [stateDir] (with libtorrent's resume data), so
 * downloads go on after a restart. Nothing runs before [start].
 *
 * @param host turns a media folder as the app names it ("/media/Downloads/…") into the folder on the phone.
 */
class Downloader(private val stateDir: File, private val host: (String) -> String) {
    class Limits(val down: Long, val up: Long, val concurrent: Int)
    class File_(val index: Int, val path: String, val size: Long, val done: Long, val selected: Boolean)
    class Details(val files: List<File_>, val trackers: List<String>, val sources: List<String>, val peers: Int, val seeds: Int,
                  val downLimit: Long, val connections: Int)
    enum class Move { TOP, UP, DOWN, BOTTOM }

    /** One entry of the list; everything but the live torrent handle and HTTP thread is saved. */
    private inner class Job(val o: JSONObject) {
        val key: String get() = o.getString("key")
        val torrent get() = o.optString("type") == "torrent"
        val paused get() = o.optBoolean("paused")
        val done get() = o.optBoolean("done")
        val error get() = o.optString("error").ifEmpty { null }
        val folder get() = File(o.getString("path"))
        var handle: TorrentHandle? = null
        var http: HttpDownload? = null
        var thread: Thread? = null
        var speed = 0L
        var last = 0L
        var selectionApplied = false
        /** When it last received something, or was last not running. */
        var movedAt = System.currentTimeMillis()
        /** When its trackers were last asked for somebody to connect to. */
        @Volatile var askedAt = 0L

        fun selected(): Set<Int>? = o.optJSONArray("selected")?.let { a -> (0 until a.length()).map(a::getInt).toSet() }
    }

    private val jobs = ArrayList<Job>()
    private var session: SessionManager? = null
    private var ticker: Thread? = null
    private val httpThrottle = Throttle()
    private val listFile = File(stateDir, "downloads.json")
    private var down = 0L
    private var up = 0L
    private var concurrent = 3
    private var dirty = false
    private var ticks = 0
    /** Whether downloads step back while somebody watches over the network ([StreamCore]). */
    @Volatile var yields: () -> Boolean = { false }
    /** They do so now. */
    @Volatile var yielding = false
        private set

    init {
        stateDir.mkdirs()
        runCatching {
            val all = JSONObject(listFile.readText())
            down = all.optLong("down"); up = all.optLong("up"); concurrent = all.optInt("concurrent", 3)
            val list = all.optJSONArray("jobs") ?: JSONArray()
            for (i in 0 until list.length()) jobs += Job(list.getJSONObject(i))
        }
    }

    // --- life ---------------------------------------------------------------------------------

    private val life = Any()

    @Synchronized fun running() = session != null

    fun start() = synchronized(life) { open() }

    @Synchronized private fun open() {
        if (session != null) return
        val s = SessionManager()
        s.addListener(object : AlertListener {
            override fun types() = intArrayOf(AlertType.METADATA_RECEIVED.swig(), AlertType.SAVE_RESUME_DATA.swig(), AlertType.TORRENT_FINISHED.swig())
            override fun alert(a: Alert<*>) { runCatching { onAlert(a) } }
        })
        val settings = settings()
        s.start(SessionParams(settings))
        session = s
        for (job in jobs.filter { it.torrent }) attach(job)
        ticker = Thread({
            while (!Thread.currentThread().isInterrupted) {
                try { tick(); Thread.sleep(1000) } catch (_: InterruptedException) { return@Thread } catch (e: Exception) { Jobs.line("downloads: ${e.message}") }
            }
        }, "downloads").apply { start() }
    }

    /** Saves where every download got to and stops. */
    fun stop() = synchronized(life) { close() }

    private fun close() {
        val s: SessionManager
        synchronized(this) {
            s = session ?: return
            ticker?.interrupt()
            jobs.forEach { stopHttp(it) }
            jobs.forEach { saveResume(it, force = true) }
        }
        // The resume data arrives on libtorrent's alert thread.
        Thread.sleep(500)
        synchronized(this) {
            jobs.forEach { it.handle = null; it.speed = 0 }
            session = null
            save()
        }
        s.stop()
    }

    /** The phone changed networks. */
    @Synchronized fun online() {
        runCatching { session?.reopenNetworkSockets() }
        // Trackers that failed while there was no network would be left alone for a long time.
        for (j in jobs) j.askedAt = 0
        for (j in jobs) if (!j.torrent && j.error != null) { j.o.remove("error"); dirty = true }
    }

    // --- adding -------------------------------------------------------------------------------

    /**
     * Adds a magnet, a .torrent address or a direct link into [dir] (a media folder as the app names it) and
     * returns its key. [fileIdx] limits a torrent to that file; adding a torrent already in the list adds the file to it.
     */
    fun add(link: String, fileIdx: Int? = null, dir: String = DownloadsCore.DEFAULT_DIR, o: DownloadsCore.AddOptions = DownloadsCore.AddOptions()): String {
        val type = DownloadsCore.linkType(link)
        return when (type) {
            DownloadsCore.LinkType.MAGNET -> {
                val params = AddTorrentParams.parseMagnetUri(TrackersCore.withTrackers(link))
                val hashes = params.infoHashes
                addTorrent((if (hashes.hasV1()) hashes.v1 else hashes.best).toHex(), link, DownloadsCore.magnetName(link), fileIdx, dir, o)
            }
            DownloadsCore.LinkType.TORRENT_URL -> addTorrentFile(fetch(link, o), dir, o, fileIdx)
            DownloadsCore.LinkType.HTTP -> synchronized(this) {
                jobs.firstOrNull { !it.torrent && it.o.optString("link") == link && it.error == null }?.let { return it.key }
                val headers = JSONObject()
                if (o.referer.isNotBlank()) headers.put("Referer", o.referer.trim())
                if (o.userAgent.isNotBlank()) headers.put("User-Agent", o.userAgent.trim())
                if (o.cookie.isNotBlank()) headers.put("Cookie", o.cookie.trim())
                if (o.user.isNotBlank()) headers.put("Authorization", "Basic " + java.util.Base64.getEncoder().encodeToString("${o.user}:${o.password}".toByteArray()))
                for (line in DownloadsCore.headerLines(o)) headers.put(line.substringBefore(':').trim(), line.substringAfter(':').trim())
                val key = UUID.randomUUID().toString().replace("-", "").take(16)
                put(entry(key, "http", link, dir, o).put("headers", headers).put("connections", o.connections).put("out", o.out))
                key
            }
            else -> throw IOException("Only magnet, torrent, HTTP and HTTPS links can be downloaded")
        }
    }

    /** Adds the contents of a .torrent file. */
    fun addTorrentFile(bytes: ByteArray, dir: String = DownloadsCore.DEFAULT_DIR, o: DownloadsCore.AddOptions = DownloadsCore.AddOptions(), fileIdx: Int? = null): String {
        val info = TorrentInfo.bdecode(bytes)
        val hashes = info.infoHashes()
        val key = (if (hashes.hasV1()) hashes.v1 else hashes.best).toHex()
        File(stateDir, "$key.torrent").writeBytes(bytes)
        return addTorrent(key, "", info.name(), fileIdx, dir, o)
    }

    private fun entry(key: String, type: String, link: String, dir: String, o: DownloadsCore.AddOptions) = JSONObject()
        .put("key", key).put("type", type).put("link", link).put("dir", dir).put("path", host(dir))
        .put("added", System.currentTimeMillis() / 1000).put("paused", o.paused).put("limit", o.maxSpeed).put("ratio", o.seedRatio)

    private fun put(entry: JSONObject): Job {
        val job = Job(entry)
        jobs += job
        save()
        return job
    }

    @Synchronized private fun addTorrent(key: String, link: String, name: String?, fileIdx: Int?, dir: String, o: DownloadsCore.AddOptions): String {
        val old = jobs.firstOrNull { it.key == key }
        if (old != null) {
            val selected = old.selected()
            if (selected != null) {
                if (fileIdx == null) old.o.remove("selected") else old.o.put("selected", JSONArray((selected + fileIdx).sorted()))
                old.selectionApplied = false
                old.o.put("done", false)
            }
            if (!o.paused) old.o.put("paused", false)
            old.o.remove("error")
            save()
            return key
        }
        val entry = entry(key, "torrent", link, dir, o).put("name", name.orEmpty())
        if (fileIdx != null) entry.put("selected", JSONArray().put(fileIdx))
        val job = put(entry)
        if (session != null) attach(job)
        return key
    }

    private fun fetch(link: String, o: DownloadsCore.AddOptions): ByteArray {
        val headers = HashMap<String, String>()
        if (o.userAgent.isNotBlank()) headers["User-Agent"] = o.userAgent.trim()
        if (o.referer.isNotBlank()) headers["Referer"] = o.referer.trim()
        if (o.cookie.isNotBlank()) headers["Cookie"] = o.cookie.trim()
        val c = HttpDownload(link, headers, 1, Throttle()).open(link, null)
        try {
            if (c.responseCode != 200) throw IOException("The server answered ${c.responseCode}")
            val bytes = c.inputStream.use { input ->
                val out = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(32 * 1024)
                while (true) {
                    val n = input.read(buffer); if (n < 0) break
                    out.write(buffer, 0, n)
                    if (out.size() > 10 shl 20) throw IOException("Not a torrent file: it is too large")
                }
                out.toByteArray()
            }
            return bytes
        } finally { c.disconnect() }
    }

    // --- libtorrent ---------------------------------------------------------------------------

    private fun handleOf(s: SessionManager) = SessionHandle(s.swig())

    private fun attach(job: Job) {
        val s = session ?: return
        try {
            val resume = File(stateDir, "${job.key}.resume")
            val torrentFile = File(stateDir, "${job.key}.torrent")
            val link = job.o.optString("link")
            var params: AddTorrentParams? = null
            if (resume.isFile) {
                val ec = error_code()
                val read = libtorrent.read_resume_data_ex(Vectors.bytes2byte_vector(resume.readBytes()), ec)
                if (ec.value() == 0) params = AddTorrentParams(read)
            }
            if (params == null) params = when {
                torrentFile.isFile -> AddTorrentParams().also { it.torrentInfo = TorrentInfo(torrentFile.readBytes()) }
                link.startsWith("magnet:", true) -> AddTorrentParams.parseMagnetUri(TrackersCore.withTrackers(link))
                else -> AddTorrentParams.parseMagnetUri(TrackersCore.withTrackers("magnet:?xt=urn:btih:${job.key}"))
            }
            params.savePath = job.folder.path.also { File(it).mkdirs() }
            params.flags = params.flags.or_(TorrentFlags.PAUSED).and_(TorrentFlags.AUTO_MANAGED.inv())
            // With files picked, nothing else may start when the file list arrives, and the picked ones must
            // be wanted from that moment: a torrent that wants nothing counts as finished and drops its peers.
            job.selected()?.let { picked ->
                params.flags = params.flags.or_(TorrentFlags.DEFAULT_DONT_DOWNLOAD)
                params.filePriorities(Array(picked.max() + 1) { if (it in picked) Priority.DEFAULT else Priority.IGNORE })
            }
            val ec = ErrorCode(error_code())
            val handle = handleOf(s).addTorrent(params, ec)
            if (ec.isError || !handle.isValid) throw IOException(ec.message)
            job.handle = handle
            job.selectionApplied = false
            job.movedAt = System.currentTimeMillis()
            job.askedAt = job.movedAt
            val info = handle.torrentFile()
            if (info == null || !info.isPrivate) for (tracker in TrackersCore.all()) handle.addTracker(AnnounceEntry(tracker))
            if (job.o.optLong("limit") > 0) handle.downloadLimit = job.o.optLong("limit").coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
            applySelection(job)
        } catch (e: Exception) {
            job.o.put("error", e.message ?: e.javaClass.simpleName); dirty = true
        }
    }

    /** Leaves only the picked files selected, once the torrent's file list is known. */
    private fun applySelection(job: Job) {
        val handle = job.handle ?: return
        if (job.selectionApplied) return
        val info = handle.torrentFile() ?: return
        val picked = job.selected()
        val count = info.numFiles()
        if (picked != null && picked.none { it in 0 until count }) job.o.remove("selected")
        val now = job.selected()
        // Programs beside a video stay out until the user picks them by hand.
        val never = if (now == null) FakeCore.unwanted((0 until count).map { info.files().filePath(it) }) else emptySet()
        handle.prioritizeFiles(Array(count) { if (if (now == null) it !in never else it in now) Priority.DEFAULT else Priority.IGNORE })
        job.selectionApplied = true
    }

    private fun onAlert(a: Alert<*>) {
        when (a) {
            is SaveResumeDataAlert -> {
                val key = keyOf(a.handle())
                File(stateDir, "$key.resume.tmp").let { tmp ->
                    tmp.writeBytes(AddTorrentParams.writeResumeDataBuf(a.params()))
                    tmp.renameTo(File(stateDir, "$key.resume"))
                }
            }
            is MetadataReceivedAlert -> synchronized(this) {
                jobs.firstOrNull { it.key == keyOf(a.handle()) }?.let { applySelection(it); saveResume(it, force = true) }
            }
            is TorrentFinishedAlert -> synchronized(this) {
                jobs.firstOrNull { it.key == keyOf(a.handle()) }?.let { saveResume(it, force = true) }
            }
        }
    }

    private fun keyOf(handle: TorrentHandle): String {
        val best: Sha1Hash = handle.infoHash()
        return best.toHex()
    }

    private fun saveResume(job: Job, force: Boolean = false) {
        val handle = job.handle ?: return
        runCatching {
            if (handle.isValid && (force || handle.needSaveResumeData())) handle.saveResumeData(TorrentHandle.SAVE_INFO_DICT)
        }
    }

    // --- the queue ----------------------------------------------------------------------------

    @Synchronized private fun tick() {
        val s = session ?: return
        var slots = concurrent.coerceIn(1, 20)
        var seeds = 0
        var httpActive = false
        var torrentActive = false
        val now = System.currentTimeMillis()
        for (job in jobs.toList()) {
            if (job.torrent) {
                if (job.handle == null && job.error == null) attach(job)
                val handle = job.handle ?: continue
                applySelection(job)
                val status = handle.status()
                if (status.errorCode().isError) job.o.put("error", status.errorCode().message).also { dirty = true }
                val finished = status.hasMetadata() && job.selectionApplied && status.isFinished && status.state() != TorrentStatus.State.CHECKING_FILES &&
                    status.state() != TorrentStatus.State.CHECKING_RESUME_DATA
                if (status.hasMetadata() && finished != job.done) { job.o.put("done", finished); dirty = true }
                if (status.hasMetadata()) handle.torrentFile()?.let { info ->
                    // The one file picked from a torrent names the download; anything more is called what the torrent is.
                    val one = job.selected()?.singleOrNull()?.takeIf { it in 0 until info.numFiles() }
                    val name = one?.let { info.files().fileName(it) } ?: info.name()
                    if (name.isNotEmpty() && name != job.o.optString("name")) { job.o.put("name", name); dirty = true }
                }
                job.speed = status.downloadPayloadRate().toLong()
                val ratio = job.o.optDouble("ratio", 0.0)
                val enough = ratio > 0 && status.totalWanted() > 0 && status.allTimeUpload() >= ratio * status.totalWanted()
                val run = !job.paused && job.error == null && when {
                    job.done -> !enough && seeds++ < MAX_SEEDS
                    job.o.optBoolean("force") -> true
                    // One without peers keeps trying, but does not keep the rest of the queue waiting.
                    now - job.movedAt > STUCK_MS -> true
                    else -> slots-- > 0
                }
                if (!run || job.done || job.speed > 0) job.movedAt = now
                if (run && !job.done && status.numPeers() == 0 && now - job.askedAt > ASK_MS) {
                    handle.forceReannounce(); handle.forceDHTAnnounce()
                    job.askedAt = now
                }
                val isPaused = status.flags().and_(TorrentFlags.PAUSED).non_zero()
                if (run && isPaused) handle.resume() else if (!run && !isPaused) handle.pause()
                if (run && !job.done) torrentActive = true
            } else {
                val download = job.http
                if (download != null) {
                    val got = download.received
                    job.speed = (got - job.last).coerceAtLeast(0); job.last = got
                    job.o.put("received", got)
                    if (download.total >= 0) job.o.put("size", download.total)
                }
                val wanted = !job.done && !job.paused && job.error == null && (job.o.optBoolean("force") || slots-- > 0)
                if (wanted && job.thread == null) startHttp(job) else if (!wanted && job.thread != null) stopHttp(job)
                if (wanted) httpActive = true
            }
        }
        // One download limit over both engines: half each while both are busy.
        yielding = yields() && StreamCore.watching()
        val most = StreamCore.cap(down, StreamCore.DOWN, yielding)
        val share = if (most > 0 && httpActive && torrentActive) most / 2 else most
        httpThrottle.limit = share
        val cap = share.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        if (s.downloadRateLimit() != cap) s.downloadRateLimit(cap)
        val upCap = StreamCore.cap(up, StreamCore.UP, yielding).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        if (s.uploadRateLimit() != upCap) s.uploadRateLimit(upCap)
        if (++ticks % 30 == 0) { jobs.forEach { saveResume(it) }; dirty = true }
        if (dirty) save()
    }

    private fun startHttp(job: Job) {
        val headers = job.o.optJSONObject("headers") ?: JSONObject()
        val download = HttpDownload(job.o.getString("link"), headers.keys().asSequence().associateWith { headers.getString(it) },
            job.o.optInt("connections", 8), httpThrottle, Throttle(job.o.optLong("limit")))
        job.http = download
        job.last = 0
        job.thread = Thread({
            try {
                val info = download.probe()
                val target = synchronized(this) {
                    val name = job.o.optString("name").ifEmpty { freeName(job, info) }
                    job.o.put("name", name).put("size", info.total)
                    save()
                    File(job.folder, name)
                }
                job.last = 0
                download.run(info, target)
                synchronized(this) {
                    job.o.put("done", true).put("size", target.length()).put("received", target.length())
                    save()
                }
            } catch (_: InterruptedException) {
            } catch (e: Exception) {
                synchronized(this) { if (!download.cancelled) { job.o.put("error", e.message ?: e.javaClass.simpleName); save() } }
            } finally {
                synchronized(this) { if (job.http === download) { job.http = null; job.thread = null; job.speed = 0 } }
            }
        }, "download-${job.key}").apply { start() }
    }

    private fun freeName(job: Job, info: HttpDownload.Info): String {
        val wanted = DownloadsCore.safeFileName(job.o.optString("out"))
            ?: info.name?.let(DownloadsCore::safeFileName)
            ?: DownloadsCore.safeFileName(DownloadsCore.displayName(info.url)) ?: job.key
        val stem = wanted.substringBeforeLast('.', wanted)
        val ext = wanted.removePrefix(stem)
        val taken = jobs.filter { it !== job && it.o.optString("path") == job.o.optString("path") }.map { it.o.optString("name") }.toSet()
        return generateSequence(1) { it + 1 }.map { if (it == 1) wanted else "$stem ($it)$ext" }
            .first { it !in taken && !File(job.folder, it).exists() }
    }

    private fun stopHttp(job: Job) {
        job.http?.cancelled = true
        job.thread?.interrupt()
        job.http = null
        job.thread = null
        job.speed = 0
    }

    private fun save() {
        dirty = false
        val all = JSONObject().put("down", down).put("up", up).put("concurrent", concurrent).put("jobs", JSONArray(jobs.map { it.o }))
        val tmp = File(stateDir, "downloads.json.tmp")
        runCatching { tmp.writeText(all.toString()); tmp.renameTo(listFile) }
    }

    // --- reading ------------------------------------------------------------------------------

    private fun status(job: Job): TorrentStatus? = job.handle?.takeIf { it.isValid }?.status()

    private fun files(job: Job): List<File_> {
        if (!job.torrent) {
            val name = job.o.optString("name")
            if (name.isEmpty()) return emptyList()
            val size = job.o.optLong("size").coerceAtLeast(0)
            return listOf(File_(0, name, size, if (job.done) size else job.o.optLong("received"), true))
        }
        val handle = job.handle?.takeIf { it.isValid } ?: return emptyList()
        val storage = handle.torrentFile()?.files() ?: return emptyList()
        val progress = handle.fileProgress()
        val priorities = handle.filePriorities()
        return (0 until storage.numFiles()).filterNot { storage.padFileAt(it) }.map { i ->
            File_(i, storage.filePath(i), storage.fileSize(i), progress.getOrElse(i) { 0 }, priorities.getOrNull(i) != Priority.IGNORE)
        }
    }

    private fun state(job: Job, status: TorrentStatus?): String = when {
        job.error != null -> "error"
        job.paused -> if (job.done) "pausedUP" else "paused"
        session == null -> "waiting"
        !job.torrent -> if (job.done) "pausedUP" else if (job.thread != null) "active" else "waiting"
        status == null -> "waiting"
        status.state() == TorrentStatus.State.CHECKING_FILES || status.state() == TorrentStatus.State.CHECKING_RESUME_DATA -> "checking"
        status.flags().and_(TorrentFlags.PAUSED).non_zero() -> if (job.done) "pausedUP" else "waiting"
        !status.hasMetadata() -> "metaDL"
        job.done -> "uploading"
        else -> "active"
    }

    private fun size(job: Job, status: TorrentStatus?) = if (job.torrent) status?.totalWanted() ?: job.o.optLong("size") else job.o.optLong("size").coerceAtLeast(0)
    private fun received(job: Job, status: TorrentStatus?) = if (job.torrent) status?.totalWantedDone() ?: job.o.optLong("received")
        else if (job.done) job.o.optLong("size") else job.o.optLong("received")

    /** Remembers what a torrent holds, for while the server is off. */
    private fun keep(job: Job, status: TorrentStatus?) {
        if (job.torrent && status != null && status.hasMetadata()) job.o.put("size", status.totalWanted()).put("received", status.totalWantedDone())
    }

    @Synchronized fun list(): List<Torrent> = jobs.map { job ->
        val status = status(job)
        keep(job, status)
        val size = size(job, status)
        val got = received(job, status)
        val speed = job.speed
        val files = files(job).map { TorrentFile(File(job.folder, it.path).path, it.size, job.done || it.size > 0 && it.done >= it.size, it.selected, it.index) }
        val meta = if (job.torrent) status?.hasMetadata() == true else job.done || size > 0
        Torrent(ID, job.key, job.key.takeIf { job.torrent }, job.o.optString("name"), if (job.done) 1.0 else if (size > 0) got.toDouble() / size else 0.0,
            state(job, status), size, speed, if (speed > 0 && size > got) (size - got) / speed else -1, files, meta,
            status?.numPeers() ?: 0, !job.done && got == 0L && job.handle?.takeIf { it.isValid }?.trackers()?.any { it.isVerified } == true)
    }

    @Synchronized fun items(): List<DownloadsCore.Item> = jobs.mapIndexed { place, job ->
        val status = status(job)
        keep(job, status)
        val size = size(job, status)
        val got = received(job, status)
        val state = when (state(job, status)) {
            "error" -> DownloadsCore.State.ERROR
            "paused" -> DownloadsCore.State.PAUSED
            "pausedUP" -> DownloadsCore.State.COMPLETE
            "checking" -> DownloadsCore.State.CHECKING
            "metaDL" -> DownloadsCore.State.METADATA
            "uploading" -> DownloadsCore.State.SEEDING
            "active" -> DownloadsCore.State.ACTIVE
            else -> DownloadsCore.State.WAITING
        }
        val name = job.o.optString("name").ifEmpty { DownloadsCore.displayName(job.o.optString("link")).ifEmpty { job.key } }
        DownloadsCore.Item(ID, job.key, name, if (job.torrent) DownloadsCore.Kind.TORRENT else DownloadsCore.Kind.HTTP, state, size, got,
            job.speed, status?.uploadPayloadRate()?.toLong() ?: 0, if (state == DownloadsCore.State.ACTIVE && job.speed > 0 && size > got) (size - got) / job.speed else -1,
            status?.numPeers() ?: 0, status?.numSeeds() ?: 0, status?.allTimeUpload() ?: 0, job.o.optString("dir"), job.error,
            job.o.optString("link").ifEmpty { null }, job.o.optLong("added"), place, 0)
    }

    @Synchronized fun rates(): Pair<Long, Long> = jobs.sumOf { it.speed } to (session?.uploadRate() ?: 0)

    @Synchronized fun details(key: String): Details {
        val job = job(key)
        val status = status(job)
        val trackers = job.handle?.takeIf { it.isValid }?.trackers()?.map { it.url() }.orEmpty().distinct().take(20)
        return Details(files(job), trackers, if (job.torrent) emptyList() else listOf(job.o.getString("link")),
            status?.numPeers() ?: 0, status?.numSeeds() ?: 0, job.o.optLong("limit"), status?.numConnections() ?: 0)
    }

    // --- looking inside -----------------------------------------------------------------------

    /**
     * [length] bytes at [offset] of file [index] of download [key], for a look at what it holds; null while they have not
     * arrived, and then they are fetched before the rest. Of a direct link only once it is whole.
     */
    @Synchronized fun peek(key: String, index: Int, offset: Long, length: Int): ByteArray? {
        val job = jobs.firstOrNull { it.key == key } ?: return null
        if (!job.torrent) {
            val name = job.o.optString("name")
            return if (job.done && name.isNotEmpty()) slice(File(job.folder, name), offset, length) else null
        }
        val handle = job.handle?.takeIf { it.isValid } ?: return null
        val info = handle.torrentFile() ?: return null
        if (index !in 0 until info.numFiles()) return null
        val files = info.files()
        val want = minOf(length.toLong(), files.fileSize(index) - offset).toInt()
        if (want <= 0) return ByteArray(0)
        val start = files.fileOffset(index) + offset
        val missing = (start / info.pieceLength()..(start + want - 1) / info.pieceLength()).map { it.toInt() }.filter { !handle.havePiece(it) }
        if (missing.isNotEmpty()) {
            missing.forEach { handle.setPieceDeadline(it, 0) }
            return null
        }
        return slice(File(job.folder, files.filePath(index)), offset, want)
    }

    private fun slice(f: File, offset: Long, length: Int): ByteArray? = runCatching {
        java.io.RandomAccessFile(f, "r").use { file ->
            val out = ByteArray(minOf(length.toLong(), file.length() - offset).toInt().coerceAtLeast(0))
            file.seek(offset); file.readFully(out); out
        }
    }.getOrNull()

    // --- controls -----------------------------------------------------------------------------

    private fun job(key: String) = jobs.firstOrNull { it.key == key } ?: throw IOException("That download is no longer in the list")

    @Synchronized fun pause(key: String) {
        val job = job(key)
        job.o.put("paused", true).put("force", false)
        if (!job.torrent) stopHttp(job) else job.handle?.takeIf { it.isValid }?.pause()
        save()
    }

    @Synchronized fun resume(key: String) {
        val job = job(key)
        job.o.put("paused", false)
        job.o.remove("error")
        job.handle?.takeIf { it.isValid }?.swig()?.clear_error()
        save()
    }

    /** Starts it now, ahead of the queue and past the limit on how many run. */
    @Synchronized fun startNow(key: String) {
        move(key, Move.TOP)
        job(key).o.put("force", true)
        resume(key)
    }

    @Synchronized fun recheck(key: String) {
        val job = job(key)
        job.handle?.takeIf { it.isValid }?.forceRecheck()
        if (job.torrent) job.o.put("done", false)
        save()
    }

    @Synchronized fun remove(key: String, deleteFiles: Boolean) {
        val job = jobs.firstOrNull { it.key == key } ?: return
        stopHttp(job)
        val handle = job.handle?.takeIf { it.isValid }
        val s = session
        if (handle != null && s != null) {
            val flags = if (deleteFiles) SessionHandle.DELETE_FILES.or_(SessionHandle.DELETE_PARTFILE) else SessionHandle.DELETE_PARTFILE
            handleOf(s).removeTorrent(handle, flags)
        }
        if (!job.torrent) {
            val name = job.o.optString("name")
            if (name.isNotEmpty()) {
                val part = File(job.folder, "$name.part")
                part.delete(); File(part.path + ".seg").delete()
                if (deleteFiles) File(job.folder, name).delete()
            }
        }
        File(stateDir, "$key.resume").delete()
        File(stateDir, "$key.torrent").delete()
        jobs.remove(job)
        save()
    }

    @Synchronized fun move(key: String, to: Move) {
        val job = job(key)
        val at = jobs.indexOf(job)
        jobs.removeAt(at)
        jobs.add(when (to) { Move.TOP -> 0; Move.UP -> (at - 1).coerceAtLeast(0); Move.DOWN -> (at + 1).coerceAtMost(jobs.size); Move.BOTTOM -> jobs.size }, job)
        if (to != Move.TOP) job.o.put("force", false)
        save()
    }

    /** [bytesPerSecond] 0 removes the limit. */
    @Synchronized fun setLimit(key: String, bytesPerSecond: Long) {
        val job = job(key)
        job.o.put("limit", bytesPerSecond)
        job.handle?.takeIf { it.isValid }?.downloadLimit = bytesPerSecond.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        // A direct download takes its limit when it starts.
        if (!job.torrent) stopHttp(job)
        save()
    }

    /** Stops a download that was found out, once: the user may still go on with it. True when it was stopped now. */
    @Synchronized fun stopAs(key: String, why: String): Boolean {
        val job = jobs.firstOrNull { it.key == key } ?: return false
        if (job.o.optBoolean("warned")) return false
        job.o.put("warned", true).put("error", why)
        job.handle?.takeIf { it.isValid }?.pause()
        save()
        return true
    }

    /** Downloads only the files in [indices]. */
    @Synchronized fun select(key: String, indices: Set<Int>) {
        val job = job(key)
        job.o.put("selected", JSONArray(indices.sorted())).put("done", false)
        job.selectionApplied = false
        applySelection(job)
        save()
    }

    @Synchronized fun pauseAll() { jobs.map { it.key }.forEach(::pause) }
    @Synchronized fun resumeAll() { jobs.map { it.key }.forEach(::resume) }

    @Synchronized fun limits() = Limits(down, up, concurrent)

    @Synchronized fun setLimits(l: Limits) {
        down = l.down.coerceAtLeast(0); up = l.up.coerceAtLeast(0); concurrent = l.concurrent.coerceIn(1, 20)
        save()
    }

    companion object {
        const val ID = "builtin"

        /** How a torrent session looks for others, here and in [OnlineTorrents]. */
        internal fun settings() = SettingsPack().apply {
            alertQueueSize(2000).stopTrackerTimeout(2)
            setEnableDht(true)
            // By itself libtorrent stops at the first tracker that answers, even one that knows nobody.
            setBoolean(settings_pack.bool_types.announce_to_all_tiers.swigValue(), true)
            setBoolean(settings_pack.bool_types.announce_to_all_trackers.swigValue(), true)
            setEnableLsd(true)
            setDhtBootstrapNodes("dht.libtorrent.org:25401,router.bittorrent.com:6881,router.utorrent.com:6881,dht.transmissionbt.com:6881")
        }

        private const val MAX_SEEDS = 5
        private const val STUCK_MS = 5 * 60_000L
        /** How often one with nobody connected asks its trackers and the DHT again. */
        private const val ASK_MS = 2 * 60_000L
    }
}

/** The one engine of the process: the screens read it, [MediaHost] starts and stops it with the server. */
object Downloads {
    @Volatile private var engine: Downloader? = null

    fun of(ctx: android.content.Context): Downloader = engine ?: synchronized(this) {
        engine ?: ctx.applicationContext.let { app ->
            Downloader(File(app.filesDir, "downloads")) { MediaFolders(app, Config(app)).dirs().hostPath(it) }.also { d -> engine = d; Config(app).let { c -> d.yields = { c.downloadsYield } } }
        }
    }
}
