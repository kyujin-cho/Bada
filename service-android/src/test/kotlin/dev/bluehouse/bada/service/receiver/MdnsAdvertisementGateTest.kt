/*
 * Copyright 2026 Bada contributors.
 *
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package dev.bluehouse.bada.service.receiver

import com.google.common.truth.Truth.assertThat
import dev.bluehouse.bada.discovery.AdvertiseHandle
import dev.bluehouse.bada.discovery.ble.ScanActivity
import dev.bluehouse.bada.discovery.diagnostics.DiagnosticLog
import dev.bluehouse.bada.protocol.endpoint.DeviceType
import dev.bluehouse.bada.protocol.endpoint.EndpointInfo
import dev.bluehouse.bada.protocol.medium.MediumRegistry
import dev.bluehouse.bada.protocol.payload.FileDestinationFactory
import dev.bluehouse.bada.protocol.payload.TempFileDestinationFactory
import dev.bluehouse.bada.protocol.server.TcpReceiverServer
import dev.bluehouse.bada.protocol.transport.ConnectedTransport
import dev.bluehouse.bada.protocol.transport.InitialControlServer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.net.InetAddress
import java.security.SecureRandom

/**
 * JVM unit tests for [MdnsAdvertisementGate] (#34).
 *
 * The gate logic is exercised against:
 *  * a real (loopback-bound) [TcpReceiverServer] hosted in a
 *    [ReceiverSession] constructed with `advertiseGated = true`,
 *  * a [RecordingAdvertiser] that captures publish/unpublish via
 *    `AdvertiseHandle.close()`,
 *  * three [MutableStateFlow]s for BLE activity, manual override, and
 *    QR session — driven directly from the test.
 *
 * The 30-second debounce window is exercised via `runTest`'s virtual
 * scheduler — `advanceTimeBy` lets us cross the threshold deterministically
 * without sleeping.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@Suppress("LargeClass")
class MdnsAdvertisementGateTest {
    @BeforeEach
    fun setUp() {
        ReceiverAdvertisementStateHolder.setAdvertising(false)
    }

    @AfterEach
    fun tearDown() {
        ReceiverAdvertisementStateHolder.setAdvertising(false)
    }

    @Test
    fun `idle activity at boot does not publish`() =
        runTest {
            val advertiser = RecordingAdvertiser()
            val session = startedGatedSession(advertiser = advertiser)
            val ble = MutableStateFlow<ScanActivity>(ScanActivity.Idle)
            val override = MutableStateFlow(false)
            val qr = MutableStateFlow(false)

            val gate =
                MdnsAdvertisementGate(
                    session = session,
                    bleActivity = ble,
                    alwaysVisibleOverride = override,
                    qrSessionActive = qr,
                )
            gate.start(this)
            advanceUntilIdle()

            assertThat(advertiser.calls).isEmpty()
            assertThat(session.isAdvertising).isFalse()

            gate.stop()
            session.stop()
        }

    @Test
    fun `BLE active publishes immediately`() =
        runTest {
            val advertiser = RecordingAdvertiser()
            val session = startedGatedSession(advertiser = advertiser)
            val ble = MutableStateFlow<ScanActivity>(ScanActivity.Idle)
            val override = MutableStateFlow(false)
            val qr = MutableStateFlow(false)

            val gate =
                MdnsAdvertisementGate(
                    session = session,
                    bleActivity = ble,
                    alwaysVisibleOverride = override,
                    qrSessionActive = qr,
                )
            gate.start(this)
            advanceUntilIdle()

            ble.value = ScanActivity.Active(lastSeenAtMillis = 1_000L)
            advanceUntilIdle()

            assertThat(advertiser.calls).hasSize(1)
            assertThat(session.isAdvertising).isTrue()
            assertThat(advertiser.calls[0].handle.isActive).isTrue()

            gate.stop()
            session.stop()
        }

    @Test
    fun `BLE active then idle holds publish for 30s before unpublishing`() =
        runTest {
            val advertiser = RecordingAdvertiser()
            val session = startedGatedSession(advertiser = advertiser)
            val ble = MutableStateFlow<ScanActivity>(ScanActivity.Idle)
            val override = MutableStateFlow(false)
            val qr = MutableStateFlow(false)

            val gate =
                MdnsAdvertisementGate(
                    session = session,
                    bleActivity = ble,
                    alwaysVisibleOverride = override,
                    qrSessionActive = qr,
                    debounceIdleMillis = 30_000L,
                )
            gate.start(this)
            advanceUntilIdle()

            ble.value = ScanActivity.Active(lastSeenAtMillis = 1_000L)
            advanceUntilIdle()
            assertThat(session.isAdvertising).isTrue()

            // Flip back to idle: the advertisement must remain up for at
            // least the debounce window. Use `advanceTimeBy` (NOT
            // `advanceUntilIdle` — that would jump forward to the
            // debounce timer's scheduled fire time).
            ble.value = ScanActivity.Idle
            // First a small advance to flush the StateFlow emission
            // through the collector so the debounce timer is actually
            // scheduled.
            advanceTimeBy(1L)
            advanceTimeBy(29_998L)
            assertThat(session.isAdvertising).isTrue()

            // Cross the 30-s threshold — the gate unpublishes.
            advanceTimeBy(10L)
            advanceUntilIdle()
            assertThat(session.isAdvertising).isFalse()
            assertThat(advertiser.calls[0].handle.isActive).isFalse()

            gate.stop()
            session.stop()
        }

    @Test
    fun `flapping BLE pulse keeps advertisement up`() =
        runTest {
            val advertiser = RecordingAdvertiser()
            val session = startedGatedSession(advertiser = advertiser)
            val ble = MutableStateFlow<ScanActivity>(ScanActivity.Idle)
            val override = MutableStateFlow(false)
            val qr = MutableStateFlow(false)

            val gate =
                MdnsAdvertisementGate(
                    session = session,
                    bleActivity = ble,
                    alwaysVisibleOverride = override,
                    qrSessionActive = qr,
                    debounceIdleMillis = 30_000L,
                )
            gate.start(this)
            advanceUntilIdle()

            ble.value = ScanActivity.Active(lastSeenAtMillis = 1_000L)
            advanceUntilIdle()
            assertThat(session.isAdvertising).isTrue()

            // Idle for 20s — within the debounce window. Use
            // advanceTimeBy (NOT advanceUntilIdle, which would jump to
            // the debounce timer's scheduled fire time).
            ble.value = ScanActivity.Idle
            advanceTimeBy(1L)
            advanceTimeBy(20_000L)
            assertThat(session.isAdvertising).isTrue()

            // Active again before the timer fires; the pending unpublish
            // must be cancelled so a long idle stretch later does not
            // accidentally tear the advertisement down.
            ble.value = ScanActivity.Active(lastSeenAtMillis = 21_000L)
            advanceTimeBy(1L)

            // Wait long enough that, if the original timer were still
            // armed, it would have fired. With the cancel + new Active
            // signal, no debounce is in flight, so advanceUntilIdle
            // doesn't have any pending future-time tasks to consume.
            advanceTimeBy(15_000L)
            advanceUntilIdle()

            // Still up: the only AdvertiseHandle is the original one
            // and it remains active.
            assertThat(session.isAdvertising).isTrue()
            assertThat(advertiser.calls).hasSize(1)
            assertThat(advertiser.calls[0].handle.isActive).isTrue()

            gate.stop()
            session.stop()
        }

    @Test
    fun `manual override forces publish without BLE pulse`() =
        runTest {
            val advertiser = RecordingAdvertiser()
            val session = startedGatedSession(advertiser = advertiser)
            val ble = MutableStateFlow<ScanActivity>(ScanActivity.Idle)
            val override = MutableStateFlow(false)
            val qr = MutableStateFlow(false)

            val gate =
                MdnsAdvertisementGate(
                    session = session,
                    bleActivity = ble,
                    alwaysVisibleOverride = override,
                    qrSessionActive = qr,
                )
            gate.start(this)
            advanceUntilIdle()
            assertThat(session.isAdvertising).isFalse()

            override.value = true
            advanceUntilIdle()
            assertThat(session.isAdvertising).isTrue()

            // Override flipped off: gate schedules the debounced unpublish.
            // advanceUntilIdle would jump to the timer's fire time anyway,
            // so use it here to deterministically reach the unpublish.
            override.value = false
            advanceUntilIdle()
            assertThat(session.isAdvertising).isFalse()

            gate.stop()
            session.stop()
        }

    @Test
    fun `QR session forces publish and bypasses gating`() =
        runTest {
            val advertiser = RecordingAdvertiser()
            val session = startedGatedSession(advertiser = advertiser)
            val ble = MutableStateFlow<ScanActivity>(ScanActivity.Idle)
            val override = MutableStateFlow(false)
            val qr = MutableStateFlow(false)

            val gate =
                MdnsAdvertisementGate(
                    session = session,
                    bleActivity = ble,
                    alwaysVisibleOverride = override,
                    qrSessionActive = qr,
                )
            gate.start(this)
            advanceUntilIdle()
            assertThat(session.isAdvertising).isFalse()

            qr.value = true
            advanceUntilIdle()
            assertThat(session.isAdvertising).isTrue()

            // Even after the configured idle window passes the
            // advertisement stays up because QR is still active.
            // No debounce is scheduled (shouldPublish is true), so
            // advanceUntilIdle has nothing to consume past current time.
            advanceTimeBy(60_000L)
            advanceUntilIdle()
            assertThat(session.isAdvertising).isTrue()

            qr.value = false
            advanceUntilIdle()
            assertThat(session.isAdvertising).isFalse()

            gate.stop()
            session.stop()
        }

    @Test
    fun `override stays publish when BLE goes idle`() =
        runTest {
            val advertiser = RecordingAdvertiser()
            val session = startedGatedSession(advertiser = advertiser)
            val ble = MutableStateFlow<ScanActivity>(ScanActivity.Idle)
            val override = MutableStateFlow(true)
            val qr = MutableStateFlow(false)

            val gate =
                MdnsAdvertisementGate(
                    session = session,
                    bleActivity = ble,
                    alwaysVisibleOverride = override,
                    qrSessionActive = qr,
                )
            gate.start(this)
            advanceUntilIdle()
            assertThat(session.isAdvertising).isTrue()

            // BLE flips active then idle; advertisement must stay up
            // because the override is still true.
            ble.value = ScanActivity.Active(lastSeenAtMillis = 1_000L)
            advanceUntilIdle()
            ble.value = ScanActivity.Idle
            advanceTimeBy(60_000L)
            advanceUntilIdle()
            assertThat(session.isAdvertising).isTrue()

            gate.stop()
            session.stop()
        }

    @Test
    fun `gate stop does not unpublish in-flight advertisement`() =
        runTest {
            val advertiser = RecordingAdvertiser()
            val session = startedGatedSession(advertiser = advertiser)
            val ble = MutableStateFlow<ScanActivity>(ScanActivity.Active(lastSeenAtMillis = 1_000L))
            val override = MutableStateFlow(false)
            val qr = MutableStateFlow(false)

            val gate =
                MdnsAdvertisementGate(
                    session = session,
                    bleActivity = ble,
                    alwaysVisibleOverride = override,
                    qrSessionActive = qr,
                )
            gate.start(this)
            advanceUntilIdle()
            assertThat(session.isAdvertising).isTrue()

            gate.stop()
            advanceUntilIdle()
            // Stopping the gate does not in itself tear the advertisement
            // down; the session's stop() owns that order.
            assertThat(session.isAdvertising).isTrue()

            session.stop()
            assertThat(session.isAdvertising).isFalse()
        }

    @Test
    fun `gate start is idempotent`() =
        runTest {
            val advertiser = RecordingAdvertiser()
            val session = startedGatedSession(advertiser = advertiser)
            val ble = MutableStateFlow<ScanActivity>(ScanActivity.Active(lastSeenAtMillis = 1_000L))
            val override = MutableStateFlow(false)
            val qr = MutableStateFlow(false)

            val gate =
                MdnsAdvertisementGate(
                    session = session,
                    bleActivity = ble,
                    alwaysVisibleOverride = override,
                    qrSessionActive = qr,
                )
            gate.start(this)
            gate.start(this)
            advanceUntilIdle()

            // Only one publish call regardless of how many times start()
            // was invoked.
            assertThat(advertiser.calls).hasSize(1)

            gate.stop()
            session.stop()
        }

    @Test
    fun `BLE broadcaster starts and stops in lock-step with mDNS publish`() =
        runTest {
            val advertiser = RecordingAdvertiser()
            val session = startedGatedSession(advertiser = advertiser)
            val ble = MutableStateFlow<ScanActivity>(ScanActivity.Idle)
            val override = MutableStateFlow(false)
            val qr = MutableStateFlow(false)
            val broadcaster = RecordingBleBroadcaster()

            val gate =
                MdnsAdvertisementGate(
                    session = session,
                    bleActivity = ble,
                    alwaysVisibleOverride = override,
                    qrSessionActive = qr,
                    debounceIdleMillis = 30_000L,
                    bleBroadcaster = broadcaster,
                )
            gate.start(this)
            advanceUntilIdle()
            // Idle at boot: BLE advertise stays off.
            assertThat(broadcaster.startCount).isEqualTo(0)

            // Pulse activity flips publish on; BLE must start in lock-step.
            ble.value = ScanActivity.Active(lastSeenAtMillis = 1_000L)
            advanceUntilIdle()
            assertThat(session.isAdvertising).isTrue()
            assertThat(broadcaster.startCount).isEqualTo(1)

            // Idle again: 30 s debounce holds both channels up. Use
            // advanceTimeBy to step through the debounce — advanceUntilIdle
            // would jump straight to the timer's fire time.
            ble.value = ScanActivity.Idle
            advanceTimeBy(1L)
            advanceTimeBy(29_998L)
            assertThat(session.isAdvertising).isTrue()
            assertThat(broadcaster.stopCount).isEqualTo(0)

            // Cross the debounce threshold: both channels unpublish
            // together.
            advanceTimeBy(10L)
            advanceUntilIdle()
            assertThat(session.isAdvertising).isFalse()
            assertThat(broadcaster.stopCount).isAtLeast(1)

            gate.stop()
            session.stop()
        }

    @Test
    fun `a BLE hold publishes mDNS alone and starts BLE when released`() =
        runTest {
            val advertiser = RecordingAdvertiser()
            val session = startedGatedSession(advertiser = advertiser)
            val broadcaster = RecordingBleBroadcaster()
            val held = MutableStateFlow(true)
            val gate =
                MdnsAdvertisementGate(
                    session = session,
                    bleActivity = MutableStateFlow(ScanActivity.Idle),
                    alwaysVisibleOverride = MutableStateFlow(false),
                    qrSessionActive = MutableStateFlow(true),
                    bleHeld = held,
                    bleBroadcaster = broadcaster,
                )
            gate.start(this)
            advanceUntilIdle()

            assertThat(session.isAdvertising).isTrue()
            assertThat(broadcaster.startCount).isEqualTo(0)

            held.value = false
            advanceUntilIdle()
            assertThat(broadcaster.startCount).isAtLeast(1)
            assertThat(broadcaster.stopCount).isEqualTo(0)

            // A new scan while BLE is up takes BLE down again; mDNS stays.
            held.value = true
            advanceUntilIdle()
            assertThat(broadcaster.stopCount).isEqualTo(1)
            assertThat(session.isAdvertising).isTrue()

            gate.stop()
            session.stop()
        }

    @Test
    fun `outbound veto stops BLE advertise immediately bypassing debounce`() =
        runTest {
            val advertiser = RecordingAdvertiser()
            val session = startedGatedSession(advertiser = advertiser)
            val ble = MutableStateFlow<ScanActivity>(ScanActivity.Active(lastSeenAtMillis = 1_000L))
            val override = MutableStateFlow(false)
            val qr = MutableStateFlow(false)
            val outbound = MutableStateFlow(false)
            val broadcaster = RecordingBleBroadcaster()

            val gate =
                MdnsAdvertisementGate(
                    session = session,
                    bleActivity = ble,
                    alwaysVisibleOverride = override,
                    qrSessionActive = qr,
                    outboundSessionActive = outbound,
                    debounceIdleMillis = 30_000L,
                    bleBroadcaster = broadcaster,
                )
            gate.start(this)
            advanceUntilIdle()
            // Active pulse + no outbound: both channels advertising.
            assertThat(session.isAdvertising).isTrue()
            assertThat(ReceiverAdvertisementStateHolder.isAdvertising).isTrue()
            assertThat(broadcaster.startCount).isAtLeast(1)
            val baselineStops = broadcaster.stopCount

            // Outbound flips on: must immediately tear down both
            // channels, not waiting on the debounce.
            outbound.value = true
            advanceUntilIdle()
            assertThat(session.isAdvertising).isFalse()
            assertThat(ReceiverAdvertisementStateHolder.isAdvertising).isFalse()
            assertThat(broadcaster.stopCount).isGreaterThan(baselineStops)

            gate.stop()
            session.stop()
        }

    @Test
    fun `receiver advertisement holder waits until unpublish is observed`() =
        runTest {
            ReceiverAdvertisementStateHolder.setAdvertising(true)

            val observed =
                async {
                    ReceiverAdvertisementStateHolder.awaitNotAdvertising(timeoutMillis = 1_000L)
                }
            runCurrent()
            assertThat(observed.isCompleted).isFalse()

            ReceiverAdvertisementStateHolder.setAdvertising(false)

            assertThat(observed.await()).isTrue()
        }

    @Test
    fun `BLE broadcaster throwing on start is swallowed and mDNS still publishes`() =
        runTest {
            val advertiser = RecordingAdvertiser()
            val session = startedGatedSession(advertiser = advertiser)
            val ble = MutableStateFlow<ScanActivity>(ScanActivity.Idle)
            val override = MutableStateFlow(false)
            val qr = MutableStateFlow(false)

            // A broadcaster whose start() throws — should be swallowed by
            // startBleSafely so the gate's mDNS publish path is unaffected.
            val throwingBroadcaster =
                object : BleVisibilityBroadcaster {
                    override fun start(): Boolean = error("synthetic BLE advertise failure")

                    override fun stop() = Unit
                }

            val gate =
                MdnsAdvertisementGate(
                    session = session,
                    bleActivity = ble,
                    alwaysVisibleOverride = override,
                    qrSessionActive = qr,
                    bleBroadcaster = throwingBroadcaster,
                )
            gate.start(this)
            advanceUntilIdle()

            override.value = true
            advanceUntilIdle()

            // mDNS must have published despite the BLE broadcaster throwing.
            assertThat(session.isAdvertising).isTrue()
            assertThat(advertiser.calls).hasSize(1)

            gate.stop()
            session.stop()
        }

    @Test
    fun `BLE broadcaster starts even when mDNS publish fails`() =
        runTest {
            val session = startedGatedSession(advertiser = ThrowingAdvertiser())
            val ble = MutableStateFlow<ScanActivity>(ScanActivity.Idle)
            val override = MutableStateFlow(true)
            val qr = MutableStateFlow(false)
            val broadcaster = RecordingBleBroadcaster()

            val gate =
                MdnsAdvertisementGate(
                    session = session,
                    bleActivity = ble,
                    alwaysVisibleOverride = override,
                    qrSessionActive = qr,
                    bleBroadcaster = broadcaster,
                )
            gate.start(this)
            runCurrent()

            assertThat(session.isAdvertising).isFalse()
            assertThat(broadcaster.startCount).isAtLeast(1)

            override.value = false
            advanceUntilIdle()
            assertThat(broadcaster.stopCount).isEqualTo(1)

            gate.stop()
            session.stop()
        }

    @Test
    fun `mDNS publish retries until success while publish signal remains active`() =
        runTest {
            val advertiser = FailThenSucceedAdvertiser(failuresBeforeSuccess = 2)
            val session = startedGatedSession(advertiser = advertiser)
            val ble = MutableStateFlow<ScanActivity>(ScanActivity.Idle)
            val override = MutableStateFlow(true)
            val qr = MutableStateFlow(false)

            val gate =
                MdnsAdvertisementGate(
                    session = session,
                    bleActivity = ble,
                    alwaysVisibleOverride = override,
                    qrSessionActive = qr,
                    publishRetryDelayMillis = 1_000L,
                )
            gate.start(this)
            advanceUntilIdle()

            assertThat(advertiser.attempts).isEqualTo(3)
            assertThat(advertiser.calls).hasSize(1)
            assertThat(session.isAdvertising).isTrue()

            gate.stop()
            session.stop()
        }

    @Test
    fun `initial control starts before BLE broadcaster and mDNS publish`() =
        runTest {
            val order = mutableListOf<String>()
            val initialControl =
                object : InitialControlServer {
                    private var active = false

                    override val isActive: Boolean
                        get() = active

                    override fun start(
                        endpointInfo: EndpointInfo,
                        acceptTransport: (ConnectedTransport) -> Unit,
                    ): Boolean {
                        order += "initial-control"
                        active = true
                        return true
                    }

                    override fun stop() {
                        active = false
                    }
                }
            val advertiser =
                object : DiscoveryAdvertiser {
                    override fun advertise(
                        endpointInfo: EndpointInfo,
                        port: Int,
                    ): AdvertiseHandle {
                        order += "mdns"
                        return FakeAdvertiseHandle(port = port)
                    }
                }
            val broadcaster =
                object : BleVisibilityBroadcaster {
                    override fun start(): Boolean {
                        order += "ble"
                        return true
                    }

                    override fun stop() = Unit
                }
            val session =
                startedGatedSession(
                    advertiser = advertiser,
                    initialControlServers = listOf(initialControl),
                )
            val ble = MutableStateFlow<ScanActivity>(ScanActivity.Active(lastSeenAtMillis = 1_000L))
            val override = MutableStateFlow(false)
            val qr = MutableStateFlow(false)

            val gate =
                MdnsAdvertisementGate(
                    session = session,
                    bleActivity = ble,
                    alwaysVisibleOverride = override,
                    qrSessionActive = qr,
                    bleBroadcaster = broadcaster,
                )
            gate.start(this)
            advanceUntilIdle()

            assertThat(order.take(3)).containsExactly("initial-control", "ble", "mdns").inOrder()

            gate.stop()
            session.stop()
        }

    @Test
    fun `repeated BLE pulse sightings log advertise start only once`() =
        runTest {
            val advertiser = RecordingAdvertiser()
            val session = startedGatedSession(advertiser = advertiser)
            val ble = MutableStateFlow<ScanActivity>(ScanActivity.Idle)
            val override = MutableStateFlow(false)
            val qr = MutableStateFlow(false)
            val broadcaster = RecordingBleBroadcaster()

            val gate =
                MdnsAdvertisementGate(
                    session = session,
                    bleActivity = ble,
                    alwaysVisibleOverride = override,
                    qrSessionActive = qr,
                    bleBroadcaster = broadcaster,
                )
            gate.start(this)
            advanceUntilIdle()
            val baseline = diagnosticCount("BLE pulse advertise started")

            // Every BLE pulse sighting re-publishes ScanActivity.Active
            // with a fresh timestamp, so each is a distinct StateFlow
            // value the gate re-applies on (#262). The broadcaster is
            // still invoked each time (its production implementation is
            // an identity-unchanged no-op), but the diagnostics line must
            // be logged only on the transition.
            repeat(20) { i ->
                ble.value = ScanActivity.Active(lastSeenAtMillis = 1_000L + i)
                advanceUntilIdle()
            }

            assertThat(broadcaster.startCount).isEqualTo(20)
            assertThat(diagnosticCount("BLE pulse advertise started") - baseline).isEqualTo(1)

            gate.stop()
            session.stop()
        }

    @Test
    fun `BLE advertise start is logged again after a stop transition`() =
        runTest {
            val advertiser = RecordingAdvertiser()
            val session = startedGatedSession(advertiser = advertiser)
            val ble = MutableStateFlow<ScanActivity>(ScanActivity.Idle)
            val override = MutableStateFlow(false)
            val qr = MutableStateFlow(false)
            val broadcaster = RecordingBleBroadcaster()

            val gate =
                MdnsAdvertisementGate(
                    session = session,
                    bleActivity = ble,
                    alwaysVisibleOverride = override,
                    qrSessionActive = qr,
                    debounceIdleMillis = 30_000L,
                    bleBroadcaster = broadcaster,
                )
            gate.start(this)
            advanceUntilIdle()
            val baseline = diagnosticCount("BLE pulse advertise started")

            // First up transition: logged.
            ble.value = ScanActivity.Active(lastSeenAtMillis = 1_000L)
            advanceUntilIdle()
            assertThat(diagnosticCount("BLE pulse advertise started") - baseline).isEqualTo(1)

            // Idle past the debounce: both channels torn down.
            ble.value = ScanActivity.Idle
            advanceTimeBy(1L)
            advanceTimeBy(30_010L)
            advanceUntilIdle()
            assertThat(broadcaster.stopCount).isAtLeast(1)

            // Second up transition after the stop: logged again — the
            // dedupe suppresses repeats, not transitions.
            ble.value = ScanActivity.Active(lastSeenAtMillis = 50_000L)
            advanceUntilIdle()
            assertThat(diagnosticCount("BLE pulse advertise started") - baseline).isEqualTo(2)

            gate.stop()
            session.stop()
        }

    @Test
    fun `failed publish is not re-attempted per pulse and logs a throttled summary line`() =
        runTest {
            val advertiser = FailThenSucceedAdvertiser(failuresBeforeSuccess = Int.MAX_VALUE)
            val session = startedGatedSession(advertiser = advertiser)
            val ble = MutableStateFlow<ScanActivity>(ScanActivity.Idle)
            val override = MutableStateFlow(false)
            val qr = MutableStateFlow(false)
            var fakeNow = 0L

            val gate =
                MdnsAdvertisementGate(
                    session = session,
                    bleActivity = ble,
                    alwaysVisibleOverride = override,
                    qrSessionActive = qr,
                    publishRetryDelayMillis = 5_000L,
                    wallClockMillis = { fakeNow },
                )
            gate.start(this)
            runCurrent()
            val failBaseline = diagnosticCount("publish: failed (decision=")
            val stackBaseline = diagnosticCount("\tat ")

            ble.value = ScanActivity.Active(lastSeenAtMillis = 1_000L)
            runCurrent()
            assertThat(advertiser.attempts).isEqualTo(1)

            // Ten more pulse sightings inside the retry window: the
            // 2-s-blocking NsdManager registration must NOT be re-attempted
            // per pulse — the scheduled retry owns the cadence (#262).
            repeat(10) { i ->
                ble.value = ScanActivity.Active(lastSeenAtMillis = 2_000L + i)
                runCurrent()
            }
            assertThat(advertiser.attempts).isEqualTo(1)

            // Exactly one summary line, and no stack trace frames.
            assertThat(diagnosticCount("publish: failed (decision=") - failBaseline).isEqualTo(1)
            assertThat(diagnosticCount("\tat ") - stackBaseline).isEqualTo(0)

            // The scheduled retry still fires and re-attempts...
            advanceTimeBy(5_001L)
            runCurrent()
            assertThat(advertiser.attempts).isEqualTo(2)
            // ...but its identical failure stays throttled.
            assertThat(diagnosticCount("publish: failed (decision=") - failBaseline).isEqualTo(1)

            // Past the throttle window the failure logs again (one line).
            fakeNow += MdnsAdvertisementGate.FAILURE_LOG_THROTTLE_MILLIS + 1
            advanceTimeBy(5_001L)
            runCurrent()
            assertThat(advertiser.attempts).isEqualTo(3)
            assertThat(diagnosticCount("publish: failed (decision=") - failBaseline).isEqualTo(2)
            assertThat(diagnosticCount("\tat ") - stackBaseline).isEqualTo(0)

            // Dropping the publish signal cancels the pending retry so the
            // test scheduler quiesces.
            ble.value = ScanActivity.Idle
            advanceUntilIdle()
            assertThat(advertiser.attempts).isEqualTo(3)

            gate.stop()
            session.stop()
        }

    @Test
    fun `decision change re-attempts publish immediately despite pending retry`() =
        runTest {
            val advertiser = FailThenSucceedAdvertiser(failuresBeforeSuccess = 1)
            val session = startedGatedSession(advertiser = advertiser)
            val ble = MutableStateFlow<ScanActivity>(ScanActivity.Idle)
            val override = MutableStateFlow(false)
            val qr = MutableStateFlow(false)

            val gate =
                MdnsAdvertisementGate(
                    session = session,
                    bleActivity = ble,
                    alwaysVisibleOverride = override,
                    qrSessionActive = qr,
                    publishRetryDelayMillis = 5_000L,
                )
            gate.start(this)
            runCurrent()

            ble.value = ScanActivity.Active(lastSeenAtMillis = 1_000L)
            runCurrent()
            assertThat(advertiser.attempts).isEqualTo(1)
            assertThat(session.isAdvertising).isFalse()

            // A different decision (override flips on) must not wait for
            // the retry timer.
            override.value = true
            runCurrent()
            assertThat(advertiser.attempts).isEqualTo(2)
            assertThat(session.isAdvertising).isTrue()

            gate.stop()
            session.stop()
        }

    // --------------------------------------------------------------
    // Helpers
    // --------------------------------------------------------------

    /**
     * Count DiagnosticLog ring-buffer lines containing [marker]. The
     * buffer is process-global, so callers snapshot a baseline first and
     * assert on the delta.
     */
    private fun diagnosticCount(marker: String): Int = DiagnosticLog.dumpRecent().lines().count { it.contains(marker) }

    /**
     * Build a [ReceiverSession] configured with `advertiseGated = true`,
     * start it (so the TCP listener binds), and return it ready for the
     * gate to drive publish/unpublish against.
     */
    private fun startedGatedSession(
        advertiser: DiscoveryAdvertiser,
        initialControlServers: List<InitialControlServer> = emptyList(),
    ): ReceiverSession {
        val session =
            ReceiverSession(
                tcpServerFactory =
                    object : TcpServerFactory {
                        override fun create(
                            scope: CoroutineScope,
                            factoryProvider: () -> FileDestinationFactory,
                            secureRandomProvider: () -> SecureRandom,
                            mediumRegistry: MediumRegistry,
                        ): TcpReceiverServer =
                            TcpReceiverServer(
                                parentScope = scope,
                                factoryProvider = factoryProvider,
                                secureRandomProvider = secureRandomProvider,
                                mediumRegistry = mediumRegistry,
                                bindAddress = InetAddress.getLoopbackAddress(),
                            )
                    },
                advertiser = advertiser,
                factoryProvider = { TempFileDestinationFactory() },
                endpointInfo = sampleEndpointInfo(),
                initialControlServers = initialControlServers,
                advertiseGated = true,
            )
        runBlocking { session.start() }
        return session
    }

    private fun sampleEndpointInfo(): EndpointInfo =
        EndpointInfo(
            version = 1,
            hidden = false,
            deviceType = DeviceType.PHONE,
            reserved = false,
            metadata = ByteArray(EndpointInfo.METADATA_LEN) { it.toByte() },
            deviceName = "Gate Test",
            tlvRecords = emptyList(),
        )

    /**
     * Recording [DiscoveryAdvertiser] that captures every advertise call
     * and produces a fake [AdvertiseHandle] tracking active state. Same
     * shape as the recorder in [ReceiverSessionTest] but lifted here as
     * a top-level fixture rather than a private inner class so the gate
     * tests can extend it if needed.
     */
    private class RecordingAdvertiser : DiscoveryAdvertiser {
        data class Call(
            val endpointInfo: EndpointInfo,
            val port: Int,
            val handle: FakeAdvertiseHandle,
        )

        val calls: MutableList<Call> = mutableListOf()

        override fun advertise(
            endpointInfo: EndpointInfo,
            port: Int,
        ): AdvertiseHandle {
            val handle = FakeAdvertiseHandle(port = port)
            calls += Call(endpointInfo, port, handle)
            return handle
        }
    }

    private class ThrowingAdvertiser : DiscoveryAdvertiser {
        override fun advertise(
            endpointInfo: EndpointInfo,
            port: Int,
        ): AdvertiseHandle = error("synthetic mDNS publish failure")
    }

    private class FailThenSucceedAdvertiser(
        private val failuresBeforeSuccess: Int,
    ) : DiscoveryAdvertiser {
        data class Call(
            val endpointInfo: EndpointInfo,
            val port: Int,
            val handle: FakeAdvertiseHandle,
        )

        var attempts: Int = 0
            private set

        val calls: MutableList<Call> = mutableListOf()

        override fun advertise(
            endpointInfo: EndpointInfo,
            port: Int,
        ): AdvertiseHandle {
            attempts += 1
            if (attempts <= failuresBeforeSuccess) {
                error("synthetic mDNS publish failure $attempts")
            }
            val handle = FakeAdvertiseHandle(port = port)
            calls += Call(endpointInfo, port, handle)
            return handle
        }
    }

    /**
     * Recording [BleVisibilityBroadcaster] that counts start/stop
     * invocations. Used by the lock-step tests to verify BLE-side
     * advertise mirrors mDNS publish exactly.
     */
    private class RecordingBleBroadcaster : BleVisibilityBroadcaster {
        @Volatile
        var startCount: Int = 0
            private set

        @Volatile
        var stopCount: Int = 0
            private set

        override fun start(): Boolean {
            startCount += 1
            return true
        }

        override fun stop() {
            stopCount += 1
        }
    }

    private class FakeAdvertiseHandle(
        override val port: Int,
        override val instanceName: String = "bada-gate-test",
    ) : AdvertiseHandle {
        @Volatile
        private var active: Boolean = true

        override val isActive: Boolean
            get() = active

        override fun close() {
            active = false
        }
    }
}
