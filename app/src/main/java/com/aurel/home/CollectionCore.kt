package com.aurel.home

import org.json.JSONObject

/** The series a movie belongs to ("The Dark Knight Collection"), out of the movie list Radarr reads. Pure Kotlin, unit tested. */
object CollectionCore {
    /** The address of a followed collection, beside those of the addons' lists. */
    const val URL = "collection:"

    data class Part(val imdb: String, val name: String, val year: Int?)
    data class Collection(val id: Int, val name: String, val parts: List<Part>)

    /** The number of the collection the movie [record] is part of; null when it stands alone. */
    fun of(record: JSONObject): Int? = record.optJSONObject("Collection")?.optInt("TmdbId")?.takeIf { it > 0 }

    /** A collection and its movies that have an IMDb number, the first one first. */
    fun read(o: JSONObject): Collection? {
        val id = o.optInt("TmdbId").takeIf { it > 0 } ?: return null
        val parts = o.objects("Parts").mapNotNull { p ->
            val imdb = p.optString("ImdbId")
            if (!OrganizerCore.IMDB.matches(imdb)) null else Part(imdb, p.optString("Title"), p.optInt("Year").takeIf { it > 0 })
        }
        // A movie not dated yet is the newest.
        return Collection(id, o.optString("Name"), parts.distinctBy { it.imdb }.sortedBy { it.year ?: Int.MAX_VALUE })
    }
}
