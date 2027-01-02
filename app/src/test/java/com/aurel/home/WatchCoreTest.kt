package com.aurel.home

import org.junit.Assert.*
import org.junit.Test

class WatchCoreTest {
    private var now = 1_000_000L
    private val core = WatchCore { now }
    private val size = 1000L shl 20
    private val mb = 1 shl 20

    @Test fun lookingAtTheIndexIsNotWatching() {
        assertNull(core.Run("a", size, 0, 90).sent(2 * mb))
        assertNull(core.Run("a", size, size - 5 * mb, 90).sent(5 * mb))
    }

    @Test fun stepsComeNowAndThenAndTheEndOnce() {
        val run = core.Run("a", size, 0, 90)
        val steps = ArrayList<WatchCore.Step>()
        repeat(1000) { run.sent(mb)?.let(steps::add); now += 1000 }
        assertTrue(steps.size in 20..40)
        assertEquals(1, steps.count { it.done })
        assertTrue(steps.first { it.done }.share in 0.89..0.95)
    }

    @Test fun aFileCopiedOffInAMinuteWasNotWatched() {
        val run = core.Run("a", size, 0, 90)
        repeat(1000) { now += 50; run.sent(mb)?.let { s -> assertFalse(s.done) } }
    }

    @Test fun piecesInARowCountTogether() {
        var step: WatchCore.Step? = null
        for (i in 0 until 30) { now += 2000; core.Run("a", size, 500L * mb + i * mb, 90).sent(mb)?.let { step = it } }
        assertNotNull(step)
    }
}
