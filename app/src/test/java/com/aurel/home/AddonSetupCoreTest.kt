package com.aurel.home

import org.junit.Assert.*
import org.junit.Test
import java.io.File

class AddonSetupCoreTest {
    @Test fun readsAListOfEachShape() {
        val own = RepoCore.parse("""{"name":"Mine","addons":[{"url":"https://a.example.com/manifest.json","name":"A"},{"url":"ftp://no"}]}""")!!
        assertEquals("Mine", own.name)
        assertEquals(listOf("https://a.example.com"), own.addons.map { it.url })
        // Stremio's collection, bare and as its API answers it.
        val entry = """{"transportUrl":"https://b.example.com/conf/manifest.json","manifest":{"name":"B","description":"d"}}"""
        for (text in listOf("[$entry]", """{"result":{"addons":[$entry]}}""", """{"addons":[$entry,$entry]}""")) {
            val found = RepoCore.parse(text)!!.addons.single()
            assertEquals("https://b.example.com/conf", found.url); assertEquals("B", found.name); assertEquals("d", found.about)
        }
        assertNull(RepoCore.parse("""{"scrapers":[]}"""))
        assertNull(RepoCore.parse("<html>"))
    }

    @Test fun knowsAListByItsLink() {
        assertTrue(RepoCore.isList(RepoCore.OWN))
        assertFalse(RepoCore.isList("https://a.example.com/manifest.json"))
        assertFalse(RepoCore.isList("https://a.example.com/conf"))
        assertEquals("https://raw.githubusercontent.com/o/r/main/list.json", RepoCore.raw("https://github.com/o/r/blob/main/list.json"))
    }

    @Test fun aSetupCodeCarriesEverythingAndNothingElse() {
        val code = SetupCode.make(listOf(BackupCore.Addon("https://torrentio.strem.fun/realdebrid=KEY", false)),
            mapOf("skip_segments" to false, "subtitle_sources" to true, "subtitle_langs" to "ara", "language" to "ar", "folder.movies" to "/x"),
            mapOf("subdl_key" to "s3cret", "oscom_pass" to "pa ss", "trakt_access" to "not an addon's", "wyzie_key" to ""))
        assertTrue(SetupCode.isCode(code))
        // A messenger that breaks the line does no harm.
        val read = SetupCode.read(code.chunked(40).joinToString("\n"))
        assertEquals("https://torrentio.strem.fun/realdebrid=KEY", read.addons.single().url)
        assertFalse(read.addons.single().enabled)
        assertEquals(mapOf("skip_segments" to false, "subtitle_sources" to true, "subtitle_langs" to "ara"), read.prefs)
        assertEquals(mapOf("subdl_key" to "s3cret", "oscom_pass" to "pa ss"), read.secrets)
    }

    @Test(expected = Told::class) fun refusesABrokenCode() { SetupCode.read(SetupCode.PREFIX + "abc") }
}
