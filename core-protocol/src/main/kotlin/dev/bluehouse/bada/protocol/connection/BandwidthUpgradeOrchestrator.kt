/*
 * Copyright 2026 Bada contributors.
 *
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package dev.bluehouse.bada.protocol.connection

import com.google.location.nearby.connections.proto.OfflineWireFormatsProto.BandwidthUpgradeNegotiationFrame
import com.google.location.nearby.connections.proto.OfflineWireFormatsProto.OfflineFrame
import com.google.location.nearby.connections.proto.OfflineWireFormatsProto.V1Frame
import dev.bluehouse.bada.protocol.crypto.securemessage.SecureChannel
import dev.bluehouse.bada.protocol.crypto.securemessage.SequencedOfflineFrame
import dev.bluehouse.bada.protocol.medium.Medium
import dev.bluehouse.bada.protocol.medium.MediumProvider
import dev.bluehouse.bada.protocol.medium.MediumRegistry
import dev.bluehouse.bada.protocol.medium.PreparedUpgradeSelection
import dev.bluehouse.bada.protocol.medium.UpgradePathCredentials
import dev.bluehouse.bada.protocol.medium.UpgradedTransport
import dev.bluehouse.bada.protocol.medium.asFramedConnection
import dev.bluehouse.bada.protocol.transport.FramedConnection
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import java.util.TreeMap
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimeSource

/**
 * Blocking bandwidth-upgrade handshake runner.
 *
 * The sharing FSMs stay focused on Nearby Share payload negotiation. This
 * helper owns the lower Nearby Connections transport swap: it sends and
 * validates `BANDWIDTH_UPGRADE_NEGOTIATION` frames, asks the selected
 * [dev.bluehouse.bada.protocol.medium.MediumProvider] to prepare /
 * adopt / accept, and returns a [SecureChannel] bound to the active
 * transport. The returned channel shares SecureMessage sequence state
 * with [oldChannel].
 */
@Suppress("LargeClass") // Both upgrade roles share the frame helpers and the dual-channel reader.
internal object BandwidthUpgradeOrchestrator {
    /**
     * Blocking server-side upgrade: offer, wait for the peer to connect to
     * the prepared medium, then swap. Used on bootstraps that cannot carry
     * the sharing negotiation while the upgrade is pending (BLE GATT /
     * L2CAP). Wi-Fi LAN sessions use the split [offerServerUpgrade] /
     * [ServerUpgradeOffer.launchAccept] / [completeOfferedUpgrade] /
     * [ServerUpgradeOffer.abandon] steps from [InboundConnectionDriver] so
     * the prior channel keeps being serviced while the peer decides whether
     * to take the offer (#288).
     */
    @Suppress("LongParameterList") // Mirrors the client-side twin; the timeout is test-injected.
    suspend fun runServerUpgradeIfAvailable(
        oldChannel: SecureChannel,
        currentMedium: Medium,
        mediumRegistry: MediumRegistry,
        peerSupportedMediums: Set<Medium>,
        peerEndpointId: String,
        logger: (String) -> Unit,
        acceptTimeoutMillis: Long = UPGRADE_TIMEOUT_MILLIS,
    ): ActiveTransportChannel {
        val offer =
            offerServerUpgrade(
                oldChannel = oldChannel,
                currentMedium = currentMedium,
                mediumRegistry = mediumRegistry,
                peerSupportedMediums = peerSupportedMediums,
                logger = logger,
            ) ?: return ActiveTransportChannel(oldChannel, currentMedium)

        // The deadline is enforced here rather than trusted to the provider:
        // a provider parked in a blocking accept() syscall does not observe
        // coroutine cancellation, so on timeout the listener is closed via
        // cancelPendingUpgrade() BEFORE the accept coroutine is joined.
        // Without that ordering the 30 s timeout silently never fired on
        // real devices and the inbound connection hung forever (#288).
        val transport =
            coroutineScope {
                val accept = offer.launchAccept(this, logger)
                withTimeoutOrNull(acceptTimeoutMillis) { accept.await() }.also { accepted ->
                    if (accepted == null) {
                        offer.abandon(
                            oldChannel = oldChannel,
                            reason = "server accept timed out/failed for ${offer.medium}",
                            notifyPeer = true,
                            logger = logger,
                            pendingAccept = accept,
                        )
                    }
                }
            }
        return if (transport == null) {
            ActiveTransportChannel(oldChannel, currentMedium)
        } else {
            completeOfferedUpgrade(
                oldChannel = oldChannel,
                currentMedium = currentMedium,
                offer = offer,
                transport = transport,
                peerEndpointId = peerEndpointId,
                logger = logger,
            )
        }
    }

    /**
     * Prepare the best upgrade medium shared with the peer and put the
     * `UPGRADE_PATH_AVAILABLE` offer on [oldChannel]. Returns `null` (and
     * sends nothing) when there is nothing to upgrade to; the caller then
     * simply stays on [currentMedium].
     */
    @Suppress("ReturnCount")
    suspend fun offerServerUpgrade(
        oldChannel: SecureChannel,
        currentMedium: Medium,
        mediumRegistry: MediumRegistry,
        peerSupportedMediums: Set<Medium>,
        logger: (String) -> Unit,
    ): ServerUpgradeOffer? {
        val selection =
            mediumRegistry.prepareBestUpgradeForCurrentTransport(
                peerSupported = peerSupportedMediums,
                currentMedium = currentMedium,
            )
        if (selection !is PreparedUpgradeSelection.Upgrade) {
            logger("medium-upgrade: server staying on current transport selection=$selection")
            return null
        }

        val credentials = selection.credentials
        val provider = mediumRegistry.providerFor(credentials.medium)
        if (provider == null) {
            logger("medium-upgrade: no provider for prepared medium ${credentials.medium}")
            return null
        }

        logger("medium-upgrade: server offering ${credentials.medium}")
        oldChannel.sendOfflineFrame(BandwidthUpgradeFrames.upgradePathAvailable(credentials))
        return ServerUpgradeOffer(credentials, provider)
    }

