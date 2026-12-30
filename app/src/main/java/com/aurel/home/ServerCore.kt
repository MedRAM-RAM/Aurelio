package com.aurel.home

import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/**
 * Who may use the library server and what each of them watched (server.json). Plain java: unit tested.
 * The first person made is the owner. A person has a watch link (a secret key in an address) and may have a
 * password; without one they sign in by link only.
 */
class ServerAccounts(private val store: JsonFile) {
    data class Person(val id: String, val name: String, val admin: Boolean, val key: String, val hasPassword: Boolean)
    data class Watch(val positionTicks: Long = 0, val played: Boolean = false, val favorite: Boolean = false, val playCount: Int = 0, val last: Long = 0)

    private val failures = HashMap<String, Pair<Int, Long>>()

    /** The server's own id, made once: apps recognise the server by it wherever it moved. */
    val serverId: String
        get() = store.peek().text("serverId") ?: store.edit { r -> r.text("serverId") ?: random(16).also { r.put("serverId", it) } }

    private fun person(o: JSONObject) = Person(o.getString("id"), o.getString("name"), o.optBoolean("admin"), o.getString("key"), o.has("hash"))

    fun people(): List<Person> = store.peek().objects("people").map(::person)
    fun byId(id: String) = people().firstOrNull { it.id == id }
    fun byName(name: String) = people().firstOrNull { it.name.equals(name.trim(), true) }
    fun byKey(key: String) = people().firstOrNull { MessageDigest.isEqual(it.key.toByteArray(), key.toByteArray()) }

    /** Makes the owner when nobody is there yet, so linking works without any setting up. */
    fun ensureOwner(name: String): Person = people().firstOrNull() ?: add(name, null)!!

    /** Null when the name is empty, taken or there is no room. */
    fun add(name: String, password: String?, admin: Boolean = false): Person? = store.edit { r ->
        val clean = name.trim().take(40)
        val all = r.array("people")
        if (clean.isEmpty() || all.length() >= MAX_PEOPLE || all.objects().any { it.optString("name").equals(clean, true) }) return@edit null
        val o = JSONObject().put("id", random(16)).put("name", clean).put("admin", admin || all.length() == 0).put("key", random(16))
        if (!password.isNullOrEmpty()) setHash(o, password)
        all.put(o)
        person(o)
    }

    fun remove(id: String): Boolean = store.edit { r ->
        val list = r.objects("people")
        // The owner stays: without them nobody could manage the server from a player.
        val keep = list.filter { it.optString("id") != id || list.indexOf(it) == 0 }
        r.put("people", JSONArray(keep))
        r.put("tokens", JSONArray(r.objects("tokens").filter { it.optString("user") != id || keep.any { p -> p.optString("id") == id } }))
        if (keep.size != list.size) r.optJSONObject("watch")?.remove(id)
        keep.size != list.size
    }

    /** A new password, or none. Every app signed in with the old one is signed out. */
    fun setPassword(id: String, password: String?) = store.edit { r ->
        val o = r.objects("people").firstOrNull { it.optString("id") == id } ?: return@edit
        if (password.isNullOrEmpty()) o.drop("hash", "salt") else setHash(o, password)
        r.put("tokens", JSONArray(r.objects("tokens").filter { it.optString("user") != id }))
    }

    /** A new link; the old one stops working. */
    fun newKey(id: String) = store.edit { r -> r.objects("people").firstOrNull { it.optString("id") == id }?.put("key", random(16)) }

    private fun setHash(o: JSONObject, password: String) {
        val salt = random(16)
        o.put("salt", salt).put("hash", hash(password, salt))
    }

    /** A token for [device], or null. Five wrong passwords lock the name for a minute. */
    @Synchronized fun signIn(name: String, password: String, device: String, now: Long = System.currentTimeMillis()): Pair<Person, String>? {
        val slot = name.trim().lowercase()
        failures[slot]?.let { (count, at) -> if (count >= 5 && now - at < 60_000) return null }
        val o = store.peek().objects("people").firstOrNull { it.optString("name").equals(name.trim(), true) }
        val ok = o != null && o.has("hash") && password.isNotEmpty() &&
            MessageDigest.isEqual(hash(password, o.getString("salt")).toByteArray(), o.getString("hash").toByteArray())
        if (!ok) {
            val count = failures[slot]?.takeIf { now - it.second < 60_000 }?.first ?: 0
            if (failures.size > 200) failures.clear()
            failures[slot] = (count + 1) to now
            return null
        }
        failures.remove(slot)
        val user = person(o!!)
        val token = random(16)
        store.edit { r ->
            val keep = r.objects("tokens").filter { it.optString("user") != user.id || it.optString("device") != device }.takeLast(MAX_TOKENS - 1)
            r.put("tokens", JSONArray(keep + JSONObject().put("t", digest(token)).put("user", user.id).put("device", device)))
        }
        return user to token
    }

    fun byToken(token: String): Person? {
        if (token.isEmpty()) return null
        val d = digest(token)
        val o = store.peek().objects("tokens").firstOrNull { it.optString("t") == d } ?: return null
        return byId(o.optString("user"))
    }

    fun signOut(token: String) = store.edit { r -> r.put("tokens", JSONArray(r.objects("tokens").filter { it.optString("t") != digest(token) })) }

    fun watch(user: String): Map<String, Watch> {
        val all = store.peek().optJSONObject("watch")?.optJSONObject(user) ?: return emptyMap()
        return all.keys().asSequence().associateWith { read(all.getJSONObject(it)) }
    }

    private fun read(o: JSONObject) = Watch(o.optLong("pos"), o.optBoolean("played"), o.optBoolean("fav"), o.optInt("count"), o.optLong("last"))

    fun mark(user: String, items: Collection<String>, change: (Watch) -> Watch) = store.edit { r ->
        val mine = (r.optJSONObject("watch") ?: JSONObject().also { r.put("watch", it) }).let { all ->
            all.optJSONObject(user) ?: JSONObject().also { all.put(user, it) }
        }
        for (id in items) {
            val w = change(mine.optJSONObject(id)?.let(::read) ?: Watch())
            if (w == Watch()) mine.remove(id)
            else mine.put(id, JSONObject().put("pos", w.positionTicks).put("played", w.played).put("fav", w.favorite).put("count", w.playCount).put("last", w.last))
        }
    }

    /** Where a title stands after it was watched up to [position] of [runtime] (both in ticks). */
    fun progress(user: String, item: String, position: Long, runtime: Long, stopped: Boolean, now: Long = System.currentTimeMillis()) =
        mark(user, listOf(item)) { w ->
            when {
                runtime > 0 && position >= runtime * 9 / 10 -> w.copy(positionTicks = 0, played = true, playCount = w.playCount + if (stopped) 1 else 0, last = now)
                // The first moments are no start: a title opened by mistake stays unseen.
                position < 60 * TICKS -> w.copy(positionTicks = 0, last = if (w.positionTicks > 0) now else w.last)
                else -> w.copy(positionTicks = position, last = now)
            }
        }

    companion object {
        const val TICKS = 10_000_000L
        private const val MAX_PEOPLE = 30
        private const val MAX_TOKENS = 100

        fun random(bytes: Int): String = ByteArray(bytes).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }

        private fun digest(s: String) = MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }

        private fun hash(password: String, salt: String): String =
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(PBEKeySpec(password.toCharArray(), salt.toByteArray(), 60_000, 256))
                .encoded.joinToString("") { "%02x".format(it) }
    }
}
