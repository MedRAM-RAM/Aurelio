package com.aurel.home

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger

class SoonTest {
    private fun took(block: () -> Unit): Long { val t = System.nanoTime(); block(); return (System.nanoTime() - t) / 1_000_000 }

    @Test fun aQuickAnswerIsWaitedFor() {
        var got = ""
        Soon(2).wait("a", 5_000) { Thread.sleep(50); got = "here" }
        assertEquals("here", got)
    }

    /** A player asks four times to open one episode: a site that does not answer costs it one short wait, not four long ones. */
    @Test fun aSiteThatHangsCostsOneShortWait() {
        val soon = Soon(2); val open = CountDownLatch(1); val asked = AtomicInteger()
        val ms = took { repeat(4) { soon.wait("a", 300) { asked.incrementAndGet(); open.await() } } }
        open.countDown()
        assertEquals(1, asked.get())
        assertTrue("$ms ms", ms in 250..1_500)
    }

    @Test fun whatFailedIsLeftAloneUntilTheNetworkChanges() {
        val soon = Soon(1); val asked = AtomicInteger()
        repeat(3) { soon.wait("a", 2_000) { asked.incrementAndGet(); throw java.io.IOException("blocked") } }
        assertEquals(1, asked.get())
        soon.forget()
        soon.wait("a", 2_000) { asked.incrementAndGet() }
        assertEquals(2, asked.get())
    }

    @Test fun itIsAskedAgainAfterItsRest() {
        val soon = Soon(1, restMs = 0); val asked = AtomicInteger()
        repeat(2) { soon.wait("a", 2_000) { asked.incrementAndGet() } }
        assertEquals(2, asked.get())
    }
}