    /**
     * Run the raw-introduction / last-write / safe-to-close swap onto an
     * accepted [transport]. On failure hands the prior channel back, with
     * [ActiveTransportChannel.fallbackChannelUsable] cleared when the peer
     * had already committed to tearing that channel down. A peer that
     * answers with `UPGRADE_FAILURE` where its `LAST_WRITE_TO_PRIOR_CHANNEL`
     * belongs never committed (#354): the prior channel comes back usable,
     * together with the application frames it carried in the meantime.
     */
    @Suppress("LongParameterList")
    suspend fun completeOfferedUpgrade(
        oldChannel: SecureChannel,
        currentMedium: Medium,
        offer: ServerUpgradeOffer,
        transport: UpgradedTransport,
        peerEndpointId: String,
        logger: (String) -> Unit,
    ): ActiveTransportChannel {
        var priorChannelTeardownBegan = false
        val swap =
            runCatching {
                completeServerUpgrade(
                    oldChannel = oldChannel,
                    transport = transport,
                    credentials = offer.credentials,
                    peerEndpointId = peerEndpointId,
                    onPriorChannelTeardown = { priorChannelTeardownBegan = true },
                    logger = logger,
                )
            }.getOrElse { failure ->
                if (failure is CancellationException) throw failure
                logger(
                    "medium-upgrade: server failed ${offer.medium}: " +
                        (failure.message ?: failure::class.simpleName),
                )
                transport.close()
                offer.provider.cancelPendingUpgrade()
                // See the client-side twin: once the CLIENT_INTRODUCTION_ACK
                // went out, the peer proceeds with its own prior-channel
                // teardown (its LAST_WRITE follows the ack immediately), so
                // the prior channel is no longer a safe place to keep the
                // session. The one exception, an UPGRADE_FAILURE in place of
                // that LAST_WRITE, comes back as PriorChannelSwap.PeerDeclined.
                return ActiveTransportChannel(
                    channel = oldChannel,
                    medium = currentMedium,
                    fallbackChannelUsable = !priorChannelTeardownBegan,
                )
            }
        return swap.settle(
            role = "server",
            oldChannel = oldChannel,
            currentMedium = currentMedium,
            offeredMedium = offer.medium,
            transport = transport,
            provider = offer.provider,
            logger = logger,
        )
    }

    private suspend fun completeServerUpgrade(
        oldChannel: SecureChannel,
        transport: UpgradedTransport,
        credentials: UpgradePathCredentials,
        peerEndpointId: String,
        onPriorChannelTeardown: () -> Unit,
        logger: (String) -> Unit,
    ): PriorChannelSwap {
        val bufferedFrames = mutableListOf<OfflineFrame>()
        val newFramedConnection = transport.asFramedConnection()
        val clientIntro =
            receiveRawUpgradeFrame(
                framedConnection = newFramedConnection,
                expected = BandwidthUpgradeNegotiationFrame.EventType.CLIENT_INTRODUCTION,
                stage = "server raw client introduction",
            )
        validateServerClientIntroduction(
            intro = clientIntro,
            peerEndpointId = peerEndpointId,
        )
        // The ack is the peer's cue to begin tearing down the prior channel
        // (stock GMS clients send their LAST_WRITE right after receiving it),
        // so fallback safety ends here even though our own LAST_WRITE goes
        // out a few lines later.
        onPriorChannelTeardown()
        newFramedConnection.sendFrame(BandwidthUpgradeFrames.clientIntroductionAck().toByteArray())
        logger("medium-upgrade: server sent raw CLIENT_INTRODUCTION_ACK")
        val newChannel = oldChannel.withTransport(newFramedConnection)
        oldChannel.sendOfflineFrame(BandwidthUpgradeFrames.lastWriteToPriorChannel())
        val reader = DualChannelFrameReader(oldChannel, newChannel, logger)
        val peerCommitted =
            receivePeerLastWrite(
                reader = reader,
                stage = "server peer last-write",
                bufferedFrames = bufferedFrames,
                logger = logger,
            )
        if (!peerCommitted) return PriorChannelSwap.PeerDeclined(bufferedFrames)
        oldChannel.sendOfflineFrame(BandwidthUpgradeFrames.safeToClosePriorChannel())
        logger("medium-upgrade: server sent SAFE_TO_CLOSE_PRIOR_CHANNEL on prior channel")
        val consumedPeerSafe =
            drainServerPostSafeFrames(
                reader = reader,
                bufferedFrames = bufferedFrames,
                logger = logger,
            )
        closePriorChannelAfterUpgrade(oldChannel, consumedPeerSafe, logger)
        logger("medium-upgrade: server completed ${credentials.medium}")
        return PriorChannelSwap.Completed(
            ActiveTransportChannel(
                channel = newChannel,
                medium = credentials.medium,
                bufferedFrames = bufferedFrames,
                wifiFrequencyMhz = credentials.wifiDirectFrequencyMhzOrNull(),
            ),
        )
    }

