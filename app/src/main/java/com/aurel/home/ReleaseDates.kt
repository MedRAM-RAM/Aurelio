package com.aurel.home

import org.json.JSONArray
import org.json.JSONObject

/**
 * The release dates of movies, from the public list Radarr itself reads (api.radarr.video, no account): Cinemeta only knows
 * the day a movie came to cinemas. Kept in releases.json, as [ReleaseCore.keepMs] says. It is asked for IMDb and TMDB
 * numbers and told nothing else; the user can switch it off ([Config.releaseDates]).
 */
class ReleaseDates(private val store: JsonFile, private val on: () -> Boolean, private val ask: (url: String, body: String?) -> String = ::fetch) {
    private class Kept(val dates: ReleaseCore.Dates, val at: Long)

    private fun kept(id: String): Kept? = store.peek().optJSONArray(id)?.let { a ->
        fun day(i: Int) = a.optLong(i).takeIf { it != 0L }
        Kept(ReleaseCore.Dates(day(0), day(1), day(2)), a.optLong(3))
    }

    private fun keep(found: Map<String, ReleaseCore.Dates>, now: Long) = store.edit { o ->
        for ((id, d) in found) o.put(id, JSONArray(listOf(d.cinema ?: 0L, d.digital ?: 0L, d.physical ?: 0L, now)))
        if (o.length() > MOST) o.keys().asSequence().toList().sortedBy { o.optJSONArray(it)?.optLong(3) ?: 0 }.take(o.length() - MOST * 3 / 4).forEach { o.remove(it) }
    }

    /** The dates of the movie [id]; null when they can't be read and never were. */
    fun of(id: String, fresh: Boolean = false, now: Long = System.currentTimeMillis()): ReleaseCore.Dates? {
        val old = kept(id)
        if (!on()) return null
        if (old != null && !fresh && now - old.at < ReleaseCore.keepMs(old.dates, now)) return old.dates
        val dates = try {
            val text = ask("$BASE/imdb/$id", null).trim()
            ReleaseCore.read(if (text.startsWith("[")) JSONArray(text).optJSONObject(0) ?: JSONObject() else JSONObject(text))
        } catch (e: Stremio.HttpError) {
            if (e.code == 404) ReleaseCore.Dates() else return old?.dates
        } catch (_: java.io.IOException) { return old?.dates } catch (_: org.json.JSONException) { return old?.dates }
        keep(mapOf(id to dates), now)
        return dates
    }

    /** The dates of many movies at once; those the list does not know, or that have no TMDB number, are left out. */
    fun many(list: List<StremioCore.MetaPreview>, now: Long = System.currentTimeMillis()): Map<String, ReleaseCore.Dates> {
        if (!on()) return emptyMap()
        val out = HashMap<String, ReleaseCore.Dates>()
        val left = list.filter { m ->
            val k = kept(m.id)
            if (k != null) out[m.id] = k.dates
            m.tmdb != null && (k == null || now - k.at >= ReleaseCore.keepMs(k.dates, now))
        }
        for (part in left.chunked(PAGE)) {
            val answer = runCatching { JSONArray(ask("$BASE/bulk", JSONArray(part.map { it.tmdb }).toString())) }.getOrNull() ?: break
            val got = (0 until answer.length()).mapNotNull(answer::optJSONObject).associate { it.optInt("TmdbId") to ReleaseCore.read(it) }
            val found = part.mapNotNull { m -> got[m.tmdb]?.let { m.id to it } }.toMap()
            keep(found, now); out += found
        }
        return out
    }

    private companion object {
        const val BASE = "https://api.radarr.video/v1/movie"
        /** Each movie comes with its cast, pictures and translations: more at a time would be too much for a small phone. */
        const val PAGE = 40
        const val MOST = 2000
        fun fetch(url: String, body: String?) = String(Stremio.get(url, 12_000, 8 shl 20, body = body), Charsets.UTF_8)
    }
}
