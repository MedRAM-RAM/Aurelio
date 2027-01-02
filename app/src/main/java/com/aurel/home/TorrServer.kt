package com.aurel.home

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.ServerSocket
import java.net.URL
import java.net.URLEncoder
import java.security.SecureRandom
import java.util.Base64
import java.util.concurrent.TimeUnit

/** One video of a torrent, read as if it were whole: [read] waits for what has not arrived. */
interface TorrentVideo {
    val name: String
    val size: Long
    fun read(at: Long, buf: ByteArray, max: Int): Int
    fun close()
}

/**
 * TorrServer (github.com/YouROK/TorrServer, GPL-3.0) as the engine for watching online: a program of its own, downloaded
 * by [TorrServerInstall]. It listens on this phone only, behind a password made at every start; players reach it
 * through [LibraryAddon], which sees what is watched. Plain JVM code.
 *
 * @param dir its settings, password and log. @param kept the video it holds.
 * @param command how to run it, null while it is not installed.
 * @param cache how many bytes of a video it may keep.
 */
class TorrServer(private val dir: File, private val kept: File, private val command: () -> List<String>?, private val cache: () -> Long,
                 private val idleMs: Long = 20 * 60_000L,
                 private val freePort: () -> Int = { ServerSocket(0).use { it.localPort } }) {
    /** It could not be run at all, as opposed to a torrent that does not answer. */
    class NotStarted(message: String) : IOException(message)

    private class Running(val process: Process, val port: Int, val auth: String)

    private var running: Running? = null
    private var idle: Thread? = null
    @Volatile private var used = now()
    @Volatile private var readers = 0

    private fun now() = System.nanoTime() / 1_000_000

    /** The torrent's video that [pick] finds among its files (name and size, in TorrServer's order), else the largest. */
    fun open(hash: String, trackers: List<String>, pick: (List<Pair<String, Long>>) -> Int? = { null }, waitMs: Long = 45_000): TorrentVideo {
        require(Regex("[0-9a-f]{40}").matches(hash))
        used = now()
        val r = start()
        val magnet = "magnet:?xt=urn:btih:$hash" + trackers.joinToString("") { "&tr=" + URLEncoder.encode(it, "UTF-8") }
        var torrent = call(r, "/torrents", JSONObject().put("action", "add").put("link", magnet).put("save_to_db", false))
        val until = now() + waitMs
        while (torrent.optJSONArray("file_stats").let { it == null || it.length() == 0 }) {
            if (now() > until) throw IOException("Nobody sent the torrent's file list")
            if (!r.process.isAlive) throw IOException("TorrServer stopped")
            Thread.sleep(300)
            used = now()
            torrent = call(r, "/torrents", JSONObject().put("action", "get").put("hash", hash))
        }
        val stats = torrent.getJSONArray("file_stats")
        val files = (0 until stats.length()).map { stats.getJSONObject(it) }
        val videos = files.filter { MediaNameCore.isVideo(it.getString("path").substringAfterLast('/')) }
        val file = pick(videos.map { it.getString("path") to it.getLong("length") })?.let(videos::getOrNull)
            ?: videos.maxByOrNull { it.getLong("length") } ?: throw IOException("No video in this torrent")
        return Video(r, hash, file.getInt("id"), file.getString("path").substringAfterLast('/'), file.getLong("length"))
    }

    private inner class Video(private val r: Running, private val hash: String, private val id: Int,
                              override val name: String, override val size: Long) : TorrentVideo {
        private var input: InputStream? = null
        private var connection: HttpURLConnection? = null
        private var at = 0L

        init { synchronized(this@TorrServer) { readers++ } }
        private var open = true

        override fun read(at: Long, buf: ByteArray, max: Int): Int {
            if (at >= size) return -1
            used = now()
            if (input == null || at != this.at) {
                drop()
                val c = connect(r, "/stream?link=$hash&index=$id&play")
                c.setRequestProperty("Range", "bytes=$at-")
                // The first pieces of a place can be long in coming.
                c.readTimeout = 90_000
                connection = c
                if (c.responseCode != 206 && !(c.responseCode == 200 && at == 0L)) throw IOException("TorrServer answered ${c.responseCode}")
                input = c.inputStream
                this.at = at
            }
            val n = input!!.read(buf, 0, minOf(max.toLong(), size - at).toInt())
            if (n > 0) this.at += n
            return n
        }

        private fun drop() { runCatching { input?.close() }; connection?.disconnect(); input = null; connection = null }

        override fun close() {
            drop()
            synchronized(this@TorrServer) { if (open) { open = false; readers-- } }
            used = now()
        }
    }

    @Synchronized private fun start(): Running {
        running?.takeIf { it.process.isAlive }?.let { return it }
        running = null
        val program = command() ?: throw NotStarted("TorrServer is not installed")
        dir.mkdirs()
        val password = ByteArray(18).also(SecureRandom()::nextBytes).let { Base64.getUrlEncoder().encodeToString(it) }
        File(dir, "accs.db").writeText(JSONObject().put(USER, password).toString())
        val port = freePort()
        val log = File(dir, "torrserver.log")
        val process = try {
            ProcessBuilder(program + listOf("-p", "$port", "-i", "127.0.0.1", "-d", dir.path, "-a"))
                .directory(dir).redirectErrorStream(true).redirectOutput(log).apply { environment()["HOME"] = dir.path }.start()
        } catch (e: IOException) { throw NotStarted("TorrServer cannot be run: ${e.message}") }
        val r = Running(process, port, "Basic " + Base64.getEncoder().encodeToString("$USER:$password".toByteArray()))
        val until = now() + 15_000
        while (runCatching { connect(r, "/echo").responseCode }.getOrNull() != 200) {
            if (!process.isAlive || now() > until) {
                process.destroy()
                throw NotStarted("TorrServer did not start: " + runCatching { log.readLines().takeLast(3).joinToString(" | ") }.getOrDefault(""))
            }
            Thread.sleep(150)
        }
        try { settle(r) } catch (e: IOException) { process.destroy(); throw NotStarted("TorrServer did not take its settings: ${e.message}") }
        running = r
        used = now()
        idle?.interrupt()
        idle = Thread({
            while (true) {
                try { Thread.sleep(minOf(60_000L, idleMs)) } catch (_: InterruptedException) { return@Thread }
                if (readers == 0 && now() - used > idleMs) { stop(); return@Thread }
            }
        }, "torrserver-idle").apply { isDaemon = true; start() }
        return r
    }

    /** What is fetched lies in [kept] and goes with its torrent; nothing announces itself on the network. */
    private fun settle(r: Running) {
        val sets = call(r, "/settings", JSONObject().put("action", "get"))
        kept.deleteRecursively(); kept.mkdirs()
        sets.put("UseDisk", true).put("TorrentsSavePath", kept.path).put("RemoveCacheOnDrop", true).put("CacheSize", cache())
            .put("EnableDLNA", false).put("EnableBonjour", false).put("TorrentDisconnectTimeout", 120).put("UploadRateLimit", 256)
        send(r, "/settings", JSONObject().put("action", "set").put("sets", sets))
    }

    private fun connect(r: Running, path: String): HttpURLConnection =
        (URL("http://127.0.0.1:${r.port}$path").openConnection(java.net.Proxy.NO_PROXY) as HttpURLConnection).apply {
            setRequestProperty("Authorization", r.auth)
            connectTimeout = 3_000; readTimeout = 20_000
        }

    private fun send(r: Running, path: String, body: JSONObject): String {
        val c = connect(r, path)
        try {
            c.requestMethod = "POST"; c.doOutput = true
            c.setRequestProperty("Content-Type", "application/json")
            c.outputStream.use { it.write(body.toString().toByteArray()) }
            if (c.responseCode != 200) throw IOException("TorrServer answered ${c.responseCode}")
            return c.inputStream.reader().readText()
        } finally { c.disconnect() }
    }

    private fun call(r: Running, path: String, body: JSONObject): JSONObject =
        try { JSONObject(send(r, path, body)) } catch (e: org.json.JSONException) { throw IOException("TorrServer answered nonsense") }

    @Synchronized fun stop() {
        // The idle watch stops it too: it must not interrupt itself out of the wait below.
        idle?.takeIf { it != Thread.currentThread() }?.interrupt(); idle = null
        val r = running ?: return
        running = null
        r.process.destroy()
        if (!r.process.waitFor(2, TimeUnit.SECONDS)) r.process.destroyForcibly()
        kept.deleteRecursively()
    }

    private companion object { const val USER = "aurelio" }
}
