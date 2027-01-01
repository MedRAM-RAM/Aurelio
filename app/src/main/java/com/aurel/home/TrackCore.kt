package com.aurel.home

/**
 * What a video file itself says is spoken in it: the audio tracks of an MKV or an MP4, read from as few bytes as will do,
 * so that a download can be checked soon after it starts. A release's name only claims. Pure Kotlin, unit tested.
 */
object TrackCore {
    /** One audio track: its language as a two-letter code when it is marked with one, and its title. */
    data class Track(val lang: String?, val name: String?)

    /** [length] bytes from [offset] (fewer at the end of the file); null while they have not arrived. */
    fun interface Source { fun read(offset: Long, length: Int): ByteArray? }

    /** The bytes needed are not here yet. */
    class NotYet : Exception()

    private const val HEADER = 16
    private const val MOST_MKV = 2 shl 20
    private const val MOST_MP4 = 16 shl 20

    /** The audio tracks of the file of [size] bytes; null when it does not tell. Throws [NotYet]. */
    fun audio(size: Long, source: Source): List<Track>? {
        fun read(at: Long, length: Int): ByteArray = source.read(at, minOf(length.toLong(), size - at).toInt().coerceAtLeast(0)) ?: throw NotYet()
        val head = read(0, HEADER)
        return runCatching {
            when {
                head.size >= 8 && uint(head, 0, 4) == 0x1A45DFA3L -> mkv(size, ::read)
                head.size >= 8 && text(head, 4, 4) == "ftyp" -> mp4(size, ::read)
                else -> null
            }
        }.getOrElse { if (it is NotYet) throw it else null }
    }

    data class Chapter(val name: String, val ms: Long)

    /** The named chapters of an MKV, where it keeps them before its pictures; empty when it has none. */
    fun chapters(size: Long, source: Source): List<Chapter> {
        fun read(at: Long, length: Int): ByteArray = source.read(at, minOf(length.toLong(), size - at).toInt().coerceAtLeast(0)) ?: throw NotYet()
        return runCatching {
            val head = read(0, HEADER)
            if (head.size < 8 || uint(head, 0, 4) != 0x1A45DFA3L) emptyList() else top(size, ::read, 0x1043A770L)?.let(::chapterList).orEmpty()
        }.getOrDefault(emptyList())
    }

    private fun chapterList(b: ByteArray): List<Chapter> {
        val found = mutableListOf<Chapter>()
        children(b) { id, from, length ->
            // The first edition is the one players show.
            if (id != 0x45B9L || found.isNotEmpty()) return@children
            val edition = b.copyOfRange(from, from + length)
            children(edition) { atomId, a, n ->
                if (atomId != 0xB6L || found.size >= 200) return@children
                val atom = edition.copyOfRange(a, a + n)
                var ns = -1L; var name = ""
                children(atom) { key, start, count ->
                    when (key) {
                        0x91L -> ns = uint(atom, start, count)
                        0x80L -> { val shown = atom.copyOfRange(start, start + count); children(shown) { k, x, y -> if (k == 0x85L && name.isEmpty()) name = text(shown, x, y) } }
                    }
                }
                if (ns >= 0) found += Chapter(name, ns / 1_000_000)
            }
        }
        return found.sortedBy { it.ms }
    }

    /** Whether one of [wanted] is spoken; null when the tracks do not settle it. */
    fun speaks(tracks: List<Track>?, wanted: List<String>): Boolean? {
        if (tracks.isNullOrEmpty() || wanted.isEmpty()) return null
        val titled = tracks.map { t -> t.name?.let { LanguageCore.read(it).audio }.orEmpty() }
        if (tracks.indices.any { tracks[it].lang in wanted || titled[it].any { code -> code in wanted } }) return true
        // A track that says nothing of its language could be the wanted one.
        return if (tracks.all { it.lang != null }) false else null
    }

    private val THREE = mapOf(
        "ara" to "ar", "eng" to "en", "fre" to "fr", "fra" to "fr", "ger" to "de", "deu" to "de", "spa" to "es", "ita" to "it", "rus" to "ru",
        "jpn" to "ja", "kor" to "ko", "chi" to "zh", "zho" to "zh", "cmn" to "zh", "yue" to "zh", "hin" to "hi", "por" to "pt", "tam" to "ta",
        "tel" to "te", "mal" to "ml", "kan" to "kn", "ben" to "bn", "tur" to "tr", "pol" to "pl", "ukr" to "uk", "tha" to "th", "ind" to "id",
        "dut" to "nl", "nld" to "nl", "swe" to "sv", "dan" to "da", "nor" to "no", "nob" to "no", "fin" to "fi", "cze" to "cs", "ces" to "cs",
        "hun" to "hu", "gre" to "el", "ell" to "el", "heb" to "he", "per" to "fa", "fas" to "fa", "vie" to "vi", "rum" to "ro", "ron" to "ro",
        "may" to "ms", "msa" to "ms",
    )

    /** "fre", "fr-FR" or "fr" as "fr"; null for "und" and what is not known here. */
    fun code(tag: String): String? {
        val t = tag.trim { it <= ' ' }.lowercase().substringBefore('-')
        return THREE[t] ?: t.takeIf { it.length == 2 && it in LanguageCore.languages }
    }

