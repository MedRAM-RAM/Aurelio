package com.aurel.home

/**
 * Which ports the two servers try. Aurel Server uses the same first ports (8097 and 7070), so where it is installed
 * YtsTor starts one further on, and neither depends on which app was opened first. Plain java: unit tested.
 */
object PortsCore {
    private const val TRIES = 10

    /** The ports to try, best first. [last] is the one used before, so that addresses already given out go on working. */
    fun order(first: Int, last: Int, shared: Boolean): List<Int> {
        val all = (first until first + TRIES).toList()
        val own = if (shared) all.drop(1) + first else all
        return if (last in all && !(shared && last == first)) (listOf(last) + own).distinct() else own
    }

    /** Starts something on the first port that is free; null when none was. */
    fun <T> open(ports: List<Int>, start: (Int) -> T): Pair<Int, T>? {
        for (p in ports) try { return p to start(p) } catch (_: java.io.IOException) {}
        return null
    }
}
