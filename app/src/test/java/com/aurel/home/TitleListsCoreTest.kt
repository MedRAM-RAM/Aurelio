package com.aurel.home

import com.aurel.home.TitleListsCore.Hit
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TitleListsCoreTest {
    private fun m(id: String, name: String, year: Int?, minutes: Int? = null, vararg names: String) = Hit(id, "movie", name, year, names = names.toList(), minutes = minutes)
    private fun s(id: String, name: String, year: Int?) = Hit(id, "series", name, year)

    @Test fun readsEachList() {
        val radarr = TitleListsCore.radarr(JSONArray("""[{"ImdbId":"tt3461252","Title":"The Blue Elephant","OriginalTitle":"الفيل الأزرق","Year":2014,"Runtime":151,
            "Images":[{"CoverType":"Poster","Url":"https://image.tmdb.org/t/p/original/a.jpg"}],"AlternativeTitles":[{"Title":"El Feel El Azraq"}],"Translations":[]},{"ImdbId":null,"Title":"No number"}]"""))
        assertEquals(listOf(Hit("tt3461252", "movie", "The Blue Elephant", 2014, "https://image.tmdb.org/t/p/w342/a.jpg", listOf("الفيل الأزرق", "El Feel El Azraq"), 151)), radarr)
        assertEquals(listOf(s("tt6468322", "Money Heist", 2017)), TitleListsCore.sonarr(JSONArray("""[{"title":"Money Heist","imdbId":"tt6468322","firstAired":"2017-05-02"}]""")))
        assertEquals("La Casa de Papel", TitleListsCore.tvmaze(JSONArray("""[{"show":{"name":"La Casa de Papel","premiered":"2017-05-02","externals":{"imdb":"tt6468322"},"image":null}},{"show":{"name":"x","externals":{"imdb":null}}}]""")).single().name)
        val imdb = TitleListsCore.imdb(JSONObject("""{"d":[{"id":"tt0903747","l":"Breaking Bad","qid":"tvSeries","y":2008},{"id":"nm1","l":"Somebody"},{"id":"tt1","l":"A game","qid":"videoGame"}]}"""))
        assertEquals(listOf(s("tt0903747", "Breaking Bad", 2008)), imdb)
    }

    @Test fun aNameInAnyLanguageIsItsName() {
        val lists = listOf(listOf(m("tt3461252", "The Blue Elephant", 2014, 151, "الفيل الأزرق")))
        assertEquals("tt3461252", TitleListsCore.match(lists, listOf("الفيل الازرق"), 2014, "movie", null).exact?.id)
        assertNull(TitleListsCore.match(lists, listOf("الفيل الازرق"), 1990, "movie", null).exact)
    }

    @Test fun theLengthTellsMoviesOfOneNameApart() {
        val lists = listOf(listOf(m("tt1", "Suspiria", 2018, 152), m("tt2", "Suspiria", 1977, 99)))
        val hit = TitleListsCore.match(lists, listOf("Suspiria"), null, "movie", 98)
        assertEquals("tt2", hit.exact?.id); assertTrue(hit.certain)
        assertTrue(!TitleListsCore.match(lists, listOf("Suspiria"), null, "movie", 120).certain)
    }

    @Test fun listsThatAgreeKnowAnotherName() {
        val lists = listOf(listOf(s("tt9", "Demon Slayer: Kimetsu no Yaiba", 2019)), listOf(s("tt9", "Demon Slayer", 2019)), listOf(s("tt9", "Demon Slayer: Kimetsu no Yaiba", 2019)))
        assertEquals("tt9", TitleListsCore.match(lists, listOf("kimetsu no yaiba"), null, "series", null).exact?.id)
        // Two without a year are worth a question, one alone with another name nothing.
        val two = TitleListsCore.match(lists.take(2), listOf("kimetsu no yaiba"), null, "series", null)
        assertNull(two.exact); assertEquals("tt9", two.near?.id)
        assertNull(TitleListsCore.match(listOf(listOf(s("tt5", "Blue Lock", 2022))), listOf("الفيل الأزرق"), null, "series", null).near)
    }

    @Test fun namesInAFileName() {
        assertEquals(listOf("الفيل الأزرق The Blue Elephant", "الفيل الأزرق", "The Blue Elephant"), FoundCore.names("الفيل الأزرق The Blue Elephant"))
        assertEquals(listOf("La Casa de Papel AKA Money Heist", "La Casa de Papel", "Money Heist"), FoundCore.names("La Casa de Papel AKA Money Heist"))
        assertEquals(listOf("Heat"), FoundCore.names("Heat"))
        assertEquals("tt0113277", FoundCore.tag("Heat (1995) [imdbid-tt0113277]")); assertNull(FoundCore.tag("tt0113277 tt0113278")); assertNull(FoundCore.tag("Heat"))
    }

    @Test fun arabicFileNames() {
        fun says(name: String) = MediaNameCore.parse(name).let { "${it.title}|${it.season}|${it.episodes}|${it.year}" }
        assertEquals("الهيبة|2|[5]|null", says("مسلسل الهيبة الموسم الثاني الحلقة 5 مترجمة.mp4"))
        assertEquals("الهيبة|null|[12]|null", says("الهيبة الحلقة الثانية عشرة.mp4"))
        assertEquals("الهيبة|null|[21]|null", says("الهيبة - الحلقة الحادية والعشرون HD.mp4"))
        assertEquals("باب الحارة|8|[3]|null", says("باب_الحارة_الجزء_٨_الحلقة_٣.mkv"))
        assertEquals("باب الحارة|1|[30]|null", says("باب الحارة الموسم الأول الحلقة الثلاثون والأخيرة.mkv"))
        assertEquals("الفيل الأزرق|null|[]|2014", says("فيلم الفيل الأزرق 2014 مترجم كامل 1080p.mp4"))
        assertEquals("الفيل الأزرق 2|null|[]|2019", says("فيلم الفيل الأزرق الجزء الثاني 2019.mp4"))
        assertEquals("الموسم الجديد|null|[]|null", says("الموسم الجديد.mp4"))
        assertEquals("الحلقة المفقودة|null|[]|null", says("الحلقة المفقودة.mp4"))
    }
}