    @Suppress("ReturnCount", "LongParameterList") // Mirrors the server twin; the STA hint is optional.
    suspend fun runClientUpgradeFromOffer(
        oldChannel: SecureChannel,
        currentMedium: Medium,
        offer: OfflineFrame,
        mediumRegistry: MediumRegistry,
        endpointId: String,
        logger: (String) -> Unit,
        staFrequencyMhz: Int = BandwidthUpgradeFrames.STA_FREQUENCY_NOT_SET,
    ): ActiveTransportChannel {
        val credentials =
            decodeOfferCredentials(offer) ?: run {
                logger("medium-upgrade: client received malformed upgrade offer")
                return ActiveTransportChannel(oldChannel, currentMedium)
            }
        val expectsClientIntroductionAck =
            offer.v1.bandwidthUpgradeNegotiation.upgradePathInfo.supportsClientIntroductionAck
        // google/nearby clients disable encryption on the upgraded channel
        // when the offer allows it and the strategy is P2P_POINT_TO_POINT,
        // which every Quick Share session is. GMS 26.41+ servers apply the
        // offer's flag even when the CLIENT_INTRODUCTION says false, so a
        // client that keeps SecureMessage framing ends up talking past a
        // plaintext peer: both sides fail to parse each other's frames.
        val disableEncryption =
            offer.v1.bandwidthUpgradeNegotiation.upgradePathInfo.supportsDisablingEncryption
        if (oldChannel.encryptionDisabled) {
            // A second upgrade from an already-plaintext channel has no
            // sequence-numbered prior stream to merge against; decline it
            // before anything is torn down and stay where we are.
            logger("medium-upgrade: client declined ${credentials.medium} offer on a plaintext channel")
            // Not every medium has an UpgradePathInfo wire slot (BLE_L2CAP
            // does not), so the failure frame is best-effort.
            runCatching { BandwidthUpgradeFrames.upgradeFailure(credentials.medium) }
                .getOrNull()
                ?.let { oldChannel.sendOfflineFrame(it) }
            return ActiveTransportChannel(oldChannel, currentMedium)
        }
        if (credentials.medium == currentMedium) {
            // A peer can offer the medium we are already on (a receiver whose
            // preferred rung failed to prepare falls back to its bootstrap).
            // Adopting it would open a duplicate transport that nobody
            // accepts, so decline and keep the working channel.
            logger("medium-upgrade: client declined ${credentials.medium} offer for the current medium")
            runCatching { BandwidthUpgradeFrames.upgradeFailure(credentials.medium) }
                .getOrNull()
                ?.let { oldChannel.sendOfflineFrame(it) }
            return ActiveTransportChannel(oldChannel, currentMedium)
        }
        val provider = mediumRegistry.providerFor(credentials.medium)
        if (provider == null) {
            logger("medium-upgrade: client has no provider for ${credentials.medium}")
            runCatching { BandwidthUpgradeFrames.upgradeFailure(credentials.medium) }
                .getOrNull()
                ?.let { oldChannel.sendOfflineFrame(it) }
            return ActiveTransportChannel(oldChannel, currentMedium)
        }

        val transport =
            withTimeoutOrNull(UPGRADE_TIMEOUT_MILLIS) {
                provider.adoptUpgrade(credentials)
            }
        if (transport == null) {
            logger("medium-upgrade: client adopt failed for ${credentials.medium}")
            provider.cancelPendingUpgrade()
            oldChannel.sendOfflineFrame(BandwidthUpgradeFrames.upgradeFailure(credentials.medium))
            return ActiveTransportChannel(oldChannel, currentMedium)
        }

        var priorChannelTeardownBegan = false
        val swap =
            runCatching {
                completeClientUpgrade(
                    oldChannel = oldChannel,
                    transport = transport,
                    credentials = credentials,
                    endpointId = endpointId,
                    expectsClientIntroductionAck = expectsClientIntroductionAck,
                    disableEncryption = disableEncryption,
                    onPriorChannelTeardown = { priorChannelTeardownBegan = true },
                    logger = logger,
                    staFrequencyMhz = staFrequencyMhz,
                )
            }.getOrElse { failure ->
                logger(
                    "medium-upgrade: client failed ${credentials.medium}: " +
                        (failure.message ?: failure::class.simpleName),
                )
                transport.close()
                provider.cancelPendingUpgrade()
                // Failures before LAST_WRITE_TO_PRIOR_CHANNEL went out (e.g.
                // the new transport died during the raw introduction) leave
                // the prior channel intact and usable. Once the teardown
                // began, the peer may no longer read anything we write there
                // (and the channel may already be closed), so callers that
                // would otherwise fall back to it must treat the failure as
                // terminal. A peer UPGRADE_FAILURE in place of its LAST_WRITE
                // is not a failure: it comes back as PeerDeclined.
                return ActiveTransportChannel(
                    channel = oldChannel,
                    medium = currentMedium,
                    fallbackChannelUsable = !priorChannelTeardownBegan,
                )
            }
        return swap.settle(
            role = "client",
            oldChannel = oldChannel,
            currentMedium = currentMedium,
            offeredMedium = credentials.medium,
            transport = transport,
            provider = provider,
            logger = logger,
        )
    }

    @Suppress("LongParameterList")
    private suspend fun completeClientUpgrade(
        oldChannel: SecureChannel,
        transport: UpgradedTransport,
        credentials: UpgradePathCredentials,
        endpointId: String,
        expectsClientIntroductionAck: Boolean,
        disableEncryption: Boolean,
        onPriorChannelTeardown: () -> Unit,
        logger: (String) -> Unit,
        staFrequencyMhz: Int,
    ): PriorChannelSwap {
        val bufferedFrames = mutableListOf<OfflineFrame>()
        val newFramedConnection = transport.asFramedConnection()
        newFramedConnection.sendFrame(
            BandwidthUpgradeFrames
                .clientIntroduction(
                    endpointId = endpointId,
                    supportsDisablingEncryption = disableEncryption,
                ).toByteArray(),
        )
        // Fallback safety ends once the CLIENT_INTRODUCTION is on the wire:
        // a stock GMS server starts sending its own LAST_WRITE on the prior
        // channel as soon as the introduction is delivered, without waiting
        // for ours (#260). Failures before this write (dead adopted
        // transport) still hand the prior channel back intact.
        onPriorChannelTeardown()
        if (expectsClientIntroductionAck) {
            receiveRawUpgradeFrame(
                framedConnection = newFramedConnection,
                expected = BandwidthUpgradeNegotiationFrame.EventType.CLIENT_INTRODUCTION_ACK,
                stage = "client raw introduction ack",
            )
            logger("medium-upgrade: client received raw CLIENT_INTRODUCTION_ACK")
        }
        val newChannel = oldChannel.withTransport(newFramedConnection, encryptionDisabled = disableEncryption)
        val reader = DualChannelFrameReader(oldChannel, newChannel, logger)
        val peerCommitted =
            exchangeClientPriorChannelClose(
                oldChannel = oldChannel,
                reader = reader,
                bufferedFrames = bufferedFrames,
                logger = logger,
                staFrequencyMhz = staFrequencyMhz,
            )
        if (!peerCommitted) return PriorChannelSwap.PeerDeclined(bufferedFrames)
        reader.drainAvailableFrames(
            stage = "client post-safe-to-close",
            applicationFrames = bufferedFrames,
        )
        logger(
            "medium-upgrade: client completed ${credentials.medium} " +
                "encryption=${if (disableEncryption) "plaintext" else "encrypted"}",
        )
        return PriorChannelSwap.Completed(
            ActiveTransportChannel(
                channel = newChannel,
                medium = credentials.medium,
                bufferedFrames = bufferedFrames,
                wifiFrequencyMhz = credentials.wifiDirectFrequencyMhzOrNull(),
            ),
        )
    }

