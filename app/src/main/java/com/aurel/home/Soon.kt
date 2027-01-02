package com.aurel.home

import java.util.concurrent.Future
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/**
 * What the internet adds to an answer that is complete without it: the skip times of an episode, a poster. A player waits
 * for that answer, so the asking goes on in the background and is waited for only briefly. The same thing is never asked
 * twice at a time, and what was asked is left alone for [restMs], also when it failed. Plain JVM code: unit tested.
 */
class Soon(threads: Int, private val restMs: Long = 10 * 60_000) {
    private class Ask(val at: Long, val answer: Future<*>)

    private val pool = ThreadPoolExecutor(threads, threads, 30, TimeUnit.SECONDS, LinkedBlockingQueue()) { r -> Thread(r, "soon").apply { isDaemon = true } }
        .apply { allowCoreThreadTimeOut(true) }
    private val asks = HashMap<String, Ask>()

    private fun now() = System.nanoTime() / 1_000_000

    @Synchronized private fun asked(key: String, work: () -> Unit): Ask {
        val now = now()
        asks[key]?.takeIf { !it.answer.isDone || now - it.at < restMs }?.let { return it }
        if (asks.size > 2_000) asks.values.removeIf { it.answer.isDone }
        return Ask(now, pool.submit { runCatching(work) }).also { asks[key] = it }
    }

    fun start(key: String, work: () -> Unit) { asked(key, work) }

    /** [start], and waits until [work] is done or [ms] have passed since it was first asked for, not since this call. */
    fun wait(key: String, ms: Long, work: () -> Unit) {
        val a = asked(key, work)
        runCatching { a.answer.get(maxOf(0, a.at + ms - now()), TimeUnit.MILLISECONDS) }
    }

    /** The network changed: what failed may be asked again. */
    @Synchronized fun forget() { asks.values.removeIf { it.answer.isDone } }
}
