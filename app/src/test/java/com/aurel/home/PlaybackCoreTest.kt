package com.aurel.home

import java.io.ByteArrayOutputStream
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

class PlaybackCoreTest {
    @Test fun segmentsNeedBothEnds() {
        val out = PlaybackCore.segments(JSONObject("""{"intro":{"start_ms":314500,"end_ms":331000},"recap":null,"outro":{"start_ms":2843000,"end_ms":null}}"""))
        assertEquals(1, out.length())
        assertEquals("Intro", out.getJSONObject(0).getString("type"))
        assertEquals(331000L, out.getJSONObject(0).getLong("end"))
    }

    @Test fun pictures() {
        assertEquals(6, PlaybackCore.count(51_000))
        assertEquals(134, PlaybackCore.height(1920, 804))
        assertEquals(180, PlaybackCore.height(0, 0))
    }

    @Test fun chaptersOfAnMkv() {
        fun el(id: Long, body: ByteArray): ByteArray = ByteArrayOutputStream().apply {
            (3 downTo 0).map { (id shr (it * 8)).toInt() and 0xFF }.dropWhile { it == 0 }.forEach(::write)
            write(0x10 or (body.size shr 24)); write(body.size shr 16); write(body.size shr 8); write(body.size)
            write(body)
        }.toByteArray()
        fun atom(ns: Long, name: String) = el(0xB6, el(0x91, ByteArray(8) { (ns shr (56 - it * 8)).toByte() }) + el(0x80, el(0x85, name.toByteArray())))
        val file = el(0x1A45DFA3, ByteArray(4)) + el(0x18538067, el(0x1043A770, el(0x45B9, atom(0, "Intro") + atom(90_000_000_000, "Part 1"))))
        val found = TrackCore.chapters(file.size.toLong()) { at, n -> file.copyOfRange(at.toInt(), (at + n).toInt().coerceAtMost(file.size)) }
        assertEquals(listOf(TrackCore.Chapter("Intro", 0), TrackCore.Chapter("Part 1", 90_000)), found)
    }
}
