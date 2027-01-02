package com.aurel.home

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.util.Random

class FoundSubtitlesTest {
    private val known = OnlineCore.Known("movie", "tt1")
    private val cues = Random(7).let { r -> var t = 20_000L; List(400) { t += 1500 + r.nextInt(6000); t to t + 900 + r.nextInt(2500) } }

    private fun time(ms: Long) = "%02d:%02d:%02d,%03d".format(ms / 3600000, ms / 60000 % 60, ms / 1000 % 60, ms % 1000)
    private fun srt(word: String, late: Long = 0) = cues.withIndex().joinToString("\n") { (i, c) -> "${i + 1}\n${time(c.first + late)} --> ${time(c.second + late)}\n$word number $i\n" }

    private fun sub(name: String, lang: String, text: String, hi: Boolean = false, load: () -> Unit = {}) =
        Stremio.Subtitle("https://x/$name", lang, "Source", name, hi) { load(); text.toByteArray() }

    private fun found(o: FoundSubtitles.Options, subs: List<Stremio.Subtitle>) = FoundSubtitles({ o }) { _, _, _ -> subs }
    private fun JSONArray.list(): List<JSONObject> = (0 until length()).map { getJSONObject(it) }
    private fun token(o: JSONObject) = o.getString("url").substringAfter("/found/").substringBefore('/')

    @Test fun aLateOneIsMovedToTheVideosOwnSubtitle() {
        val f = found(FoundSubtitles.Options(listOf("ara")), listOf(sub("late", "ar", srt("كلمة", 3000)), sub("right", "ara", srt("أخرى")), sub("other", "fre", srt("mot"))))
        val list = f.list(known, emptyMap(), listOf(srt("word")), "http://h/k").list()
        assertEquals(2, list.size)
        assertTrue(list.all { it.getString("lang") == "ara" && it.getString("url").startsWith("http://h/k/found/") })
        val late = list.first { "late" in it.getString("url") }
        assertTrue(late.getString("title"), "3.0s" in late.getString("title"))
        val (text, kind) = f.text(token(late))!!
        assertEquals("srt", kind)
        val first = Regex("""\d\d:(\d\d):(\d\d),(\d{3})""").find(text)!!.groupValues.drop(1).map { it.toLong() }.let { (m, s, ms) -> (m * 60 + s) * 1000 + ms }
        assertTrue("$first", kotlin.math.abs(first - cues[0].first) < 250)
        assertNull(f.text("0".repeat(24)))
    }

    @Test fun theOptionsHold() {
        val many = (1..9).map { sub("s$it", "eng", srt("w$it"), hi = it == 1) }
        assertEquals(3, found(FoundSubtitles.Options(listOf("eng"), most = 3, check = 0), many).list(known, emptyMap(), emptyList(), "b").length())
        val shy = found(FoundSubtitles.Options(listOf("eng"), most = 20, hearing = FoundSubtitles.Hearing.HIDE, titles = false), many).list(known, emptyMap(), emptyList(), "b").list()
        assertEquals(8, shy.size); assertFalse(shy[0].has("title"))
        // Checked, but nothing is moved.
        val f = found(FoundSubtitles.Options(listOf("eng"), sync = FoundSubtitles.Sync.CHECK), listOf(sub("late", "eng", srt("x", 3000))))
        assertEquals(srt("x", 3000), f.text(token(f.list(known, emptyMap(), listOf(srt("y")), "b").list()[0]))!!.first)
    }

    @Test fun aSlowSourceDoesNotHoldTheList() {
        val f = found(FoundSubtitles.Options(listOf("eng"), waitSeconds = 1), listOf(sub("slow", "eng", srt("a")) { Thread.sleep(4000) }, sub("quick", "eng", srt("b"))))
        val from = System.currentTimeMillis()
        assertEquals(2, f.list(known, emptyMap(), emptyList(), "b").length())
        assertTrue(System.currentTimeMillis() - from < 3000)
    }
}