    /**
     * Returns `false` when the peer declined the swap with `UPGRADE_FAILURE`
     * instead of its `LAST_WRITE_TO_PRIOR_CHANNEL`; see [receivePeerLastWrite].
     */
    private suspend fun exchangeClientPriorChannelClose(
        oldChannel: SecureChannel,
        reader: DualChannelFrameReader,
        bufferedFrames: MutableList<OfflineFrame>,
        logger: (String) -> Unit,
        staFrequencyMhz: Int,
    ): Boolean {
        oldChannel.sendOfflineFrame(BandwidthUpgradeFrames.lastWriteToPriorChannel())
        val peerCommitted =
            receivePeerLastWrite(
                reader = reader,
                stage = "client peer last-write",
                bufferedFrames = bufferedFrames,
                logger = logger,
            )
        if (!peerCommitted) return false
        oldChannel.sendOfflineFrame(BandwidthUpgradeFrames.safeToClosePriorChannel(staFrequencyMhz))
        receiveAndCheckUpgradeFrame(
            reader = reader,
            expected = BandwidthUpgradeNegotiationFrame.EventType.SAFE_TO_CLOSE_PRIOR_CHANNEL,
            stage = "client peer safe-to-close",
            applicationFrames = bufferedFrames,
            logger = logger,
        )
        closePriorChannelAfterUpgrade(oldChannel, consumedPeerSafe = true, logger = logger)
        return true
    }

    /**
     * Waits up to [timeoutMillis] for the peer's first post-UKEY2 frame.
     *
     * Only the wait for buffered input is time-limited. Once bytes are
     * available the frame is read with no timeout around the read, so a
     * frame whose bytes straddle the deadline comes back as
     * [UpgradeOfferProbe.Offer] or [UpgradeOfferProbe.Other] instead of
     * being decoded into a cancelled coroutine and dropped (#353). When
     * nothing arrives in the window, nothing is consumed, and a later
     * frame stays on the wire for the caller's receive loop.
     */
    suspend fun receiveOfferProbe(
        channel: SecureChannel,
        timeoutMillis: Long = OFFER_WAIT_TIMEOUT_MILLIS,
    ): UpgradeOfferProbe {
        if (!awaitBufferedInput(timeoutMillis, DUAL_CHANNEL_POLL_DELAY_MILLIS, channel::hasBufferedInput)) {
            return UpgradeOfferProbe.None
        }
        val frame = channel.receiveOfflineFrame()
        return if (frame.isBandwidthUpgradeEvent(BandwidthUpgradeNegotiationFrame.EventType.UPGRADE_PATH_AVAILABLE)) {
            UpgradeOfferProbe.Offer(frame)
        } else {
            UpgradeOfferProbe.Other(frame)
        }
    }

    private fun validateServerClientIntroduction(
        intro: OfflineFrame,
        peerEndpointId: String,
    ) {
        val clientIntro = intro.v1.bandwidthUpgradeNegotiation.clientIntroduction
        checkUpgradeEvent(
            frame = intro,
            expected = BandwidthUpgradeNegotiationFrame.EventType.CLIENT_INTRODUCTION,
            stage = "server client introduction",
        )
        if (clientIntro.endpointId != peerEndpointId) {
            error(
                "CLIENT_INTRODUCTION endpoint_id ${clientIntro.endpointId} " +
                    "did not match original $peerEndpointId",
            )
        }
    }

    /**
     * Waits for the peer's `LAST_WRITE_TO_PRIOR_CHANNEL`, buffering the
     * application frames delivered before it. Returns `true` once it
     * arrived (the peer committed to the swap), or `false` when the peer
     * sent `UPGRADE_FAILURE` in its place: the peer reverted its side of
     * the upgrade and keeps using the prior channel (#354). In that case
     * every frame the reader already holds in deliverable order is moved to
     * [bufferedFrames] as well, so nothing read off the prior channel is
     * lost when the reader is dropped. Any other negotiation event, and any
     * read failure, still throws.
     */
    private suspend fun receivePeerLastWrite(
        reader: DualChannelFrameReader,
        stage: String,
        bufferedFrames: MutableList<OfflineFrame>,
        logger: (String) -> Unit,
    ): Boolean {
        val peerLast =
            receiveExpectedUpgradeFrame(
                reader = reader,
                expected = BandwidthUpgradeNegotiationFrame.EventType.LAST_WRITE_TO_PRIOR_CHANNEL,
                stage = stage,
                applicationFrames = bufferedFrames,
                logger = logger,
            )
        if (peerLast.isBandwidthUpgradeEvent(BandwidthUpgradeNegotiationFrame.EventType.UPGRADE_FAILURE)) {
            logger("medium-upgrade: peer sent UPGRADE_FAILURE instead of LAST_WRITE_TO_PRIOR_CHANNEL during $stage")
            reader.takeDeliverableFrames(stage = stage, applicationFrames = bufferedFrames)
            return false
        }
        checkUpgradeEvent(
            frame = peerLast,
            expected = BandwidthUpgradeNegotiationFrame.EventType.LAST_WRITE_TO_PRIOR_CHANNEL,
            stage = stage,
        )
        return true
    }

    private suspend fun drainServerPostSafeFrames(
        reader: DualChannelFrameReader,
        bufferedFrames: MutableList<OfflineFrame>,
        logger: (String) -> Unit,
    ): Boolean {
        val consumedPeerSafe =
            receiveOptionalPeerSafeToClose(
                reader = reader,
                bufferedFrames = bufferedFrames,
                logger = logger,
            )
        logger(
            if (consumedPeerSafe) {
                "medium-upgrade: server consumed peer SAFE_TO_CLOSE on prior channel"
            } else {
                "medium-upgrade: server treating peer LAST_WRITE as sufficient; peer SAFE_TO_CLOSE omitted"
            },
        )
        if (consumedPeerSafe) {
            // The pass that read the peer's SAFE_TO_CLOSE off the prior
            // channel may also have read the peer's next frame off the
            // upgraded channel, with the following sequence number. That
            // frame sits in the reader, already decoded; the reader is
            // dropped after this, so it must be handed on here or the next
            // read on the upgraded channel fails with "expected N, got N+1"
            // (#355). Nothing more is read off either socket: the prior
            // channel now carries only the peer's raw Disconnection, which
            // closePriorChannelAfterUpgrade drains.
            reader.takeDeliverableFrames(
                stage = "server post-peer-safe-to-close",
                applicationFrames = bufferedFrames,
            )
        } else {
            reader.drainAvailableFrames(
                stage = "server post-safe-to-close",
                applicationFrames = bufferedFrames,
            )
        }
        return consumedPeerSafe
    }

