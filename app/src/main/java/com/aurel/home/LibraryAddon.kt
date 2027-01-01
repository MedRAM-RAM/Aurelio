package com.aurel.home

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.URLEncoder
import java.security.MessageDigest

/**
 * A Stremio addon for the home network: the organized library (Movies and Shows) in Stremio, played
 * straight from the phone. Titles with an IMDb id also get an "Aurel" stream on their usual Stremio
 * page. The address carries a secret key (http://<phone>:7070/<key>/manifest.json); wrong keys get 404.
 */
class LibraryAddon(private val key: () -> String, private val items: () -> List<LibraryIndex.Item>) {
    private var http: Http? = null

    val running get() = http != null
    @Volatile var port = PORT
        private set

    /** Takes the first free one of [ports]. */
    @Synchronized fun start(ports: List<Int>) {
        if (http != null) return
        val (at, server) = PortsCore.open(ports) { p -> Http(p, threads = 16, handler = ::handle).also { it.start() } }
            ?: throw java.io.IOException("No free port from ${ports.minOrNull()} on")
        port = at
        http = server
    }

    @Synchronized fun stop() { http?.stop(); http = null }

    /** Stremio's web view and players in a browser ask first and read the answer's CORS headers, errors included. */
    internal fun handle(r: Request): Response {
        if (r.method == "OPTIONS") return Response(204, ByteArray(0), headers = CORS + ("Access-Control-Max-Age" to "600"))
        val a = answer(r)
        return if ("Access-Control-Allow-Origin" in a.headers) a else Response(a.status, a.body, a.contentType, a.headers + CORS, a.stream, a.length)
    }

    private fun answer(r: Request): Response {
        if (r.remote != null && !LinkServer.local(r.remote)) return Response.error(403, "Only the home network is answered")
        // Http has decoded the path: decoding again would break names like "100% Wolf".
        val seg = r.path.trim('/').split('/')
        val k = key()
        if (r.method != "GET" && r.method != "HEAD" || seg.isEmpty() || k.isEmpty() || !MessageDigest.isEqual(seg[0].toByteArray(), k.toByteArray())) return Response.error(404, "not found")
        val rest = seg.drop(1)
        val host = r.headers["host"]?.takeIf { Regex("""[\w.\-\[\]:]+""").matches(it) } ?: "127.0.0.1:$port"
        val base = "http://$host/${URLEncoder.encode(k, "UTF-8")}"
        val out = LibraryIndex.answer(rest, items(), base)
        if (out is File) return if (MediaNameCore.isVideo(out.name)) FileServe.serve(r, out) else FileServe.subtitle(out)
        val json = out as? JSONObject ?: return Response.error(404, "not found")
        return Response.json(json, headers = CORS + ("Cache-Control" to "max-age=60"))
    }

    companion object {
        /** The first port tried; the one in use is [port]. */
        const val PORT = 7070
        val CORS = mapOf("Access-Control-Allow-Origin" to "*", "Access-Control-Allow-Headers" to "*",
            "Access-Control-Allow-Methods" to "GET, HEAD, OPTIONS", "Access-Control-Expose-Headers" to "Content-Length, Content-Range, Accept-Ranges",
            "Access-Control-Allow-Private-Network" to "true")
    }
}

/** Sends a file with byte ranges, so players can seek. */
object FileServe {
    /** A subtitle file as UTF-8, whatever it was written in; an .srt also as WebVTT when [format] asks for it. */
    fun subtitle(f: File, format: String? = null, videoBase: String? = null): Response {
        if (!f.isFile || f.length() > 8 shl 20) return Response.error(404, "not found")
        val ext = MediaNameCore.extension(f.name)
        val text = SubtitleText.decode(f.readBytes(), OrganizerCore.subtitleInfo(f.name, videoBase).lang)
        val vtt = format == "vtt" && ext == "srt"
        val type = when { vtt || ext == "vtt" -> "text/vtt"; ext == "srt" -> "application/x-subrip"; else -> "text/x-ssa" }
        return Response(200, (if (vtt) SubtitleText.toVtt(text) else text).toByteArray(), "$type; charset=utf-8", LibraryAddon.CORS)
    }

    private val RANGE = Regex("""bytes=(\d*)-(\d*)""")

    fun serve(r: Request, f: File): Response {
        if (!f.isFile) return Response.error(404, "not found")
        val size = f.length()
        val type = when (MediaNameCore.extension(f.name)) {
            "mp4", "m4v" -> "video/mp4"; "mkv" -> "video/x-matroska"; "webm" -> "video/webm"; "avi" -> "video/x-msvideo"
            "srt" -> "application/x-subrip"; "vtt" -> "text/vtt"; else -> "application/octet-stream"
        }
        val headers = mutableMapOf("Accept-Ranges" to "bytes") + LibraryAddon.CORS
        var start = 0L; var end = size - 1; var status = 200
        val extra = HashMap<String, String>()
        r.headers["range"]?.let { range ->
            val m = RANGE.matchEntire(range.trim()) ?: return@let
            val (a, b) = m.destructured
            when {
                a.isEmpty() && b.isNotEmpty() -> start = maxOf(0, size - b.toLong())
                a.isNotEmpty() -> { start = a.toLong(); if (b.isNotEmpty()) end = minOf(end, b.toLong()) }
                else -> return@let
            }
            if (start > end || start >= size) return Response(416, ByteArray(0), headers = mapOf("Content-Range" to "bytes */$size"))
            status = 206; extra["Content-Range"] = "bytes $start-$end/$size"
        }
        val count = if (size == 0L) 0 else end - start + 1
        val watched = StreamCore.counts(r)
        return Response(status, ByteArray(0), type, headers + extra, stream = { out ->
            java.io.RandomAccessFile(f, "r").use { raf ->
                raf.seek(start)
                val buf = ByteArray(1 shl 16); var left = count
                while (left > 0) {
                    val n = raf.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
                    if (n < 0) break
                    out.write(buf, 0, n); left -= n
                    if (watched) StreamCore.sent()
                }
            }
        }, length = count)
    }
}
