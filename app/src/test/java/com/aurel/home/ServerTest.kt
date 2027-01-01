package com.aurel.home

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.net.InetAddress

class ServerTest {
    @get:Rule val tmp = TemporaryFolder()

    private val accounts by lazy { ServerAccounts(JsonFile.of(File(tmp.root, "server.json"))) }
    private val movie = Catalog.id("movie:tt1000001")

    private class Shelf(val list: List<LibraryIndex.Item>, val infos: Map<String, TitleInfo>, val read: Boolean) : ServerDeck {
        var probed = 0
        var deleted = 0
        var listed = 0
        override val name = "Phone"
        override val version = "1"
        override fun items() = list.also { listed++ }
        override fun info(item: LibraryIndex.Item) = infos[item.id]
        override fun probe(file: File): Probe { probed++; return Probe(3_600_000, listOf(Track(0, "Video", "h264"))) }
        override fun known(file: File) = if (read) probe(file) else null
        override fun picture(item: LibraryIndex.Item, type: String): File? = null
        override fun delete(item: LibraryIndex.Item) { deleted++ }
    }

    private fun file(path: String, bytes: ByteArray = ByteArray(100)) = File(tmp.root, path).apply { parentFile!!.mkdirs(); writeBytes(bytes) }
    private fun film() = file("Movies/Film (2020) [imdbid-tt1000001]/Film (2020).mkv")

    private fun shelf(infos: Map<String, TitleInfo> = emptyMap(), read: Boolean = true) = Shelf(LibraryIndex.scan(tmp.root), infos, read)
    private val server by lazy { film(); LinkServer(shelf(), accounts, null) }

    private fun LinkServer.ask(path: String, method: String = "GET", body: String = "", from: String = "192.168.1.5") =
        handle(Request(method, path, emptyMap(), emptyMap(), body.byteInputStream(), body.length.toLong(), InetAddress.getByName(from)))

    private fun json(r: Response) = JSONObject(String(r.body))
    private fun link(p: ServerAccounts.Person = accounts.ensureOwner("Owner")) = "/yts/k/${p.key}/v1"
    private fun LinkServer.node(p: ServerAccounts.Person, id: String = movie) =
        json(ask("${link(p)}/library")).objects("nodes").first { it.getString("id") == id }

    /** Every ten seconds of a film the player says where it is: the library must not be read for that. */
    @Test fun aFilmThatPlaysDoesNotReadTheLibraryAgain() {
        film()
        val deck = shelf()
        val server = LinkServer(deck, accounts, null)
        val me = link()
        server.ask("$me/library")
        val before = deck.listed
        repeat(3) { assertEquals(204, server.ask("$me/state/$movie", "POST", """{"position":10}""").status) }
        assertEquals(200, server.ask("$me/file/$movie").status)
        assertEquals(200, server.ask("$me/node/$movie").status)
        assertEquals(200, server.ask("$me/me").status)
        assertEquals(before, deck.listed)
        // What it does not know may be new.
        assertEquals(404, server.ask("$me/file/${"9".repeat(32)}").status)
        assertEquals(before + 1, deck.listed)
    }

    @Test fun aLongShowIsListedQuickly() {
        val dir = "Shows/Long [imdbid-tt1000002]/Season 01"
        for (e in 1..600) { file("$dir/Long S01E%03d.mkv".format(e), ByteArray(1)); if (e % 2 == 0) file("$dir/Long S01E%03d.ar.srt".format(e), ByteArray(1)) }
        val server = LinkServer(shelf(), accounts, null)
        val me = link()
        val at = System.nanoTime()
        val nodes = json(server.ask("$me/library")).objects("nodes").filter { it.getString("kind") == "episode" }
        val ms = (System.nanoTime() - at) / 1_000_000
        println("LIBRARY_MS $ms")
        assertEquals(600, nodes.size)
        assertEquals(300, nodes.count { it.getJSONObject("media").getJSONArray("subs").length() == 1 })
        assertTrue("$ms ms", ms < 1_500)
    }

    @Test fun onlyTheHomeNetworkIsAnswered() {
        assertEquals(403, server.ask("/yts/aurel/hello", from = "8.8.8.8").status)
        assertEquals(403, server.ask("/yts/aurel/hello", from = "2001:db8::1").status)
        for (a in listOf("127.0.0.1", "10.0.0.2", "192.168.1.5", "fd00::1", "fe80::1")) assertEquals(a, 200, server.ask("/yts/aurel/hello", from = a).status)
    }

    @Test fun nothingAnswersAsAnotherServerWould() {
        val key = accounts.ensureOwner("Owner").key
        for (p in listOf("/System/Info/Public", "/Users/Public", "/k/$key/Users/Me", "/yts/k/$key/Items", "/aurel/hello"))
            assertEquals(p, 404, server.ask(p).status)
        assertEquals("YtsTor", json(server.ask("/yts/aurel/hello")).getString("Service"))
    }

    @Test fun nothingOfTheLibraryWithoutTheKey() {
        val owner = accounts.ensureOwner("Owner")
        assertEquals(404, server.ask("/yts/v1/library").status)
        assertEquals(404, server.ask("/yts/k/${"0".repeat(32)}/v1/library").status)
        assertEquals(200, server.ask("${link(owner)}/library").status)
        accounts.newKey(owner.id)
        assertEquals(404, server.ask("/yts/k/${owner.key}/v1/me").status)
    }

