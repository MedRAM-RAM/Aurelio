package com.aurel.home

import com.aurel.home.DiscoverCore.Filters
import com.aurel.home.DiscoverCore.Shelf
import com.aurel.home.DiscoverCore.Sort
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import kotlin.random.Random

class DiscoverShelvesTest {
    private fun m(id: String, rating: Double? = null, name: String = id, genres: List<String> = emptyList(), bg: String? = null, year: Int? = 2020) =
        StremioCore.MetaPreview(id, "movie", name, year, null, null, rating, bg, genres)
    private fun shelf(id: String, type: String = "movie", genres: List<String> = emptyList(), required: Boolean = false) = Shelf("u", type, id, id, "A", null, genres, required)

    @Test fun catalogsFirstThenGenresTheUserLikes() {
        val all = listOf(shelf("top", genres = listOf("Action", "Horror", "Drama", "Western")), shelf("year", genres = listOf("2026", "2025"), required = true), shelf("top", "series"))
        val rows = DiscoverCore.shelves(all, "movie", liked = listOf("Horror", "Western", "Horror", "Nowhere"))
        assertEquals(listOf(null, "2026", "Horror", "Western", "Action", "Drama"), rows.map { it.genre })
        assertEquals(listOf("top"), DiscoverCore.shelves(all, "series").map { it.id })
        val own = listOf(Fresh.OUT, Fresh.SOON).map { shelf(it).copy(url = Fresh.URL) }
        assertEquals("new ones right after the first row", listOf("top", Fresh.OUT, Fresh.SOON), DiscoverCore.shelves(all + own, "movie").map { it.id }.take(3))
        assertTrue("nothing without an addon", DiscoverCore.shelves(own, "movie").isEmpty())
        assertEquals("a year is no genre", 1, DiscoverCore.shelves(listOf(shelf("year", genres = listOf("2026"), required = true)), "movie").size)
        assertEquals(rows.size, rows.map { it.key }.toSet().size)
    }

    @Test fun everyGenreCanBeBrowsed() {
        val all = listOf(shelf("year", genres = listOf("2026"), required = true), shelf("top", genres = listOf("Western", "Drama", "Action", "1990s")))
        assertEquals(listOf("Western", "Action", "Drama"), DiscoverCore.genreChoices(all, "movie", liked = listOf("Western")).map { it.genre })
        assertTrue(DiscoverCore.genreChoices(all, "series").isEmpty())
    }

    @Test fun aShelfSurvivesTheWayToItsPage() {
        val s = shelf("top", genres = listOf("Action", "Drama")).copy(genre = "Drama")
        assertEquals(s, DiscoverCore.shelf(JSONObject(s.json().toString()))); assertNull(DiscoverCore.shelf(s.copy(genre = null).json()).genre)
    }

    @Test fun genresOfATitleComeFromOneCatalog() {
        val all = listOf(shelf("a", genres = listOf("Action")), shelf("b", genres = listOf("Action", "Crime")), shelf("c", "series", listOf("Action", "Crime", "Drama")))
        assertEquals(listOf("b" to "Action", "b" to "Crime"), DiscoverCore.genreShelves(all, "movie", listOf("Action", "Crime", "Drama")).map { it.id to it.genre })
        assertTrue(DiscoverCore.genreShelves(all, "movie", listOf("Western")).isEmpty())
    }

    @Test fun narrowsDown() {
        val list = listOf(m("a", 6.0), m("b", 8.5), m("c"), m("d", 7.0, year = 1999))
        assertEquals(listOf("b", "d"), DiscoverCore.refine(list, Filters(Sort.RATING, minRating = 7)).map { it.id })
        assertEquals(listOf("a", "c", "d"), DiscoverCore.refine(list, Filters(), without = setOf("b")).map { it.id })
        assertEquals(0, Filters().count); assertEquals(2, Filters(Sort.RATING, minRating = 7).count)
    }

    @Test fun heroesHaveAPicture() = assertEquals(listOf("b"), DiscoverCore.heroes(listOf(m("a"), m("b", bg = "https://x"), m("c", bg = "https://y")), setOf("c")).map { it.id })

    @Test fun theVeryNameComesFirst() =
        assertEquals(listOf("3", "1", "2", "0"), DiscoverCore.rank(listOf(m("0", name = "Planet Dune"), m("2", name = "Dune: Part Two"), m("1", name = "The Dune"), m("3", name = "Dune")), " dune").map { it.id })

    @Test fun similarSharesMostGenres() {
        val action = listOf(m("x", 5.0), m("me"), m("y", 9.0)); val crime = listOf(m("x", 5.0), m("z", 8.0))
        assertEquals(listOf("x", "y", "z"), DiscoverCore.similar("me", listOf("Action", "Crime"), listOf(action, crime)).map { it.id })
    }

    @Test fun aSurpriseIsGoodAndNew() {
        val list = listOf(m("bad", 4.0), m("have", 9.0), m("good", 7.5))
        repeat(10) { assertEquals("good", DiscoverCore.surprise(list, setOf("have"), Random(it))!!.id) }
        assertNotNull("all are there already", DiscoverCore.surprise(listOf(m("have")), setOf("have"), Random(1)))
        assertNull(DiscoverCore.surprise(emptyList(), emptySet(), Random(1)))
    }

    @Test fun ratingAndPictureSurviveTheWayThroughTheApi() {
        val o = JSONObject("""{"metas":[{"id":"tt1","type":"movie","name":"A","imdbRating":"8.1","background":"https://b","genre":["Drama"]},{"id":"tt2","type":"movie","name":"B","imdbRating":"","description":null}]}""")
        val list = StremioCore.parseMetas(o)
        assertEquals(8.1, list[0].rating!!, 0.0); assertEquals(listOf("Drama"), list[0].genres); assertNull(list[1].rating); assertNull(list[1].description)
        assertEquals(list, StremioCore.parseMetas(JSONObject(JSONObject().put("metas", JSONArray(list.map { it.json() })).toString())))
        assertEquals(list, DiscoverCore.watchLaterFromJson(DiscoverCore.watchLaterToJson(list)))
    }
}
