package com.aurel.home

import org.libtorrent4j.AddTorrentParams
import org.libtorrent4j.AnnounceEntry
import org.libtorrent4j.ErrorCode
import org.libtorrent4j.Priority
import org.libtorrent4j.SessionHandle
import org.libtorrent4j.SessionManager
import org.libtorrent4j.SessionParams
import org.libtorrent4j.TorrentFlags
import org.libtorrent4j.TorrentHandle
import org.libtorrent4j.swig.error_code
import org.libtorrent4j.swig.settings_pack
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/**
 * Torrents that are watched while they arrive, for [LibraryAddon]: only what comes next is fetched, a stretch ahead of
 * each reader, and everything is deleted once nobody has watched for a while. Apart from the [Downloader], whose list
 * it never touches: a session of its own, which runs only while something is watched.
 *
 * @param ahead how many bytes are fetched ahead of the player.
 */
class OnlineTorrents(private val dir: File, private val keepMs: Long = 20 * 60_000L, private val ahead: () -> Long = { 150L shl 20 }) {
    /** One video of a torrent, read as if it were whole: [read] waits for what has not arrived. */
    inner class Video internal constructor(private val live: Live, private val index: Int, val name: String, val size: Long) {
        internal val reader = readers.incrementAndGet()

        /** Up to [max] bytes from [at] into [buf]; how many, or -1 at the end. */
        fun read(at: Long, buf: ByteArray, max: Int): Int = live.read(reader, index, at, buf, max)

        fun close() = live.leave(reader)
    }

    internal inner class Live(val key: String, val handle: TorrentHandle) {
        @Volatile var used = now()
        private val places = ConcurrentHashMap<Long, Pair<Int, Int>>()
        private val files = java.util.TreeSet<Int>()
        private var aimed: Map<Long, Pair<Int, Int>> = emptyMap()
        private var aimedAt = 0L
        val watched get() = places.isNotEmpty() || now() - used < BUSY_MS

        private val info by lazy { handle.torrentFile()!! }

        @Synchronized fun choose(index: Int) { if (files.add(index)) pick() }

        private fun pick() = handle.prioritizeFiles(Array(info.numFiles()) { if (it in files) Priority.DEFAULT else Priority.IGNORE })

        private fun piece(index: Int, at: Long) = ((info.files().fileOffset(index) + at) / info.pieceLength()).toInt()

        /** Wants what follows each reader and nothing else. */
        @Synchronized private fun aim() {
            val here = HashMap(places)
            if (here == aimed && now() - aimedAt < 3_000) return
            val jumped = here.any { (who, p) -> aimed[who]?.let { p.first !in it.first..it.first + 2 } ?: true }
            aimed = here; aimedAt = now()
            val length = info.pieceLength()
            val wide = (ahead() / length).toInt().coerceAtLeast(4); val near = (NEAR / length).toInt().coerceIn(2, 24)
            val wanted = Array(info.numPieces()) { Priority.IGNORE }
            for ((from, last) in here.values) for (i in from..minOf(last, from + wide)) wanted[i] = Priority.DEFAULT
            handle.prioritizePieces(wanted)
            if (jumped) handle.clearPieceDeadlines()
            for ((from, last) in here.values) for (i in from..minOf(last, from + near)) if (!handle.havePiece(i)) handle.setPieceDeadline(i, (i - from) * 400)
        }

        fun read(reader: Long, index: Int, at: Long, buf: ByteArray, max: Int): Int {
            val size = info.files().fileSize(index)
            if (at >= size) return -1
            used = now()
            val p = piece(index, at)
            places[reader] = p to piece(index, size - 1)
            aim()
            val until = now() + WAIT_MS
            while (!handle.havePiece(p)) {
                if (now() > until || !handle.isValid) throw IOException("The video does not arrive")
                Thread.sleep(40)
                used = now()
                aim()
            }
            val end = (p + 1).toLong() * info.pieceLength() - info.files().fileOffset(index)
            val want = minOf(max.toLong(), end - at, size - at).toInt()
            RandomAccessFile(File(File(dir, key), info.files().filePath(index)), "r").use { f -> f.seek(at); f.readFully(buf, 0, want) }
            return want
        }

        fun leave(reader: Long) { places.remove(reader); used = now() }
    }

    private val readers = AtomicLong()
    private val lives = HashMap<String, Live>()
    private var session: SessionManager? = null
    private var cleaner: Thread? = null

