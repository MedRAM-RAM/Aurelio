package com.aurel.home

import java.net.URI
import java.util.Locale

/**
 * The download manager's pure logic: what a link is, how the two clients' states map onto one set,
 * and how numbers and times read on screen. Pure Kotlin so it can be tested on the JVM.
 */
object DownloadsCore {
    enum class Kind { TORRENT, HTTP }

    /** The states a download can be in. */
    enum class State { ACTIVE, WAITING, PAUSED, CHECKING, METADATA, SEEDING, COMPLETE, ERROR }

    enum class Filter { ALL, ACTIVE, PAUSED, DONE, FAILED;
        fun accepts(s: State) = when (this) {
            ALL -> true
            ACTIVE -> s == State.ACTIVE || s == State.WAITING || s == State.CHECKING || s == State.METADATA
            PAUSED -> s == State.PAUSED
            DONE -> s == State.COMPLETE || s == State.SEEDING
            FAILED -> s == State.ERROR
        }
    }

    enum class Sort { QUEUE, NAME, PROGRESS, SIZE, SPEED }

    data class Item(
        /** Who downloads it: [Downloader.ID]. */
        val client: String,
        /** The torrent hash, or an id for a web file. */
        val key: String,
        val name: String,
        val kind: Kind,
        val state: State,
        val size: Long = 0,
        val done: Long = 0,
        val downSpeed: Long = 0,
        val upSpeed: Long = 0,
        /** Seconds left, -1 when unknown. */
        val eta: Long = -1,
        val connections: Int = 0,
        val seeders: Int = 0,
        val uploaded: Long = 0,
        val dir: String = "",
        val error: String? = null,
        /** The link or magnet it was added from, when the client keeps it. */
        val link: String? = null,
        /** Seconds since 1970, 0 when unknown. */
        val added: Long = 0,
        val queue: Int = 0,
        val files: Int = 0,
    ) {
        val id get() = "$client:$key"
        val fraction: Double get() = when {
            state == State.COMPLETE || state == State.SEEDING -> 1.0
            size > 0 -> (done.toDouble() / size).coerceIn(0.0, 1.0)
            else -> 0.0
        }
        val percent: Int get() = (fraction * 100).toInt().coerceIn(0, 100)
        val ratio: Double get() = if (size > 0) uploaded.toDouble() / size else 0.0
        val running get() = state == State.ACTIVE || state == State.CHECKING || state == State.METADATA || state == State.SEEDING
        val finished get() = state == State.COMPLETE || state == State.SEEDING
    }

    data class Totals(val down: Long, val up: Long, val active: Int, val waiting: Int, val stopped: Int)

    // --- links ----------------------------------------------------------------------------------

    enum class LinkType { MAGNET, TORRENT_URL, HTTP, INFO_HASH, INVALID }

    private val HASH40 = Regex("""(?i)^[0-9a-f]{40}$""")
    private val HASH32 = Regex("""(?i)^[a-z2-7]{32}$""")

    private val magnetHash = Regex("""(?i)[?&]xt=urn:btih:([a-f0-9]{40}|[a-z2-7]{32})(?=&|$)""")

    fun linkType(raw: String): LinkType {
        val s = raw.trim()
        if (s.startsWith("magnet:?", ignoreCase = true))
            return if (magnetHash.containsMatchIn(s)) LinkType.MAGNET else LinkType.INVALID
        if (HASH40.matches(s) || HASH32.matches(s)) return LinkType.INFO_HASH
        val uri = runCatching { URI(s) }.getOrNull() ?: return LinkType.INVALID
        if (uri.host.isNullOrEmpty() || uri.port > 65535) return LinkType.INVALID
        val path = uri.path.orEmpty().lowercase(Locale.ROOT)
        return when (uri.scheme?.lowercase(Locale.ROOT)) {
            "http", "https" -> if (path.endsWith(".torrent")) LinkType.TORRENT_URL else LinkType.HTTP
            else -> LinkType.INVALID
        }
    }

    /** Magnets, .torrent links and bare info hashes are torrents; the rest are plain files. */
    fun isTorrentLike(t: LinkType) = t == LinkType.MAGNET || t == LinkType.TORRENT_URL || t == LinkType.INFO_HASH

    fun kindOf(t: LinkType) = if (isTorrentLike(t)) Kind.TORRENT else Kind.HTTP

    data class ParsedLink(val link: String, val type: LinkType)

