package com.aurel.home

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.URLEncoder
import java.security.MessageDigest

/** What [LibraryAddon] asks of the app besides the files of the library. */
interface AddonDeck {
    /** The library's addon is on, and the one that plays from Aurelio's sources. */
    val library: Boolean get() = true
    val online: Boolean get() = false
    /** The library's lists are shown, and subtitles are looked for. */
    val shelves: Boolean get() = true
    val subtitles: Boolean get() = false
    /** From how far on a title counts as watched, in percent. */
    val watchedPct: Int get() = 90

    /** What a video is known by, for the ids of other lists ("kitsu:7442:2"). */
    fun known(type: String, id: String): OnlineCore.Known? = OnlineCore.known(type, id)
    /** A title's details as Cinemeta or another addon has them. */
    fun details(type: String, imdb: String): JSONObject? = null
    fun streams(type: String, id: String, base: String): JSONArray = JSONArray()
    /** Subtitles found for a video, timed to each other or to [file]'s own; their files are at "[base]/found/…". */
    fun subtitles(known: OnlineCore.Known, file: File?, extra: Map<String, String>, base: String): JSONArray = JSONArray()
    fun subtitle(token: String): Pair<String, String>? = null
    fun torrent(hash: String, index: Int?, known: OnlineCore.Known?): OnlineTorrents.Video = throw java.io.IOException("off")
    /** Somebody plays [known] ([file] of the library, or online) in [app], maybe handed on to [player]. */
    fun watched(known: OnlineCore.Known?, id: String, file: File?, step: WatchCore.Step, app: AppsCore.App?, player: AppsCore.App?) {}
}

/**
 * Two addons for the apps that take Stremio's (Stremio, Nuvio and others), for the home network only. The library: its titles,
 * played straight from the phone, at http://<phone>:7070/<key>/manifest.json. And at /<key>/online/manifest.json what
 * Aurelio's own sources have for any title ([OnlineCore]). They are apart, so each can be added alone and nobody takes one
 * for the other. The address carries a secret key; wrong keys get 404. "/<key>/as-nuvio/…" says which app it was given to.
 */
class LibraryAddon(private val key: () -> String, private val deck: AddonDeck = object : AddonDeck {}, private val items: () -> List<LibraryIndex.Item>) {
    private var http: Http? = null

    val running get() = http != null
    @Volatile var port = PORT
        private set

    /** Takes the first free one of [ports]. */
    @Synchronized fun start(ports: List<Int>) {
        if (http != null) return
        val (at, server) = PortsCore.open(ports) { p -> Http(p, threads = 32, handler = ::handle).also { it.start() } }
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
        var rest = seg.drop(1)
        val host = r.headers["host"]?.takeIf { Regex("""[\w.\-\[\]:]+""").matches(it) } ?: "127.0.0.1:$port"
        var base = "http://$host/${URLEncoder.encode(k, "UTF-8")}"
        val named = rest.firstOrNull()?.takeIf { it.startsWith(AppsCore.TAG) }?.let { AppsCore.byId(it.removePrefix(AppsCore.TAG)) }
        if (named != null) { base += "/" + rest[0]; rest = rest.drop(1) }
        val by = By(named, AppsCore.byRequest(r.headers))
        val out = if (rest.firstOrNull() == ONLINE) online(r, rest.drop(1), "$base/$ONLINE", by) else if (deck.library) library(r, rest, base, by) else null
        return when (out) {
            is Response -> out
            is JSONObject -> Response.json(out, headers = CORS + ("Cache-Control" to "max-age=60"))
            else -> Response.error(404, "not found")
        }
    }

    /** The app an address was given to, and what the request says of itself. */
    private class By(named: AppsCore.App?, said: AppsCore.App?) { val app = named ?: said; val player = said?.takeIf { it != app } }

    private val watch = WatchCore()

    private fun library(r: Request, asked: List<String>, base: String, by: By): Any? {
        var rest = asked
        val type = rest.getOrNull(1).orEmpty(); val id = rest.getOrNull(2)?.removeSuffix(".json").orEmpty()
        // The ids of anime lists and TMDB: the library knows its titles by IMDb.
        val known = if (rest.firstOrNull() in listOf("stream", "subtitles") && !id.startsWith("aurel:")) deck.known(type, id) else null
        if (known != null) rest = listOf(rest[0], known.type, known.videoId + ".json")
        val all = items()
        return when (rest.firstOrNull()) {
            "manifest.json" -> LibraryIndex.manifest(deck.shelves)
            "found" -> found(rest)
            "subtitles" -> {
                val extra = LibraryIndex.extra(asked.drop(3).joinToString("/").ifEmpty { null })
                val file = LibraryIndex.video(all, known?.type, known?.videoId ?: id)
                val playing = extra["filename"]
                // Another file of this title is played: the library's subtitles may not fit it, and the other addon has its own.
                if (file == null || playing != null && playing != file.name) {
                    if (known == null || !deck.subtitles || deck.online) JSONObject().put("subtitles", JSONArray())
                    else JSONObject().put("subtitles", deck.subtitles(known, null, extra, base))
                } else {
                    val own = (LibraryIndex.answer(listOf("subtitles", known?.type ?: type, (known?.videoId ?: id) + ".json"), all, base) as JSONObject).getJSONArray("subtitles")
                    if (known != null && deck.subtitles) deck.subtitles(known, file, extra, base).let { more -> for (i in 0 until more.length()) own.put(more.get(i)) }
                    JSONObject().put("subtitles", own)
                }
            }
            else -> when (val out = LibraryIndex.answer(rest, all, base) { i -> i.imdb?.let { deck.details(i.type, it) } }) {
                is File -> if (!MediaNameCore.isVideo(out.name)) FileServe.subtitle(out) else {
                    val video = rest.getOrNull(1).orEmpty()
                    val size = out.length()
                    val played = OnlineCore.known(if (video.count { it == ':' } > 1) "series" else "movie", video)
                    FileServe.serve(r, out) { start ->
                        val run = watch.Run(video, size, start, deck.watchedPct);
                        { n: Int -> run.sent(n)?.let { deck.watched(played, video, out, it, by.app, by.player) } ?: Unit }
                    }
                }
                else -> out
            }
        }
    }

