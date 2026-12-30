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

    private val server by lazy {
        val lib = tmp.newFolder("lib")
        val folder = File(lib, "Movies/Film (2020) [imdbid-tt1000001]").apply { mkdirs() }
        File(folder, "Film (2020).mkv").writeBytes(ByteArray(100))
        val items = LibraryIndex.scan(lib)
        val deck = object : ServerDeck {
            override val name = "Phone"
            override val version = "1"
            override fun items() = items
            override fun info(item: LibraryIndex.Item): TitleInfo? = null
            override fun probe(file: File) = Probe(3_600_000)
            override fun picture(item: LibraryIndex.Item, type: String): File? = null
            override fun delete(item: LibraryIndex.Item) = throw AssertionError("deleted")
        }
        JellyServer(deck, accounts, null)
    }

    private fun ask(path: String, token: String? = null, method: String = "GET", body: String = "", from: String = "192.168.1.5", query: Map<String, String> = emptyMap()): Response {
        val headers = token?.let { mapOf("authorization" to "MediaBrowser Token=\"$it\", DeviceId=\"d\"") } ?: emptyMap()
        return server.handle(Request(method, path, query, headers, body.byteInputStream(), body.length.toLong(), InetAddress.getByName(from)))
    }

    private fun json(r: Response) = JSONObject(String(r.body))

    @Test fun onlyTheHomeNetworkIsAnswered() {
        assertEquals(403, ask("/System/Info/Public", from = "8.8.8.8").status)
        assertEquals(403, ask("/System/Info/Public", from = "2001:db8::1").status)
        for (a in listOf("127.0.0.1", "10.0.0.2", "192.168.1.5", "fd00::1", "fe80::1")) assertEquals(a, 200, ask("/System/Info/Public", from = a).status)
    }

    @Test fun nothingOfTheLibraryWithoutSigningIn() {
        accounts.ensureOwner("Owner")
        assertEquals(401, ask("/Items", query = mapOf("recursive" to "true")).status)
        assertEquals(401, ask("/Items", token = "aurel-link").status)
        assertEquals(404, ask("/k/${"0".repeat(32)}/Users/Me").status)
        assertEquals("[]", String(ask("/Users/Public").body))
    }

    @Test fun aLinkSignsItsPersonIn() {
        val owner = accounts.ensureOwner("Owner")
        assertEquals("Owner", json(ask("/k/${owner.key}/Users/Me")).getString("Name"))
        accounts.newKey(owner.id)
        assertEquals(404, ask("/k/${owner.key}/Users/Me").status)
    }

    @Test fun passwordsSignInAndWrongOnesLockTheName() {
        accounts.ensureOwner("Owner")
        // No password: the name alone lets nobody in.
        assertNull(accounts.signIn("Owner", "", "d"))
        accounts.add("sara", "secret")
        val (_, token) = accounts.signIn("Sara", "secret", "d", now = 0)!!
        assertEquals("sara", accounts.byToken(token)?.name)
        repeat(5) { assertNull(accounts.signIn("sara", "wrong", "d", now = 1_000)) }
        assertNull(accounts.signIn("sara", "secret", "d", now = 2_000))
        assertNotNull(accounts.signIn("sara", "secret", "d", now = 70_000))
        accounts.setPassword(accounts.byName("sara")!!.id, "other")
        assertNull(accounts.byToken(token))
    }

    @Test fun onlyTheOwnerDeletesAndCannotBeRemoved() {
        val owner = accounts.ensureOwner("Owner")
        val guest = accounts.add("guest", "pw")!!
        val movie = Catalog.id("movie:tt1000001")
        assertEquals(403, ask("/k/${guest.key}/Items/$movie", method = "DELETE").status)
        assertFalse(accounts.remove(owner.id))
        assertTrue(accounts.remove(guest.id))
    }

    @Test fun whatWasWatchedIsKeptPerPerson() {
        val owner = accounts.ensureOwner("Owner")
        val guest = accounts.add("guest", null)!!
        val movie = Catalog.id("movie:tt1000001")
        val minute = 60 * ServerAccounts.TICKS
        ask("/k/${owner.key}/Sessions/Playing/Progress", method = "POST", body = """{"ItemId":"$movie","PositionTicks":${10 * minute}}""")
        assertEquals(1, json(ask("/k/${owner.key}/UserItems/Resume")).getJSONArray("Items").length())
        assertEquals(0, json(ask("/k/${guest.key}/UserItems/Resume")).getJSONArray("Items").length())
        ask("/k/${owner.key}/Sessions/Playing/Stopped", method = "POST", body = """{"ItemId":"$movie","PositionTicks":${59 * minute}}""")
        val data = accounts.watch(owner.id).getValue(movie)
        assertTrue(data.played)
        assertEquals(0L, data.positionTicks)
    }

    @Test fun aRepeatedQueryNameBecomesAList() {
        val r = Http(0, 1) { Response.ok() }.read("GET /Items?ids=a&ids=b HTTP/1.1\r\nHost: h\r\n\r\n".byteInputStream())!!
        assertEquals("a,b", r.query["ids"])
    }
}
