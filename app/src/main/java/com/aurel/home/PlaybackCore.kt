package com.aurel.home

import org.json.JSONArray
import org.json.JSONObject

/** What players get besides the video: parts to skip and the small pictures shown while seeking. Pure Kotlin, unit tested. */
object PlaybackCore {
    /**
     * The intro, recap and credits of an episode as IntroDB's /segments answers them, as
     * [{"type":"Intro","start":ms,"end":ms}]; a part without both ends is left out.
     */
    fun segments(answer: JSONObject): JSONArray {
        val out = JSONArray()
        for ((key, type) in listOf("recap" to "Recap", "intro" to "Intro", "outro" to "Outro")) {
            val s = answer.optJSONObject(key) ?: continue
            val start = s.optLong("start_ms", -1); val end = s.optLong("end_ms", -1)
            if (start >= 0 && end > start) out.put(JSONObject().put("type", type).put("start", start).put("end", end))
        }
        return out
    }

    /** A picture every ten seconds, 320 wide, a hundred to a sheet: what Jellyfin makes by default. */
    const val EVERY_MS = 10_000L
    const val WIDTH = 320
    const val SIDE = 10

    fun count(durationMs: Long): Int = ((durationMs + EVERY_MS - 1) / EVERY_MS).toInt().coerceIn(0, 4000)

    /** The height of one picture of a [width] x [height] video. */
    fun height(width: Int, height: Int): Int = if (width <= 0 || height <= 0) 180 else (WIDTH.toLong() * height / width).toInt().coerceIn(90, 640)

    fun info(height: Int, count: Int): JSONObject = JSONObject().put("width", WIDTH).put("height", height)
        .put("tileW", SIDE).put("tileH", SIDE).put("count", count).put("interval", EVERY_MS)
}
