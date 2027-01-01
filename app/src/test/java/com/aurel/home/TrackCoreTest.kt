package com.aurel.home

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.ByteArrayOutputStream

class TrackCoreTest {
    private fun bytes(vararg parts: ByteArray) = ByteArrayOutputStream().apply { parts.forEach { write(it) } }.toByteArray()
    private fun number(v: Long, width: Int) = ByteArray(width) { (v shr (8 * (width - 1 - it))).toByte() }

    // Matroska: the id, then the size as one byte marked 0x01 and seven more.
    private fun ebml(id: Long, vararg body: ByteArray) = bytes(*body).let {
        bytes(number(id, (64 - java.lang.Long.numberOfLeadingZeros(id) + 7) / 8), number((1L shl 56) or it.size.toLong(), 8), it)
    }

    private fun track(type: Int, lang: String? = null, ietf: String? = null, name: String? = null) = ebml(0xAE, ebml(0x83, byteArrayOf(type.toByte())),
        *listOfNotNull(lang?.let { ebml(0x22B59C, it.toByteArray()) }, ietf?.let { ebml(0x22B59D, it.toByteArray()) }, name?.let { ebml(0x536E, it.toByteArray()) }).toTypedArray())

    private fun mkv(vararg tracks: ByteArray) = bytes(ebml(0x1A45DFA3, ByteArray(20)),
        ebml(0x18538067, ebml(0x1549A966, ByteArray(40)), ebml(0x1654AE6B, *tracks), ebml(0x1F43B675, ByteArray(5000))))

    private fun box(type: String, vararg body: ByteArray) = bytes(*body).let { bytes(number(it.size + 8L, 4), type.toByteArray(), it) }

    private fun trak(handler: String, lang: String): ByteArray {
        val packed = lang.fold(0L) { v, c -> v shl 5 or (c.code - 0x60).toLong() }
        return box("trak", box("mdia", box("mdhd", ByteArray(20), number(packed, 2), ByteArray(2)), box("hdlr", ByteArray(8), handler.toByteArray(), ByteArray(12))))
    }

    private fun read(file: ByteArray, have: Int = file.size) = TrackCore.audio(file.size.toLong()) { at, n ->
        if (at + n > have) null else file.copyOfRange(at.toInt(), at.toInt() + n)
    }

    @Test fun matroskaSoundTracks() {
        val file = mkv(track(1, "und"), track(2, "jpn"), track(2, "eng", name = "English 5.1"), track(17, "fre"))
        val found = read(file)!!
        assertEquals(listOf("ja", "en"), found.map { it.lang })
        assertEquals(false, TrackCore.speaks(found, listOf("fr")))
        assertEquals(true, TrackCore.speaks(found, listOf("fr", "en")))
        assertEquals("the newer mark wins", listOf("fr"), read(mkv(track(2, "und", ietf = "fr-FR")))!!.map { it.lang })
        assertEquals("unmarked means English", listOf("en"), read(mkv(track(2)))!!.map { it.lang })
    }

    @Test fun anUnmarkedTrackSettlesNothing() {
        assertNull(TrackCore.speaks(read(mkv(track(2, "und"))), listOf("fr")))
        assertEquals("its title may say", true, TrackCore.speaks(read(mkv(track(2, "und", name = "French VFF"))), listOf("fr")))
        assertNull(TrackCore.speaks(emptyList(), listOf("fr")))
    }

    @Test fun onlyTheStartIsNeeded() {
        val file = mkv(track(2, "fre"))
        assertEquals(listOf("fr"), read(file, have = file.size - 5000)!!.map { it.lang })
        assertThrows(TrackCore.NotYet::class.java) { read(file, have = 30) }
    }

    @Test fun mp4WithTheIndexAtTheEnd() {
        val file = bytes(box("ftyp", "isom".toByteArray(), ByteArray(4)), box("mdat", ByteArray(3000)),
            box("moov", box("mvhd", ByteArray(100)), trak("vide", "und"), trak("soun", "fra"), trak("soun", "jpn")))
        assertEquals(listOf("fr", "ja"), read(file)!!.map { it.lang })
    }

    @Test fun anythingElseIsNotRead() {
        assertNull(read(ByteArray(100)))
        assertNull(read("RIFF....AVI ".toByteArray()))
        assertNull(read(mkv(track(2, "eng")).copyOf(60)))
    }
}
