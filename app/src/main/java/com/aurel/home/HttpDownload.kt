package com.aurel.home

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicLongArray

/** Bytes per second shared by every connection that reads through it; 0 is no limit. */
class Throttle(@Volatile var limit: Long = 0) {
    private var allowance = 0.0
    private var last = System.nanoTime()

    fun take(bytes: Int) {
        val wait = synchronized(this) {
            val max = limit
            if (max <= 0) return
            val now = System.nanoTime()
            allowance = minOf(max.toDouble(), allowance + (now - last) / 1e9 * max) - bytes
            last = now
            if (allowance >= 0) return
            (-allowance / max * 1000).toLong()
        }
        Thread.sleep(wait.coerceAtMost(2000))
    }
}

/**
 * One file over HTTP or HTTPS, into "<target>.part" until it is whole. A server that answers ranges is
 * read with several connections, each into its own place; where each one got to is kept in
 * "<target>.part.seg", so a stopped download goes on from there. Plain JVM code.
 */
class HttpDownload(
    private val url: String,
    private val headers: Map<String, String>,
    private val connections: Int,
    private val throttle: Throttle,
    private val own: Throttle = Throttle(),
) {
    class Info(val total: Long, val ranges: Boolean, val url: String, val name: String?, val tag: String)

    private val done = AtomicLong()
    @Volatile var total = -1L
        private set
    @Volatile var cancelled = false
    val received get() = done.get()

    /** Asks for the first byte: the size, whether ranges work, where redirects end and what the server calls the file. */
    fun probe(): Info {
        val c = open(url, "bytes=0-0")
        try {
            val code = c.responseCode
            // An empty file cannot satisfy any range.
            if (code == 416) return Info(0, false, c.url.toString(), null, "")
            if (code != 200 && code != 206) throw IOException("The server answered $code")
            val total = if (code == 206) c.getHeaderField("Content-Range")?.substringAfter('/', "")?.trim()?.toLongOrNull() ?: -1
                else c.getHeaderField("Content-Length")?.toLongOrNull() ?: -1
            return Info(total, code == 206 && total > 0, c.url.toString(), dispositionName(c.getHeaderField("Content-Disposition")),
                c.getHeaderField("ETag") ?: c.getHeaderField("Last-Modified") ?: "")
        } finally { c.disconnect() }
    }

    /** Fills [target]. Returns when the whole file is there; throws IOException, or InterruptedException when cancelled. */
    fun run(info: Info, target: File) {
        total = info.total
        target.parentFile?.mkdirs()
        val part = File(target.path + ".part")
        val seg = File(part.path + ".seg")
        if (info.ranges) ranged(info, part, seg) else single(info, part)
        check()
        if (!part.renameTo(target)) throw IOException("Could not name the finished file ${target.name}")
        seg.delete()
    }

    private fun check() { if (cancelled) throw InterruptedException() }

    private fun single(info: Info, part: File) {
        done.set(0)
        val c = open(info.url, null)
        try {
            if (c.responseCode != 200) throw IOException("The server answered ${c.responseCode}")
            part.outputStream().use { out -> c.inputStream.use { copy(it) { b, n -> out.write(b, 0, n) } } }
        } finally { c.disconnect() }
        if (info.total >= 0 && done.get() != info.total) throw IOException("The connection ended early")
        total = done.get()
    }

    private fun ranged(info: Info, part: File, seg: File) {
        val size = info.total
        val saved = runCatching { seg.readLines() }.getOrNull()
        val resume = saved != null && saved.size > 2 && saved[0] == "$size" && saved[1] == info.tag && part.length() == size
        val n = if (resume) saved!!.size - 2 else if (size < 4L * 1024 * 1024) 1 else connections.coerceIn(1, 16)
        val step = (size + n - 1) / n
        val got = AtomicLongArray(n)
        if (resume) for (i in 0 until n) got.set(i, saved!![i + 2].toLongOrNull() ?: 0)
        else RandomAccessFile(part, "rw").use { it.setLength(size) }
        done.set((0 until n).sumOf { got.get(it) })

        fun save() = runCatching { seg.writeText("$size\n${info.tag}\n" + (0 until n).joinToString("\n") { got.get(it).toString() }) }
        var failure: Exception? = null
        val threads = (0 until n).map { i ->
            Thread({
                try {
                    val end = minOf(size, (i + 1) * step) - 1
                    var at = i * step + got.get(i)
                    var tries = 0
                    while (at <= end) {
                        check()
                        try {
                            val c = open(info.url, "bytes=$at-$end")
                            try {
                                if (c.responseCode != 206) throw IOException("The server answered ${c.responseCode}")
                                RandomAccessFile(part, "rw").use { f ->
                                    f.seek(at)
                                    c.inputStream.use { input ->
                                        copy(input, end - at + 1) { b, r -> f.write(b, 0, r); at += r; got.addAndGet(i, r.toLong()); tries = 0 }
                                    }
                                }
                            } finally { c.disconnect() }
                            if (at <= end) throw IOException("The connection ended early")
                        } catch (e: IOException) {
                            if (++tries > 4) throw e
                            Thread.sleep(1000L * tries)
                        }
                    }
                } catch (e: Exception) {
                    synchronized(got) { if (failure == null && e !is InterruptedException) failure = e }
                }
            }, "http-download").apply { start() }
        }
        while (threads.any { it.isAlive }) {
            threads.firstOrNull { it.isAlive }?.join(1000)
            save()
            if (failure != null) break
        }
        if (failure != null) {
            val was = cancelled
            cancelled = true
            threads.forEach { it.join(3000) }
            cancelled = was
        }
        save()
        failure?.let { throw it }
    }

    private fun copy(input: InputStream, most: Long = Long.MAX_VALUE, write: (ByteArray, Int) -> Unit) {
        val buffer = ByteArray(32 * 1024)
        var left = most
        while (left > 0) {
            check()
            val r = input.read(buffer, 0, minOf(left, buffer.size.toLong()).toInt())
            if (r < 0) return
            throttle.take(r); own.take(r)
            write(buffer, r)
            left -= r
            done.addAndGet(r.toLong())
        }
    }

    /** Follows redirects itself (also from http to https); the user's cookie and password go only to the first host. */
    internal fun open(address: String, range: String?): HttpURLConnection {
        val home = URL(url).host
        var at = URL(address)
        repeat(8) {
            val c = at.openConnection() as HttpURLConnection
            c.instanceFollowRedirects = false
            c.connectTimeout = 20_000
            c.readTimeout = 30_000
            c.setRequestProperty("User-Agent", "Aurelio")
            c.setRequestProperty("Accept-Encoding", "identity")
            for ((name, value) in headers) {
                if (at.host.equals(home, true) || !(name.equals("Cookie", true) || name.equals("Authorization", true))) c.setRequestProperty(name, value)
            }
            if (range != null) c.setRequestProperty("Range", range)
            val code = c.responseCode
            if (code !in listOf(301, 302, 303, 307, 308)) return c
            val next = c.getHeaderField("Location") ?: return c
            c.disconnect()
            at = URL(at, next)
            if (at.protocol != "http" && at.protocol != "https") throw IOException("Redirected to an address that is not HTTP")
        }
        throw IOException("Too many redirects")
    }

    companion object {
        /** The file name a Content-Disposition header carries, if any. */
        fun dispositionName(header: String?): String? {
            if (header == null) return null
            Regex("""(?i)filename\*\s*=\s*UTF-8''([^;]+)""").find(header)?.let { m ->
                return runCatching { java.net.URLDecoder.decode(m.groupValues[1].trim().replace("+", "%2B"), "UTF-8") }.getOrNull()
            }
            return Regex("""(?i)filename\s*=\s*("([^"]*)"|[^;]+)""").find(header)?.let { it.groupValues[2].ifEmpty { it.groupValues[1] }.trim().trim('"') }?.ifEmpty { null }
        }
    }
}
