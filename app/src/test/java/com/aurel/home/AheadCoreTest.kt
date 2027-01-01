package com.aurel.home

import com.aurel.home.AheadCore.Why
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AheadCoreTest {
    private val gb = 1L shl 30
    private val mb = 1L shl 20

    @Test fun aSeasonIsTooLargeForTheRoomOrTheSpeed() {
        assertEquals(Why.SPACE, AheadCore.tooLarge(16 * gb, 40 * gb, 10 * mb))
        assertNull(AheadCore.tooLarge(16 * gb, 60 * gb, 10 * mb))
        assertEquals("27 hours at 170 KB/s", Why.TIME, AheadCore.tooLarge(16 * gb, 60 * gb, 170 * 1024))
        assertNull("nothing says its size", AheadCore.tooLarge(0, gb, mb))
    }

    @Test fun withoutAMeasuredSpeedALargeSeasonIsNotTakenSilently() {
        assertEquals(Why.SIZE, AheadCore.tooLarge(16 * gb, 200 * gb, 0))
        assertNull(AheadCore.tooLarge(6 * gb, 200 * gb, 0))
    }

    @Test fun aSlowerConnectionKeepsMoreReady() {
        assertEquals(2, AheadCore.window(gb, 100 * gb, 0, 5 * mb))
        assertEquals(3, AheadCore.window(gb, 100 * gb, 0, 200 * 1024))
        assertEquals(4, AheadCore.window(gb, 100 * gb, 0, 50 * 1024))
        assertEquals(5, AheadCore.window(gb, 100 * gb, 0, 10 * 1024))
        assertEquals("not measured yet", 3, AheadCore.window(gb, 100 * gb, 0, 0))
    }

    @Test fun littleRoomKeepsFewerReadyButAlwaysOne() {
        assertEquals(2, AheadCore.window(2 * gb, 10 * gb, 0, 0))
        assertEquals(1, AheadCore.window(4 * gb, 5 * gb, 0, 0))
        assertEquals(1, AheadCore.window(4 * gb, 0, 0, 0))
        assertEquals("what is ready already does not count against it", 2, AheadCore.window(2 * gb, 6 * gb, 4 * gb, 0))
    }

    @Test fun anotherComesForEachOneWatched() {
        val all = (1..6).map { "1:$it" }
        assertEquals(listOf("1:1", "1:2", "1:3"), AheadCore.next(all, emptySet(), 3))
        assertEquals(listOf("1:2", "1:3", "1:4"), AheadCore.next(all, setOf("1:1"), 3))
        assertEquals("one skipped stays wanted", listOf("1:1", "1:3", "1:4"), AheadCore.next(all, setOf("1:2"), 3))
        assertEquals(listOf("1:6"), AheadCore.next(all, (1..5).map { "1:$it" }.toSet(), 3))
    }

    @Test fun theSpeedIsKnownAfterTwoMinutes() {
        var s = AheadCore.Speed()
        repeat(11) { s = s.plus(100) }
        assertEquals(0L, s.known)
        s = s.plus(100)
        assertEquals(100L, s.known)
        assertEquals(s, AheadCore.Speed.of(s.text()))
        assertEquals(AheadCore.Speed(), AheadCore.Speed.of(""))
    }

    @Test fun whatAPlayerAnswers() {
        assertTrue(AheadCore.finished(92, 100, false)); assertTrue(AheadCore.finished(0, 0, true))
        assertFalse(AheadCore.finished(50, 100, false)); assertFalse(AheadCore.finished(50, 0, false))
    }
}
