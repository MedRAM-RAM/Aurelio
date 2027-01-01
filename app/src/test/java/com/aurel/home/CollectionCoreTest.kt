package com.aurel.home

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CollectionCoreTest {
    private val record = """[{"ImdbId":"tt0468569","Collection":{"TmdbId":263,"Name":"The Dark Knight Collection"}}]"""
    private val list = """{"TmdbId":263,"Name":"The Dark Knight Collection","Parts":[
        {"ImdbId":"tt1345836","Title":"The Dark Knight Rises","Year":2012},{"ImdbId":"","Title":"Announced","Year":0},
        {"ImdbId":"tt9999999","Title":"Next","Year":0},{"ImdbId":"tt0372784","Title":"Batman Begins","Year":2005}]}"""

    @Test fun theMoviesOfACollectionInOrder() {
        val asked = mutableListOf<String>()
        val c = Collections({ true }) { url -> asked += url; if ("/collection/" in url) list else record }
        val found = c.of("tt0468569")!!
        assertEquals(263 to "The Dark Knight Collection", found.id to found.name)
        assertEquals(listOf("Batman Begins", "The Dark Knight Rises", "Next"), found.parts.map { it.name })
        c.of("tt0468569")
        assertEquals("asked once", 2, asked.size)
    }

    @Test fun aMovieAloneOrAListSwitchedOff() {
        assertNull(CollectionCore.of(JSONObject("""{"ImdbId":"tt1"}""")))
        assertNull(Collections({ true }) { "{}" }.of("tt0111161"))
        assertNull(Collections({ false }) { error("not asked") }.of("tt0468569"))
        assertNull(Collections({ true }) { throw java.io.IOException() }.of("tt0468569"))
    }
}