    data class ParsedLinks(val links: List<ParsedLink>, val rejected: List<String>)

    /** Reads what the user pasted: one link per line (or separated by spaces), duplicates dropped, hashes made into magnets. */
    fun parseLinks(text: String): ParsedLinks {
        val seen = HashSet<Any>()
        val ok = mutableListOf<ParsedLink>()
        val bad = mutableListOf<String>()
        // Commas and semicolons inside a path or a signed query belong to the URL.
        val separator = Regex("""(?i)[\s،؛]+|[,;](?=<?["']?(?:https?://|magnet:\?))""")
        for (raw in text.split(separator)) {
            val token = raw.trimEnd(',', ';').trim('<', '>', '"', '\'')
            if (token.isEmpty()) continue
            val type = linkType(token)
            if (type == LinkType.INVALID) { bad += token; continue }
            val link = if (type == LinkType.INFO_HASH) "magnet:?xt=urn:btih:$token" else token
            val key = if (link.startsWith("magnet:", true)) {
                magnetHash.find(link)!!.groupValues[1].lowercase(Locale.ROOT)
            } else {
                // URI equality ignores scheme and host case, but keeps path, credentials and query case.
                URI(link)
            }
            if (seen.add(key)) ok += ParsedLink(link, if (type == LinkType.INFO_HASH) LinkType.MAGNET else type)
        }
        return ParsedLinks(ok, bad)
    }

    /** The "dn" (display name) of a magnet, else null. */
    fun magnetName(link: String): String? = Regex("""[?&]dn=([^&]+)""").find(link)?.groupValues?.get(1)?.let {
        runCatching { java.net.URLDecoder.decode(it, "UTF-8") }.getOrNull()?.takeIf(String::isNotBlank)
    }

    /** What to call a download until the client knows: the magnet's name, or the last part of the address. */
    fun displayName(link: String): String {
        if (link.startsWith("magnet:", true)) return magnetName(link) ?: magnetHash.find(link)?.groupValues?.get(1).orEmpty()
        val path = link.substringBefore('#').substringBefore('?').trimEnd('/')
        val last = path.substringAfterLast('/').ifEmpty { path.substringAfter("://").substringBefore('/') }
        return runCatching { java.net.URLDecoder.decode(last.replace("+", "%2B"), "UTF-8") }.getOrDefault(last).ifEmpty { link.take(60) }
    }

    /** A name safe for a file ("a/b:c" → "a b c"); null when nothing is left. */
    fun safeFileName(s: String): String? = s.replace(Regex("""[\\/:*?"<>|\u0000-\u001f]"""), " ").replace(Regex("""\s+"""), " ").trim().trim('.').take(200).ifEmpty { null }

    // --- options --------------------------------------------------------------------------------

    /** What the user can set when adding. Folders are as the clients see them ("/media/Downloads/…"). */
    data class AddOptions(
        val dir: String = AUTO_DIR,
        /** File name for a single direct download; empty keeps the server's. */
        val out: String = "",
        /** Connections per server for direct downloads. */
        val connections: Int = 8,
        /** Bytes per second, 0 for no limit. */
        val maxSpeed: Long = 0,
        val paused: Boolean = false,
        val referer: String = "",
        val userAgent: String = "",
        val cookie: String = "",
        val user: String = "",
        val password: String = "",
        /** Extra request headers, one "Name: value" per line. */
        val headers: String = "",
        /** Seeding stops at this share ratio; 0 leaves the client's own rule. */
        val seedRatio: Double = 0.0,
    )

    const val DEFAULT_DIR = "/media/Downloads"
    /** Movies or Shows, guessed from the name before the download starts. */
    const val AUTO_DIR = "auto"
    val FOLDERS = listOf(AUTO_DIR, MediaFoldersCore.GUEST_DL_MOVIES, MediaFoldersCore.GUEST_DL_SHOWS, "/media/Downloads", "/media/Downloads/Files", "/media/Downloads/Music")

    /**
     * The folder for a download named [name]: the one picked, or with [AUTO_DIR] Downloads/Shows for an episode or a season,
     * Downloads/Movies for any other torrent or video, Downloads for everything else.
     */
    fun dirFor(dir: String, name: String, torrent: Boolean): String {
        if (dir != AUTO_DIR) return cleanDir(dir)
        val video = MediaNameCore.isVideo(name)
        if (!torrent && !video) return DEFAULT_DIR
        return MediaFoldersCore.guestFor(MediaFoldersCore.kindOf(if (video) name.substringBeforeLast('.') else name))
    }

