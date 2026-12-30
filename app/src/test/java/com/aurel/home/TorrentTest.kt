package com.aurel.home

import org.junit.Assert.*
import org.junit.Test

class TorrentTest {
    private val episode = TorrentFile("/media/Downloads/Shows/S01E01.mkv", 100, true, true)
    private val torrent = Torrent("builtin", "hash", "hash", "Show", 1.0, "uploading", 100, 0, 0, listOf(episode), true)

    @Test fun pausedQueuedAndCheckingDownloadsAreNotStalled() {
        for (s in listOf("paused", "waiting", "checking"))
            assertTrue(s, torrent.copy(state = s, files = listOf(episode.copy(done = false))).stallExempt)
        assertFalse(torrent.copy(state = "active", files = listOf(episode.copy(done = false))).stallExempt)
    }

    @Test fun keepUnfiledOrDeselectedPartsOfPacks() {
        val other = episode.copy(path = "other.mkv")
        val pack = torrent.copy(files = listOf(episode, other))
        val filed = setOf(episode.path)
        assertFalse(pack.safeToDelete(filed))
        assertFalse(pack.copy(files = listOf(episode, other.copy(selected = false))).safeToDelete(filed))
        assertTrue(pack.safeToDelete(filed + other.path))
    }

    @Test fun emptySelectionIsNotACompletedDownload() {
        assertFalse(torrent.copy(files = listOf(episode.copy(selected = false))).complete)
        assertTrue(torrent.complete)
    }

    @Test fun invalidAndTransientStatesDoNotCountAsReady() {
        for (s in listOf("error", "checking"))
            assertFalse(s, torrent.copy(state = s).complete)
    }
}