    private suspend fun receiveOptionalPeerSafeToClose(
        reader: DualChannelFrameReader,
        bufferedFrames: MutableList<OfflineFrame>,
        logger: (String) -> Unit,
    ): Boolean {
        // The window bounds only the waits inside the reader, never a frame
        // read: the peer's first application frames on the upgraded channel
        // arrive right here, and a read cut off at the deadline would drop
        // one of them (#353). A frame read but not yet delivered when the
        // window closes stays in the reader for drainAvailableFrames.
        val deadline = TimeSource.Monotonic.markNow() + SERVER_PEER_SAFE_DRAIN_MILLIS.milliseconds
        while (!deadline.hasPassedNow()) {
            val remainingMillis = (-deadline.elapsedNow()).inWholeMilliseconds.coerceAtLeast(0L)
            val frame = reader.receiveNextFrameWithin(remainingMillis) ?: break
            when {
                frame.isBandwidthUpgradeEvent(
                    BandwidthUpgradeNegotiationFrame.EventType.SAFE_TO_CLOSE_PRIOR_CHANNEL,
                ) -> return true
                frame.isBandwidthUpgradeNegotiation() -> {
                    logger(
                        "medium-upgrade: ignored ${frame.describeUpgradeEvent()} " +
                            "while draining optional peer SAFE_TO_CLOSE",
                    )
                }
                else -> {
                    logger(
                        "medium-upgrade: buffered ${frame.describeFrameType()} " +
                            "while draining optional peer SAFE_TO_CLOSE",
                    )
                    bufferedFrames += frame
                }
            }
        }
        return false
    }

    private fun decodeOfferCredentials(frame: OfflineFrame): UpgradePathCredentials? {
        if (!frame.isBandwidthUpgradeEvent(BandwidthUpgradeNegotiationFrame.EventType.UPGRADE_PATH_AVAILABLE)) {
            return null
        }
        return BandwidthUpgradeFrames.decodeCredentials(frame.v1.bandwidthUpgradeNegotiation.upgradePathInfo)
    }

    private suspend fun receiveRawUpgradeFrame(
        framedConnection: FramedConnection,
        expected: BandwidthUpgradeNegotiationFrame.EventType,
        stage: String,
    ): OfflineFrame {
        val frame =
            withTimeoutOrNull(UPGRADE_TIMEOUT_MILLIS) {
                while (true) {
                    if (framedConnection.hasBufferedInput()) {
                        return@withTimeoutOrNull parseRawOfflineFrame(framedConnection, stage)
                    }
                    delay(DUAL_CHANNEL_POLL_DELAY_MILLIS)
                }
                error("unreachable")
            } ?: error("Timed out waiting for $stage")
        checkUpgradeEvent(frame = frame, expected = expected, stage = stage)
        return frame
    }

    private suspend fun parseRawOfflineFrame(
        framedConnection: FramedConnection,
        stage: String,
    ): OfflineFrame =
        try {
            OfflineFrame.parseFrom(framedConnection.receiveFrame())
        } catch (e: com.google.protobuf.InvalidProtocolBufferException) {
            error("Malformed raw OfflineFrame during $stage: ${e.message}")
        }

    private suspend fun receiveExpectedUpgradeFrame(
        reader: DualChannelFrameReader,
        expected: BandwidthUpgradeNegotiationFrame.EventType,
        stage: String,
        applicationFrames: MutableList<OfflineFrame>,
        logger: (String) -> Unit,
    ): OfflineFrame {
        while (true) {
            val frame = reader.receiveNextFrame(stage)
            if (frame.isBandwidthUpgradeNegotiation()) {
                return frame
            }
            logger(
                "medium-upgrade: buffered ${frame.describeFrameType()} " +
                    "while waiting for $expected during $stage",
            )
            applicationFrames += frame
        }
    }

    private suspend fun receiveAndCheckUpgradeFrame(
        reader: DualChannelFrameReader,
        expected: BandwidthUpgradeNegotiationFrame.EventType,
        stage: String,
        applicationFrames: MutableList<OfflineFrame>,
        logger: (String) -> Unit,
    ): OfflineFrame =
        receiveExpectedUpgradeFrame(
            reader = reader,
            expected = expected,
            stage = stage,
            applicationFrames = applicationFrames,
            logger = logger,
        ).also { frame ->
            checkUpgradeEvent(
                frame = frame,
                expected = expected,
                stage = stage,
            )
        }

    private suspend fun closePriorChannelAfterUpgrade(
        oldChannel: SecureChannel,
        consumedPeerSafe: Boolean,
        logger: (String) -> Unit,
    ) {
        if (consumedPeerSafe) {
            runCatching { oldChannel.sendRawOfflineFrame(OfflineFrames.disconnection()) }
                .onSuccess { logger("medium-upgrade: sent raw prior-channel Disconnection") }
                .onFailure {
                    logger(
                        "medium-upgrade: failed raw prior-channel Disconnection: " +
                            (it.message ?: it::class.simpleName),
                    )
                }
            drainRawPriorChannelDisconnect(oldChannel, logger)
        } else {
            logger("medium-upgrade: closing prior channel without a raw Disconnection (no peer SAFE_TO_CLOSE)")
        }
        // Diagnostic (#355): the prior channel's transport decides what
        // this close puts on the wire (for a BLE bootstrap see the
        // transport's own log tag), so mark the point in this log.
        runCatching { oldChannel.close() }
            .onSuccess { logger("medium-upgrade: closed prior channel") }
            .onFailure {
                logger("medium-upgrade: prior channel close threw: " + (it.message ?: it::class.simpleName))
            }
    }

