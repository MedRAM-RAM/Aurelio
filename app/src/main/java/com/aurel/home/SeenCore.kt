package com.aurel.home

import org.json.JSONObject

/**
 * What was watched, by IMDb number and so also of titles that are not here: Trakt's history, and what was watched or
 * marked here. What the user marks as not watched stays so, whatever Trakt says. Plain Kotlin, unit tested.
 */
class Seen(private val store: JsonFile) {
    private fun part(name: String) = store.peek().optJSONObject(name)

    /** Whether Trakt's history was read at least once. */
    val fetched: Boolean get() = part("trakt") != null

    fun has(key: String): Boolean = part("no")?.has(key) != true && (part("here")?.has(key) == true || part("trakt")?.has(key) == true)
    fun movie(imdb: String) = has(TraktSyncCore.movieKey(imdb))
    fun episode(imdb: String, season: Int, episode: Int) = has(TraktSyncCore.episodeKey(imdb, season, episode))

    /** When it was watched; 0 when nobody said. */
    fun at(key: String): Long = part("trakt")?.optLong(key)?.takeIf { it > 0 } ?: part("here")?.optLong(key) ?: 0L

    /** Everything watched. */
    fun keys(): Set<String> {
        val no = part("no")
        return listOfNotNull(part("here"), part("trakt")).flatMap { o -> o.keys().asSequence().toList() }.filter { no?.has(it) != true }.toSet()
    }

    /** What was watched or marked on this phone, with when. */
    fun here(): Map<String, Long> {
        val here = part("here") ?: return emptyMap()
        val no = part("no")
        return here.keys().asSequence().filter { no?.has(it) != true }.associateWith { here.optLong(it) }
    }

    /** The "season:episode" keys watched of a show. */
    fun episodesOf(imdb: String): Set<String> = episodes(keys()).let { it[imdb].orEmpty() }

    /** How many episodes of [imdb] have aired, by what Trakt said; 0 when it did not. */
    fun aired(imdb: String): Int = part("aired")?.optInt(imdb) ?: 0

    fun name(imdb: String): String = part("names")?.optString(imdb).orEmpty()

    /** Replaces what Trakt knows; null forgets it. */
    fun setTrakt(w: TraktSyncCore.Watched?) = store.edit { r ->
        if (w == null) { r.remove("trakt"); r.remove("aired"); return@edit }
        r.put("trakt", JSONObject().apply { w.times.forEach { (k, v) -> put(k, v) } })
        r.put("aired", JSONObject().apply { w.aired.forEach { (k, v) -> put(k, v) } })
        val names = r.optJSONObject("names") ?: JSONObject().also { r.put("names", it) }
        w.names.forEach { (k, v) -> names.put(k, v) }
    }

    /**
     * Watched here. [harvest] is the library being read again: it keeps the first time, and does not bring back what the
     * user took away.
     */
    fun mark(keys: Map<String, Long>, names: Map<String, String> = emptyMap(), harvest: Boolean = false) {
        val here = part("here"); val no = part("no")
        val new = if (harvest) keys.filter { here?.has(it.key) != true && no?.has(it.key) != true } else keys
        if (new.isEmpty() && (harvest || names.isEmpty())) return
        store.edit { r ->
            val h = r.optJSONObject("here") ?: JSONObject().also { r.put("here", it) }
            new.forEach { (k, v) -> h.put(k, v) }
            r.optJSONObject("no")?.let { n -> new.keys.forEach { n.remove(it) } }
            val n = r.optJSONObject("names") ?: JSONObject().also { r.put("names", it) }
            names.forEach { (k, v) -> if (v.isNotEmpty()) n.put(k, v) }
        }
    }

    fun unmark(keys: Collection<String>) = store.edit { r ->
        val no = r.optJSONObject("no") ?: JSONObject().also { r.put("no", it) }
        keys.forEach { r.optJSONObject("here")?.remove(it); no.put(it, 1) }
    }

    companion object {
        /** The watched episodes of [keys], by show: "season:episode". */
        fun episodes(keys: Set<String>): Map<String, Set<String>> = keys.filter { it.startsWith("e:") }.map { it.split(':') }.filter { it.size == 4 }
            .groupBy({ it[1] }, { "${it[2]}:${it[3]}" }).mapValues { it.value.toSet() }

        /**
         * A followed movie or episode that was watched is not looked for any more, unless the user asked for it
         * again ("again"); what this took off is put back when it no longer counts as watched. [flag] is the field that
         * says it is followed, [on] what it means when it is missing. True when [o] changed.
         */
        fun settle(o: JSONObject, flag: String, on: Boolean, seen: Boolean): Boolean {
            if (seen && o.optBoolean(flag, on) && !o.optBoolean("again")) {
                o.put(flag, false).put("sw", true).drop("last", "force", "why", "holdAt", "holdUntil", "holdFor", "rush")
                return true
            }
            if (!seen && o.optBoolean("sw")) { o.put(flag, true).remove("sw"); return true }
            return false
        }

        /** Whether [settle] would change [o]. */
        fun unsettled(o: JSONObject, flag: String, on: Boolean, seen: Boolean) =
            seen && o.optBoolean(flag, on) && !o.optBoolean("again") || !seen && o.optBoolean("sw")
    }
}
