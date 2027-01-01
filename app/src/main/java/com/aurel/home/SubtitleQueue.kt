package com.aurel.home

import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * The videos that still lack a subtitle in a wanted language (subtitles.json). Subtitles often appear days after a
 * release: a new file is asked for at once and then again a few times.
 */
class SubtitleQueue(private val cfg: Config, private val organizer: Organizer, private val store: JsonFile) {
    /** Queues [video], of the title or episode [videoId]; looked for at the next [run]. */
    fun want(video: File, type: String, videoId: String) = store.edit { r ->
        val list = r.array(JsonFile.ITEMS)
        if (list.objects().none { it.optString("path") == video.path }) list.put(JSONObject().put("path", video.path).put("type", type).put("id", videoId).put("tries", 0).put("next", 0))
    }

    /** Looks for what is due, a few at a time: the subtitle services are asked gently. */
    fun run(now: Long = System.currentTimeMillis()) {
        val due = store.peek().objects(JsonFile.ITEMS).filter { it.optLong("next") <= now }.take(10)
        for (s in due) {
            val file = File(s.optString("path")); var offline = false
            val missing = if (!file.isFile) emptySet() else runCatching { organizer.fetchSubtitles(file, s.optString("type"), s.optString("id")) }.getOrElse { offline = true; setOf("?") }
            store.edit { r ->
                val keep = r.objects(JsonFile.ITEMS).mapNotNull { x ->
                    if (x.optString("path") != file.path) return@mapNotNull x
                    val tries = x.optInt("tries") + if (offline) 0 else 1
                    if (missing.isEmpty() || tries > WAITS.size) null else x.put("tries", tries).put("next", now + if (offline) SeriesCore.HOUR else WAITS[tries - 1])
                }
                r.put(JsonFile.ITEMS, JSONArray(keep))
            }
        }
    }

    /** Queues every video of [items] that lacks a wanted language; returns how many. */
    fun wantMissing(items: List<LibraryIndex.Item>): Int {
        var n = 0
        for (item in items) {
            val imdb = item.imdb ?: continue
            for ((key, file) in item.videos.entries.distinctBy { it.value }) {
                if (organizer.missingSubtitles(file, imdb).isEmpty()) continue
                want(file, item.type, if (key.isEmpty()) imdb else "$imdb:$key"); n++
            }
        }
        return n
    }

    private companion object {
        /** When to look again for subtitles that were not there. */
        val WAITS = listOf(SeriesCore.HOUR, 6 * SeriesCore.HOUR, SeriesCore.DAY, 3 * SeriesCore.DAY, 7 * SeriesCore.DAY)
    }
}