    private fun online(r: Request, rest: List<String>, base: String, by: By): Any? {
        if (!deck.online) return null
        if (rest == listOf("manifest.json")) return OnlineCore.manifest(deck.subtitles)
        val type = rest.getOrNull(1).orEmpty(); val id = rest.getOrNull(2)?.removeSuffix(".json").orEmpty()
        return when (rest.firstOrNull()) {
            "stream" -> if (rest.size != 3) null else JSONObject().put("streams", deck.streams(type, id, base))
            "subtitles" -> {
                if (rest.size < 3) return null
                val extra = LibraryIndex.extra(rest.drop(3).joinToString("/").ifEmpty { null })
                val known = if (deck.subtitles) deck.known(type, id) else null
                // The library's file is being played: the library's addon answers.
                val here = known != null && deck.library && extra["filename"]?.let { it == LibraryIndex.video(items(), known.type, known.videoId)?.name } == true
                JSONObject().put("subtitles", if (known == null || here) JSONArray() else deck.subtitles(known, null, extra, base))
            }
            "found" -> found(rest)
            "play" -> {
                if (rest.size < 5) return null
                val id3 = rest[3]
                val known = deck.known(if (':' in id3) "series" else "movie", id3)
                val video = try { deck.torrent(rest[1], rest[2].toIntOrNull()?.takeIf { it >= 0 }, known) } catch (_: java.io.IOException) { return Response.error(504, "The torrent does not answer") }
                FileServe.range(r, video.name, video.size) { out, start, count ->
                    try {
                        val run = watch.Run("$id3|${rest[1]}", video.size, start, deck.watchedPct)
                        val buf = ByteArray(1 shl 16); var at = start; var left = count
                        while (left > 0) {
                            val n = video.read(at, buf, minOf(buf.size.toLong(), left).toInt())
                            if (n <= 0) break
                            out.write(buf, 0, n); at += n; left -= n
                            // The line to the internet is the video's now, whoever watches.
                            StreamCore.sent()
                            run.sent(n)?.let { deck.watched(known, id3, null, it, by.app, by.player) }
                        }
                    } finally { video.close() }
                }
            }
            else -> null
        }
    }

    private fun found(rest: List<String>): Response? = rest.getOrNull(1)?.let(deck::subtitle)?.let { (text, kind) ->
        Response(200, text.toByteArray(), if (kind == "vtt") "text/vtt; charset=utf-8" else if (kind == "ass") "text/x-ssa; charset=utf-8" else "application/x-subrip; charset=utf-8", CORS)
    }

    companion object {
        /** The first port tried; the one in use is [port]. */
        const val PORT = 7070
        const val ONLINE = "online"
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

    /** [watch] is told where a player begins to read, and answers with what is to hear of every piece that went out. */
    fun serve(r: Request, f: File, watch: ((Long) -> (Int) -> Unit)? = null): Response {
        if (!f.isFile) return Response.error(404, "not found")
        val watched = StreamCore.counts(r)
        return range(r, f.name, f.length()) { out, start, count ->
            val hears = watch?.invoke(start)
            java.io.RandomAccessFile(f, "r").use { raf ->
                raf.seek(start)
                val buf = ByteArray(1 shl 16); var left = count
                while (left > 0) {
                    val n = raf.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
                    if (n < 0) break
                    out.write(buf, 0, n); left -= n
                    if (watched) StreamCore.sent()
                    hears?.invoke(n)
                }
            }
        }
    }

    /** The part of a file of [size] bytes that is asked for; [send] writes so many bytes from a place. */
    fun range(r: Request, name: String, size: Long, send: (java.io.OutputStream, Long, Long) -> Unit): Response {
        val type = when (MediaNameCore.extension(name)) {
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
        return Response(status, ByteArray(0), type, headers + extra, stream = { out -> send(out, start, count) }, length = count)
    }
}
