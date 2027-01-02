package com.aurel.home

import org.json.JSONObject

/** The list of what happened, kept in the app: which entries stay and which are the same news again. Pure Kotlin, unit tested. */
object NoticeCore {
    /** What the user switches on and off. */
    enum class Group { DOWNLOADS, PROBLEMS, SEARCHES, CLEANUP, LIBRARY; val key get() = "notice_${name.lowercase()}" }
    enum class Kind(val group: Group) {
        DOWNLOADED(Group.DOWNLOADS), FILED(Group.DOWNLOADS), AHEAD(Group.DOWNLOADS), FAILED(Group.PROBLEMS), REVIEW(Group.PROBLEMS), SOUND(Group.PROBLEMS), SPACE(Group.PROBLEMS), ERROR(Group.PROBLEMS),
        NOFIT(Group.SEARCHES), CLEANED(Group.CLEANUP), FOUND(Group.LIBRARY), CONFIRM(Group.LIBRARY);
        val key get() = name.lowercase()

        companion object { fun of(key: String): Kind? = values().firstOrNull { it.key == key } }
    }

    const val KEEP = 100
    private const val SOON = SeriesCore.HOUR
    /** A title that finds nothing is searched every few minutes: once in a few days is enough to say. */
    private const val NOFIT_AGAIN = 3 * SeriesCore.DAY

    /** [items] (oldest first) with [entry] at the end; null when it was said a short while ago. */
    fun add(items: List<JSONObject>, entry: JSONObject): List<JSONObject>? {
        val key = entry.optString("key"); val at = entry.optLong("at")
        val wait = if (entry.optString("kind") in listOf(Kind.NOFIT.key, Kind.AHEAD.key)) NOFIT_AGAIN else SOON
        if (items.any { it.optString("key") == key && at - it.optLong("at") in 0 until wait }) return null
        return (items.filter { it.optString("key") != key } + entry).takeLast(KEEP)
    }

    fun unread(items: List<JSONObject>) = items.count { !it.optBoolean("read") }
}
