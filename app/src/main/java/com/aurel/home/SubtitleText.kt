package com.aurel.home

import java.nio.ByteBuffer
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction

/** Subtitle files as players expect them: UTF-8 text. Pure Kotlin, unit tested. */
object SubtitleText {
    /** The old Windows code pages subtitles are still written in, by language. */
    private val PAGES = mapOf("ara" to 1256, "per" to 1256, "urd" to 1256, "rus" to 1251, "gre" to 1253, "tur" to 1254, "heb" to 1255, "pol" to 1250, "rum" to 1250)

    fun decode(bytes: ByteArray, language: String?): String {
        fun starts(vararg b: Int) = bytes.size >= b.size && b.indices.all { bytes[it] == b[it].toByte() }
        if (starts(0xFF, 0xFE)) return String(bytes, 2, bytes.size - 2, Charsets.UTF_16LE)
        if (starts(0xFE, 0xFF)) return String(bytes, 2, bytes.size - 2, Charsets.UTF_16BE)
        val utf8 = Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
        runCatching { utf8.decode(ByteBuffer.wrap(bytes)).toString() }.getOrNull()?.let { return it.removePrefix("\uFEFF") }
        val page = PAGES[language] ?: if (language == null && looksArabic(bytes)) 1256 else 1252
        return String(bytes, runCatching { Charset.forName("windows-$page") }.getOrDefault(Charsets.ISO_8859_1))
    }

    /** With no language in the name: in Arabic text most letters lie above 0x7F, in a western language few do. */
    private fun looksArabic(bytes: ByteArray): Boolean {
        val high = bytes.count { it < 0 }
        val latin = bytes.count { val c = it.toInt().toChar(); c in 'a'..'z' || c in 'A'..'Z' }
        return high > latin
    }

    fun toVtt(srt: String): String = "WEBVTT\n\n" + srt.replace("\r\n", "\n").replace(TIME, "$1.$2")

    private val TIME = Regex("""(\d\d:\d\d:\d\d),(\d{3})""")
}
