// Copyright 2026 Bada contributors. Licensed under Apache-2.0.
package dev.bluehouse.bada.discovery.wifi.hotspot

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import java.net.InetAddress

class AppClipGatewaySelectionTest {
    @Test
    fun `new hotspot address wins over existing station address`() {
        val station = InetAddress.getByName("192.168.1.2")
        val hotspot = InetAddress.getByName("192.168.49.1")
        assertEquals(hotspot, AndroidLocalOnlyHotspotController.selectGateway(listOf(station, hotspot), setOf(station)))
        assertNull(AndroidLocalOnlyHotspotController.selectGateway(listOf(station), setOf(station)))
        assertEquals(station, AndroidLocalOnlyHotspotController.selectGateway(listOf(station, hotspot), emptySet()))
    }
}
