/*
 * Copyright 2026 Bada contributors.
 *
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package dev.bluehouse.bada.protocol.connection

import com.google.common.truth.Truth.assertThat
import com.google.location.nearby.connections.proto.OfflineWireFormatsProto.BandwidthUpgradeNegotiationFrame
import com.google.location.nearby.connections.proto.OfflineWireFormatsProto.KeepAliveFrame
import com.google.location.nearby.connections.proto.OfflineWireFormatsProto.OfflineFrame
import com.google.location.nearby.connections.proto.OfflineWireFormatsProto.V1Frame
import dev.bluehouse.bada.protocol.crypto.D2DKeyDerivation
import dev.bluehouse.bada.protocol.crypto.D2DRole
import dev.bluehouse.bada.protocol.crypto.D2DSessionKeys
import dev.bluehouse.bada.protocol.crypto.securemessage.SecureChannel
import dev.bluehouse.bada.protocol.medium.Medium
import dev.bluehouse.bada.protocol.medium.MediumLadder
import dev.bluehouse.bada.protocol.medium.MediumProvider
import dev.bluehouse.bada.protocol.medium.MediumRegistry
import dev.bluehouse.bada.protocol.medium.UpgradePathCredentials
import dev.bluehouse.bada.protocol.medium.UpgradedTransport
import dev.bluehouse.bada.protocol.transport.FramedConnection
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.SecureRandom
import java.util.Collections
import java.util.concurrent.atomic.AtomicInteger

@Suppress("LargeClass") // One loopback scenario per upgrade outcome, for both roles.
class BandwidthUpgradeOrchestratorTest {
    private val openedSockets = mutableListOf<Socket>()

    @AfterEach
    fun tearDown() {
        openedSockets.forEach { runCatching { it.close() } }
    }

    @Test
    fun `server completes upgrade when peer omits safe-to-close and writes upgraded frame`() =
        runBlocking {
            withTimeout(WALLCLOCK_TIMEOUT_MILLIS) {
                val (oldClientSocket, oldServerSocket) = connectedSocketPair()
                val (newClientSocket, newServerSocket) = connectedSocketPair()
                val oldClientChannel =
                    SecureChannel(
                        FramedConnection(oldClientSocket),
                        freshSessionKeys(D2DRole.CLIENT),
                        SecureRandom(),
                    )
                val oldServerChannel =
                    SecureChannel(
                        FramedConnection(oldServerSocket),
                        freshSessionKeys(D2DRole.SERVER),
                        SecureRandom(),
                    )
                val newClientFramed = FramedConnection(newClientSocket)
                val registry =
                    MediumRegistry(
                        providers = listOf(serverProvider(newServerSocket)),
                        ladder = MediumLadder(listOf(Medium.WIFI_DIRECT)),
                    )
                val logs = Collections.synchronizedList(mutableListOf<String>())
                val upgradedFrame = keepAliveFrame()

                coroutineScope {
                    val server =
                        async {
                            BandwidthUpgradeOrchestrator.runServerUpgradeIfAvailable(
                                oldChannel = oldServerChannel,
                                currentMedium = Medium.BLE,
                                mediumRegistry = registry,
                                peerSupportedMediums = setOf(Medium.WIFI_DIRECT),
                                peerEndpointId = ENDPOINT_ID,
                                logger = logs::add,
                            )
                        }
                    val client =
                        async {
                            val offer = oldClientChannel.receiveOfflineFrame()
                            offer.assertUpgradeEvent(BandwidthUpgradeNegotiationFrame.EventType.UPGRADE_PATH_AVAILABLE)
                            assertThat(
                                offer.v1.bandwidthUpgradeNegotiation.upgradePathInfo.supportsClientIntroductionAck,
                            ).isTrue()

                            newClientFramed.sendFrame(
                                BandwidthUpgradeFrames
                                    .clientIntroduction(ENDPOINT_ID)
                                    .toByteArray(),
                            )
                            newClientFramed
                                .receiveRawOfflineFrame()
                                .assertUpgradeEvent(
                                    BandwidthUpgradeNegotiationFrame.EventType.CLIENT_INTRODUCTION_ACK,
                                )
                            val newClientChannel = oldClientChannel.withTransport(newClientFramed)

                            oldClientChannel
                                .receiveOfflineFrame()
                                .assertUpgradeEvent(
                                    BandwidthUpgradeNegotiationFrame.EventType.LAST_WRITE_TO_PRIOR_CHANNEL,
                                )
                            oldClientChannel.sendOfflineFrame(BandwidthUpgradeFrames.lastWriteToPriorChannel())
                            oldClientChannel
                                .receiveOfflineFrame()
                                .assertUpgradeEvent(
                                    BandwidthUpgradeNegotiationFrame.EventType.SAFE_TO_CLOSE_PRIOR_CHANNEL,
                                )
                            newClientChannel.sendOfflineFrame(upgradedFrame)
                        }

                    val activeTransport = server.await()
                    client.await()

                    assertThat(activeTransport.medium).isEqualTo(Medium.WIFI_DIRECT)
                    assertThat(activeTransport.bufferedFrames).containsExactly(upgradedFrame)
                }

                assertThat(logs.joinToString("\n")).contains("peer SAFE_TO_CLOSE omitted")
            }
        }

    @Test
    fun `server sends prior-channel safe-to-close after raw introduction ack`() =
        runBlocking {
            withTimeout(WALLCLOCK_TIMEOUT_MILLIS) {
                val (oldClientSocket, oldServerSocket) = connectedSocketPair()
                val (newClientSocket, newServerSocket) = connectedSocketPair()
                val oldClientChannel =
                    SecureChannel(
                        FramedConnection(oldClientSocket),
                        freshSessionKeys(D2DRole.CLIENT),
                        SecureRandom(),
                    )
                val oldServerChannel =
                    SecureChannel(
                        FramedConnection(oldServerSocket),
                        freshSessionKeys(D2DRole.SERVER),
                        SecureRandom(),
                    )
                val newClientFramed = FramedConnection(newClientSocket)
                val registry =
                    MediumRegistry(
                        providers = listOf(serverProvider(newServerSocket)),
                        ladder = MediumLadder(listOf(Medium.WIFI_DIRECT)),
                    )
                val logs = Collections.synchronizedList(mutableListOf<String>())

                coroutineScope {
                    val server =
                        async {
                            BandwidthUpgradeOrchestrator.runServerUpgradeIfAvailable(
                                oldChannel = oldServerChannel,
                                currentMedium = Medium.BLE,
                                mediumRegistry = registry,
                                peerSupportedMediums = setOf(Medium.WIFI_DIRECT),
                                peerEndpointId = ENDPOINT_ID,
                                logger = logs::add,
                            )
                        }
                    val client =
                        async {
                            oldClientChannel
                                .receiveOfflineFrame()
                                .assertUpgradeEvent(BandwidthUpgradeNegotiationFrame.EventType.UPGRADE_PATH_AVAILABLE)

                            newClientFramed.sendFrame(
                                BandwidthUpgradeFrames
                                    .clientIntroduction(ENDPOINT_ID)
                                    .toByteArray(),
                            )
                            newClientFramed
                                .receiveRawOfflineFrame()
                                .assertUpgradeEvent(
                                    BandwidthUpgradeNegotiationFrame.EventType.CLIENT_INTRODUCTION_ACK,
                                )

                            oldClientChannel.sendOfflineFrame(BandwidthUpgradeFrames.lastWriteToPriorChannel())
                            oldClientChannel
                                .receiveOfflineFrame()
                                .assertUpgradeEvent(
                                    BandwidthUpgradeNegotiationFrame.EventType.LAST_WRITE_TO_PRIOR_CHANNEL,
                                )
                            oldClientChannel
                                .receiveOfflineFrame()
                                .assertUpgradeEvent(
                                    BandwidthUpgradeNegotiationFrame.EventType.SAFE_TO_CLOSE_PRIOR_CHANNEL,
                                )
                            oldClientChannel.sendOfflineFrame(BandwidthUpgradeFrames.safeToClosePriorChannel())
                        }

                    assertThat(server.await().medium).isEqualTo(Medium.WIFI_DIRECT)
                    client.await()
                }

                assertThat(logs.joinToString("\n")).contains("server consumed peer SAFE_TO_CLOSE on prior channel")
            }
        }

    /**
     * Issue #355 (shape B): the reader pass that picks up the peer's
     * SAFE_TO_CLOSE on the prior channel can also pick up the peer's next
     * frame on the upgraded channel, which carries the next sequence
     * number. That frame must reach the caller; dropping it with the
     * reader fails the next upgraded-channel read with
     * "expected N, got N+1". The peer's SAFE_TO_CLOSE is held back on the
     * wire until the upgraded frame is readable, so both are in the reader
     * before SAFE_TO_CLOSE is delivered, every run.
     */
    @Test
    fun `server hands on an upgraded frame read together with the peer safe-to-close`() =
        runBlocking {
            withTimeout(WALLCLOCK_TIMEOUT_MILLIS) {
                val (oldClientSocket, oldServerSocket) = connectedSocketPair()
                val (newClientSocket, newServerSocket) = connectedSocketPair()
                val heldPriorOutput = HoldableOutputStream(oldClientSocket.getOutputStream())
                val oldClientChannel =
                    SecureChannel(
                        FramedConnection(
                            input = oldClientSocket.getInputStream(),
                            output = heldPriorOutput,
                            closeAction = { oldClientSocket.close() },
                        ),
                        freshSessionKeys(D2DRole.CLIENT),
                        SecureRandom(),
                    )
                val oldServerChannel =
                    SecureChannel(
                        FramedConnection(oldServerSocket),
                        freshSessionKeys(D2DRole.SERVER),
                        SecureRandom(),
                    )
                val newClientFramed = FramedConnection(newClientSocket)
                val registry =
                    MediumRegistry(
                        providers = listOf(serverProvider(newServerSocket)),
                        ladder = MediumLadder(listOf(Medium.WIFI_DIRECT)),
                    )
                val logs = Collections.synchronizedList(mutableListOf<String>())
                val upgradedFrame = keepAliveFrame(ack = false)
                val laterFrame = keepAliveFrame(ack = true)

                coroutineScope {
                    val server =
                        async {
                            BandwidthUpgradeOrchestrator.runServerUpgradeIfAvailable(
                                oldChannel = oldServerChannel,
                                currentMedium = Medium.BLE_L2CAP,
                                mediumRegistry = registry,
                                peerSupportedMediums = setOf(Medium.WIFI_DIRECT),
                                peerEndpointId = ENDPOINT_ID,
                                logger = logs::add,
                            )
                        }
                    val client =
                        async {
                            oldClientChannel
                                .receiveOfflineFrame()
                                .assertUpgradeEvent(BandwidthUpgradeNegotiationFrame.EventType.UPGRADE_PATH_AVAILABLE)
                            newClientFramed.sendFrame(
                                BandwidthUpgradeFrames
                                    .clientIntroduction(ENDPOINT_ID)
                                    .toByteArray(),
                            )
                            newClientFramed
                                .receiveRawOfflineFrame()
                                .assertUpgradeEvent(
                                    BandwidthUpgradeNegotiationFrame.EventType.CLIENT_INTRODUCTION_ACK,
                                )
                            val newClientChannel = oldClientChannel.withTransport(newClientFramed)
                            oldClientChannel.exchangeLastWriteAndAwaitServerSafeToClose()
                            // SAFE_TO_CLOSE takes sequence N, the upgraded
                            // frame N+1; only the upgraded one reaches the
                            // wire until the server has read it.
                            heldPriorOutput.hold()
                            oldClientChannel.sendOfflineFrame(BandwidthUpgradeFrames.safeToClosePriorChannel())
                            newClientChannel.sendOfflineFrame(upgradedFrame)
                            waitForLog(logs, "from upgraded")
                            heldPriorOutput.release()
                            newClientChannel
                        }

                    val activeTransport = server.await()
                    val newClientChannel = client.await()

                    assertThat(activeTransport.medium).isEqualTo(Medium.WIFI_DIRECT)
                    assertThat(activeTransport.bufferedFrames).containsExactly(upgradedFrame)

                    // The session continues on the upgraded channel in sequence.
                    newClientChannel.sendOfflineFrame(laterFrame)
                    assertThat(activeTransport.channel.receiveOfflineFrame()).isEqualTo(laterFrame)
                }

                assertThat(logs.joinToString("\n")).contains("server consumed peer SAFE_TO_CLOSE on prior channel")
            }
        }

    @Test
    fun `client failure before prior-channel teardown keeps fallback channel usable`() =
        runBlocking {
            withTimeout(WALLCLOCK_TIMEOUT_MILLIS) {
                val (oldClientSocket, _) = connectedSocketPair()
                val (newClientSocket, _) = connectedSocketPair()
                val oldClientChannel =
                    SecureChannel(
                        FramedConnection(oldClientSocket),
                        freshSessionKeys(D2DRole.CLIENT),
                        SecureRandom(),
                    )
                // The adopted transport is already dead: the very first raw
                // CLIENT_INTRODUCTION write fails before the prior channel is
                // touched, so the failure must hand the prior channel back as
                // still usable.
                newClientSocket.close()
                val registry =
                    MediumRegistry(
                        providers = listOf(clientProvider(newClientSocket)),
                        ladder = MediumLadder(listOf(Medium.WIFI_DIRECT)),
                    )
                val logs = Collections.synchronizedList(mutableListOf<String>())

                val result =
                    BandwidthUpgradeOrchestrator.runClientUpgradeFromOffer(
                        oldChannel = oldClientChannel,
                        currentMedium = Medium.BLUETOOTH,
                        offer = BandwidthUpgradeFrames.upgradePathAvailable(wifiDirectCredentials()),
                        mediumRegistry = registry,
                        endpointId = ENDPOINT_ID,
                        logger = logs::add,
                    )

                assertThat(result.channel).isSameInstanceAs(oldClientChannel)
                assertThat(result.medium).isEqualTo(Medium.BLUETOOTH)
                assertThat(result.fallbackChannelUsable).isTrue()
                assertThat(logs.joinToString("\n")).contains("client failed WIFI_DIRECT")
            }
        }

    @Test
    fun `client failure after the peer LAST_WRITE marks fallback channel unusable`() =
        runBlocking {
            withTimeout(WALLCLOCK_TIMEOUT_MILLIS) {
                val (oldClientSocket, oldServerSocket) = connectedSocketPair()
                val (newClientSocket, newServerSocket) = connectedSocketPair()
                val oldClientChannel =
                    SecureChannel(
                        FramedConnection(oldClientSocket),
                        freshSessionKeys(D2DRole.CLIENT),
                        SecureRandom(),
                    )
                val oldServerChannel =
                    SecureChannel(
                        FramedConnection(oldServerSocket),
                        freshSessionKeys(D2DRole.SERVER),
                        SecureRandom(),
                    )
                val newServerFramed = FramedConnection(newServerSocket)
                val registry =
                    MediumRegistry(
                        providers = listOf(clientProvider(newClientSocket)),
                        ladder = MediumLadder(listOf(Medium.WIFI_DIRECT)),
                    )
                val logs = Collections.synchronizedList(mutableListOf<String>())

                coroutineScope {
                    val peer =
                        async {
                            newServerFramed.receiveRawOfflineFrame().assertUpgradeEvent(
                                BandwidthUpgradeNegotiationFrame.EventType.CLIENT_INTRODUCTION,
                            )
                            newServerFramed.sendFrame(
                                BandwidthUpgradeFrames.clientIntroductionAck().toByteArray(),
                            )
                            oldServerChannel.receiveOfflineFrame().assertUpgradeEvent(
                                BandwidthUpgradeNegotiationFrame.EventType.LAST_WRITE_TO_PRIOR_CHANNEL,
                            )
                            // The peer commits with its own LAST_WRITE, then the
                            // upgraded channel breaks (an undecodable frame)
                            // before the close exchange finishes: the peer has
                            // stopped reading the prior channel, so this failure
                            // must NOT be treated as fall-back-able.
                            oldServerChannel.sendOfflineFrame(BandwidthUpgradeFrames.lastWriteToPriorChannel())
                            oldServerChannel.receiveOfflineFrame().assertUpgradeEvent(
                                BandwidthUpgradeNegotiationFrame.EventType.SAFE_TO_CLOSE_PRIOR_CHANNEL,
                            )
                            newServerFramed.sendFrame(GARBAGE_FRAME)
                        }

                    val result =
                        BandwidthUpgradeOrchestrator.runClientUpgradeFromOffer(
                            oldChannel = oldClientChannel,
                            currentMedium = Medium.BLUETOOTH,
                            offer = BandwidthUpgradeFrames.upgradePathAvailable(wifiDirectCredentials()),
                            mediumRegistry = registry,
                            endpointId = ENDPOINT_ID,
                            logger = logs::add,
                        )
                    peer.await()

                    assertThat(result.channel).isSameInstanceAs(oldClientChannel)
                    assertThat(result.medium).isEqualTo(Medium.BLUETOOTH)
                    assertThat(result.fallbackChannelUsable).isFalse()
                }
            }
        }

    @Test
    fun `server failure before intro ack keeps fallback channel usable`() =
        runBlocking {
            withTimeout(WALLCLOCK_TIMEOUT_MILLIS) {
                val (oldClientSocket, oldServerSocket) = connectedSocketPair()
                val (newClientSocket, newServerSocket) = connectedSocketPair()
                val oldClientChannel =
                    SecureChannel(
                        FramedConnection(oldClientSocket),
                        freshSessionKeys(D2DRole.CLIENT),
                        SecureRandom(),
                    )
                val oldServerChannel =
                    SecureChannel(
                        FramedConnection(oldServerSocket),
                        freshSessionKeys(D2DRole.SERVER),
                        SecureRandom(),
                    )
                val newClientFramed = FramedConnection(newClientSocket)
                val registry =
                    MediumRegistry(
                        providers = listOf(serverProvider(newServerSocket)),
                        ladder = MediumLadder(listOf(Medium.WIFI_DIRECT)),
                    )
                val logs = Collections.synchronizedList(mutableListOf<String>())

                coroutineScope {
                    val server =
                        async {
                            BandwidthUpgradeOrchestrator.runServerUpgradeIfAvailable(
                                oldChannel = oldServerChannel,
                                currentMedium = Medium.BLE,
                                mediumRegistry = registry,
                                peerSupportedMediums = setOf(Medium.WIFI_DIRECT),
                                peerEndpointId = ENDPOINT_ID,
                                logger = logs::add,
                            )
                        }
                    val client =
                        async {
                            oldClientChannel.receiveOfflineFrame().assertUpgradeEvent(
                                BandwidthUpgradeNegotiationFrame.EventType.UPGRADE_PATH_AVAILABLE,
                            )
                            // A KEEP_ALIVE where the raw CLIENT_INTRODUCTION
                            // belongs fails the server BEFORE its intro-ack —
                            // the prior channel must come back usable.
                            newClientFramed.sendFrame(keepAliveFrame().toByteArray())
                        }

                    val result = server.await()
                    client.await()

                    assertThat(result.channel).isSameInstanceAs(oldServerChannel)
                    assertThat(result.medium).isEqualTo(Medium.BLE)
                    assertThat(result.fallbackChannelUsable).isTrue()
                    assertThat(logs.joinToString("\n")).contains("server failed WIFI_DIRECT")
                }
            }
        }

    @Test
    fun `server failure after the peer LAST_WRITE marks fallback channel unusable`() =
        runBlocking {
            withTimeout(WALLCLOCK_TIMEOUT_MILLIS) {
                val (oldClientSocket, oldServerSocket) = connectedSocketPair()
                val (newClientSocket, newServerSocket) = connectedSocketPair()
                val oldClientChannel =
                    SecureChannel(
                        FramedConnection(oldClientSocket),
                        freshSessionKeys(D2DRole.CLIENT),
                        SecureRandom(),
                    )
                val oldServerChannel =
                    SecureChannel(
                        FramedConnection(oldServerSocket),
                        freshSessionKeys(D2DRole.SERVER),
                        SecureRandom(),
                    )
                val newClientFramed = FramedConnection(newClientSocket)
                val registry =
                    MediumRegistry(
                        providers = listOf(serverProvider(newServerSocket)),
                        ladder = MediumLadder(listOf(Medium.WIFI_DIRECT)),
                    )
                val logs = Collections.synchronizedList(mutableListOf<String>())

                coroutineScope {
                    val server =
                        async {
                            BandwidthUpgradeOrchestrator.runServerUpgradeIfAvailable(
                                oldChannel = oldServerChannel,
                                currentMedium = Medium.BLE,
                                mediumRegistry = registry,
                                peerSupportedMediums = setOf(Medium.WIFI_DIRECT),
                                peerEndpointId = ENDPOINT_ID,
                                logger = logs::add,
                            )
                        }
                    val client =
                        async {
                            oldClientChannel.receiveOfflineFrame().assertUpgradeEvent(
                                BandwidthUpgradeNegotiationFrame.EventType.UPGRADE_PATH_AVAILABLE,
                            )
                            newClientFramed.sendFrame(
                                BandwidthUpgradeFrames.clientIntroduction(ENDPOINT_ID).toByteArray(),
                            )
                            newClientFramed.receiveRawOfflineFrame().assertUpgradeEvent(
                                BandwidthUpgradeNegotiationFrame.EventType.CLIENT_INTRODUCTION_ACK,
                            )
                            oldClientChannel.receiveOfflineFrame().assertUpgradeEvent(
                                BandwidthUpgradeNegotiationFrame.EventType.LAST_WRITE_TO_PRIOR_CHANNEL,
                            )
                            // The peer commits with its own LAST_WRITE, then the
                            // upgraded channel breaks (an undecodable frame)
                            // while the server drains for SAFE_TO_CLOSE: the
                            // sender has torn its side down, so no fallback.
                            oldClientChannel.sendOfflineFrame(BandwidthUpgradeFrames.lastWriteToPriorChannel())
                            oldClientChannel.receiveOfflineFrame().assertUpgradeEvent(
                                BandwidthUpgradeNegotiationFrame.EventType.SAFE_TO_CLOSE_PRIOR_CHANNEL,
                            )
                            newClientFramed.sendFrame(GARBAGE_FRAME)
                        }

                    val result = server.await()
                    client.await()

                    assertThat(result.channel).isSameInstanceAs(oldServerChannel)
                    assertThat(result.medium).isEqualTo(Medium.BLE)
                    assertThat(result.fallbackChannelUsable).isFalse()
                }
            }
        }

    @Test
    fun `server failure after intro ack without a peer LAST_WRITE marks fallback channel unusable`() =
        runBlocking {
            withTimeout(WALLCLOCK_TIMEOUT_MILLIS) {
                val (oldClientSocket, oldServerSocket) = connectedSocketPair()
                val (newClientSocket, newServerSocket) = connectedSocketPair()
                val oldClientChannel =
                    SecureChannel(
                        FramedConnection(oldClientSocket),
                        freshSessionKeys(D2DRole.CLIENT),
                        SecureRandom(),
                    )
                val oldServerChannel =
                    SecureChannel(
                        FramedConnection(oldServerSocket),
                        freshSessionKeys(D2DRole.SERVER),
                        SecureRandom(),
                    )
                val newClientFramed = FramedConnection(newClientSocket)
                val registry =
                    MediumRegistry(
                        providers = listOf(serverProvider(newServerSocket)),
                        ladder = MediumLadder(listOf(Medium.WIFI_DIRECT)),
                    )

                coroutineScope {
                    val server =
                        async {
                            BandwidthUpgradeOrchestrator.runServerUpgradeIfAvailable(
                                oldChannel = oldServerChannel,
                                currentMedium = Medium.BLE,
                                mediumRegistry = registry,
                                peerSupportedMediums = setOf(Medium.WIFI_DIRECT),
                                peerEndpointId = ENDPOINT_ID,
                                logger = {},
                            )
                        }
                    val client =
                        async {
                            oldClientChannel.receiveOfflineFrame().assertUpgradeEvent(
                                BandwidthUpgradeNegotiationFrame.EventType.UPGRADE_PATH_AVAILABLE,
                            )
                            newClientFramed.sendFrame(
                                BandwidthUpgradeFrames.clientIntroduction(ENDPOINT_ID).toByteArray(),
                            )
                            newClientFramed.receiveRawOfflineFrame().assertUpgradeEvent(
                                BandwidthUpgradeNegotiationFrame.EventType.CLIENT_INTRODUCTION_ACK,
                            )
                            oldClientChannel.receiveOfflineFrame().assertUpgradeEvent(
                                BandwidthUpgradeNegotiationFrame.EventType.LAST_WRITE_TO_PRIOR_CHANNEL,
                            )
                            // Only UPGRADE_FAILURE is the peer declining the swap;
                            // any other negotiation event where LAST_WRITE belongs
                            // is still a broken exchange past the commitment
                            // point and stays terminal.
                            oldClientChannel.sendOfflineFrame(BandwidthUpgradeFrames.safeToClosePriorChannel())
                        }

                    val result = server.await()
                    client.await()

                    assertThat(result.channel).isSameInstanceAs(oldServerChannel)
                    assertThat(result.fallbackChannelUsable).isFalse()
                }
            }
        }

    @Test
    fun `server keeps the prior channel usable when the peer answers the intro ack with UPGRADE_FAILURE`() =
        runBlocking {
            withTimeout(WALLCLOCK_TIMEOUT_MILLIS) {
                val (oldClientSocket, oldServerSocket) = connectedSocketPair()
                val (newClientSocket, newServerSocket) = connectedSocketPair()
                val oldClientChannel =
                    SecureChannel(
                        FramedConnection(oldClientSocket),
                        freshSessionKeys(D2DRole.CLIENT),
                        SecureRandom(),
                    )
                val oldServerChannel =
                    SecureChannel(
                        FramedConnection(oldServerSocket),
                        freshSessionKeys(D2DRole.SERVER),
                        SecureRandom(),
                    )
                val newClientFramed = FramedConnection(newClientSocket)
                val provider = CountingServerProvider(newServerSocket)
                val registry =
                    MediumRegistry(
                        providers = listOf(provider),
                        ladder = MediumLadder(listOf(Medium.WIFI_DIRECT)),
                    )
                val logs = Collections.synchronizedList(mutableListOf<String>())
                val applicationFrame = keepAliveFrame()
                val afterFallbackFrame = keepAliveFrame(ack = true)

                coroutineScope {
                    val server =
                        async {
                            BandwidthUpgradeOrchestrator.runServerUpgradeIfAvailable(
                                oldChannel = oldServerChannel,
                                currentMedium = Medium.BLE_L2CAP,
                                mediumRegistry = registry,
                                peerSupportedMediums = setOf(Medium.WIFI_DIRECT),
                                peerEndpointId = ENDPOINT_ID,
                                logger = logs::add,
                            )
                        }
                    val client =
                        async {
                            oldClientChannel.receiveOfflineFrame().assertUpgradeEvent(
                                BandwidthUpgradeNegotiationFrame.EventType.UPGRADE_PATH_AVAILABLE,
                            )
                            newClientFramed.sendFrame(
                                BandwidthUpgradeFrames.clientIntroduction(ENDPOINT_ID).toByteArray(),
                            )
                            newClientFramed.receiveRawOfflineFrame().assertUpgradeEvent(
                                BandwidthUpgradeNegotiationFrame.EventType.CLIENT_INTRODUCTION_ACK,
                            )
                            // #354 field order: an application frame, then
                            // UPGRADE_FAILURE where LAST_WRITE belongs. The peer
                            // reverted and keeps using the prior channel.
                            oldClientChannel.sendOfflineFrame(applicationFrame)
                            oldClientChannel.sendOfflineFrame(
                                BandwidthUpgradeFrames.upgradeFailure(Medium.WIFI_DIRECT),
                            )
                            oldClientChannel.receiveOfflineFrame().assertUpgradeEvent(
                                BandwidthUpgradeNegotiationFrame.EventType.LAST_WRITE_TO_PRIOR_CHANNEL,
                            )
                        }

                    val result = server.await()
                    client.await()

                    assertThat(result.channel).isSameInstanceAs(oldServerChannel)
                    assertThat(result.medium).isEqualTo(Medium.BLE_L2CAP)
                    assertThat(result.fallbackChannelUsable).isTrue()
                    assertThat(result.bufferedFrames).containsExactly(applicationFrame)
                    assertThat(newServerSocket.isClosed).isTrue()
                    assertThat(provider.cancelCalls.get()).isEqualTo(1)

                    // The prior channel keeps working in both directions with
                    // the SecureMessage sequence numbers still aligned.
                    oldClientChannel.sendOfflineFrame(afterFallbackFrame)
                    assertThat(oldServerChannel.receiveOfflineFrame()).isEqualTo(afterFallbackFrame)
                    oldServerChannel.sendOfflineFrame(applicationFrame)
                    assertThat(oldClientChannel.receiveOfflineFrame()).isEqualTo(applicationFrame)
                }

                assertThat(logs.joinToString("\n"))
                    .contains("server peer reported UPGRADE_FAILURE for WIFI_DIRECT instead of LAST_WRITE")
            }
        }

    @Test
    fun `client keeps the prior channel usable when the peer answers with UPGRADE_FAILURE instead of LAST_WRITE`() =
        runBlocking {
            withTimeout(WALLCLOCK_TIMEOUT_MILLIS) {
                val (oldClientSocket, oldServerSocket) = connectedSocketPair()
                val (newClientSocket, newServerSocket) = connectedSocketPair()
                val oldClientChannel =
                    SecureChannel(
                        FramedConnection(oldClientSocket),
                        freshSessionKeys(D2DRole.CLIENT),
                        SecureRandom(),
                    )
                val oldServerChannel =
                    SecureChannel(
                        FramedConnection(oldServerSocket),
                        freshSessionKeys(D2DRole.SERVER),
                        SecureRandom(),
                    )
                val newServerFramed = FramedConnection(newServerSocket)
                val registry =
                    MediumRegistry(
                        providers = listOf(clientProvider(newClientSocket)),
                        ladder = MediumLadder(listOf(Medium.WIFI_DIRECT)),
                    )
                val logs = Collections.synchronizedList(mutableListOf<String>())
                val applicationFrame = keepAliveFrame()

                coroutineScope {
                    val peer =
                        async {
                            newServerFramed.receiveRawOfflineFrame().assertUpgradeEvent(
                                BandwidthUpgradeNegotiationFrame.EventType.CLIENT_INTRODUCTION,
                            )
                            newServerFramed.sendFrame(
                                BandwidthUpgradeFrames.clientIntroductionAck().toByteArray(),
                            )
                            oldServerChannel.sendOfflineFrame(applicationFrame)
                            oldServerChannel.sendOfflineFrame(
                                BandwidthUpgradeFrames.upgradeFailure(Medium.WIFI_DIRECT),
                            )
                            oldServerChannel.receiveOfflineFrame().assertUpgradeEvent(
                                BandwidthUpgradeNegotiationFrame.EventType.LAST_WRITE_TO_PRIOR_CHANNEL,
                            )
                        }

                    val result =
                        BandwidthUpgradeOrchestrator.runClientUpgradeFromOffer(
                            oldChannel = oldClientChannel,
                            currentMedium = Medium.BLUETOOTH,
                            offer = BandwidthUpgradeFrames.upgradePathAvailable(wifiDirectCredentials()),
                            mediumRegistry = registry,
                            endpointId = ENDPOINT_ID,
                            logger = logs::add,
                        )
                    peer.await()

                    assertThat(result.channel).isSameInstanceAs(oldClientChannel)
                    assertThat(result.medium).isEqualTo(Medium.BLUETOOTH)
                    assertThat(result.fallbackChannelUsable).isTrue()
                    assertThat(result.bufferedFrames).containsExactly(applicationFrame)
                    assertThat(newClientSocket.isClosed).isTrue()

                    oldServerChannel.sendOfflineFrame(applicationFrame)
                    assertThat(oldClientChannel.receiveOfflineFrame()).isEqualTo(applicationFrame)
                }

                assertThat(logs.joinToString("\n"))
                    .contains("client peer reported UPGRADE_FAILURE for WIFI_DIRECT instead of LAST_WRITE")
            }
        }

    @Test
    fun `server gives up on an offer the peer never connects to within the accept timeout`() =
        runBlocking {
            withTimeout(WALLCLOCK_TIMEOUT_MILLIS) {
                val (oldClientSocket, oldServerSocket) = connectedSocketPair()
                val oldClientChannel =
                    SecureChannel(
                        FramedConnection(oldClientSocket),
                        freshSessionKeys(D2DRole.CLIENT),
                        SecureRandom(),
                    )
                val oldServerChannel =
                    SecureChannel(
                        FramedConnection(oldServerSocket),
                        freshSessionKeys(D2DRole.SERVER),
                        SecureRandom(),
                    )
                val provider = HangingServerProvider()
                val registry =
                    MediumRegistry(
                        providers = listOf(provider),
                        ladder = MediumLadder(listOf(Medium.WIFI_DIRECT)),
                    )
                val logs = Collections.synchronizedList(mutableListOf<String>())

                coroutineScope {
                    val server =
                        async {
                            BandwidthUpgradeOrchestrator.runServerUpgradeIfAvailable(
                                oldChannel = oldServerChannel,
                                currentMedium = Medium.BLE,
                                mediumRegistry = registry,
                                peerSupportedMediums = setOf(Medium.WIFI_DIRECT),
                                peerEndpointId = ENDPOINT_ID,
                                logger = logs::add,
                                acceptTimeoutMillis = SHORT_ACCEPT_TIMEOUT_MILLIS,
                            )
                        }
                    val client =
                        async {
                            oldClientChannel
                                .receiveOfflineFrame()
                                .assertUpgradeEvent(BandwidthUpgradeNegotiationFrame.EventType.UPGRADE_PATH_AVAILABLE)
                            // The peer never connects to the offered medium; the
                            // server must still report the failure on the prior
                            // channel once its accept window closes (#288).
                            oldClientChannel
                                .receiveOfflineFrame()
                                .assertUpgradeEvent(BandwidthUpgradeNegotiationFrame.EventType.UPGRADE_FAILURE)
                        }

                    val activeTransport = server.await()
                    client.await()

                    assertThat(activeTransport.channel).isSameInstanceAs(oldServerChannel)
                    assertThat(activeTransport.medium).isEqualTo(Medium.BLE)
                    assertThat(activeTransport.fallbackChannelUsable).isTrue()
                }

                assertThat(provider.cancelCalls.get()).isEqualTo(1)
                assertThat(logs.joinToString("\n")).contains("server accept timed out/failed for WIFI_DIRECT")
            }
        }

    /**
     * Server-side provider whose accept never completes on its own —
     * models a real listener parked in `accept()` while the peer ignores
     * the offer. Only cancellation (after the listener is "closed" through
     * [cancelPendingUpgrade]) can end it.
     */
    private class HangingServerProvider : MediumProvider {
        override val medium: Medium = Medium.WIFI_DIRECT
        val cancelCalls = AtomicInteger()

        override fun isSupported(): Boolean = true

        override suspend fun prepareUpgrade(): UpgradePathCredentials =
            UpgradePathCredentials.Generic(Medium.WIFI_DIRECT)

        override suspend fun acceptUpgrade(): UpgradedTransport? = awaitCancellation()

        override fun cancelPendingUpgrade() {
            cancelCalls.incrementAndGet()
        }
    }

    /** Server-side provider handing out [socket] that counts listener releases. */
    private class CountingServerProvider(
        private val socket: Socket,
    ) : MediumProvider {
        override val medium: Medium = Medium.WIFI_DIRECT
        val cancelCalls = AtomicInteger()

        override fun isSupported(): Boolean = true

        override suspend fun prepareUpgrade(): UpgradePathCredentials =
            UpgradePathCredentials.Generic(Medium.WIFI_DIRECT)

        override suspend fun acceptUpgrade(): UpgradedTransport =
            UpgradedTransport.SocketBacked(Medium.WIFI_DIRECT, socket)

        override fun cancelPendingUpgrade() {
            cancelCalls.incrementAndGet()
        }
    }

    /**
     * Forwards writes to [delegate] except while held: then they are kept
     * back, in order, until [release]. Lets a test put a later write on the
     * wire before an earlier one on another socket.
     */
    private class HoldableOutputStream(
        private val delegate: OutputStream,
    ) : OutputStream() {
        private val held = ByteArrayOutputStream()
        private var holding = false

        @Synchronized
        fun hold() {
            holding = true
        }

        @Synchronized
        fun release() {
            holding = false
            delegate.write(held.toByteArray())
            delegate.flush()
            held.reset()
        }

        @Synchronized
        override fun write(b: Int) {
            if (holding) held.write(b) else delegate.write(b)
        }

        @Synchronized
        override fun write(
            b: ByteArray,
            off: Int,
            len: Int,
        ) {
            if (holding) held.write(b, off, len) else delegate.write(b, off, len)
        }

        @Synchronized
        override fun flush() {
            if (!holding) delegate.flush()
        }

        override fun close() {
            delegate.close()
        }
    }

    /** Client half of the prior-channel close up to the server's SAFE_TO_CLOSE. */
    private suspend fun SecureChannel.exchangeLastWriteAndAwaitServerSafeToClose() {
        sendOfflineFrame(BandwidthUpgradeFrames.lastWriteToPriorChannel())
        receiveOfflineFrame().assertUpgradeEvent(BandwidthUpgradeNegotiationFrame.EventType.LAST_WRITE_TO_PRIOR_CHANNEL)
        receiveOfflineFrame().assertUpgradeEvent(BandwidthUpgradeNegotiationFrame.EventType.SAFE_TO_CLOSE_PRIOR_CHANNEL)
    }

    private suspend fun waitForLog(
        logs: List<String>,
        needle: String,
    ) {
        repeat(LOG_WAIT_ATTEMPTS) {
            if (synchronized(logs) { logs.any { it.contains(needle) } }) return
            delay(LOG_WAIT_DELAY_MILLIS)
        }
        error("Timed out waiting for log containing '$needle'; logs=$logs")
    }

    private fun clientProvider(socket: Socket): MediumProvider =
        object : MediumProvider {
            override val medium: Medium = Medium.WIFI_DIRECT

            override fun isSupported(): Boolean = true

            override suspend fun adoptUpgrade(credentials: UpgradePathCredentials): UpgradedTransport =
                UpgradedTransport.SocketBacked(Medium.WIFI_DIRECT, socket)
        }

    private fun wifiDirectCredentials(): UpgradePathCredentials =
        UpgradePathCredentials.WifiDirect(
            ipAddress = byteArrayOf(127, 0, 0, 1),
            port = 1,
            ssid = "DIRECT-xy-test",
            passphrase = "12345678",
            frequency = 5_180,
        )

    private fun serverProvider(socket: Socket): MediumProvider =
        object : MediumProvider {
            override val medium: Medium = Medium.WIFI_DIRECT

            override fun isSupported(): Boolean = true

            override suspend fun prepareUpgrade(): UpgradePathCredentials =
                UpgradePathCredentials.Generic(Medium.WIFI_DIRECT)

            override suspend fun acceptUpgrade(): UpgradedTransport =
                UpgradedTransport.SocketBacked(Medium.WIFI_DIRECT, socket)
        }

    private fun connectedSocketPair(): Pair<Socket, Socket> {
        val listener = ServerSocket(0, 0, InetAddress.getLoopbackAddress())
        val client = Socket(InetAddress.getLoopbackAddress(), listener.localPort)
        val server = listener.accept()
        listener.close()
        openedSockets += client
        openedSockets += server
        return client to server
    }

    private fun freshSessionKeys(role: D2DRole): D2DSessionKeys {
        val dhs = ByteArray(D2DKeyDerivation.KEY_SIZE) { (it + 0x40).toByte() }
        val clientInit = "upgrade-orchestrator-client-init".toByteArray()
        val serverInit = "upgrade-orchestrator-server-init".toByteArray()
        return D2DKeyDerivation.derive(dhs, clientInit, serverInit, role)
    }

    private fun keepAliveFrame(ack: Boolean = false): OfflineFrame =
        OfflineFrame
            .newBuilder()
            .setVersion(OfflineFrame.Version.V1)
            .setV1(
                V1Frame
                    .newBuilder()
                    .setType(V1Frame.FrameType.KEEP_ALIVE)
                    .setKeepAlive(KeepAliveFrame.newBuilder().setAck(ack)),
            ).build()

    private suspend fun FramedConnection.receiveRawOfflineFrame(): OfflineFrame = OfflineFrame.parseFrom(receiveFrame())

    private fun OfflineFrame.assertUpgradeEvent(expected: BandwidthUpgradeNegotiationFrame.EventType) {
        assertThat(v1.type).isEqualTo(V1Frame.FrameType.BANDWIDTH_UPGRADE_NEGOTIATION)
        assertThat(v1.bandwidthUpgradeNegotiation.eventType).isEqualTo(expected)
    }

    private companion object {
        const val ENDPOINT_ID = "ABCD"
        const val WALLCLOCK_TIMEOUT_MILLIS = 7_000L
        const val SHORT_ACCEPT_TIMEOUT_MILLIS = 300L
        const val LOG_WAIT_ATTEMPTS = 200
        const val LOG_WAIT_DELAY_MILLIS = 10L

        /** Bytes that do not decode as a SecureMessage: a broken upgraded channel. */
        val GARBAGE_FRAME = byteArrayOf(0x7F, 0x00, 0x13, 0x37)
    }
}