    private fun uint(b: ByteArray, at: Int, length: Int): Long {
        var v = 0L
        for (i in at until at + length) v = v shl 8 or (b[i].toLong() and 0xFF)
        return v
    }

    private fun text(b: ByteArray, at: Int, length: Int) = String(b, at, length, Charsets.UTF_8).trimEnd('\u0000')

    // --- Matroska ---------------------------------------------------------------------------------

    private class Element(val id: Long, val data: Int, val size: Long)

    /** The element at [at] of [b]: how long its header is ([Element.data]) and its body, -1 when it does not say. */
    private fun element(b: ByteArray, at: Int): Element {
        fun width(first: Int) = Integer.numberOfLeadingZeros(first) - 23
        val idWidth = width(b[at].toInt() and 0xFF)
        require(idWidth in 1..4)
        val sizeWidth = width(b[at + idWidth].toInt() and 0xFF)
        require(sizeWidth in 1..8)
        val mask = (1L shl (7 * sizeWidth)) - 1
        val size = uint(b, at + idWidth, sizeWidth) and mask
        return Element(uint(b, at, idWidth), idWidth + sizeWidth, if (size == mask) -1 else size)
    }

    private fun children(b: ByteArray, block: (id: Long, from: Int, length: Int) -> Unit) {
        var at = 0
        while (at < b.size) {
            val e = element(b, at)
            val from = at + e.data
            if (e.size < 0 || e.size > b.size - from) return
            block(e.id, from, e.size.toInt())
            at = from + e.size.toInt()
        }
    }

    private fun mkv(size: Long, read: (Long, Int) -> ByteArray): List<Track>? = top(size, read, 0x1654AE6BL)?.let(::tracks)

    /** The body of the top level element [wanted], looked for up to where the pictures begin. */
    private fun top(size: Long, read: (Long, Int) -> ByteArray, wanted: Long): ByteArray? {
        var at = 0L
        repeat(200) {
            if (at >= size) return null
            val e = element(read(at, HEADER), 0)
            when (e.id) {
                0x18538067L -> at += e.data // the segment holds everything else
                wanted -> return if (e.size in 1..MOST_MKV) read(at + e.data, e.size.toInt()) else null
                // The pictures have begun, or nothing says how far to skip.
                0x1F43B675L -> return null
                else -> { if (e.size < 0) return null; at += e.data + e.size }
            }
        }
        return null
    }

    private fun tracks(b: ByteArray): List<Track> {
        val found = mutableListOf<Track>()
        children(b) { id, from, length ->
            if (id != 0xAEL) return@children
            val entry = b.copyOfRange(from, from + length)
            var type = 0L; var old: String? = null; var tag: String? = null; var name: String? = null
            children(entry) { key, start, n ->
                when (key) {
                    0x83L -> type = uint(entry, start, n)
                    0x22B59CL -> old = text(entry, start, n)
                    0x22B59DL -> tag = text(entry, start, n)
                    0x536EL -> name = text(entry, start, n)
                }
            }
            // A track without the mark is English, says the format.
            if (type == 2L) found += Track(code(tag ?: old ?: "eng"), name)
        }
        return found
    }

    // --- MP4 --------------------------------------------------------------------------------------

    private fun mp4(size: Long, read: (Long, Int) -> ByteArray): List<Track>? {
        var at = 0L
        repeat(50) {
            if (at + 8 > size) return null
            val h = read(at, HEADER)
            var length = uint(h, 0, 4); var header = 8
            if (length == 1L) { length = uint(h, 8, 8); header = 16 } else if (length == 0L) length = size - at
            if (length < header) return null
            if (text(h, 4, 4) == "moov") return if (length - header <= MOST_MP4) movie(read(at + header, (length - header).toInt())) else null
            at += length
        }
        return null
    }

    private fun boxes(b: ByteArray, from: Int, to: Int, block: (type: String, from: Int, to: Int) -> Unit) {
        var at = from
        while (at + 8 <= to) {
            val length = uint(b, at, 4).toInt()
            if (length < 8 || length > to - at) return
            block(text(b, at + 4, 4), at + 8, at + length)
            at += length
        }
    }

    private fun movie(b: ByteArray): List<Track> {
        val found = mutableListOf<Track>()
        boxes(b, 0, b.size) { type, from, to ->
            if (type != "trak") return@boxes
            var sound = false; var lang: String? = null
            boxes(b, from, to) { inner, start, end ->
                if (inner == "mdia") boxes(b, start, end) { leaf, a, z ->
                    if (leaf == "hdlr" && z - a >= 12) sound = text(b, a + 8, 4) == "soun"
                    if (leaf == "mdhd" && z - a >= 24) {
                        // Three letters, five bits each, after the times.
                        val place = a + if (b[a].toInt() == 1) 32 else 20
                        if (place + 2 <= z) {
                            val packed = uint(b, place, 2).toInt()
                            lang = code(String(charArrayOf((0x60 + (packed shr 10 and 31)).toChar(), (0x60 + (packed shr 5 and 31)).toChar(), (0x60 + (packed and 31)).toChar())))
                        }
                    }
                }
            }
            if (sound) found += Track(lang, null)
        }
        return found
    }
}
