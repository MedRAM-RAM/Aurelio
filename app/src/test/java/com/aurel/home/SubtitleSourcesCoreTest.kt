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
