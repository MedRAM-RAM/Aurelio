package com.aurel.home

import java.io.File
import java.io.IOException

/**
 * Saves the pictures of Aurelio's own titles in their folders: Images/poster.jpg, backdrop.jpg, logo.png and
 * Images/Actors/<name>.jpg. They come from the addons, the same as on the title's page. A title is tried again after a week.
 */
class Pictures(private val stremio: Stremio, private val store: JsonFile, private val log: (String) -> Unit) {
    private fun dir(item: LibraryIndex.Item) = File(item.folder, OrganizerCore.IMAGES)

    /** Those of [items] that have an IMDb number and no poster saved yet. */
    fun lacking(items: List<LibraryIndex.Item>): List<LibraryIndex.Item> {
        val tried = store.peek(); val now = System.currentTimeMillis()
        return items.filter { i -> i.imdb != null && !i.sharedFolder(i.folder) && now - tried.optLong(i.folder.path) > AGAIN && dir(i).list().orEmpty().none { it.startsWith("poster.") } }
    }

    /** Fetches what there is for [item]. Throws without a network; returns how many pictures were saved. */
    fun save(item: LibraryIndex.Item): Int {
        val imdb = item.imdb ?: return 0
        val meta = stremio.meta(item.type, imdb)
        val raw = stremio.rawMeta(item.type, imdb)
        val dir = dir(item); var n = 0
        fun one(url: String?, to: File, name: String) {
            if (url == null || to.list().orEmpty().any { it.substringBeforeLast('.') == name }) return
            runCatching {
                val bytes = Stremio.get(url, 15_000, 6 shl 20)
                val ext = extension(bytes) ?: throw IOException("Not a picture")
                to.mkdirs()
                val part = File(to, ".$name.part"); part.writeBytes(bytes)
                if (!part.renameTo(File(to, "$name.$ext"))) { part.delete(); throw IOException("Could not save $name") }
                n++
            }
        }
        one(meta?.poster ?: LibraryIndex.poster(imdb), dir, "poster")
        one(meta?.background, dir, "backdrop")
        one(raw?.text("logo")?.takeIf { it.startsWith("https://") }, dir, "logo")
        for (p in stremio.people(item.type, imdb).take(ACTORS)) one(p.photo, File(dir, "Actors"), OrganizerCore.safe(p.name))
        // The phone's gallery leaves them alone.
        if (n > 0) runCatching { File(dir, ".nomedia").createNewFile() }
        store.edit { it.put(item.folder.path, System.currentTimeMillis()) }
        if (n > 0) log("Saved $n pictures for ${item.name}")
        return n
    }

    companion object {
        private const val AGAIN = 7L * 86_400_000
        private const val ACTORS = 12

        /** What kind of picture [b] is by its first bytes; null for anything else, a page that says "not found" for one. */
        fun extension(b: ByteArray): String? {
            fun at(i: Int, vararg v: Int) = b.size > i + v.size && v.indices.all { b[i + it] == v[it].toByte() }
            return when { at(0, 0xFF, 0xD8, 0xFF) -> "jpg"; at(0, 0x89, 0x50, 0x4E, 0x47) -> "png"; at(0, 0x52, 0x49, 0x46, 0x46) && at(8, 0x57, 0x45, 0x42, 0x50) -> "webp"; else -> null }
        }
    }
}
