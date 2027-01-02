package com.aurel.home

import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.random.Random

class SubtitleTimingCoreTest {
    /** 120 lines at uneven moments, as speech has them. */
    private fun srt(seed: Int, offset: Long = 0): String {
        val r = Random(seed); var at = 5_000L
        return (1..120).joinToString("\n") { i ->
            at += 1_000 + r.nextLong(9_000); val end = at + 800 + r.nextLong(2_500)
            "$i\n${time(at + offset)} --> ${time(end + offset)}\nline\n".also { at = end }
        }
    }

    private fun time(ms: Long) = "%02d:%02d:%02d,%03d".format(ms / 3_600_000, ms / 60_000 % 60, ms / 1000 % 60, ms % 1000)

    @Test fun aLateOneIsMovedOntoTheVideosOwn() {
        val kept = SubtitleTimingCore.keep(listOf(srt(1, 4_000), srt(2)), listOf(srt(1)), 3)
        // The one of another cut follows, unmoved: the user asked for that many.
        assertEquals(listOf(SubtitleTimingCore.Keep(0, -4_000), SubtitleTimingCore.Keep(1, 0)), kept)
    }

    @Test fun theSameFileIsKeptOnce() {
        assertEquals(1, SubtitleTimingCore.keep(listOf(srt(1), srt(1)), emptyList(), 3).size)
    }

    @Test fun filesThatCannotBeTimedKeepTheAddonsOrder() {
        val kept = SubtitleTimingCore.keep(listOf("[Script Info]", "[Script Info] b", "c"), emptyList(), 2)
        assertEquals(listOf(SubtitleTimingCore.Keep(0, 0), SubtitleTimingCore.Keep(1, 0)), kept)
    }
}
