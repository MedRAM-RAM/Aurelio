package com.aurel.home

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class UpdaterTest {
    private fun release(tag: String, apk: Boolean = true, draft: Boolean = false, pre: Boolean = true) =
        JSONObject().put("tag_name", tag).put("draft", draft).put("prerelease", pre)
            .put("assets", JSONArray().apply {
                put(JSONObject().put("name", "SHA256SUMS"))
                if (apk) put(JSONObject().put("name", "aurel-${tag.removePrefix("v")}-arm64-v8a.apk"))
            })

    @Test fun stableChannelSkipsPreviewDraftAndIncompatibleAssets() {
        val other = release("v1.13.0", apk = false, pre = false)
        other.getJSONArray("assets").put(JSONObject().put("name", "aurel-1.13.0-x86_64.apk"))
        val list = JSONArray().put(other).put(release("v2.0.0")).put(release("v1.20.0-beta", pre = false))
            .put(release("v1.12.0", draft = true, pre = false)).put(release("v1.9.0", pre = false))
            .put(release("v1.10.0", pre = false)).put(release("v4/invalid", pre = false))
        assertEquals("v1.10.0", Updater.newest(list, stableOnly = true)?.getString("tag_name"))
        assertNull(Updater.newest(JSONArray().put(other), stableOnly = true))
    }

    @Test fun appliesTheSelectedNetworkPolicy() {
        assertFalse(UpdateCore.allowed("off", wifi = true, metered = false))
        assertFalse(UpdateCore.allowed("wifi", wifi = false, metered = false))
        assertFalse(UpdateCore.allowed("wifi", wifi = true, metered = true))
        assertTrue(UpdateCore.allowed("wifi", wifi = true, metered = false))
        assertTrue(UpdateCore.allowed("any", wifi = false, metered = true))
    }

    @Test fun verifiesSizeAndHashBeforeAcceptingAnUpdate() {
        val sha = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"
        fun copy(text: String, hash: String = sha): String {
            val out = java.io.ByteArrayOutputStream()
            UpdateCore.copyVerified(text.byteInputStream(), out, 3, hash) {}
            return out.toString("UTF-8")
        }
        assertEquals("abc", copy("abc"))
        for (text in listOf("ab", "abcx", "abd")) assertThrows(java.io.IOException::class.java) { copy(text) }
        assertThrows(java.io.IOException::class.java) { copy("abc", "malformed") }
    }

    @Test fun picksTheHighestReleaseIncludingPreReleases() {
        val list = JSONArray().put(release("v0.9.2-beta")).put(release("v0.9.10-beta")).put(release("v0.8.4", pre = false))
        assertEquals("v0.9.10-beta", Updater.newest(list)?.getString("tag_name"))
    }

    @Test fun skipsDraftsAndReleasesStillWithoutAnApk() {
        val list = JSONArray().put(release("v0.9.5-beta", draft = true)).put(release("v0.9.4-beta", apk = false)).put(release("v0.9.3-beta"))
        assertEquals("v0.9.3-beta", Updater.newest(list)?.getString("tag_name"))
        assertNull(Updater.newest(JSONArray()))
    }

    @Test fun aFinalReleaseBeatsItsBeta() {
        assertTrue(Updater.newer("1.0.0", "1.0.0-beta"))
        assertFalse(Updater.newer("0.9.3-beta", "0.9.3-beta"))
        assertTrue(Updater.newer("1.1.01", "1.1.0"))
        assertTrue(Updater.newer("1.1.02", "1.1.01"))
        assertTrue(Updater.newer("1.1.1", "1.1.02"))
        // The stable after the 1.1.3x betas.
        assertTrue(Updater.newer("1.1.4", "1.1.37"))
        assertFalse(Updater.newer("1.1.01", "1.1.1"))
    }

    @Test fun ignoresTheRetiredClientsBuildTags() {
        val list = JSONArray().put(release("build-7-0.2.2")).put(release("v1.0.0-build.3"))
        assertEquals("v1.0.0-build.3", Updater.newest(list)?.getString("tag_name"))
        assertNull(Updater.newest(JSONArray().put(release("build-7-0.2.2"))))
    }

    @Test fun readsTheChecksumFileOfAReleaseAsset() {
        val h = "ab".repeat(32)
        assertEquals(h, Updater.parseSha("$h  aurel-1.4.0-arm64-v8a.apk\n"))
        assertEquals(h, Updater.parseSha("${h.uppercase()} *aurel.apk"))
        assertNull(Updater.parseSha("not a checksum"))
        assertNull(Updater.parseSha("ab".repeat(31)))
    }

    @Test fun anAppSignedWithTheDebugKeyFollowsTheDebugReleases() {
        fun debug(version: String) = JSONObject().put("tag_name", "debug-$version").put("prerelease", true)
            .put("assets", JSONArray().put(JSONObject().put("name", "aurel-$version-arm64-v8a-debug.apk.sha256")).put(JSONObject().put("name", "aurel-$version-arm64-v8a-debug.apk")))
        val list = JSONArray().put(debug("1.1.2")).put(debug("1.1.11")).put(debug("1.1.21")).put(release("v1.1.3", pre = false))
        assertEquals("1.1.21", UpdateCore.version(Updater.newest(list, debug = true)!!))
        assertEquals("1.1.2", UpdateCore.version(Updater.newest(list, stableOnly = true, debug = true)!!))
        assertEquals("v1.1.3", Updater.newest(list)?.getString("tag_name"))
    }

    @Test fun onlyWhatIsNewIsShownOfAReleaseText() {
        assertEquals("- One\n- Two", UpdateCore.notes("**Debug build**\r\n\r\n## What's new in 1.1.12\r\n\r\n- One\r\n- Two\r\n\r\n---\r\nSigned with the debug key."))
        assertEquals("- One", UpdateCore.notes("- One"))
        assertEquals("", UpdateCore.notes(""))
    }

    @Test fun aBetaIsOfferedTheNextBeta() {
        assertTrue(UpdateCore.isBeta("1.1.01"))
        assertTrue(UpdateCore.isBeta("1.0.0-beta"))
        assertFalse(UpdateCore.isBeta("1.1.0"))
        assertFalse(UpdateCore.isBeta("1.1.1"))
    }

    /** The channel is decided by the signature: the key in the repository must be the one the app knows. */
    @Test fun theKeyInTheRepositoryIsOurs() {
        val file = listOf("debug.keystore", "app/debug.keystore").map { java.io.File(it) }.first { it.exists() }
        val pass = "android".toCharArray()
        val keys = java.security.KeyStore.getInstance(file, pass)
        assertTrue(UpdateCore.ownKey(keys.getCertificate(keys.aliases().nextElement()).encoded))
        org.junit.Assert.assertFalse(UpdateCore.ownKey(ByteArray(8)))
    }
}
