package com.aurel.home

import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.util.Base64
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

/**
 * A link that names several addons: a list of Aurelio's own shape ({"name", "addons": [{"url", "name", "description"}]}),
 * Stremio's addon collection, or what an addon's "addon_catalog" answers (entries with "transportUrl" and "manifest").
 */
object RepoCore {
    class Entry(val url: String, val name: String, val about: String)
    class Repo(val name: String, val addons: List<Entry>)

    /** The list the Aurel addons repository keeps. */
    const val OWN = "https://raw.githubusercontent.com/MedRAM-RAM/aurel-addons/main/repository.json"

    /** Whether a link is to a list: a .json file that is not an addon's manifest. */
    fun isList(input: String): Boolean = StremioCore.normalizeUrl(input)?.substringBefore('?')?.endsWith(".json", ignoreCase = true) == true

    /** A file's page on GitHub, as the file itself. */
    fun raw(url: String): String = Regex("""^https://github\.com/([^/]+/[^/]+)/blob/(.+)$""").find(url)
        ?.let { "https://raw.githubusercontent.com/${it.groupValues[1]}/${it.groupValues[2]}" } ?: url

    /** Null when [text] names no addon. */
    fun parse(text: String): Repo? {
        val clean = text.trim().removePrefix("\uFEFF")
        val root = runCatching { if (clean.startsWith("[")) JSONObject().put("addons", JSONArray(clean)) else JSONObject(clean) }.getOrNull() ?: return null
        val list = root.optJSONArray("addons") ?: root.optJSONObject("result")?.optJSONArray("addons") ?: return null
        val entries = (0 until list.length()).mapNotNull { i ->
            val e = list.optJSONObject(i) ?: return@mapNotNull null
            val manifest = e.optJSONObject("manifest")
            val url = StremioCore.normalizeUrl(e.optString("transportUrl").ifEmpty { e.optString("url") }) ?: return@mapNotNull null
            Entry(url, e.optString("name").ifEmpty { manifest?.optString("name").orEmpty() }.ifEmpty { StremioCore.host(url) }.take(60),
                e.optString("description").ifEmpty { manifest?.optString("description").orEmpty() }.take(200))
        }.distinctBy { it.url }.take(200)
        return if (entries.isEmpty()) null else Repo(root.optString("name").take(60), entries)
    }
}

/**
 * Every addon with its address (which holds what was set on its page) and the keys and passwords of the built-in addon,
 * as one line of text to carry to another phone. It is packed, not encrypted: whoever has it has the passwords.
 */
object SetupCode {
    const val PREFIX = "AURELIO1:"

    /** The sealed settings that go along (see [Config.secret]). */
    val SECRETS = listOf("tmdb_key", "subdl_key", "wyzie_key", "subsource_key", "oscom_user", "oscom_pass", "oscom_key")

    /** Which of the settings a backup holds are about addons. */
    fun ofAddons(key: String) = key.startsWith("addon_") || key.startsWith("online_") ||
        key in setOf("library_addon", "subtitle_sources", "subtitle_langs", "skip_segments", "seek_pictures")

    class Setup(val addons: List<BackupCore.Addon>, val prefs: Map<String, Any>, val secrets: Map<String, String>)

    fun isCode(text: String) = text.trim().startsWith(PREFIX)

    fun make(addons: List<BackupCore.Addon>, prefs: Map<String, Any?>, secrets: Map<String, String>): String {
        val o = JSONObject(BackupCore.export(prefs.filterKeys(::ofAddons), addons, "", 0))
            .put("secrets", JSONObject().also { s -> SECRETS.forEach { k -> secrets[k]?.takeIf { it.isNotEmpty() }?.let { s.put(k, it) } } })
        val packed = ByteArrayOutputStream().also { out -> GZIPOutputStream(out).use { it.write(o.toString().toByteArray()) } }
        return PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(packed.toByteArray())
    }

    fun read(text: String): Setup = try {
        // A messenger may have broken the line.
        val body = text.filterNot(Char::isWhitespace).also { require(it.startsWith(PREFIX) && it.length < 1 shl 20) }.removePrefix(PREFIX)
        val json = GZIPInputStream(Base64.getUrlDecoder().decode(body).inputStream()).use { String(ImportCore.read(it, 1 shl 20)!!) }
        val backup = BackupCore.parse(json)
        val s = JSONObject(json).optJSONObject("secrets")
        Setup(backup.addons, backup.prefs.filterKeys(::ofAddons), SECRETS.mapNotNull { k -> s?.optString(k)?.takeIf { it.isNotEmpty() }?.let { k to it } }.toMap())
    } catch (e: Exception) { throw Told(R.string.err_setup_code) }
}
