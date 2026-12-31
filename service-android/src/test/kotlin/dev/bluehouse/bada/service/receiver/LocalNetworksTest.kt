/*
 * Copyright 2026 Bada contributors.
 *
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package dev.bluehouse.bada.service.receiver

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test
import java.net.InetAddress

class LocalNetworksTest {
    private fun isLocal(
        multicast: Boolean,
        address: String,
    ) = LocalNetworks.isLocalNetwork(multicast, sequenceOf(InetAddress.getByName(address)))

    @Test
    fun `Wi-Fi and hotspot addresses count as a local network`() {
        assertThat(isLocal(multicast = true, address = "192.168.43.1")).isTrue()
        assertThat(isLocal(multicast = true, address = "10.0.0.5")).isTrue()
    }

    @Test
    fun `mobile data, loopback and IPv6-only interfaces do not`() {
        assertThat(isLocal(multicast = false, address = "10.151.64.86")).isFalse()
        assertThat(isLocal(multicast = true, address = "127.0.0.1")).isFalse()
        assertThat(isLocal(multicast = true, address = "fe80::1")).isFalse()
    }
}
