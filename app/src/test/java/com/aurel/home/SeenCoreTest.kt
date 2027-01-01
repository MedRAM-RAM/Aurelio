package com.aurel.home

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class SeenCoreTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun seen() = Seen(JsonFile.of(File(tmp.root, "seen.json")))

    @Test fun readsEveryPage() {
        val asked = mutableListOf<String>()
        val pages = listOf("[1,2]", "[3]", "[]")
        val all = TraktCore.pages("/sync/watched/movies", 2, { path -> asked += path; pages[asked.size - 1] })
        assertEquals(3, all.length())
        assertEquals("/sync/watched/movies?page=1&limit=2", asked.first())
        // Trakt may answer a page past the end with the last one again.
        var calls = 0
        assertEquals(1, TraktCore.pages("/x?a=1", 5) { calls++; "[7]" }.length())
        assertEquals(2, calls)
    }

    @Test fun readsTimesNamesAndEpisodes() {
        val movies = JSONArray("""[{"last_watched_at":"2020-01-01T00:00:00.000Z","movie":{"title":"Film","ids":{"imdb":"tt1"}}}]""")
        val shows = JSONArray("""[{"show":{"title":"Show","aired_episodes":3,"ids":{"imdb":"tt2"}},"seasons":[{"number":1,"episodes":[{"number":1},{"number":2,"completed":false}]}]}]""")
        val history = JSONArray("""[{"watched_at":"2021-01-01T00:00:00.000Z","show":{"ids":{"imdb":"tt3"}},"episode":{"season":2,"number":5}}]""")
        val w = TraktSyncCore.read(movies, shows, history)
        assertEquals(setOf("m:tt1", "e:tt2:1:1", "e:tt3:2:5"), w.times.keys)
        assertEquals(1_577_836_800_000L, w.times["m:tt1"])
        assertEquals("Show", w.names["tt2"])
        assertEquals(3, w.aired["tt2"])
        assertTrue(TraktSyncCore.lacksSeasons(JSONArray("""[{"show":{}}]""")))
        assertFalse(TraktSyncCore.lacksSeasons(shows))
    }

    @Test fun whatTheUserTakesAwayStaysAway() {
        val seen = seen()
        seen.setTrakt(TraktSyncCore.Watched(mapOf("m:tt1" to 5L, "e:tt2:1:1" to 6L), emptyMap(), emptyMap()))
        seen.mark(mapOf("e:tt2:1:2" to 7L))
        assertTrue(seen.movie("tt1"))
        assertEquals(setOf("1:1", "1:2"), seen.episodesOf("tt2"))
        seen.unmark(listOf("m:tt1"))
        assertFalse(seen.movie("tt1"))
        // The library read again does not bring it back; marking it by hand does.
        seen.mark(mapOf("m:tt1" to 9L), harvest = true)
        assertFalse(seen.movie("tt1"))
        seen.mark(mapOf("m:tt1" to 9L))
        assertTrue(seen.movie("tt1"))
    }

    @Test fun watchedIsNotFollowedUnlessAskedAgain() {
        val one = JSONObject().put("m", true).put("last", "x")
        assertTrue(Seen.settle(one, "m", false, seen = true))
        assertFalse(one.optBoolean("m"))
        assertFalse(one.has("last"))
        // No longer watched: followed again.
        assertTrue(Seen.settle(one, "m", false, seen = false))
        assertTrue(one.optBoolean("m"))
        val again = JSONObject().put("m", true).put("again", true)
        assertFalse(Seen.settle(again, "m", false, seen = true))
        val never = JSONObject().put("m", false)
        assertFalse(Seen.settle(never, "m", false, seen = true))
        assertFalse(never.optBoolean("sw"))
    }
}