    private suspend fun drainRawPriorChannelDisconnect(
        oldChannel: SecureChannel,
        logger: (String) -> Unit,
    ) {
        val sawInput =
            awaitBufferedInput(
                PRIOR_CHANNEL_DISCONNECT_DRAIN_MILLIS,
                DUAL_CHANNEL_POLL_DELAY_MILLIS,
                oldChannel::hasBufferedInput,
            )
        if (!sawInput) {
            // Diagnostic (#355): the peer had not answered on the prior
            // channel by the time it is closed.
            logger(
                "medium-upgrade: no prior-channel frame within ${PRIOR_CHANNEL_DISCONNECT_DRAIN_MILLIS}ms " +
                    "after the raw Disconnection",
            )
            return
        }
        runCatching { oldChannel.receiveRawOfflineFrame() }
            .onSuccess {
                logger("medium-upgrade: drained raw prior-channel ${it.describeFrameType()} after safe-to-close")
            }.onFailure {
                logger(
                    "medium-upgrade: ignored prior-channel close drain failure: " +
                        (it.message ?: it::class.simpleName),
                )
            }
    }

    private fun checkUpgradeEvent(
        frame: OfflineFrame,
        expected: BandwidthUpgradeNegotiationFrame.EventType,
        stage: String,
    ) {
        if (!frame.isBandwidthUpgradeEvent(expected)) {
            val actual = frame.describeUpgradeEvent()
            error("Expected $expected during $stage, got $actual")
        }
    }

    private fun OfflineFrame.describeUpgradeEvent(): String =
        if (hasV1() && v1.type == V1Frame.FrameType.BANDWIDTH_UPGRADE_NEGOTIATION) {
            v1.bandwidthUpgradeNegotiation.eventType.toString()
        } else {
            v1.type.toString()
        }

    private fun OfflineFrame.describeFrameType(): String =
        if (hasV1()) {
            if (v1.type == V1Frame.FrameType.BANDWIDTH_UPGRADE_NEGOTIATION) {
                "${v1.type}(${v1.bandwidthUpgradeNegotiation.eventType})"
            } else if (v1.type == V1Frame.FrameType.BANDWIDTH_UPGRADE_RETRY) {
                "${v1.type}(request=${v1.bandwidthUpgradeRetry.isRequest})"
            } else {
                v1.type.toString()
            }
        } else {
            "NO_V1"
        }

    private fun OfflineFrame.isBandwidthUpgradeNegotiation(): Boolean =
        hasV1() && v1.type == V1Frame.FrameType.BANDWIDTH_UPGRADE_NEGOTIATION

    private fun OfflineFrame.isBandwidthUpgradeEvent(expected: BandwidthUpgradeNegotiationFrame.EventType): Boolean =
        hasV1() &&
            v1.type == V1Frame.FrameType.BANDWIDTH_UPGRADE_NEGOTIATION &&
            v1.bandwidthUpgradeNegotiation.eventType == expected

