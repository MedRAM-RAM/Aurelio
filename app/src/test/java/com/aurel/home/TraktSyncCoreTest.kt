package com.aurel.home

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

class TraktSyncCoreTest {
    @Test fun readsWhatTraktKnowsAsWatched() {
        val movies = JSONArray("""[{"movie":{"ids":{"imdb":"tt0000001"}}},{"movie":{"ids":{}}}]""")
        val shows = JSONArray("""[{"show":{"ids":{"imdb":"tt0000002"}},"seasons":[{"number":1,"episodes":[{"number":2}]}]}]""")
        assertEquals(setOf("m:tt0000001", "e:tt0000002:1:2"), TraktSyncCore.watched(movies, shows))
    }

    @Test fun groupsEpisodesByShowAndSeason() {
        val body = TraktSyncCore.history(listOf(TraktSyncCore.Play("tt1", null, null, 0), TraktSyncCore.Play("tt2", 1, 1, 0), TraktSyncCore.Play("tt2", 1, 2, 0)))
        assertEquals("1970-01-01T00:00:00.000Z", body.getJSONArray("movies").getJSONObject(0).getString("watched_at"))
        val seasons = body.getJSONArray("shows").getJSONObject(0).getJSONArray("seasons")
        assertEquals(2, seasons.getJSONObject(0).getJSONArray("episodes").length())
    }

    @Test fun marksEachTitleOnce() {
        val (first, offered) = TraktSyncCore.toMark(setOf("m:a", "m:b"), setOf("m:a"), emptySet())
        assertEquals(setOf("m:a"), first)
        // Marked unwatched by the user since: it is not marked again.
        assertEquals(emptySet<String>(), TraktSyncCore.toMark(setOf("m:a"), setOf("m:a"), offered).first)
        assertEquals(emptySet<String>(), TraktSyncCore.toMark(setOf("m:a"), emptySet(), offered).second)
    }

    @Test fun listFiltersAndAddresses() {
        val items = TraktListsCore.items(JSONArray("""[{"movie":{"title":"A","year":1990,"rating":5.1,"genres":["horror"],"ids":{"imdb":"tt0000003"}}}]"""), true)
        fun why(l: JSONObject) = TraktListsCore.filteredOut(l, items[0], emptySet())
        assertEquals(null, why(TraktListsCore.newList()))
        assertEquals(TraktListsCore.Why.OLD, why(JSONObject().put("year_from", 2000)))
        assertEquals(TraktListsCore.Why.RATING, why(JSONObject().put("min_rating", 60)))
        assertEquals(TraktListsCore.Why.GENRE, why(JSONObject().put("genres_out", "Horror, reality")))
        assertEquals(TraktListsCore.Why.WATCHED, TraktListsCore.filteredOut(JSONObject(), items[0], setOf("m:tt0000003")))
        assertEquals("someone" to "my-list", TraktListsCore.parseListUrl("https://trakt.tv/users/someone/lists/my-list?sort=rank"))
    }
}
