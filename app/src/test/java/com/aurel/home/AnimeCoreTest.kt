package com.aurel.home

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AnimeCoreTest {
    @Test fun animeIsJapaneseAnimation() {
        assertTrue(AnimeCore.isAnime(listOf("Animation", "Action"), "Japan"))
        assertTrue(AnimeCore.isAnime(listOf("Animation"), "Japan, United States"))
        assertTrue(AnimeCore.isAnime(listOf("Anime"), null))
        assertFalse(AnimeCore.isAnime(listOf("Animation"), "United States"))
        assertFalse(AnimeCore.isAnime(listOf("Drama"), "Japan"))
    }

    @Test fun anAnimeListBecomesOneTitlePerShow() {
        val metas = StremioCore.parseMetas(JSONObject("""{"metas":[
            {"id":"kitsu:7442","type":"series","name":"Shingeki no Kyojin","imdb_id":"tt2560140"},
            {"id":"kitsu:8671","type":"series","name":"Shingeki no Kyojin Season 2","imdb_id":"tt2560140"},
            {"id":"kitsu:1","type":"series","name":"Ao no Hako 2nd Season","imdb_id":"tt27995114"},
            {"id":"kitsu:2","type":"movie","name":"Kimi no Na wa.","imdb_id":"tt5311514"},
            {"id":"kitsu:3","type":"series","name":"A promotional video"}]}"""))
        val titles = AnimeCore.titles(metas)
        assertEquals(listOf("tt2560140", "tt27995114", "tt5311514"), titles.map { it.id })
        assertEquals(listOf("Shingeki no Kyojin", "Ao no Hako", "Kimi no Na wa."), titles.map { it.name })
    }

    @Test fun numbersFromTheFirstEpisodeGoBackIntoTheirSeason() {
        val episodes = (1..25).map { 1 to it } + (1..12).map { 2 to it } + (0 to 1)
        val second = AnimeCore.span(episodes, 2)!!
        assertEquals(AnimeCore.Span(25, 12), second)
        assertEquals(1, AnimeCore.local(26, second))
        assertEquals(5, AnimeCore.local(5, second))
        assertNull(AnimeCore.local(50, second))
        assertTrue(AnimeCore.absolute((26..37).toList(), second))
        assertFalse(AnimeCore.absolute((1..12).toList(), second))
        assertNull(AnimeCore.span(episodes, 3))
        assertFalse(AnimeCore.absolute((1..30).toList(), AnimeCore.span(episodes, 1)!!))
    }

    @Test fun aSeasonsTorrentThatCountsFromTheFirstEpisodeIsRead() {
        // Season 2 follows 12 episodes and has 25: the numbers 13..25 could be either, the torrent as a whole says which.
        val files = (13..37).map { Triple(it, "Show Batch/[SubsPlease] Show - $it (1080p).mkv", 100L) }
        val span = AnimeCore.Span(12, 25, absolute = true)
        val found = SeriesCore.episodesIn(files, 2, span)
        assertEquals((1..25).map { "2:$it" }.toSet(), found.keys)
        assertEquals(13, found["2:1"])
        // Without the season's place the numbers are taken as they stand.
        assertTrue("2:37" in SeriesCore.episodesIn(files, 2).keys)
    }

    @Test fun aFileNumberedFromTheFirstEpisodeIsFiledAsTheEpisodeAskedFor() {
        val file = MediaNameCore.parse("[SubsPlease] One Piece - 1085 (1080p) [A6EE367D].mkv")
        val request = OrganizerCore.Identity("series", "One Piece", 1999, "tt0388629", 21, listOf(194), AnimeCore.Span(891, 197), single = true)
        val one = OrganizerCore.identify(OrganizerCore.Candidate("x.mkv", 1, request = request), file)!!
        assertEquals(21 to listOf(194), one.season to one.episodes)
        // One of a season's files: the number is moved by the episodes before the season.
        val pack = request.copy(episodes = emptyList(), single = false)
        val filed = OrganizerCore.identify(OrganizerCore.Candidate("x.mkv", 1, request = pack), file)!!
        assertEquals(21 to listOf(194), filed.season to filed.episodes)
        // A number of another season waits for the user.
        val other = OrganizerCore.identify(OrganizerCore.Candidate("x.mkv", 1, request = pack), MediaNameCore.parse("[SubsPlease] One Piece - 500 (1080p).mkv"))!!
        assertNull(other.season)
    }

    @Test fun teamsSeenInSearchesAreRememberedOnce() {
        val seen = AnimeCore.remember(listOf("Kaleido"), listOf("SubsPlease", "kaleido", "Okay-Subs", "Okay Subs", "a"))
        assertEquals(listOf("Okay-Subs", "Kaleido"), seen)
    }

    @Test fun animeHasItsOwnReadyMadeChoices() {
        val c = PickCore.preset(PickCore.Preset.BALANCED, movie = false, anime = true)
        assertEquals(AnimeCore.DEFAULT_GROUPS, c.groups)
        assertEquals(PickCore.Preset.BALANCED, PickCore.presetOf(c, movie = false, anime = true))
        val best = StremioCore.rank(PickCore.examples(movie = false, anime = true), SeriesCore.Rules(c).prefs).first()
        assertTrue("SubsPlease" in best.title)
    }
}
