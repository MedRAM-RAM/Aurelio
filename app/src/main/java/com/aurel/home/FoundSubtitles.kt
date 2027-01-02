package com.aurel.home

import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.util.concurrent.Callable
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit

/**
 * Subtitles for what Stremio, Nuvio and others play: asked of every subtitle addon and service, the best of each language
 * fetched, timed against the video's own or against each other ([SubtitleTimingCore]) and moved where they are off, all within
 * the time the user allows. What was not reached in time is listed unchecked, and is timed when it is picked.
 *
 * @param find what the sources have for a video in some languages.
 */
class FoundSubtitles(private val options: () -> Options, private val find: (OnlineCore.Known, List<String>, Map<String, String>) -> List<Stremio.Subtitle>) {
    enum class Sync { APPLY, CHECK, OFF }
    enum class Hearing { ANY, HIDE, PREFER }

    data class Options(
        /** Three-letter codes, in the user's order. */
        val languages: List<String>, val most: Int = 5, val check: Int = 6, val waitSeconds: Int = 12,
        /** Checked ones that fit less than this, in percent, are hidden. */
        val least: Int = 0, val sync: Sync = Sync.APPLY, val hearing: Hearing = Hearing.ANY, val titles: Boolean = true,
        /** Checking those of OpenSubtitles.com costs of the account's daily downloads. */
        val checkPaid: Boolean = false,
    )

    private class Entry(val sub: Stremio.Subtitle, val lang: String) {
        @Volatile var text: String? = null; @Volatile var kind = "srt"
        var offset = 0L; var fit: Int? = null; var checked = false
        /** What one fetched only when picked is timed against. */
        var references: List<String> = emptyList()
        val token: String = MessageDigest.getInstance("SHA-1").digest((sub.from + "|" + sub.url).toByteArray()).joinToString("") { "%02x".format(it) }.take(24)

        @Synchronized fun fetch(): String {
            text?.let { return it }
            val raw = sub.load()
            val bytes = if (raw.size > 2 && raw[0] == 0x1f.toByte() && raw[1] == 0x8b.toByte()) java.util.zip.GZIPInputStream(raw.inputStream()).readBytes() else raw
            kind = OrganizerCore.subtitleFormat(bytes) ?: throw java.io.IOException("not a subtitle file")
            return SubtitleText.decode(bytes, lang).also { text = it }
        }
    }

