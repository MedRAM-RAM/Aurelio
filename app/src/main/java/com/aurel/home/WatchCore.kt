package com.aurel.home

/**
 * How far somebody is into a video, told from the bytes a player asks for: the one sign every player gives. Players also
 * read the start and the end of a file for its index, so a place counts only once enough was read on from it. Pure
 * Kotlin, unit tested.
 */
class WatchCore(private val clock: () -> Long = System::currentTimeMillis) {
    private class Now(val size: Long) { var since = 0L; var at = 0L; var read = 0L; var told = 0L; var done = false; var heard = 0L }
    private val now = HashMap<String, Now>()

    /** [share] of the video is behind; [done] is said once, when it counts as watched. */
    class Step(val share: Double, val done: Boolean)

    /** One connection of a player: bytes in a row from [start]. */
    inner class Run(private val key: String, private val size: Long, start: Long, private val percent: Int) {
        private var at = start
        private var read = synchronized(this@WatchCore) {
            // Players ask for a video in pieces: one that goes on where the last ended goes on with its count.
            now[key]?.let { if (it.size == size && kotlin.math.abs(start - it.at) <= NEAR) it.read else 0L } ?: 0L
        }

        /** [n] more bytes went out; a step now and then, null otherwise. */
        fun sent(n: Int): Step? = synchronized(this@WatchCore) {
            val time = clock()
            val w = now[key]?.takeIf { it.size == size && time - it.heard < GONE_MS } ?: Now(size).also {
                if (now.size > 50) now.values.removeAll { o -> time - o.heard > GONE_MS }
                it.since = time; now[key] = it
            }
            at += n; read += n; w.heard = time
            w.at = at; w.read = read
            if (read < minOf(ENOUGH, size / 20)) return null
            val share = (at.toDouble() / size).coerceIn(0.0, 1.0)
            // A file copied off in a minute was not watched.
            val done = !w.done && share * 100 >= percent && time - w.since >= LEAST_MS
            if (done) w.done = true
            if (!done && (w.done || time - w.told < EVERY_MS)) return null
            w.told = time
            Step(share, done)
        }
    }

    companion object {
        private const val ENOUGH = 20L shl 20
        private const val NEAR = 16L shl 20
        private const val EVERY_MS = 30_000L
        private const val LEAST_MS = 4 * 60_000L
        private const val GONE_MS = 60 * 60_000L
    }
}
