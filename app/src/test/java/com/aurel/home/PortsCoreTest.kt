package com.aurel.home

import org.junit.Assert.*
import org.junit.Test

class PortsCoreTest {
    @Test fun theUsualPortComesFirstUnlessAurelServerUsesItToo() {
        assertEquals(8097, PortsCore.order(8097, 0, shared = false).first())
        assertEquals(8098, PortsCore.order(8097, 0, shared = true).first())
        // Aurel Server was installed later: its port is given back to it.
        assertEquals(8098, PortsCore.order(8097, 8097, shared = true).first())
        assertEquals(8097, PortsCore.order(8097, 0, shared = true).last())
    }

    @Test fun thePortUsedBeforeIsKept() {
        assertEquals(8100, PortsCore.order(8097, 8100, shared = false).first())
        assertEquals(8100, PortsCore.order(8097, 8100, shared = true).first())
        assertEquals(10, PortsCore.order(8097, 8100, shared = true).toSet().size)
        // From a backup of something else.
        assertEquals(8097, PortsCore.order(8097, 22, shared = false).first())
    }

    @Test fun aTakenPortIsSteppedOver() {
        java.net.ServerSocket(0).use { taken ->
            val free = java.net.ServerSocket(0).use { it.localPort }
            val http = PortsCore.open(listOf(taken.localPort, free)) { p -> Http(p) { Response.ok() }.also { it.start() } }!!
            assertEquals(free, http.first)
            http.second.stop()
            assertNull(PortsCore.open(listOf(taken.localPort)) { p -> Http(p) { Response.ok() }.also { it.start() } })
        }
    }
}