    internal class DualChannelFrameReader(
        oldChannel: SecureChannel,
        newChannel: SecureChannel,
        private val logger: (String) -> Unit,
    ) {
        private val upgradedSource = FrameSource("upgraded", newChannel)
        private val sources =
            listOf(
                FrameSource("prior", oldChannel),
                upgradedSource,
            )
        private val pendingFrames: TreeMap<Int, SequencedRead> = TreeMap()

        // A plaintext upgraded channel carries no sequence numbers, so its
        // frames cannot be merged with the prior channel by sequence. The
        // peer only writes there after it switched writers, i.e. after its
        // LAST_WRITE_TO_PRIOR_CHANNEL on the prior channel, so they queue in
        // arrival order and are released once that LAST_WRITE is delivered
        // (google/nearby reads the prior channel up to LAST_WRITE first).
        private val plaintextUpgraded = newChannel.encryptionDisabled
        private val plaintextUpgradedFrames = ArrayDeque<OfflineFrame>()
        private var priorLastWriteDelivered = false
        private var nextSequenceNumber: Int =
            (oldChannel.nextReceiveSequenceNumber + 1)
                .also { next ->
                    check(next <= Int.MAX_VALUE.toLong()) {
                        "Receive sequence number overflowed Int.MAX_VALUE; close the channel"
                    }
                }.toInt()

        suspend fun receiveNextFrame(stage: String): OfflineFrame =
            receiveNextFrameWithin(UPGRADE_TIMEOUT_MILLIS) ?: error("Timed out waiting for $stage")

        /**
         * Returns the next in-order frame, or `null` once [timeoutMillis]
         * passes without a deliverable frame.
         *
         * The window bounds the loop, never a frame read: reads run outside
         * any coroutine timeout and always complete, and the deadline is
         * checked only between read passes. A frame read near the deadline
         * but not yet deliverable stays queued in this reader for the next
         * call or [drainAvailableFrames] (#353). The deadline is checked
         * after busy passes too, so a peer that keeps the sockets readable
         * with frames that never become deliverable (a sequence gap, or
         * plaintext upgraded frames ahead of a missing LAST_WRITE) cannot
         * keep this loop reading past its window.
         */
        suspend fun receiveNextFrameWithin(timeoutMillis: Long): OfflineFrame? {
            val deadline = TimeSource.Monotonic.markNow() + timeoutMillis.milliseconds
            while (true) {
                deliverNextPendingFrame()?.let { return it }

                var readAny = false
                for (source in sources) {
                    if (source.hasBufferedInput()) {
                        readFrom(source)
                        readAny = true
                    }
                }
                if (deadline.hasPassedNow()) return deliverNextPendingFrame()
                if (!readAny) {
                    delay(DUAL_CHANNEL_POLL_DELAY_MILLIS)
                }
            }
        }

        /**
         * Reads both channels until they stay idle for
         * [DUAL_CHANNEL_DRAIN_IDLE_ATTEMPTS] polls, moving every frame that
         * becomes deliverable into [applicationFrames].
         *
         * The idle counter restarts on every read, so a peer that keeps
         * writing would keep this loop reading forever and buffer its whole
         * stream in memory. [maxMillis] bounds the drain as a whole: once it
         * passes, the frames already read and deliverable are handed over
         * and the rest stays on the sockets for the caller's receive loop.
         * The deadline is checked only between read passes, so no frame is
         * cut off mid-read.
         */
        suspend fun drainAvailableFrames(
            stage: String,
            applicationFrames: MutableList<OfflineFrame>,
            maxMillis: Long = DUAL_CHANNEL_DRAIN_MAX_MILLIS,
        ) {
            val deadline = TimeSource.Monotonic.markNow() + maxMillis.milliseconds
            var idleAttempts = 0
            while (idleAttempts < DUAL_CHANNEL_DRAIN_IDLE_ATTEMPTS) {
                if (deadline.hasPassedNow()) {
                    logger("medium-upgrade: drain during $stage reached its ${maxMillis}ms bound")
                    takeDeliverableFrames(stage = stage, applicationFrames = applicationFrames)
                    return
                }
                val delivered = deliverNextPendingFrame()
                if (delivered != null) {
                    logger("medium-upgrade: buffered ${delivered.describeFrameType()} during $stage")
                    applicationFrames += delivered
                    idleAttempts = 0
                    continue
                }

                var readAny = false
                for (source in sources) {
                    if (source.hasBufferedInput()) {
                        readFrom(source)
                        readAny = true
                    }
                }
                if (readAny) {
                    idleAttempts = 0
                } else {
                    idleAttempts += 1
                    delay(DUAL_CHANNEL_POLL_DELAY_MILLIS)
                }
            }
            logUndeliverableFrames(stage)
        }

        /**
         * Moves every frame already read and deliverable in sequence order
         * into [applicationFrames] without reading anything more off either
         * socket. Used when the swap is abandoned and this reader is
         * dropped, so frames it decoded ahead of delivery are not lost.
         */
        suspend fun takeDeliverableFrames(
            stage: String,
            applicationFrames: MutableList<OfflineFrame>,
        ) {
            while (true) {
                val delivered = deliverNextPendingFrame() ?: break
                logger("medium-upgrade: buffered ${delivered.describeFrameType()} during $stage")
                applicationFrames += delivered
            }
            logUndeliverableFrames(stage)
        }

        /**
         * Diagnostic only (#355): frames still queued here are lost when
         * the reader is dropped. Logging their sequence numbers and sources
         * makes a later sequence-number mismatch traceable to this point.
         */
        private fun logUndeliverableFrames(stage: String) {
            if (pendingFrames.isEmpty() && plaintextUpgradedFrames.isEmpty()) return
            val sequenced =
                pendingFrames.entries.joinToString { (sequence, read) -> "seq=$sequence from ${read.source.name}" }
            logger(
                "medium-upgrade: ${pendingFrames.size + plaintextUpgradedFrames.size} undeliverable frame(s) " +
                    "left in reader during $stage; next expected seq=$nextSequenceNumber; " +
                    "pending=[$sequenced] plaintext=${plaintextUpgradedFrames.size}",
            )
        }

        private suspend fun readFrom(source: FrameSource) {
            if (plaintextUpgraded && source === upgradedSource) {
                val frame = source.channel.receivePlaintextOfflineFrame()
                plaintextUpgradedFrames.addLast(frame)
                logger("medium-upgrade: decoded ${frame.describeFrameType()} plaintext from ${source.name}")
                return
            }
            val sequenced = source.channel.receiveSequencedOfflineFrame()
            check(sequenced.sequenceNumber >= nextSequenceNumber) {
                "Received stale SecureMessage sequence ${sequenced.sequenceNumber} from " +
                    "${source.name}; next expected is $nextSequenceNumber"
            }
            val previous =
                pendingFrames.putIfAbsent(
                    sequenced.sequenceNumber,
                    SequencedRead(source, sequenced),
                )
            check(previous == null) {
                "Received duplicate SecureMessage sequence ${sequenced.sequenceNumber} " +
                    "from ${source.name} and ${previous?.source?.name}"
            }
            logger(
                "medium-upgrade: decoded ${sequenced.frame.describeFrameType()} " +
                    "seq=${sequenced.sequenceNumber} from ${source.name}",
            )
        }

        private suspend fun deliverNextPendingFrame(): OfflineFrame? {
            val next = pendingFrames.remove(nextSequenceNumber) ?: return deliverNextPlaintextFrame()
            val frame = next.source.channel.acceptSequencedOfflineFrame(next.sequenced)
            logger(
                "medium-upgrade: delivered ${frame.describeFrameType()} " +
                    "seq=$nextSequenceNumber from ${next.source.name}",
            )
            nextSequenceNumber += 1
            if (frame.isBandwidthUpgradeEvent(BandwidthUpgradeNegotiationFrame.EventType.LAST_WRITE_TO_PRIOR_CHANNEL)) {
                priorLastWriteDelivered = true
            }
            return frame
        }

        private fun deliverNextPlaintextFrame(): OfflineFrame? =
            plaintextUpgradedFrames
                .takeIf { priorLastWriteDelivered }
                ?.removeFirstOrNull()
                ?.also { frame ->
                    logger(
                        "medium-upgrade: delivered ${frame.describeFrameType()} " +
                            "plaintext from ${upgradedSource.name}",
                    )
                }

        private class FrameSource(
            val name: String,
            val channel: SecureChannel,
        ) {
            fun hasBufferedInput(): Boolean = runCatching { channel.hasBufferedInput() }.getOrDefault(false)
        }

        private data class SequencedRead(
            val source: FrameSource,
            val sequenced: SequencedOfflineFrame,
        )
    }

    internal const val UPGRADE_TIMEOUT_MILLIS: Long = 30_000L
    internal const val OFFER_WAIT_TIMEOUT_MILLIS: Long = 1_500L
    private const val SERVER_PEER_SAFE_DRAIN_MILLIS: Long = 500L
    private const val PRIOR_CHANNEL_DISCONNECT_DRAIN_MILLIS: Long = 200L
    private const val DUAL_CHANNEL_DRAIN_IDLE_ATTEMPTS: Int = 25
    private const val DUAL_CHANNEL_DRAIN_MAX_MILLIS: Long = 1_000L
    private const val DUAL_CHANNEL_POLL_DELAY_MILLIS: Long = 10L
}

