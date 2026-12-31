/*
 * Copyright 2026 Bada contributors.
 *
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package dev.bluehouse.bada.service.receiver

import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface

/**
 * Tells whether this device is on a network a nearby peer could share:
 * joined to Wi-Fi, or hosting a hotspot. The interfaces are read directly
 * because `ConnectivityManager` does not list a hotspot this device hosts.
 */
internal object LocalNetworks {
    fun isOnLocalNetwork(): Boolean =
        runCatching {
            NetworkInterface
                .getNetworkInterfaces()
                ?.asSequence()
                .orEmpty()
                .any { it.isUp && isLocalNetwork(it.supportsMulticast(), it.inetAddresses.asSequence()) }
        }.getOrDefault(false)

    /** mDNS needs multicast, which mobile-data interfaces do not offer, and a private IPv4 address. */
    fun isLocalNetwork(
        supportsMulticast: Boolean,
        addresses: Sequence<InetAddress>,
    ): Boolean = supportsMulticast && addresses.any { it is Inet4Address && it.isSiteLocalAddress }
}
