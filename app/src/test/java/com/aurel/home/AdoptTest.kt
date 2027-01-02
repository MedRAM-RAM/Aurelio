package com.aurel.home

import android.content.SharedPreferences
import com.aurel.home.OrganizerCore.Identity
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.lang.reflect.Proxy

/** Moves real files: into the library from anywhere, into the tidy layout, and back. */
class AdoptTest {
    @get:Rule val tmp = TemporaryFolder()

    /** [T] without its constructor, which wants an Android context. */
    private inline fun <reified T> bare(vararg fields: Pair<String, Any?>): T {
        val unsafe = Class.forName("sun.misc.Unsafe").let { c -> c.getDeclaredField("theUnsafe").apply { isAccessible = true }.get(null) to c.getMethod("allocateInstance", Class::class.java) }
        val o = unsafe.second.invoke(unsafe.first, T::class.java) as T
        for ((k, v) in fields) T::class.java.getDeclaredField(k).apply { isAccessible = true }.set(o, v)
        return o
    }

    /** Settings as they come: every question is answered with its default. */
    private val prefs = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(SharedPreferences::class.java)) { _, m, args -> if (m.name.startsWith("get") && args?.size == 2) args[1] else if (m.name == "contains") false else null } as SharedPreferences
    private val lib by lazy { File(tmp.root, "phone/Aurelio") }
    private val dirs by lazy { MediaDirs(lib, File(lib, "D"), File(lib, "D/M"), File(lib, "D/S"), File(lib, "Movies"), File(lib, "Shows")) }
    private val organizer by lazy {
        val paths = bare<Paths>("root" to File(tmp.root, "app").apply { mkdirs() })
        Organizer(paths, bare<Config>("prefs" to prefs), Stremio(paths), { dirs })
    }
    private val library by lazy { Library({ dirs }) }
    private fun file(path: String, text: String = path) = File(tmp.root, "phone/$path").apply { parentFile!!.mkdirs(); writeText(text) }
    private fun tree(at: File = lib) = at.walkTopDown().filter { it.isFile && it.name != ".nomedia" }.map { it.relativeTo(at).path }.toSortedSet()
    private val keep get() = setOf(File(tmp.root, "phone"), File(tmp.root, "phone/Download"))
    private val heat = Identity("movie", "Heat", 1995, "tt0113277")

    @Test fun aFilmOutOfACrowdedFolderGetsItsOwnWithItsSubtitles() {
        val v = file("Download/Heat.1995.1080p.BluRay.mkv"); val s = file("Download/Heat.1995.1080p.BluRay.ar.srt"); val other = file("Download/Arrival.2016.mkv"); val otherSub = file("Download/Arrival.2016.srt")
        val r = organizer.adopt(listOf(v to heat), keep)
        assertTrue(r.left.toString(), r.left.isEmpty()); assertEquals(setOf(v.path), r.moved.keys)
        assertFalse(v.exists() || s.exists()); assertTrue(other.exists() && otherSub.exists())
        val item = library.items().single(); val at = File(r.moved.getValue(v.path))
        assertEquals("Heat", item.name); assertEquals("tt0113277", item.imdb); assertEquals(v.path.substringAfter("phone/"), at.readText())
        val sub = LibraryIndex.companions(at).single()
        assertEquals("Subtitles", sub.parentFile!!.name); assertTrue(sub.name, sub.name.endsWith(".srt")); assertEquals(1, LibraryIndex.subtitles(at).size)
    }

    @Test fun undoPutsEverythingBack() {
        val v = file("Films/Heat/Heat.1995.mkv"); file("Films/Heat/Heat.1995.srt"); val before = tree(File(tmp.root, "phone"))
        organizer.adopt(listOf(v to heat), keep)
        assertNotEquals(before, tree(File(tmp.root, "phone")))
        organizer.undo(organizer.stateJson().getJSONArray("runs").getJSONObject(0).getString("id"))
        assertEquals(before, tree(File(tmp.root, "phone"))); assertTrue(library.items().isEmpty())
    }

    @Test fun aNameThatSaysNothingIsFiledAsTheUserSaid() {
        val v = file("Download/episode.mkv")
        val r = organizer.adopt(listOf(v to Identity("series", "Dark", 2017, "tt5753856", 2, listOf(3))), keep)
        assertTrue(r.left.toString(), r.left.isEmpty())
        library.items().single().let { assertEquals("series", it.type); assertEquals(setOf("2:3"), it.videos.keys) }
    }

    @Test fun whatIsThereAlreadyIsNotWrittenOver() {
        val a = file("a/Heat.1995.mkv", "first"); val b = file("b/Heat.1995.mkv", "other")
        organizer.adopt(listOf(a to heat), keep); val r = organizer.adopt(listOf(b to heat), keep)
        assertEquals(setOf(b.path), r.left.keys); assertEquals("other", b.readText()); assertEquals("first", library.items().single().videos.values.single().readText())
    }

    @Test fun oneRunOfManyTitlesIsUndoneAtOnce() {
        val a = file("x/Heat.1995.mkv"); val b = file("x/Arrival.2016.mkv"); val run = organizer.newRun()
        organizer.adopt(listOf(a to heat), keep, run); organizer.adopt(listOf(b to Identity("movie", "Arrival", 2016, "tt2543164")), keep, run)
        assertEquals(1, organizer.stateJson().getJSONArray("runs").length())
        organizer.undo(run); assertTrue(a.exists() && b.exists())
    }

    @Test fun tidyingSortsSubtitlesAndPictures() {
        val f = "Aurelio/Movies/Heat (1995)"; val s = "Aurelio/Shows/Dark (2017)"
        file("$f/Heat (1995).mkv"); file("$f/Heat (1995).ara.srt"); file("$f/poster.jpg"); file("$s/Season 01/Dark S01E01.mkv"); file("$s/Season 01/Dark S01E01.eng.srt"); file("$s/folder.jpg")
        val before = tree()
        assertEquals(4, organizer.tidy(library.items()))
        assertEquals(sortedSetOf("Movies/Heat (1995)/Heat (1995).mkv", "Movies/Heat (1995)/Images/poster.jpg", "Movies/Heat (1995)/Subtitles/Heat (1995).ara.srt", "Shows/Dark (2017)/Images/folder.jpg",
            "Shows/Dark (2017)/Season 01/Dark S01E01.mkv", "Shows/Dark (2017)/Season 01/Subtitles/Dark S01E01.eng.srt"), tree())
        library.changed(); assertEquals(0, organizer.tidy(library.items()))
        for (i in library.items()) assertEquals(i.name, 1, LibraryIndex.subtitles(i.videos.values.first()).size)
        organizer.undo(organizer.stateJson().getJSONArray("runs").getJSONObject(0).getString("id"))
        assertEquals(before, tree())
    }
}