    private val pool: ExecutorService = Executors.newFixedThreadPool(8) { r -> Thread(r, "addon-subs").apply { isDaemon = true } }
    private val entries = object : LinkedHashMap<String, Entry>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Entry>?) = size > 400
    }
    private val kept = object : LinkedHashMap<String, Pair<Long, List<Entry>>>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Pair<Long, List<Entry>>>?) = size > 30
    }

    /** As the apps read them. [own] are the texts of the subtitles the video's file has itself. */
    fun list(known: OnlineCore.Known, extra: Map<String, String>, own: List<String>, base: String): JSONArray {
        val o = options()
        if (o.languages.isEmpty()) return JSONArray()
        val key = "${known.videoId}|${extra["filename"]}|${own.size}|$o"
        val now = System.currentTimeMillis()
        val list = synchronized(kept) { kept[key] }?.takeIf { it.first > now }?.second ?: look(known, extra, own, o).let { (found, whole) ->
            // Those that were late are in hand the next time.
            synchronized(kept) { kept[key] = System.currentTimeMillis() + (if (whole && found.isNotEmpty()) 30 * 60_000L else 20_000L) to found }
            found
        }
        return JSONArray(list.mapIndexed { n, e ->
            val name = e.sub.name.ifEmpty { "${e.sub.from}-${e.lang}" }.replace(Regex("[^A-Za-z0-9._ -]"), "_").take(80)
            JSONObject().put("id", "aurelio-$n-${e.token.take(6)}").put("lang", e.lang)
                .put("url", "$base/found/${e.token}/${java.net.URLEncoder.encode(name, "UTF-8").replace("+", "%20")}.${e.kind}")
                .apply { if (o.titles) put("title", title(e)) }
        })
    }

    private fun title(e: Entry): String {
        val how = when {
            !e.checked -> "…"
            e.fit == null -> "?"
            e.offset != 0L -> "✔ ${e.fit}% · ${if (e.offset > 0) "+" else "−"}" + "%.1fs".format(java.util.Locale.ROOT, kotlin.math.abs(e.offset) / 1000.0)
            else -> "✔ ${e.fit}%"
        }
        return "[$how] ${e.sub.from}${if (e.sub.hi) " · HI" else ""}" + if (e.sub.name.isEmpty()) "" else "\n${e.sub.name}"
    }

    /** The file of one that was listed, and its kind; its times moved when they were off. */
    fun text(token: String): Pair<String, String>? {
        val e = synchronized(entries) { entries[token] } ?: return null
        val o = options()
        val text = runCatching { e.fetch() }.getOrNull() ?: return null
        if (o.sync != Sync.APPLY) return text to e.kind
        if (!e.checked && e.references.isNotEmpty()) SubtitleTimingCore.choose(listOf(SubtitleTimingCore.Candidate("a", "x", 0, text)), e.references, 0, mapOf("x" to 1)).firstOrNull()?.let {
            e.offset = it.offsetMs; e.checked = true
        }
        return (if (e.offset == 0L) text else SubtitleTimingCore.shift(text, e.offset)) to e.kind
    }

    /** What there is, best first within each language, and whether nothing was late. */
    private fun look(known: OnlineCore.Known, extra: Map<String, String>, own: List<String>, o: Options): Pair<List<Entry>, Boolean> {
        val end = System.nanoTime() + TimeUnit.SECONDS.toNanos(o.waitSeconds.toLong())
        fun <T> Future<T>.soon(): T? = runCatching { get(maxOf(1L, end - System.nanoTime()), TimeUnit.NANOSECONDS) }.getOrNull()
        var whole = true
        val found = pool.submit(Callable { find(known, o.languages, extra) }).soon() ?: return emptyList<Entry>() to false
        val playing = words(extra["filename"].orEmpty())
        val all = found.mapNotNull { s ->
            val lang = OrganizerCore.languageCode(s.lang) ?: s.lang
            if (lang !in o.languages || o.hearing == Hearing.HIDE && s.hi) null else synchronized(entries) {
                val e = Entry(s, lang)
                entries[e.token] ?: e.also { entries[e.token] = it }
            }
        }.distinct()
        // The closest release first: its timing is the likeliest to fit.
        val pools = o.languages.associateWith { lang -> all.filter { it.lang == lang }
            .sortedWith(compareByDescending<Entry> { like(playing, words(it.sub.name)) }.thenByDescending { o.hearing == Hearing.PREFER && it.sub.hi }) }
        val check = if (o.sync == Sync.OFF || o.check == 0) emptyList() else pools.values.flatMap { list ->
            list.filter { o.checkPaid || it.sub.from != SubtitleSourcesCore.OSCOM }.take(o.check)
        }
        val jobs = check.map { e -> e to pool.submit(Callable { e.fetch() }) }
        val here = jobs.mapNotNull { (e, job) -> val text = job.soon(); if (text == null && !job.isDone) whole = false; if (text == null) null else e to text }
        val picks = if (here.isEmpty()) emptyList() else SubtitleTimingCore.choose(here.mapIndexed { i, (e, text) -> SubtitleTimingCore.Candidate("$i", e.lang, i, text) }, own, 0, o.languages.associateWith { 100 })
        // Nothing to compare with, or nothing that agrees, says nothing about the timing.
        val alone = own.isEmpty() && here.size < 2 || picks.none { it.score > 0 }
        here.forEach { (e, _) -> e.checked = true; e.fit = null; e.offset = 0 }
        if (!alone) for (p in picks) here[p.candidate.id.toInt()].first.let { it.fit = (p.score * 100).toInt().coerceIn(0, 100); it.offset = p.offsetMs }
        val references = own.ifEmpty { listOfNotNull(picks.takeIf { !alone }?.maxByOrNull { it.score }?.text()) }
        all.forEach { if (!it.checked) it.references = references }
        // The same text from two sources once.
        val seen = HashSet<String>()
        val out = o.languages.flatMap { lang ->
            pools.getValue(lang).filter { e -> !e.checked || o.least == 0 || alone || (e.fit ?: 0) >= o.least }
                .filter { e -> e.text?.let { seen.add(it.filterNot(Char::isWhitespace)) } ?: true }
                .sortedWith(compareBy<Entry> { if (it.checked && it.fit != null) 0 else if (!it.checked) 1 else 2 }.thenByDescending { it.fit ?: 0 })
                .take(o.most)
        }
        return out to whole
    }

    companion object {
        internal fun words(name: String): Set<String> = name.lowercase().split(Regex("[^\\p{L}\\p{N}]+")).filter { it.length > 1 }.toSet()

        /** How much of the played file's name a release shares, 0 to 1. */
        internal fun like(playing: Set<String>, other: Set<String>): Double = if (playing.isEmpty() || other.isEmpty()) 0.0 else playing.count { it in other }.toDouble() / playing.size
    }
}
