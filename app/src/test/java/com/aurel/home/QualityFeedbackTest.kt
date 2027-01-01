package com.aurel.home

import org.junit.Assert.*
import org.junit.Test

class QualityFeedbackTest {
    private val gb = 1L shl 30

    @Test fun suggestsFromScreenAndSpace() {
        QualityCore.suggest(1080, 100 * gb).let { assertEquals(1080, it.resolution); assertEquals(8, it.maxGb) }
        QualityCore.suggest(720, 8 * gb).let { assertEquals(720, it.resolution); assertEquals(2, it.maxGb) }
        QualityCore.suggest(1440, 500 * gb).let { assertEquals(1080, it.resolution); assertEquals(0, it.maxGb) }
        assertEquals(2160, QualityCore.suggest(2160, 50 * gb).resolution)
        assertEquals(480, QualityCore.suggest(480, 50 * gb).resolution)
        assertTrue(QualityCore.suggest(1080, 30 * gb).maxGb == 4)
        assertEquals(listOf(1, 1, 2, 0), listOf(8, 30, 100, 500).map { QualityCore.suggest(1080, it * gb).episodeGb })
    }

    @Test fun feedbackReportIsWhatTheDashboardTakes() {
        val id = "6f1c2f0e-1111-4222-8333-944445555666"
        val report = FeedbackCore.feedback(id, true, "  The library is empty after a scan  ", "1.1.41", 132,
            FeedbackCore.Device("Google", "Pixel 8", "14", 34, "arm64-v8a", "ar"))
        assertEquals("aurelio", report.getString("app"))
        assertEquals("bug", report.getString("type"))
        assertEquals("The library is empty after a scan", report.getString("body"))
        assertEquals("34", report.getJSONObject("device").getString("sdk"))
        assertFalse(FeedbackCore.valid("short"))
        assertFalse(FeedbackCore.valid("x".repeat(FeedbackCore.MAX + 1)))
    }

    @Test fun feedbackCountsAsSentOnlyWithItsOwnId() {
        assertEquals(FeedbackCore.Sent.OK, FeedbackCore.answer("a", 201, """{"ok":true,"id":"a"}"""))
        assertEquals(FeedbackCore.Sent.FAILED, FeedbackCore.answer("a", 200, """{"ok":true,"id":"b"}"""))
        assertEquals(FeedbackCore.Sent.FAILED, FeedbackCore.answer("a", 200, "<html>"))
        assertEquals(FeedbackCore.Sent.LIMIT, FeedbackCore.answer("a", 429, ""))
    }

    @Test fun usageReportCarriesNoTitlesOrKeys() {
        val phone = FeedbackCore.Phone(132, "1.1.41", 34, "14", "2026-12-01", "arm64-v8a", 8, "google", "Google", "Pixel 8",
            8000, 128, 60, "1080x2400", 420, false, "ar", "midnight")
        val report = FeedbackCore.usage("id", phone, listOf("server", "addon"))
        assertEquals("aurelio", report.getString("app"))
        assertEquals("Google Pixel 8", report.getString("model"))
        assertEquals(2, report.getJSONArray("feat").length())
        val allowed = "app id vc vn sdk rel patch abi cores model brand code ram disk dfree scr dpi tv lang theme feat".split(' ').toSet()
        assertEquals(allowed, report.keys().asSequence().toSet())
    }
}