    /** Only places under the media folder; anything else (".." included) becomes the default. */
    fun cleanDir(dir: String): String {
        val d = dir.trim().trimEnd('/')
        if (d.isEmpty() || !(d == "/media" || d.startsWith("/media/")) || d.split('/').any { it == ".." }) return DEFAULT_DIR
        return d
    }

    /** "2M", "500K", "1.5m" or "800" (KB/s) → bytes per second; null if it is not a rate. */
    fun parseRate(text: String): Long? {
        if (text.isBlank()) return 0
        val t = text.trim().lowercase(Locale.ROOT).removeSuffix("/s").removeSuffix("b").trim()
            .replace('٫', '.').map { it.digitToIntOrNull()?.digitToChar() ?: it }.joinToString("")
        val m = Regex("""^(\d+(?:[.,]\d+)?)\s*([kmg]?)$""").find(t) ?: return null
        val n = m.groupValues[1].replace(',', '.').toDouble()
        val mult = when (m.groupValues[2]) { "g" -> 1L shl 30; "m" -> 1L shl 20; "k", "" -> 1L shl 10; else -> 1L }
        val bytes = n * mult
        return if (bytes >= Long.MAX_VALUE.toDouble() || (n > 0 && bytes < 1)) null else bytes.toLong()
    }

    /** The header lines the user typed ("Referer: …", "Cookie: …"). */
    fun headerLines(o: AddOptions): List<String> = o.headers.lines().map(String::trim).filter { it.contains(':') && !it.startsWith(":") }

    // --- text -----------------------------------------------------------------------------------

    fun sizeText(bytes: Long): String = when {
        bytes < 0 -> "?"
        bytes >= 1L shl 40 -> String.format(Locale.ROOT, "%.2f TB", bytes / 1099511627776.0)
        bytes >= 1L shl 30 -> String.format(Locale.ROOT, "%.2f GB", bytes / 1073741824.0)
        bytes >= 1L shl 20 -> String.format(Locale.ROOT, "%.1f MB", bytes / 1048576.0)
        bytes >= 1L shl 10 -> String.format(Locale.ROOT, "%d KB", bytes shr 10)
        else -> "$bytes B"
    }

    fun speedText(bytesPerSecond: Long): String = if (bytesPerSecond <= 0) "0 KB/s" else sizeText(bytesPerSecond) + "/s"

    /** The words for second, minute, hour and day in [etaText]. */
    data class Units(val s: String = "s", val min: String = "min", val h: String = "h", val d: String = "d")

    /** 45 s, 12 min, 3 h 20 min, 2 d 4 h; empty when unknown. */
    fun etaText(seconds: Long, u: Units = Units()): String = when {
        seconds < 0 || seconds >= 100L * 86400 -> ""
        seconds < 60 -> "$seconds ${u.s}"
        seconds < 3600 -> "${seconds / 60} ${u.min}"
        seconds < 86400 -> "${seconds / 3600} ${u.h} ${(seconds % 3600) / 60} ${u.min}"
        else -> "${seconds / 86400} ${u.d} ${(seconds % 86400) / 3600} ${u.h}"
    }

    // --- lists ----------------------------------------------------------------------------------

    fun filter(items: List<Item>, filter: Filter, query: String): List<Item> {
        val q = query.trim().lowercase(Locale.ROOT)
        return items.filter { filter.accepts(it.state) && (q.isEmpty() || it.name.lowercase(Locale.ROOT).contains(q)) }
    }

    private fun rank(s: State) = when (s) { State.ACTIVE, State.CHECKING, State.METADATA -> 0; State.WAITING -> 1; State.PAUSED -> 2; State.ERROR -> 3; else -> 4 }

    fun sort(items: List<Item>, by: Sort): List<Item> = when (by) {
        Sort.QUEUE -> items.sortedWith(compareBy({ it.state == State.COMPLETE || it.state == State.SEEDING }, { rank(it.state) }, { it.queue }))
        Sort.NAME -> items.sortedBy { it.name.lowercase(Locale.ROOT) }
        Sort.PROGRESS -> items.sortedByDescending { it.fraction }
        Sort.SIZE -> items.sortedByDescending { it.size }
        Sort.SPEED -> items.sortedByDescending { it.downSpeed + it.upSpeed }
    }

    /** The parts of the list, in the order they are shown. */
    enum class Section { NOW, FAILED, NEXT, PAUSED, DONE }

