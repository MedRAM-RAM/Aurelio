package com.aurel.home

/**
 * Who watches from this phone over the home network. A torrent at full speed takes the same Wi-Fi the video needs, so the
 * downloads step back while one is being sent. Pure Kotlin, unit tested; [Downloader] applies it.
 */
object StreamCore {
    /** What downloads and uploads may take meanwhile, in bytes a second. */
    const val DOWN = 300L * 1024
    const val UP = 32L * 1024
    /** A player with enough ahead asks for nothing for a while. */
    private const val QUIET_MS = 60_000L

    @Volatile private var sentAt: Long? = null

    private fun clock() = System.nanoTime() / 1_000_000

    fun sent(now: Long = clock()) { sentAt = now }

    fun watching(now: Long = clock()): Boolean = sentAt?.let { now - it < QUIET_MS } == true

    fun forget() { sentAt = null }

    /** Another device, or this phone handing the video on to a screen ([SCREEN]); what the phone plays itself needs no Wi-Fi. */
    fun counts(r: Request): Boolean = r.remote?.isLoopbackAddress == false || r.headers[SCREEN] != null

    const val SCREEN = "x-aurel-screen"

    /** [limit] is the user's own, 0 for none: a lower one stays. */
    fun cap(limit: Long, most: Long, back: Boolean): Long = if (!back) limit else if (limit <= 0) most else minOf(limit, most)
}
