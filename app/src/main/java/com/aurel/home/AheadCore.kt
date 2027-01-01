package com.aurel.home

/**
 * A show that comes a few episodes at a time, for a phone with little room or a slow connection: when a whole season is
 * too much ([tooLarge]), only the next ones ([next]) are downloaded, as many as [window] says, and another follows each
 * one that was watched. Pure Kotlin, unit tested.
 */
object AheadCore {
    /** Why a season does not come whole. [SPACE]: too much of the free space. [TIME]: more than a day. [SIZE]: large, and the speed is not known yet. */
    enum class Why { SPACE, TIME, SIZE, NOFIT, ASKED;
        val key get() = name.lowercase()
        companion object { fun of(key: String) = entries.firstOrNull { it.key == key } ?: ASKED }
    }

    private const val GB = 1L shl 30
    private const val DAY_S = 86_400L
    /** Without a measured speed, more than this is asked about or split. */
    const val UNKNOWN_SPEED_MAX = 10 * GB
    /** Left free on the phone whatever is downloaded; the guard pauses downloads below half of it. */
    const val RESERVE = 2 * GB
    const val MAX = 5
    /** What an episode is taken for while nothing says its size. */
    const val TYPICAL = GB

    /** Why [bytes] are too much to fetch without asking; null when they are not. [speed] in bytes a second, 0: not known yet. */
    fun tooLarge(bytes: Long, free: Long, speed: Long): Why? = when {
        bytes <= 0 -> null
        bytes > free / 3 -> Why.SPACE
        speed > 0 -> if (bytes / speed > DAY_S) Why.TIME else null
        else -> if (bytes > UNKNOWN_SPEED_MAX) Why.SIZE else null
    }

    /**
     * How many unwatched episodes are kept ready. The longer one takes to come, the more there must be, so that there is
     * always one to watch; together they take half of the room at most. [held]: what the ready ones take now.
     */
    fun window(size: Long, free: Long, held: Long, speed: Long): Int {
        val one = if (size > 0) size else TYPICAL
        val wish = if (speed <= 0) 3 else when (one / speed) {
            in 0 until 3_600 -> 2
            in 3_600 until 4 * 3_600 -> 3
            in 4 * 3_600 until 12 * 3_600 -> 4
            else -> MAX
        }
        return minOf(wish.toLong(), (free + held - RESERVE) / 2 / one).toInt().coerceAtLeast(1)
    }

    /** The first [window] of [episodes] (in order) that are not [done]. */
    fun next(episodes: List<String>, done: Set<String>, window: Int): List<String> = episodes.filter { it !in done }.take(window)

    /** The usual speed: an average that new samples move slowly. */
    data class Speed(val average: Double = 0.0, val samples: Int = 0) {
        /** 0 until it was measured for two minutes: a download starts slowly. */
        val known: Long get() = if (samples >= 12) average.toLong() else 0L
        fun plus(sample: Long): Speed {
            val n = (samples + 1).coerceAtMost(SPAN)
            return Speed(average + (sample - average) / n, n)
        }
        fun text() = "${average.toLong()}:$samples"

        companion object {
            /** At a sample every ten seconds, the last two hours or so of downloading. */
            private const val SPAN = 720
            fun of(s: String) = s.split(':').let { Speed(it[0].toDoubleOrNull() ?: 0.0, it.getOrNull(1)?.toIntOrNull() ?: 0) }
        }
    }

    /** Where a player says it stopped: "watched" from nine tenths on. [end]: it says that it played to the end. */
    fun finished(position: Long, duration: Long, end: Boolean): Boolean = end || duration > 0 && position >= duration * 9 / 10
}