    private fun now() = System.nanoTime() / 1_000_000

    /** The torrent's video: [index] in it, else the one [pick] finds among the names, else the largest. Waits for its file list, at most [waitMs]. */
    fun open(hash: String, trackers: List<String>, index: Int?, pick: (List<String>) -> Int? = { null }, waitMs: Long = 45_000, peers: String = ""): Video {
        val live = add(hash.lowercase(), trackers, peers)
        val until = now() + waitMs
        while (live.handle.torrentFile() == null) {
            live.used = now()
            if (now() > until) throw IOException("Nobody sent the torrent's file list")
            Thread.sleep(100)
        }
        val files = live.handle.torrentFile().files()
        val videos = (0 until files.numFiles()).filter { MediaNameCore.isVideo(files.fileName(it)) && !files.padFileAt(it) }
        val at = index?.takeIf { it in videos } ?: pick(videos.map(files::filePath))?.let(videos::get) ?: videos.maxByOrNull { files.fileSize(it) }
            ?: throw IOException("No video in this torrent")
        live.choose(at)
        return Video(live, at, files.fileName(at), files.fileSize(at))
    }

    @Synchronized private fun add(key: String, trackers: List<String>, peers: String): Live {
        lives[key]?.takeIf { it.handle.isValid }?.let { it.used = now(); return it }
        require(Regex("[0-9a-f]{40}").matches(key))
        val s = session ?: start()
        // A phone has room for one or two of them: what was watched before makes way.
        lives.values.filter { !it.watched }.sortedByDescending { it.used }.drop(1).forEach(::drop)
        val params = AddTorrentParams.parseMagnetUri(TrackersCore.withTrackers("magnet:?xt=urn:btih:$key$peers" +
            trackers.joinToString("") { "&tr=" + java.net.URLEncoder.encode(it, "UTF-8") }))
        params.savePath = File(dir, key).apply { mkdirs() }.path
        params.flags = params.flags.and_(TorrentFlags.AUTO_MANAGED.inv()).and_(TorrentFlags.PAUSED.inv()).or_(TorrentFlags.DEFAULT_DONT_DOWNLOAD)
        val ec = ErrorCode(error_code())
        val handle = SessionHandle(s.swig()).addTorrent(params, ec)
        if (ec.isError || !handle.isValid) throw IOException(ec.message)
        for (tracker in TrackersCore.all()) handle.addTracker(AnnounceEntry(tracker))
        return Live(key, handle).also { lives[key] = it }
    }

    private fun start(): SessionManager {
        dir.deleteRecursively(); dir.mkdirs()
        val settings = Downloader.settings()
        // One that has all it wants for now would be left by its seeders.
        settings.setBoolean(settings_pack.bool_types.close_redundant_connections.swigValue(), false)
        settings.uploadRateLimit(UPLOAD)
        val s = SessionManager()
        s.start(SessionParams(settings))
        session = s
        cleaner = Thread({
            while (!Thread.currentThread().isInterrupted) {
                try { Thread.sleep(minOf(30_000L, keepMs)); clean() } catch (_: InterruptedException) { return@Thread } catch (_: Exception) { }
            }
        }, "online-clean").apply { isDaemon = true; start() }
        return s
    }

    @Synchronized private fun clean() {
        lives.values.filter { now() - it.used > keepMs }.forEach(::drop)
        if (lives.isEmpty()) end()
    }

    private fun drop(live: Live) {
        lives.remove(live.key)
        session?.let { s -> runCatching { SessionHandle(s.swig()).removeTorrent(live.handle, SessionHandle.DELETE_FILES.or_(SessionHandle.DELETE_PARTFILE)) } }
        File(dir, live.key).deleteRecursively()
    }

    private fun end() {
        val s = session ?: return
        session = null
        cleaner?.interrupt(); cleaner = null
        Thread({ runCatching { s.stop() }; synchronized(this) { if (session == null) dir.deleteRecursively() } }, "online-stop").start()
    }

    @Synchronized fun stop() { lives.values.toList().forEach(::drop); end() }

    /** What the watched ones take on the phone. */
    fun held(): Long = dir.walkBottomUp().filter { it.isFile }.sumOf { it.length() }

    private companion object {
        /** The next stretch is asked for piece by piece, in its order. */
        const val NEAR = 24L shl 20
        const val WAIT_MS = 90_000L
        const val BUSY_MS = 60_000L
        const val UPLOAD = 256 * 1024
    }
}
