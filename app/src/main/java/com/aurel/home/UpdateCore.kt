package com.aurel.home

import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import org.json.JSONObject

internal object UpdateCore {
    private val tagPattern = Regex("""v[0-9]+(?:\.[0-9]+){1,3}(?:-[A-Za-z0-9.-]+)?""")

    /** "1.1.01" and "1.0.0-beta": who runs one is offered the next one too. */
    fun isBeta(version: String) = '-' in version || beta.matches("v$version")

    private val beta = Regex("""^v[1-9]\d*\.\d+\.\d{2,}$""")

    fun allowed(mode: String, wifi: Boolean, metered: Boolean) =
        mode == "any" || (mode == "wifi" && wifi && !metered)

    private val debugPattern = Regex("""debug-[0-9]+\.[0-9]+\.[0-9]+""")

    /** The key of app/debug.keystore, which every "debug-" release is signed with. */
    private const val DEBUG_KEY = "59806bf37894a1804493e987c4676f6820683a7c761e75a0d591e394e51d8752"

    /** Whether [certificate] is that key: what an update must match is the signature, not how the app was built. */
    fun ownKey(certificate: ByteArray) = MessageDigest.getInstance("SHA-256").digest(certificate).joinToString("") { "%02x".format(it) } == DEBUG_KEY

    /** "v1.1.1" and "debug-1.1.1" are both 1.1.1. */
    fun version(release: JSONObject) = release.getString("tag_name").removePrefix("debug-").removePrefix("v")

    /**
     * The APK of [release] for this phone, or null when it is not for this app. Android updates an app only with one of
     * the same key, so an app signed with the [debug] key follows the "debug-" releases and any other the "v" ones.
     */
    fun asset(release: JSONObject, abi: String, stableOnly: Boolean, debug: Boolean = false): JSONObject? {
        val tag = release.optString("tag_name")
        if (!(if (debug) debugPattern else tagPattern).matches(tag) || release.optBoolean("draft")) return null
        val version = version(release)
        // The first debug releases were all marked as pre-releases, so there only the number tells.
        if (stableOnly && (isBeta(version) || !debug && release.optBoolean("prerelease"))) return null
        val assets = release.optJSONArray("assets") ?: return null
        val name = "aurel-$version"
        for (variant in listOf(abi, "universal")) {
            for (i in 0 until assets.length()) {
                val asset = assets.optJSONObject(i) ?: continue
                if (asset.optString("name") == "$name-$variant${if (debug) "-debug" else ""}.apk" && asset.optString("state", "uploaded") == "uploaded") return asset
            }
        }
        return null
    }

    /** What is new, without the heading and without the remarks for the download page around it. */
    fun notes(body: String): String {
        val lines = body.replace("\r", "").lines()
        val from = lines.indexOfFirst { it.trimStart('#', ' ').startsWith("What's new", ignoreCase = true) }
        return lines.drop(from + 1).takeWhile { it.trim() != "---" }.joinToString("\n") { it.trimStart('#', ' ') }.trim()
    }

    /** How much of [part] arrived: the segments' own count, or its length when it came in one piece. */
    fun saved(part: java.io.File): Long {
        if (!part.exists()) return 0
        val seg = ParallelDownloader.segFile(part)
        if (!seg.exists()) return part.length()
        return runCatching { seg.readText().lines()[1].trim().split(' ').sumOf { it.toLong() } }.getOrDefault(0)
    }

    /** [file] is exactly the published one. */
    fun verify(file: java.io.File, size: Long, hash: String) {
        val nowhere = object : OutputStream() {
            override fun write(b: Int) {}
            override fun write(b: ByteArray, off: Int, len: Int) {}
        }
        file.inputStream().use { copyVerified(it, nowhere, size, hash) {} }
    }

    fun copyVerified(input: InputStream, output: OutputStream, size: Long, hash: String, progress: (Long) -> Unit) {
        if (size <= 0 || !hash.matches(Regex("[a-fA-F0-9]{64}"))) throw IOException("Missing update size or checksum")
        val digest = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(65536)
        var done = 0L
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            done += n
            if (done > size) throw IOException("Update exceeds the published size")
            digest.update(buf, 0, n)
            output.write(buf, 0, n)
            progress(done)
        }
        if (done != size) throw IOException("Incomplete update")
        val actual = digest.digest().joinToString("") { "%02x".format(it) }
        if (!hash.equals(actual, ignoreCase = true)) throw IOException("The download doesn't match its checksum")
    }
}
