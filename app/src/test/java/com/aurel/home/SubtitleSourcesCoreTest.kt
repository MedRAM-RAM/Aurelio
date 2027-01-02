package com.aurel.home

import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SubtitleSourcesCoreTest {
    @Test fun onlyFilesTheServiceItselfServes() {
        val found = SubtitleSourcesCore.subdl(JSONObject("""{"subtitles":[{"language":"AR","url":"/subtitle/12-34.zip?api_key=x"},{"language":"AR","url":"https://evil.example/a.zip"}]}"""))
        assertEquals(listOf(SubtitleSourcesCore.Found("SubDL", "ara", "https://dl.subdl.com/subtitle/12-34.zip")), found)
    }

    @Test fun machineTranslationsAreLeftOut() {
        val found = SubtitleSourcesCore.oscom(JSONObject("""{"data":[{"attributes":{"language":"ar","ai_translated":true,"files":[{"file_id":4}]}},{"attributes":{"language":"ar","files":[{"file_id":5}]}}]}"""))
        assertEquals(listOf("5"), found.map { it.url })
    }

    /** What tells two subtitles apart reaches the player; an empty field or a zero is not sent. */
    @Test fun whatAServiceSaysAboutASubtitleIsKept() {
        val oscom = SubtitleSourcesCore.oscom(JSONObject("""{"data":[{"attributes":{"language":"ar","release":"Film.2026.1080p.WEB","download_count":42,"ratings":8.25,"fps":23.976,"uploader":{"name":"salma"},"moviehash_match":true,"files":[{"file_id":5}]}}]}""")).single()
        assertEquals("Film.2026.1080p.WEB", oscom.name)
        assertEquals(mapOf("downloads" to 42L, "rating" to 8.3, "fps" to 23.976, "author" to "salma", "exact" to true), oscom.facts)
        val subsource = SubtitleSourcesCore.subsource(JSONObject("""{"data":[{"subtitleId":7,"releaseInfo":["Film.BluRay"],"downloads":0,"rating":{"good":3,"total":4},"framerate":"25"}]}"""), "ara").single()
        assertEquals(mapOf("rating" to 7.5, "fps" to 25.0), subsource.facts)
        val subdl = SubtitleSourcesCore.subdl(JSONObject("""{"subtitles":[{"language":"AR","url":"/subtitle/12-34.zip","release_name":"Film.WEB","author":""}]}""")).single()
        assertEquals("Film.WEB", subdl.name)
        assertEquals(emptyMap<String, Any>(), subdl.facts)
    }

    @Test fun theTokenGoesOnlyToTheServiceItself() {
        assertEquals("vip-api.opensubtitles.com", SubtitleSourcesCore.oscomHost("vip-api.opensubtitles.com"))
        assertEquals("api.opensubtitles.com", SubtitleSourcesCore.oscomHost("api.opensubtitles.com.evil.example"))
        assertEquals("api.opensubtitles.com", SubtitleSourcesCore.oscomHost(""))
    }

    @Test fun theEpisodeIsPickedFromAPack() {
        val bytes = ByteArrayOutputStream().also { out ->
            ZipOutputStream(out).use { zip -> for (n in 2..3) { zip.putNextEntry(ZipEntry("Show.S01E0$n.srt")); zip.write("e$n".toByteArray()) } }
        }.toByteArray()
        assertEquals("e3", String(SubtitleSourcesCore.unpack(bytes, 1, 3)!!))
        assertNull(SubtitleSourcesCore.unpack(bytes, 1, 4))
        assertEquals("plain", String(SubtitleSourcesCore.unpack("plain".toByteArray(), 1, 4)!!))
    }
}
