package com.aurel.home

import com.aurel.home.DownloadsCore.AddOptions
import com.aurel.home.DownloadsCore.Item
import com.aurel.home.DownloadsCore.LinkType
import com.aurel.home.DownloadsCore.ParsedLink
import com.aurel.home.DownloadsCore.State

/**
 * The downloads screens' view of the [Downloader]. Everything here may block on disk or network:
 * call it from a background thread.
 */
class DownloadHub(private val engine: Downloader, /** Told the key of a download the user takes off the list. */ private val removed: (String) -> Unit,
                  private val say: (Throwable) -> String) {
    data class Snapshot(val items: List<Item>, val down: Long, val up: Long, val running: Boolean)
    data class AddResult(val added: Int, val failed: List<String>)

    fun snapshot(): Snapshot = engine.rates().let { (down, up) -> Snapshot(engine.items(), down, up, engine.running()) }

    fun details(item: Item): Downloader.Details = engine.details(item.key)

    /** Adds each link; one that is refused is reported with the reason, the rest go on. */
    fun add(links: List<ParsedLink>, o: AddOptions): AddResult {
        var added = 0
        val failed = mutableListOf<String>()
        for (l in links) {
            try {
                if (!engine.running()) throw Told(R.string.err_server_off)
                val name = if (links.size == 1 && o.out.isNotBlank()) o.out else DownloadsCore.displayName(l.link)
                val dir = DownloadsCore.dirFor(o.dir, name, DownloadsCore.isTorrentLike(l.type))
                engine.add(l.link, dir = dir, o = if (links.size == 1) o else o.copy(out = ""))
                added++
            } catch (e: Exception) {
                failed += "${DownloadsCore.displayName(l.link).take(60)}: ${say(e)}"
            }
        }
        return AddResult(added, failed)
    }

    /** A .torrent file from the phone. */
    fun addFile(name: String, bytes: ByteArray, o: AddOptions): AddResult = try {
        if (!engine.running()) throw Told(R.string.err_server_off)
        if (!name.endsWith(".torrent", ignoreCase = true)) throw Told(R.string.dl_bad_file)
        engine.addTorrentFile(bytes, DownloadsCore.dirFor(o.dir, name.dropLast(8), true), o)
        AddResult(1, emptyList())
    } catch (e: Exception) { AddResult(0, listOf("$name: ${say(e)}")) }

    fun pause(i: Item) = engine.pause(i.key)
    fun resume(i: Item) = engine.resume(i.key)
    fun startNow(i: Item) = engine.startNow(i.key)
    fun recheck(i: Item) = engine.recheck(i.key)
    fun retry(i: Item) = engine.resume(i.key)

    fun remove(i: Item, deleteFiles: Boolean) {
        engine.remove(i.key, deleteFiles)
        if (i.state != State.COMPLETE) removed(i.key)
    }

    fun move(i: Item, to: Downloader.Move) = engine.move(i.key, to)
    fun setLimit(i: Item, bytesPerSecond: Long) = engine.setLimit(i.key, bytesPerSecond)

    fun selectFiles(i: Item, indices: Set<Int>) {
        if (indices.isEmpty()) throw Told(R.string.err_pick_file)
        engine.select(i.key, indices)
    }

    fun pauseAll() = engine.pauseAll()
    fun resumeAll() = engine.resumeAll()

    /** Takes finished downloads off the list; the files stay. */
    fun clearFinished(items: List<Item>) {
        for (i in items.filter { it.state == State.COMPLETE || it.state == State.ERROR }) engine.remove(i.key, false)
    }

    fun limits(): Downloader.Limits = engine.limits()
    fun setLimits(l: Downloader.Limits) = engine.setLimits(l)
}
