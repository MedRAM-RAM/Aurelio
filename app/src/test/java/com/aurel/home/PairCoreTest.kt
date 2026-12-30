package com.aurel.home

import org.junit.Assert.*
import org.junit.Test

class PairCoreTest {
    private var now = 1_000L
    private val desk = PairDesk { now }

    @Test fun onlyTheOwnerLetsADeviceIn() {
        val ask = desk.ask("Living room\u202E\n", "10.0.0.2")!!
        assertTrue(ask.code.matches(Regex("[0-9]{6}")))
        assertEquals("Living room", ask.device)
        assertNull(desk.find(ask.secret)!!.person)
        assertNull(desk.find(ask.code))
        assertTrue(desk.allow(ask.code, "owner"))
        assertEquals("owner", desk.find(ask.secret)!!.person)
        assertFalse(desk.allow(ask.code, "guest"))
        assertTrue(desk.waiting().isEmpty())
    }

    @Test fun aRefusedOrOldAskIsGone() {
        val refused = desk.ask("TV", "10.0.0.2")!!
        desk.refuse(refused.code)
        assertNull(desk.find(refused.secret))
        val old = desk.ask("TV", "10.0.0.2")!!
        now += PairDesk.LASTS_MS + 1
        assertFalse(desk.allow(old.code, "owner"))
        assertNull(desk.find(old.secret))
    }

    @Test fun oneDeviceWaitsOnceAndNotEverybodyAtOnce() {
        desk.ask("TV", "10.0.0.2")
        desk.ask("TV", "10.0.0.2")
        assertEquals(1, desk.waiting().size)
        for (i in 3..9) assertNotNull(desk.ask("TV", "10.0.0.$i"))
        assertNull(desk.ask("TV", "10.0.0.10"))
    }
}
