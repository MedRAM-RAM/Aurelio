package com.aurel.home

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NoticeCoreTest {
    private fun entry(key: String, at: Long, kind: NoticeCore.Kind = NoticeCore.Kind.ERROR) = JSONObject().put("key", key).put("at", at).put("kind", kind.key)

    @Test fun theSameNewsIsNotSaidTwiceInARow() {
        val one = NoticeCore.add(emptyList(), entry("a", 1000))!!
        assertNull(NoticeCore.add(one, entry("a", 1000 + 60_000)))
        val later = NoticeCore.add(one, entry("a", 1000 + 2 * SeriesCore.HOUR))!!
        assertEquals("the old one makes way", 1, later.size)
        val miss = NoticeCore.add(emptyList(), entry("n", 0, NoticeCore.Kind.NOFIT))!!
        assertNull(NoticeCore.add(miss, entry("n", 2 * SeriesCore.DAY, NoticeCore.Kind.NOFIT)))
        assertEquals(1, NoticeCore.add(miss, entry("n", 4 * SeriesCore.DAY, NoticeCore.Kind.NOFIT))!!.size)
    }

    @Test fun onlyTheLastOnesStay() {
        var all = emptyList<JSONObject>()
        for (i in 1..NoticeCore.KEEP + 5) all = NoticeCore.add(all, entry("k$i", i.toLong()))!!
        assertEquals(NoticeCore.KEEP, all.size)
        assertEquals("k6", all.first().getString("key"))
        assertEquals(NoticeCore.KEEP, NoticeCore.unread(all))
    }
}
