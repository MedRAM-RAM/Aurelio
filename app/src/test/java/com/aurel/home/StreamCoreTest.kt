package com.aurel.home

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.InetAddress

class StreamCoreTest {
    @After fun tidy() = StreamCore.forget()

    private fun ask(from: String?, vararg headers: Pair<String, String>) =
        Request("GET", "/", emptyMap(), headers.toMap(), "".byteInputStream(), 0, from?.let { InetAddress.getByName(it) })

    private fun watching(r: Request): Boolean {
        StreamCore.forget()
        val f = File.createTempFile("film", ".mkv").apply { writeBytes(ByteArray(200_000)) }
        try {
            val out = ByteArrayOutputStream()
            FileServe.serve(r, f).stream!!(out)
            assertEquals(200_000, out.size())
        } finally { f.delete() }
        return StreamCore.watching()
    }

    @Test fun anotherDeviceCountsAndThePhoneItselfDoesNot() {
        assertTrue(watching(ask("192.168.1.20")))
        assertFalse(watching(ask("127.0.0.1")))
        assertFalse(watching(ask(null)))
        assertTrue(watching(ask("127.0.0.1", StreamCore.SCREEN to "1")))
    }

    @Test fun endsAMinuteAfterTheLastBytes() {
        StreamCore.sent(1_000)
        assertTrue(StreamCore.watching(60_000))
        assertFalse(StreamCore.watching(61_000))
    }

    @Test fun theUsersLowerLimitStays() {
        assertEquals(0, StreamCore.cap(0, 300, false))
        assertEquals(300, StreamCore.cap(0, 300, true))
        assertEquals(100, StreamCore.cap(100, 300, true))
        assertEquals(300, StreamCore.cap(900, 300, true))
    }
}
