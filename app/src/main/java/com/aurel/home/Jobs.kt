package com.aurel.home

/** What the server itself has to say (start-up troubles), shown under the logs on the overview. */
object Jobs {
    val log = LogRing(400)

    fun line(s: String) = log.add(s)
}

/** The last [max] lines, safe from any thread. */
class LogRing(private val capacity: Int) {
    private val lines = ArrayDeque<String>(capacity)

    @Synchronized
    fun add(line: String) {
        if (lines.size == capacity) lines.removeFirst()
        lines.addLast(line)
    }

    @Synchronized
    fun tail(n: Int): List<String> = lines.takeLast(n)
}
