package com.aurel.home

import java.util.Locale

/**
 * Tells torrents that only pose as a movie or an episode. The usual trick: the release's name stands on a program
 * ("Movie.2026.1080p.WEB.h264-GROUP.exe") and beside it lies any video under a name like "readme.mkv", so that a search
 * finds a video to play. They come out days before the real release, so nothing else is there to compare them with.
 */
internal object FakeCore {
    enum class Trick {
        /** A program under the name of a video. */
        PROGRAM,
        /** The video is not the title but bait ("readme.mkv"). */
        DECOY,
        /** What is called a video is a program or a locked archive inside. */
        DISGUISE,
    }

    /** What Windows, a Mac or a phone runs or installs when it is opened: never part of a movie. */
    private val RUNS = setOf(
        "exe", "scr", "src", "com", "bat", "cmd", "pif", "msi", "msix", "msp", "appx", "vbs", "vbe", "js", "jse", "wsf", "wsh", "hta", "lnk", "ps1", "psm1",
        "cpl", "jar", "apk", "xapk", "apks", "dll", "sys", "reg", "gadget", "inf", "scf", "chm", "dmg", "pkg", "deb", "command",
    )
    /** At the end of a title "com" is most often a site's address. */
    private val RUNS_IN_TITLE = RUNS - setOf("com", "js", "src", "sys", "inf", "command", "reg")

    /** Names a video has that is there for show. */
    private val BAIT = setOf(
        "readme", "readmefirst", "readthis", "instruction", "instructions", "password", "passwords", "codec", "codecs", "install", "installer", "setup",
        "howto", "howtoplay", "howtowatch", "howtoopen", "openme", "clickme", "playme", "runme", "watchme", "important", "downloader", "sample", "trailer", "teaser", "promo", "ad", "ads", "advert",
    )
    private val TRAILER = Regex("""(?i)\b(?:official|teaser)[ ._-]+(?:teaser[ ._-]+)?trailer\b""")

    /** Release groups once put an empty file with such a name beside a real movie, as a mark: nothing this small runs. */
    private const val EMPTY = 512L

    private fun base(path: String) = path.substringAfterLast('/').substringAfterLast('\\').trim()
    private fun plain(s: String) = s.lowercase(Locale.ROOT).filter { it.isLetterOrDigit() }

    fun runs(path: String): Boolean = MediaNameCore.extension(base(path)) in RUNS && !base(path).startsWith("www.", ignoreCase = true)

    /** Whether the video [path] has a name that is bait; not when the title itself is called so. */
    private fun bait(path: String, title: String?): Boolean {
        val name = plain(base(path).substringBeforeLast('.')).trimEnd { it.isDigit() }
        return name in BAIT && (title == null || plain(MediaNameCore.normalize(title)) != name)
    }

    /** A name with what only releases have: a resolution, a source, an episode. */
    private fun posesAsVideo(path: String): Boolean {
        val name = base(path).substringBeforeLast('.')
        val q = MediaNameCore.quality(name)
        return MediaNameCore.isVideo(name) || q.resolution > 0 || q.source != null || MediaNameCore.parse(name).isEpisode
    }

    /** By what an addon says of a release, before anything of it is fetched: [filename] is the file it would play. */
    fun suspect(title: String, filename: String?): Boolean {
        val lines = title.lines().map { it.trim() }.filter { it.isNotEmpty() }
        val torrent = lines.firstOrNull()
        if (filename != null && (runs(filename) || bait(filename, torrent?.let { MediaNameCore.parse(it).title }))) return true
        return lines.take(2).any { MediaNameCore.extension(it) in RUNS_IN_TITLE } || TRAILER.containsMatchIn(torrent.orEmpty())
    }

    /**
     * By the files of a torrent (path and size). [asked]: it was fetched as the movie or show [title], where a program has
     * no business at all; in one the user added by hand only a program that poses as a video counts.
     */
    fun trick(files: List<Pair<String, Long>>, title: String?, asked: Boolean): Trick? {
        val videos = files.filter { MediaNameCore.isVideo(it.first) }
        val programs = files.filter { it.second >= EMPTY && runs(it.first) }
        if (programs.any { posesAsVideo(it.first) } || asked && programs.isNotEmpty()) return Trick.PROGRAM
        val main = videos.maxByOrNull { it.second } ?: return null
        return if (bait(main.first, title) && (asked || programs.isNotEmpty())) Trick.DECOY else null
    }

    /** What a torrent of videos brings that is never fetched unless the user switches it on. */
    fun unwanted(files: List<String>): Set<Int> =
        if (files.none(MediaNameCore::isVideo)) emptySet() else files.indices.filter { runs(files[it]) }.toSet()

    /** By the first bytes of a finished file that is called a video. */
    fun disguised(name: String, head: ByteArray): Boolean {
        fun starts(vararg b: Int) = head.size >= b.size && b.indices.all { head[it].toInt() and 0xFF == b[it] }
        return starts(0x4D, 0x5A) || starts(0x7F, 0x45, 0x4C, 0x46) || starts(0x50, 0x4B, 3, 4) || starts(0x52, 0x61, 0x72, 0x21) || starts(0x37, 0x7A, 0xBC, 0xAF) ||
            // Windows Media under another name: made to open a page that sells a "codec".
            starts(0x30, 0x26, 0xB2, 0x75) && MediaNameCore.extension(name) != "wmv"
    }
}