/**
 * An `UPGRADE_PATH_AVAILABLE` offer that is on the wire and whose
 * [provider] is listening for the peer. Settled by exactly one of
 * [BandwidthUpgradeOrchestrator.completeOfferedUpgrade] or [abandon].
 */
internal class ServerUpgradeOffer(
    val credentials: UpgradePathCredentials,
    val provider: MediumProvider,
) {
    val medium: Medium
        get() = credentials.medium

    /**
     * Start accepting the peer on the offered medium without waiting for
     * it. The caller polls [Deferred.isCompleted] (or awaits) and MUST
     * settle the job through [abandon] when it stops caring, so a listener
     * parked in `accept()` is closed rather than leaked. Provider failures
     * are folded into `null` so a completed-with-null job means "no
     * transport"; only cancellation escapes.
     */
    fun launchAccept(
        scope: CoroutineScope,
        logger: (String) -> Unit,
    ): Deferred<UpgradedTransport?> =
        scope.async {
            try {
                provider.acceptUpgrade()
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (
                @Suppress("TooGenericExceptionCaught") e: Exception,
            ) {
                logger(
                    "medium-upgrade: server accept threw for $medium: " +
                        (e.message ?: e::class.simpleName),
                )
                null
            }
        }

    /**
     * Give up on the pending offer: release the provider's listener and,
     * when [notifyPeer] is set, tell the peer the offered path failed so a
     * stock client stops trying to reach it. [pendingAccept] (when given)
     * is joined after the listener is closed so the join cannot hang on a
     * blocking `accept()`.
     */
    suspend fun abandon(
        oldChannel: SecureChannel,
        reason: String,
        notifyPeer: Boolean,
        logger: (String) -> Unit,
        pendingAccept: Deferred<UpgradedTransport?>? = null,
    ) {
        logger("medium-upgrade: $reason")
        provider.cancelPendingUpgrade()
        pendingAccept?.cancelAndJoin()
        if (notifyPeer) {
            runCatching { oldChannel.sendOfflineFrame(BandwidthUpgradeFrames.upgradeFailure(medium)) }
        }
    }
}

/**
 * Outcome of the prior-channel close exchange once the upgraded transport
 * is connected: either the swap completed, or the peer declined it with
 * `UPGRADE_FAILURE` where its `LAST_WRITE_TO_PRIOR_CHANNEL` belonged and
 * the prior channel stays in use (#354).
 */
private sealed interface PriorChannelSwap {
    data class Completed(
        val activeTransport: ActiveTransportChannel,
    ) : PriorChannelSwap

    data class PeerDeclined(
        val bufferedFrames: List<OfflineFrame>,
    ) : PriorChannelSwap
}

/**
 * The channel the session continues on after the swap ran to its end.
 *
 * For [PriorChannelSwap.PeerDeclined] the peer reported `UPGRADE_FAILURE`
 * on the prior channel where its `LAST_WRITE_TO_PRIOR_CHANNEL` was
 * expected, so it never began tearing that channel down and keeps reading
 * it (stock GMS reverts its side and stays on the prior channel, e.g.
 * after its own write to the new socket failed; #354). The upgraded
 * transport is released and the prior channel comes back usable, with
 * every application frame that arrived while we waited, in sequence
 * order, so the sharing FSM and the receive sequence stay aligned.
 */
@Suppress("LongParameterList")
private fun PriorChannelSwap.settle(
    role: String,
    oldChannel: SecureChannel,
    currentMedium: Medium,
    offeredMedium: Medium,
    transport: UpgradedTransport,
    provider: MediumProvider,
    logger: (String) -> Unit,
): ActiveTransportChannel =
    when (this) {
        is PriorChannelSwap.Completed -> activeTransport
        is PriorChannelSwap.PeerDeclined -> {
            logger(
                "medium-upgrade: $role peer reported UPGRADE_FAILURE for $offeredMedium instead of " +
                    "LAST_WRITE_TO_PRIOR_CHANNEL; continuing on $currentMedium " +
                    "with ${bufferedFrames.size} buffered frame(s)",
            )
            runCatching { transport.close() }
            provider.cancelPendingUpgrade()
            ActiveTransportChannel(
                channel = oldChannel,
                medium = currentMedium,
                bufferedFrames = bufferedFrames,
                fallbackChannelUsable = true,
            )
        }
    }

internal data class ActiveTransportChannel(
    val channel: SecureChannel,
    val medium: Medium,
    val bufferedFrames: List<OfflineFrame> = emptyList(),
    val wifiFrequencyMhz: Int? = null,
    /**
     * False only when this is a failure result whose [channel] is the prior
     * channel AND the failed upgrade had already passed the point where the
     * peer commits to tearing the prior channel down — continuing the session
     * on it would write into a socket the peer stopped reading. True for
     * every other result, including the pre-commitment failure paths that
     * hand the prior channel back intact.
     *
     * The commitment boundary is peer-behavior-driven, not our-writes-driven
     * (#260): the client path marks it once its CLIENT_INTRODUCTION is on the
     * wire (a stock GMS server LAST_WRITEs the prior channel as soon as the
     * introduction is delivered), and the server path marks it once its
     * CLIENT_INTRODUCTION_ACK goes out (a stock GMS client LAST_WRITEs right
     * after receiving the ack). Both
     * [BandwidthUpgradeOrchestrator.runClientUpgradeFromOffer] and
     * [BandwidthUpgradeOrchestrator.runServerUpgradeIfAvailable] maintain it.
     * A peer that answers with `UPGRADE_FAILURE` where its
     * `LAST_WRITE_TO_PRIOR_CHANNEL` belongs never tore the prior channel
     * down, so that result keeps this true (#354).
     */
    val fallbackChannelUsable: Boolean = true,
)

internal sealed interface UpgradeOfferProbe {
    data object None : UpgradeOfferProbe

    data class Offer(
        val frame: OfflineFrame,
    ) : UpgradeOfferProbe

    data class Other(
        val frame: OfflineFrame,
    ) : UpgradeOfferProbe
}