    fun sectionOf(s: State) = when (s) {
        State.ACTIVE, State.CHECKING, State.METADATA -> Section.NOW; State.ERROR -> Section.FAILED; State.WAITING -> Section.NEXT
        State.PAUSED -> Section.PAUSED; State.SEEDING, State.COMPLETE -> Section.DONE
    }

    /** [items], already sorted, by section; empty ones are left out. */
    fun sections(items: List<Item>): List<Pair<Section, List<Item>>> = items.groupBy { sectionOf(it.state) }.toSortedMap().map { it.key to it.value }

    /** Everything that is under way, taken together. [eta] is -1 when it can't be known. */
    data class Overall(val count: Int, val size: Long, val done: Long, val eta: Long) {
        val fraction get() = if (size > 0) (done.toDouble() / size).coerceIn(0.0, 1.0) else 0.0
    }

    fun overall(items: List<Item>): Overall {
        val now = items.filter { sectionOf(it.state) == Section.NOW }
        val size = now.sumOf { it.size }; val done = now.sumOf { minOf(it.done, it.size) }; val speed = now.sumOf { it.downSpeed }
        // Without one download's size the sum would promise too much.
        return Overall(now.size, size, done, if (speed <= 0 || now.any { it.size <= 0 }) -1 else (size - done) / speed)
    }

    /** How many bytes the phone lacks for all that is to come, 0 when it all fits. */
    fun missingRoom(items: List<Item>, free: Long): Long =
        (items.filter { !it.finished && it.state != State.PAUSED && it.state != State.ERROR }.sumOf { (it.size - it.done).coerceAtLeast(0) } - free).coerceAtLeast(0)

    /** A release name for people: "Dune Part Two (2024)" and "2160p WEB-DL", or "The Expanse S02E05"; other files keep their name. */
    fun cleanName(i: Item): Pair<String, String?> {
        val raw = i.name.ifEmpty { i.key }
        if (i.kind != Kind.TORRENT && !MediaNameCore.isVideo(raw)) return raw to null
        val p = MediaNameCore.parse(raw)
        val season = p.season; val known = p.year != null || season != null || p.quality.label.isNotEmpty()
        if (!known || p.title.isBlank()) return raw to null
        val part = when {
            season == null -> p.year?.let { " ($it)" }.orEmpty()
            p.multiSeason || p.episodes.isEmpty() -> " S%02d".format(Locale.ROOT, season)
            else -> " S%02d".format(Locale.ROOT, season) + p.episodes.let { e -> if (e.size > 1) listOf(e.first(), e.last()) else e }.joinToString("-") { "E%02d".format(Locale.ROOT, it) }
        }
        return p.title + part to p.quality.label.ifEmpty { null }
    }

    /** What to put in the field when something is to be added: a torrent the user has just copied, never an ordinary address. */
    fun copiedLink(clip: String?): String? = clip?.take(20_000)?.let(::parseLinks)?.links?.filter { isTorrentLike(it.type) }?.takeIf { it.isNotEmpty() }?.joinToString("\n") { it.link }

    fun counts(items: List<Item>): Map<Filter, Int> = Filter.values().associateWith { f -> items.count { f.accepts(it.state) } }

    fun totals(items: List<Item>): Totals = Totals(items.sumOf { it.downSpeed }, items.sumOf { it.upSpeed },
        items.count { it.state == State.ACTIVE || it.state == State.SEEDING || it.state == State.METADATA || it.state == State.CHECKING },
        items.count { it.state == State.WAITING }, items.count { it.state == State.PAUSED || it.state == State.COMPLETE || it.state == State.ERROR })
}

/** The speeds of the last minutes, for the line over the list: whoever looks at the downloads writes them down. */
class SpeedLog(private val room: Int = 180, private val gapMs: Long = 900) {
    private val values = ArrayDeque<Long>()
    private var last = 0L

    /** False when it is too soon after the last one: two screens may be looking. A long pause begins a new line. */
    @Synchronized fun add(now: Long, speed: Long): Boolean {
        if (values.isNotEmpty() && now - last in 0 until gapMs) return false
        if (now - last > 60_000) values.clear()
        last = now
        values.addLast(speed)
        while (values.size > room) values.removeFirst()
        return true
    }

    @Synchronized fun recent(n: Int): List<Long> = values.takeLast(n)

    companion object { val shared = SpeedLog() }
}
