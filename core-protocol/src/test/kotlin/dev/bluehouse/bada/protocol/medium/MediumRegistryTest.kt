/*
 * Copyright 2026 Bada contributors.
 *
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package dev.bluehouse.bada.protocol.medium

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class MediumRegistryTest {
    /**
     * Test fixture: a [MediumProvider] whose support state is
     * controllable from the test body.
     */
    private class FakeProvider(
        override val medium: Medium,
        var supported: Boolean = true,
        var preparedCredentials: UpgradePathCredentials? = null,
    ) : MediumProvider {
        var prepareCalls: Int = 0
            private set
        var prepareFailure: RuntimeException? = null

        override fun isSupported(): Boolean = supported

        override suspend fun prepareUpgrade(): UpgradePathCredentials? {
            prepareCalls++
            prepareFailure?.let { throw it }
            return preparedCredentials
        }
    }

    @Test
    fun `default registry advertises Wi-Fi LAN only`() {
        val supported = MediumRegistry.DefaultWifiLan.supportedMediums()
        assertThat(supported).containsExactly(Medium.WIFI_LAN)
    }

    @Test
    fun `default registry is not empty`() {
        // isEmpty() reports the registry's "no provider at all" state,
        // which the orchestrator uses as a cheap gate. The default
        // shipped Wi-Fi LAN provider counts.
        assertThat(MediumRegistry.DefaultWifiLan.isEmpty()).isFalse()
    }

    @Test
    fun `supportedMediums excludes providers reporting isSupported false`() {
        val wifi = FakeProvider(Medium.WIFI_LAN, supported = true)
        val direct = FakeProvider(Medium.WIFI_DIRECT, supported = false)
        val registry = MediumRegistry(listOf(wifi, direct))
        assertThat(registry.supportedMediums()).containsExactly(Medium.WIFI_LAN)
    }

    @Test
    fun `supportedMediums tracks runtime support flips`() {
        val direct = FakeProvider(Medium.WIFI_DIRECT, supported = true)
        val registry = MediumRegistry(listOf(direct))
        assertThat(registry.supportedMediums()).containsExactly(Medium.WIFI_DIRECT)
        direct.supported = false
        assertThat(registry.supportedMediums()).isEmpty()
    }

    @Test
    fun `supportedMediumsForCurrentTransport excludes Wi-Fi LAN off the LAN transport`() {
        val registry =
            MediumRegistry(
                listOf(
                    FakeProvider(Medium.WIFI_LAN),
                    FakeProvider(Medium.BLUETOOTH),
                ),
            )

        assertThat(registry.supportedMediumsForCurrentTransport(Medium.BLUETOOTH))
            .containsExactly(Medium.BLUETOOTH)
        assertThat(registry.supportedMediumsForCurrentTransport(Medium.WIFI_LAN))
            .containsExactly(Medium.WIFI_LAN, Medium.BLUETOOTH)
    }

    @Test
    fun `providerFor returns null for unregistered medium`() {
        val registry = MediumRegistry(listOf(FakeProvider(Medium.WIFI_LAN)))
        assertThat(registry.providerFor(Medium.BLE_L2CAP)).isNull()
    }

    @Test
    fun `duplicate provider for same medium is rejected`() {
        val ex =
            assertThrows<IllegalArgumentException> {
                MediumRegistry(
                    listOf(
                        FakeProvider(Medium.WIFI_LAN),
                        FakeProvider(Medium.WIFI_LAN),
                    ),
                )
            }
        assertThat(ex).hasMessageThat().contains("Duplicate")
    }

    @Test
    fun `selectBestUpgrade returns null when intersection is empty`() {
        val registry =
            MediumRegistry(
                listOf(
                    FakeProvider(Medium.WIFI_LAN),
                    FakeProvider(Medium.WIFI_DIRECT),
                ),
            )
        val pick = registry.selectBestUpgrade(setOf(Medium.BLUETOOTH))
        assertThat(pick).isNull()
    }

    @Test
    fun `selectBestUpgrade picks via ladder ordering`() {
        val registry =
            MediumRegistry(
                listOf(
                    FakeProvider(Medium.WIFI_LAN),
                    FakeProvider(Medium.WIFI_DIRECT),
                    FakeProvider(Medium.BLE_L2CAP),
                ),
                ladder =
                    MediumLadder(
                        listOf(
                            Medium.WIFI_DIRECT,
                            Medium.BLE_L2CAP,
                            Medium.WIFI_LAN,
                        ),
                    ),
            )
        val pick =
            registry.selectBestUpgrade(
                setOf(Medium.BLE_L2CAP, Medium.WIFI_LAN, Medium.WIFI_DIRECT),
            )
        assertThat(pick).isEqualTo(Medium.WIFI_DIRECT)
    }

    @Test
    fun `selectBestUpgrade respects a per-call ladder override`() {
        val registry =
            MediumRegistry(
                listOf(
                    FakeProvider(Medium.WIFI_LAN),
                    FakeProvider(Medium.WIFI_DIRECT),
                    FakeProvider(Medium.BLUETOOTH),
                ),
            )
        val override = MediumLadder(listOf(Medium.BLUETOOTH, Medium.WIFI_LAN))
        val pick =
            registry.selectBestUpgrade(
                peerSupported = setOf(Medium.WIFI_DIRECT, Medium.WIFI_LAN, Medium.BLUETOOTH),
                ladderOverride = override,
            )
        assertThat(pick).isEqualTo(Medium.BLUETOOTH)
    }

    @Test
    fun `selectBestUpgradeForCurrentTransport skips Wi-Fi LAN on Bluetooth bootstrap`() {
        val registry =
            MediumRegistry(
                listOf(
                    FakeProvider(Medium.WIFI_LAN),
                    FakeProvider(Medium.BLE_L2CAP),
                ),
                ladder =
                    MediumLadder(
                        listOf(
                            Medium.WIFI_LAN,
                            Medium.BLE_L2CAP,
                        ),
                    ),
            )

        val pick =
            registry.selectBestUpgradeForCurrentTransport(
                peerSupported = setOf(Medium.WIFI_LAN, Medium.BLE_L2CAP),
                currentMedium = Medium.BLUETOOTH,
            )

        assertThat(pick).isEqualTo(Medium.BLE_L2CAP)
    }

    @Test
    fun `selectBestUpgrade ignores peer-only mediums we do not support`() {
        // The local registry supports only Wi-Fi LAN; the peer
        // advertises a richer set. Intersection collapses back to
        // Wi-Fi LAN.
        val registry = MediumRegistry.DefaultWifiLan
        val pick =
            registry.selectBestUpgrade(
                setOf(Medium.WIFI_LAN, Medium.WIFI_DIRECT, Medium.BLUETOOTH),
            )
        assertThat(pick).isEqualTo(Medium.WIFI_LAN)
    }

    @Test
    fun `empty registry reports empty supported set`() {
        val registry = MediumRegistry()
        assertThat(registry.supportedMediums()).isEmpty()
        assertThat(registry.isEmpty()).isTrue()
        assertThat(registry.selectBestUpgrade(setOf(Medium.WIFI_LAN))).isNull()
    }

    @Test
    fun `prepareBestUpgrade returns first medium whose prepare succeeds`() =
        runTest {
            val direct =
                FakeProvider(
                    medium = Medium.WIFI_DIRECT,
                    preparedCredentials =
                        UpgradePathCredentials.WifiDirect(
                            ipAddress = byteArrayOf(192.toByte(), 168.toByte(), 49, 1),
                            port = 8443,
                            ssid = "DIRECT-aa-test",
                            passphrase = "secret",
                        ),
                )
            val lan = FakeProvider(Medium.WIFI_LAN)
            val registry =
                MediumRegistry(
                    providers = listOf(lan, direct),
                    ladder = MediumLadder(listOf(Medium.WIFI_DIRECT, Medium.WIFI_LAN)),
                )

            val prepared =
                registry.prepareBestUpgrade(
                    peerSupported = setOf(Medium.WIFI_DIRECT, Medium.WIFI_LAN),
                )

            assertThat(prepared).isInstanceOf(PreparedUpgradeSelection.Upgrade::class.java)
            val upgrade = prepared as PreparedUpgradeSelection.Upgrade
            assertThat(upgrade.medium).isEqualTo(Medium.WIFI_DIRECT)
            assertThat(direct.prepareCalls).isEqualTo(1)
        }

    @Test
    fun `prepareBestUpgrade falls back to Wi-Fi LAN when Wi-Fi Direct setup fails`() =
        runTest {
            val direct = FakeProvider(medium = Medium.WIFI_DIRECT, preparedCredentials = null)
            val lan = FakeProvider(Medium.WIFI_LAN)
            val registry =
                MediumRegistry(
                    providers = listOf(lan, direct),
                    ladder = MediumLadder(listOf(Medium.WIFI_DIRECT, Medium.WIFI_LAN)),
                )

            val prepared =
                registry.prepareBestUpgrade(
                    peerSupported = setOf(Medium.WIFI_DIRECT, Medium.WIFI_LAN),
                )

            assertThat(prepared).isEqualTo(PreparedUpgradeSelection.StayOnCurrentMedium)
            assertThat(direct.prepareCalls).isEqualTo(1)
            assertThat(lan.prepareCalls).isEqualTo(0)
        }

    @Test
    fun `prepareBestUpgrade falls back when a higher-priority provider throws`() =
        runTest {
            val direct =
                FakeProvider(medium = Medium.WIFI_DIRECT).apply {
                    prepareFailure = IllegalStateException("simulated bring-up crash")
                }
            val lan = FakeProvider(Medium.WIFI_LAN)
            val registry =
                MediumRegistry(
                    providers = listOf(lan, direct),
                    ladder = MediumLadder(listOf(Medium.WIFI_DIRECT, Medium.WIFI_LAN)),
                )

            val prepared =
                registry.prepareBestUpgrade(
                    peerSupported = setOf(Medium.WIFI_DIRECT, Medium.WIFI_LAN),
                )

            assertThat(prepared).isEqualTo(PreparedUpgradeSelection.StayOnCurrentMedium)
            assertThat(direct.prepareCalls).isEqualTo(1)
            assertThat(lan.prepareCalls).isEqualTo(0)
        }

    @Test
    fun `prepareBestUpgradeForCurrentTransport skips Wi-Fi LAN on Bluetooth bootstrap`() =
        runTest {
            val lan = FakeProvider(Medium.WIFI_LAN)
            val bleL2cap =
                FakeProvider(
                    medium = Medium.BLE_L2CAP,
                    preparedCredentials = UpgradePathCredentials.Generic(Medium.BLE_L2CAP),
                )
            val registry =
                MediumRegistry(
                    providers = listOf(lan, bleL2cap),
                    ladder = MediumLadder(listOf(Medium.WIFI_LAN, Medium.BLE_L2CAP)),
                )

            val prepared =
                registry.prepareBestUpgradeForCurrentTransport(
                    peerSupported = setOf(Medium.WIFI_LAN, Medium.BLE_L2CAP),
                    currentMedium = Medium.BLUETOOTH,
                )

            assertThat(prepared).isInstanceOf(PreparedUpgradeSelection.Upgrade::class.java)
            val upgrade = prepared as PreparedUpgradeSelection.Upgrade
            assertThat(upgrade.medium).isEqualTo(Medium.BLE_L2CAP)
            assertThat(lan.prepareCalls).isEqualTo(0)
            assertThat(bleL2cap.prepareCalls).isEqualTo(1)
        }

    @Test
    fun `prepareBestUpgradeForCurrentTransport never offers the current medium`() =
        runTest {
            // Wi-Fi Direct cannot prepare (the receiver has Wi-Fi off), and
            // the only rung left is the BLE_L2CAP bootstrap itself. Offering
            // it makes the sender try to adopt a second transport for the
            // medium it is already on (#347 field run).
            val direct = FakeProvider(medium = Medium.WIFI_DIRECT, preparedCredentials = null)
            val bleL2cap =
                FakeProvider(
                    medium = Medium.BLE_L2CAP,
                    preparedCredentials = UpgradePathCredentials.Generic(Medium.BLE_L2CAP),
                )
            val registry =
                MediumRegistry(
                    providers = listOf(direct, bleL2cap),
                    ladder = MediumLadder(listOf(Medium.WIFI_DIRECT, Medium.BLE_L2CAP)),
                )

            val prepared =
                registry.prepareBestUpgradeForCurrentTransport(
                    peerSupported = setOf(Medium.WIFI_DIRECT, Medium.BLE_L2CAP),
                    currentMedium = Medium.BLE_L2CAP,
                )

            assertThat(prepared).isNull()
            assertThat(direct.prepareCalls).isEqualTo(1)
            assertThat(bleL2cap.prepareCalls).isEqualTo(0)
        }
}