    @Test fun aNameAndPasswordGiveTheKeyAndWrongOnesLockTheName() {
        accounts.ensureOwner("Owner")
        // No password: the name alone lets nobody in.
        assertNull(accounts.signIn("Owner", ""))
        val sara = accounts.add("sara", "secret")!!
        assertEquals(sara.key, json(server.ask("/yts/v1/signin", "POST", """{"name":"Sara","password":"secret"}""")).getString("key"))
        repeat(5) { assertNull(accounts.signIn("sara", "wrong", now = 1_000)) }
        assertNull(accounts.signIn("sara", "secret", now = 2_000))
        assertNotNull(accounts.signIn("sara", "secret", now = 70_000))
        // A new password leaves the old link behind.
        accounts.setPassword(sara.id, "other")
        assertNull(accounts.byKey(sara.key))
    }

    @Test fun onlyTheOwnerDeletesAndCannotBeRemoved() {
        val owner = accounts.ensureOwner("Owner")
        val guest = accounts.add("guest", "pw")!!
        assertEquals(403, server.ask("${link(guest)}/node/$movie", "DELETE").status)
        assertEquals(204, server.ask("${link(owner)}/node/$movie", "DELETE").status)
        assertFalse(accounts.remove(owner.id))
        assertTrue(accounts.remove(guest.id))
    }

    @Test fun whatWasWatchedIsKeptPerPerson() {
        val owner = accounts.ensureOwner("Owner")
        val guest = accounts.add("guest", null)!!
        val minute = 60 * ServerAccounts.TICKS
        server.ask("${link(owner)}/state/$movie", "POST", """{"position":${10 * minute}}""")
        assertEquals(10 * minute, server.node(owner).getLong("position"))
        assertFalse(server.node(guest).has("position"))
        server.ask("${link(owner)}/state/$movie", "POST", """{"position":${59 * minute},"stopped":true}""")
        assertTrue(server.node(owner).getBoolean("played"))
        assertEquals(0L, server.node(owner).getLong("position"))
        server.ask("${link(owner)}/state/$movie", "POST", """{"played":false,"favorite":true}""")
        assertFalse(server.node(owner).getBoolean("played"))
        assertTrue(server.node(owner).getBoolean("favorite"))
    }

    @Test fun theLibraryNamesEpisodesAndOpensAFileOnlyWhenAsked() {
        for (e in listOf(1, 2)) file("Shows/Show (2020) [imdbid-tt1000002]/Season 01/Show S01E%02d.mkv".format(e))
        val deck = shelf(mapOf("tt1000002" to TitleInfo(episodeTitles = mapOf("1:2" to "Second"), genres = listOf("Drama"))), read = false)
        val s = LinkServer(deck, accounts, null)
        val nodes = json(s.ask("${link()}/library")).objects("nodes")
        assertEquals(listOf("folder", "folder", "series", "season", "episode", "episode"), nodes.map { it.getString("kind") })
        assertEquals(listOf("Episode 1", "Second"), nodes.filter { it.getString("kind") == "episode" }.map { it.getString("name") })
        assertEquals(0, deck.probed)
        val one = json(s.ask("${link()}/node/${nodes.last().getString("id")}"))
        assertEquals(3_600_000L, one.getJSONObject("media").getLong("ms"))
    }

    @Test fun filesAndSubtitlesArrive() {
        val srt = "1\r\n00:00:01,500 --> 00:00:02,000\r\nمرحبا\r\n"
        film()
        file("Movies/Film (2020) [imdbid-tt1000001]/Film (2020).ar.srt", srt.toByteArray(java.nio.charset.Charset.forName("windows-1256")))
        val s = LinkServer(shelf(), accounts, null)
        assertEquals(100L, s.ask("${link()}/file/$movie").length)
        assertEquals(srt, String(s.ask("${link()}/sub/$movie/0.srt").body))
        val vtt = String(s.ask("${link()}/sub/$movie/0.vtt").body)
        assertTrue(vtt, vtt.startsWith("WEBVTT\n\n1\n00:00:01.500 --> 00:00:02.000\nمرحبا"))
    }

    @Test fun aPlayerIsLetInByTheOwnerWithoutAPassword() {
        val owner = accounts.ensureOwner("Owner")
        assertEquals(2, json(server.ask("/yts/aurel/hello")).getInt("Protocol"))
        val ask = json(server.ask("/yts/v1/pair", "POST", """{"device":"TV"}"""))
        val state = "/yts/v1/pair/${ask.getString("secret")}"
        assertFalse(json(server.ask(state)).getBoolean("approved"))
        assertFalse(json(server.ask(state)).has("key"))
        assertTrue(server.desk.allow(ask.getString("code"), owner.id))
        assertEquals(owner.key, json(server.ask(state)).getString("key"))
        assertEquals(404, server.ask("/yts/v1/pair/${"0".repeat(32)}").status)
        assertEquals(403, server.ask("/yts/v1/pair", "POST", "{}", from = "8.8.8.8").status)
    }

    @Test fun aHeaderSentTwiceIsNoError() {
        val http = Http(0, 1) { Response.ok() }
        assertEquals("a, b", http.read("GET / HTTP/1.1\r\nHost: h\r\nAccept: a\r\nAccept: b\r\n\r\n".byteInputStream())!!.headers["accept"])
        assertThrows(java.io.IOException::class.java) { http.read("GET / HTTP/1.1\r\nHost: h\r\nContent-Length: 1\r\nContent-Length: 2\r\n\r\n".byteInputStream()) }
    }

    @Test fun aRepeatedQueryNameBecomesAList() {
        val r = Http(0, 1) { Response.ok() }.read("GET /Items?ids=a&ids=b HTTP/1.1\r\nHost: h\r\n\r\n".byteInputStream())!!
        assertEquals("a,b", r.query["ids"])
    }

    @Test fun aProbeIsReadBackAsItWas() {
        val p = Probe(5000, listOf(Track(0, "Video", "hevc", null, 3840, 2160), Track(1, "Audio", "eac3", "eng", channels = 6)))
        assertEquals(p, Probe.of(JSONObject(p.json().toString())))
    }
}
