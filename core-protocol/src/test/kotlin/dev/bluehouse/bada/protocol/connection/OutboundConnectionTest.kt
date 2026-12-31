/*
 * Copyright 2026 Bada contributors.
 *
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package dev.bluehouse.bada.protocol.connection

import com.google.common.truth.Truth.assertThat
import com.google.location.nearby.connections.proto.OfflineWireFormatsProto.BandwidthUpgradeNegotiationFrame
import com.google.location.nearby.connections.proto.OfflineWireFormatsProto.MediumMetadata
import com.google.location.nearby.connections.proto.OfflineWireFormatsProto.OfflineFrame
import com.google.location.nearby.connections.proto.OfflineWireFormatsProto.PayloadTransferFrame.PayloadHeader
import com.google.location.nearby.connections.proto.OfflineWireFormatsProto.V1Frame
import com.google.security.cryptauth.lib.securegcm.UkeyProto.Ukey2Message
import dev.bluehouse.bada.protocol.crypto.D2DKeyDerivation
import dev.bluehouse.bada.protocol.crypto.D2DRole
import dev.bluehouse.bada.protocol.crypto.securemessage.SecureChannel
import dev.bluehouse.bada.protocol.endpoint.DeviceType
import dev.bluehouse.bada.protocol.endpoint.EndpointInfo
import dev.bluehouse.bada.protocol.medium.LocalWifiCapabilities
import dev.bluehouse.bada.protocol.medium.Medium
import dev.bluehouse.bada.protocol.medium.MediumLadder
import dev.bluehouse.bada.protocol.medium.MediumProvider
import dev.bluehouse.bada.protocol.medium.MediumRegistry
import dev.bluehouse.bada.protocol.medium.UpgradePathCredentials
import dev.bluehouse.bada.protocol.medium.UpgradedTransport
import dev.bluehouse.bada.protocol.medium.probeNearbyMultiplexServerTransport
import dev.bluehouse.bada.protocol.payload.FileDestinationFactory
import dev.bluehouse.bada.protocol.qr.GeneratedQrKeyData
import dev.bluehouse.bada.protocol.qr.QrKeyData
import dev.bluehouse.bada.protocol.qr.QrScannedKey
import dev.bluehouse.bada.protocol.transport.ConnectedTransport
import dev.bluehouse.bada.protocol.transport.FramedConnection
import dev.bluehouse.bada.protocol.transport.asConnectedTransport
import dev.bluehouse.bada.protocol.ukey2.Ukey2Server
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Timeout
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.channels.Channels
import java.nio.channels.ReadableByteChannel
import java.nio.channels.SeekableByteChannel
import java.security.SecureRandom
import java.util.concurrent.TimeUnit

/**
 * End-to-end integration tests for [OutboundConnection].
 *
 * Each test pairs the SUT against the production [InboundConnection]
 * (issue #16) over a real loopback `Socket` pair. The whole wire
 * protocol — TCP framing, UKEY2, SecureMessage, payload chunking,
 * sharing FSM — runs unmodified on both sides. This is the most
 * valuable interop check available before #28 lands real Quick Share
 * peer testing.
 *
 * Tests cover the four terminal outcomes:
 *
 *  - **Accept path**: peer receives every announced file in full and
 *    both sides reach Completed.
 *  - **Reject path**: peer rejects in the consent sheet, sender
 *    surfaces Rejected.
 *  - **Cancel path**: sender cancels mid-flight, both sides surface
 *    Cancelled.
 *  - **State flow**: the StateFlow emits the documented sequence
 *    (Connecting → Handshaking → AwaitingRemoteAcceptance → Sending
 *    → Completed) including a non-empty PIN.
 */
@Timeout(value = 30, unit = TimeUnit.SECONDS, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
@Suppress("LargeClass")
class OutboundConnectionTest {
    private lateinit var serverSocket: ServerSocket
    private val openedSockets: MutableList<Socket> = mutableListOf()

    @AfterEach
    fun tearDown() {
        openedSockets.forEach { runCatching { it.close() } }
        if (::serverSocket.isInitialized) {
            runCatching { serverSocket.close() }
        }
    }

    /**
     * In-memory file destination factory for the inbound side. Backs
     * each payload with a [SeekableByteChannel] so the assembler's
     * #44 out-of-order write path is exercised end-to-end.
     */
    private class InMemoryFactory : FileDestinationFactory {
        val output: MutableMap<Long, InMemorySeekable> = HashMap()

        override fun open(header: PayloadHeader): SeekableByteChannel {
            val ch = InMemorySeekable()
            output[header.id] = ch
            return ch
        }
    }

    /**
     * Lightweight in-memory [SeekableByteChannel] used by the test
     * factory. See [InboundConnectionTest.InMemorySeekable] for the
     * full contract; duplicated here to keep tests independent.
     */
    private class InMemorySeekable : SeekableByteChannel {
        private var buffer: ByteArray = ByteArray(0)
        private var size: Long = 0
        private var pos: Long = 0
        private var open: Boolean = true

        fun toByteArray(): ByteArray = buffer.copyOf(size.toInt())

        override fun isOpen(): Boolean = open

        override fun close() {
            open = false
        }

        override fun read(dst: ByteBuffer): Int = throw UnsupportedOperationException()

        override fun write(src: ByteBuffer): Int {
            val n = src.remaining()
            if (n == 0) return 0
            ensureCapacity(pos + n)
            src.get(buffer, pos.toInt(), n)
            pos += n
            if (pos > size) size = pos
            return n
        }

        override fun position(): Long = pos

        override fun position(newPosition: Long): SeekableByteChannel {
            pos = newPosition
            return this
        }

        override fun size(): Long = size

        override fun truncate(newSize: Long): SeekableByteChannel {
            if (newSize < size) size = newSize
            if (pos > size) pos = size
            return this
        }

        private fun ensureCapacity(min: Long) {
            if (min <= buffer.size) return
            var newCap = buffer.size.coerceAtLeast(16)
            while (newCap < min) newCap = (newCap + (newCap shr 1)).coerceAtLeast(min.toInt())
            buffer = buffer.copyOf(newCap)
        }
    }

    /**
     * Bind a [ServerSocket] on the loopback address and accept one
     * connection. Returns the receiver-side `Socket` once
     * [OutboundConnection]'s internal [Socket.connect] completes.
     *
     * The `accept` lambda dispatches onto [Dispatchers.IO] because
     * `ServerSocket.accept()` is blocking — calling it on the
     * `runTest` scheduler would pin the only test thread.
     */
    private suspend fun listenAndAcceptInBackground(): Pair<Int, suspend () -> Socket> {
        serverSocket = withContext(Dispatchers.IO) { ServerSocket(0, 0, InetAddress.getLoopbackAddress()) }
        val accept: suspend () -> Socket = {
            val sock = withContext(Dispatchers.IO) { serverSocket.accept() }
            openedSockets += sock
            sock
        }
        return serverSocket.localPort to accept
    }

    private suspend fun connectedSocketPair(): Pair<Socket, Socket> {
        val listener = withContext(Dispatchers.IO) { ServerSocket(0, 0, InetAddress.getLoopbackAddress()) }
        val client = withContext(Dispatchers.IO) { Socket(InetAddress.getLoopbackAddress(), listener.localPort) }
        val server = withContext(Dispatchers.IO) { listener.accept() }
        runCatching { listener.close() }
        openedSockets += client
        openedSockets += server
        return client to server
    }

    private class LoopbackUpgradePair(
        private val medium: Medium = Medium.BLUETOOTH,
    ) {
        val wifiFrequencyMhz: Int? =
            if (medium == Medium.WIFI_DIRECT) {
                WIFI_DIRECT_TEST_FREQUENCY_MHZ
            } else {
                null
            }
        private val credentials: UpgradePathCredentials =
            if (medium == Medium.WIFI_DIRECT) {
                UpgradePathCredentials.WifiDirect(
                    ipAddress = byteArrayOf(127, 0, 0, 1),
                    port = 1,
                    ssid = "DIRECT-bada-test",
                    passphrase = "12345678",
                    frequency = WIFI_DIRECT_TEST_FREQUENCY_MHZ,
                )
            } else {
                UpgradePathCredentials.Generic(medium)
            }
        private val clientSocket: Socket
        private val serverSocket: Socket

        init {
            val (client, server) = createPair()
            clientSocket = client
            serverSocket = server
        }

        val clientProvider: MediumProvider =
            object : MediumProvider {
                override val medium: Medium = this@LoopbackUpgradePair.medium

                override fun isSupported(): Boolean = true

                override suspend fun adoptUpgrade(credentials: UpgradePathCredentials): UpgradedTransport? =
                    UpgradedTransport.SocketBacked(medium, clientSocket)
            }

        val serverProvider: MediumProvider =
            object : MediumProvider {
                override val medium: Medium = this@LoopbackUpgradePair.medium

                override fun isSupported(): Boolean = true

                override suspend fun prepareUpgrade(): UpgradePathCredentials = credentials

                override suspend fun acceptUpgrade(): UpgradedTransport =
                    UpgradedTransport.SocketBacked(medium, serverSocket)
            }

        fun close() {
            runCatching { clientSocket.close() }
            runCatching { serverSocket.close() }
        }

        private fun createPair(): Pair<Socket, Socket> {
            val listener = ServerSocket(0, 0, InetAddress.getLoopbackAddress())
            val client = Socket(InetAddress.getLoopbackAddress(), listener.localPort)
            val server = listener.accept()
            listener.close()
            return client to server
        }
    }

    private class SupportedProvider(
        override val medium: Medium,
    ) : MediumProvider {
        override fun isSupported(): Boolean = true
    }

    private fun customEndpointInfo(name: String = "Bada177Lab"): EndpointInfo =
        EndpointInfo(
            version = 1,
            hidden = false,
            deviceType = DeviceType.PHONE,
            reserved = false,
            metadata = ByteArray(EndpointInfo.METADATA_LEN) { index -> (index + 1).toByte() },
            deviceName = name,
        )

    /** Build a [FileSource] backed by an in-memory byte array. */
    private fun bytesSource(
        name: String,
        bytes: ByteArray,
        payloadId: Long,
        mimeType: String = "application/octet-stream",
    ): FileSource =
        FileSource(
            name = name,
            size = bytes.size.toLong(),
            mimeType = mimeType,
            lastModifiedTimestampMillis = 0L,
            payloadId = payloadId,
            open = { Channels.newChannel(ByteArrayInputStream(bytes)) as ReadableByteChannel },
        )

    private class CloseAwareBlockingInputStream : InputStream() {
        private val lock = Object()
        private var closed: Boolean = false

        override fun read(): Int {
            synchronized(lock) {
                while (!closed) {
                    lock.wait()
                }
            }
            return -1
        }

        override fun read(
            b: ByteArray,
            off: Int,
            len: Int,
        ): Int = read()

        override fun close() {
            synchronized(lock) {
                closed = true
                lock.notifyAll()
            }
        }
    }

    private class HangingConnectedTransport : ConnectedTransport {
        override val medium: Medium = Medium.BLE
        override val inputStream: CloseAwareBlockingInputStream = CloseAwareBlockingInputStream()
        override val outputStream: ByteArrayOutputStream = ByteArrayOutputStream()
        var closed: Boolean = false
            private set

        override fun close() {
            closed = true
            inputStream.close()
            outputStream.close()
        }
    }

    /**
     * Receiver-side transport over [socket] that splits ONE outgoing frame
     * across the sender's offer-probe deadline (#353): write number
     * [stalledWriteIndex] (1-based; every [FramedConnection.sendFrame] is one
     * write) puts its first [bytesBeforeStall] bytes on the wire at once,
     * then holds the rest for [stallMillis]. Every other write goes straight
     * through. [stalled] reports whether the stall actually happened, so a
     * test cannot pass because the scripted timing never triggered.
     */
    private class StallingWriteTransport(
        private val socket: Socket,
        override val medium: Medium,
        private val stalledWriteIndex: Int,
        private val bytesBeforeStall: Int,
        private val stallMillis: Long,
    ) : ConnectedTransport {
        @Volatile
        var stalled: Boolean = false
            private set

        override val inputStream: InputStream = socket.getInputStream()

        override val outputStream: OutputStream =
            object : OutputStream() {
                private val delegate = socket.getOutputStream()
                private var writes: Int = 0

                override fun write(b: Int) {
                    delegate.write(b)
                }

                override fun write(
                    b: ByteArray,
                    off: Int,
                    len: Int,
                ) {
                    writes += 1
                    if (writes != stalledWriteIndex) {
                        delegate.write(b, off, len)
                        return
                    }
                    delegate.write(b, off, bytesBeforeStall)
                    delegate.flush()
                    stalled = true
                    Thread.sleep(stallMillis)
                    delegate.write(b, off + bytesBeforeStall, len - bytesBeforeStall)
                }

                override fun flush() {
                    delegate.flush()
                }
            }

        override fun close() {
            socket.close()
        }
    }

    @Test
    fun `accept path - file payload completes through full lifecycle`() =
        runBlocking {
            withTimeout(WALLCLOCK_TIMEOUT_MS) {
                val (port, accept) = listenAndAcceptInBackground()
                val factory = InMemoryFactory()
                val outbound =
                    OutboundConnection(
                        targetAddress = InetAddress.getLoopbackAddress(),
                        port = port,
                        secureRandom = SecureRandom("outbound-accept".toByteArray()),
                    )

                val fileBytes = ByteArray(8000) { (it and 0xFF).toByte() }
                val payloadId = 0x4242L
                val files = listOf(bytesSource("hello.bin", fileBytes, payloadId))

                coroutineScope {
                    val outboundJob = async { outbound.run(files) }

                    // Accept on the receiver side and run the InboundConnection
                    // SUT against the same connection.
                    val inbound =
                        InboundConnection(
                            socket = accept(),
                            secureRandom = SecureRandom("inbound-accept".toByteArray()),
                        )

                    // Auto-accept the consent sheet as soon as it appears.
                    launch {
                        inbound.state.first { it is InboundConnectionState.WaitingForUserConsent }
                        inbound.submitUserConsent(accepted = true)
                    }

                    val inboundResult = inbound.run(factory)
                    val outboundResult = outboundJob.await()

                    assertThat(outboundResult).isEqualTo(OutboundResult.Completed)
                    assertThat(inboundResult).isInstanceOf(InboundResult.Completed::class.java)
                }

                // File bytes round-tripped intact?
                val received = factory.output[payloadId]?.toByteArray()
                assertThat(received).isEqualTo(fileBytes)

                assertThat(outbound.state.value).isEqualTo(OutboundConnectionState.Completed)
            }
        }

    @Test
    fun `QR path - receiver holding the scanned key sees a verified sender`() =
        runBlocking {
            val sender = QrKeyData.generate()
            assertThat(runQrLoopback(sender, receiverKey = QrScannedKey.PublicKey(sender.qrKeyData))).isTrue()
        }

    @Test
    fun `QR path - receiver holding another code's key does not trust the sender`() =
        runBlocking {
            val sender = QrKeyData.generate()
            val other = QrScannedKey.PublicKey(QrKeyData.generate().qrKeyData)
            assertThat(runQrLoopback(sender, receiverKey = other)).isFalse()
        }

    @Test
    fun `QR path - receiver holding a Samsung symmetric key does not trust a signing sender`() =
        runBlocking {
            val sender = QrKeyData.generate()
            val scanned = QrScannedKey.parse("https://qr.quickshare.samsungcloud.com/AbCdEfGh1234")!!
            assertThat(runQrLoopback(sender, receiverKey = scanned)).isFalse()
        }

    /**
     * Sends one file from an [OutboundConnection] signing with [sender]'s key
     * to an [InboundConnection] that scanned [receiverKey], and returns the
     * receiver's [TransferMetadata.qrVerifiedSender].
     */
    private suspend fun runQrLoopback(
        sender: GeneratedQrKeyData,
        receiverKey: QrScannedKey,
    ): Boolean =
        withTimeout(WALLCLOCK_TIMEOUT_MS) {
            val (port, accept) = listenAndAcceptInBackground()
            val outbound =
                OutboundConnection(
                    targetAddress = InetAddress.getLoopbackAddress(),
                    port = port,
                    secureRandom = SecureRandom("outbound-qr".toByteArray()),
                    qrSigningKey = sender.keyPair.private,
                )
            val files = listOf(bytesSource("qr.bin", ByteArray(64) { it.toByte() }, 0x5151L))
            coroutineScope {
                val outboundJob = async { outbound.run(files) }
                val inbound =
                    InboundConnection(
                        transport = accept().asConnectedTransport(),
                        secureRandom = SecureRandom("inbound-qr".toByteArray()),
                        qrKeyProvider = { receiverKey },
                    )
                val consent =
                    async {
                        val waiting =
                            inbound.state.first { it is InboundConnectionState.WaitingForUserConsent }
                                as InboundConnectionState.WaitingForUserConsent
                        inbound.submitUserConsent(accepted = true)
                        waiting.metadata.qrVerifiedSender
                    }
                assertThat(inbound.run(InMemoryFactory())).isInstanceOf(InboundResult.Completed::class.java)
                assertThat(outboundJob.await()).isEqualTo(OutboundResult.Completed)
                consent.await()
            }
        }

    @Test
    fun `accept path - preconnected transport completes through full lifecycle`() =
        runBlocking {
            withTimeout(WALLCLOCK_TIMEOUT_MS) {
                val (client, server) = connectedSocketPair()
                val factory = InMemoryFactory()
                val outbound =
                    OutboundConnection(
                        transport = client.asConnectedTransport(Medium.BLUETOOTH),
                        secureRandom = SecureRandom("outbound-preconnected".toByteArray()),
                    )

                val fileBytes = ByteArray(2048) { (it and 0xFF).toByte() }
                val payloadId = 0x5152L
                val files = listOf(bytesSource("preconnected.bin", fileBytes, payloadId))

                coroutineScope {
                    val outboundJob = async { outbound.run(files) }
                    val inbound =
                        InboundConnection(
                            transport = server.asConnectedTransport(Medium.BLUETOOTH),
                            secureRandom = SecureRandom("inbound-preconnected".toByteArray()),
                        )

                    launch {
                        inbound.state.first { it is InboundConnectionState.WaitingForUserConsent }
                        inbound.submitUserConsent(accepted = true)
                    }

                    val inboundResult = inbound.run(factory)
                    val outboundResult = outboundJob.await()

                    assertThat(outboundResult).isEqualTo(OutboundResult.Completed)
                    assertThat(inboundResult).isInstanceOf(InboundResult.Completed::class.java)
                }

                assertThat(factory.output[payloadId]?.toByteArray()).isEqualTo(fileBytes)
                assertThat(outbound.state.value).isEqualTo(OutboundConnectionState.Completed)
            }
        }

    /**
     * Issue #200: a peer that advertises `safe_to_disconnect_version = 0`
     * (e.g. Windows Quick Share, which has safe-to-disconnect disabled)
     * must NOT receive an eager terminal `Disconnection` after the last
     * byte — it treats a disconnect that arrives before it reaches
     * kComplete as a failure and discards the already-complete payload.
     *
     * Drives the production [InboundConnection] but overrides its
     * advertised version to 0, then asserts (a) the sender took the
     * "do not send Disconnection" branch, (b) it did NOT log the
     * Disconnection-sending branch, and (c) the transfer still completes
     * with bytes intact (the sender's safe-disconnect drain returns on
     * the receiver's FIN).
     */
    @Test
    fun `accept path - version-0 peer does not get eager Disconnection and still completes`() =
        runBlocking {
            withTimeout(WALLCLOCK_TIMEOUT_MS) {
                val (client, server) = connectedSocketPair()
                val factory = InMemoryFactory()
                val outboundLog = java.util.Collections.synchronizedList(mutableListOf<String>())
                val outbound =
                    OutboundConnection(
                        transport = client.asConnectedTransport(Medium.WIFI_LAN),
                        secureRandom = SecureRandom("outbound-v0".toByteArray()),
                        logger = { outboundLog.add(it) },
                    )

                val fileBytes = ByteArray(4096) { (it and 0xFF).toByte() }
                val payloadId = 0x6263L
                val files = listOf(bytesSource("windows.bin", fileBytes, payloadId))

                coroutineScope {
                    val outboundJob = async { outbound.run(files) }
                    // Emulate a Windows Quick Share receiver: advertise
                    // safe_to_disconnect_version = 0 on the ConnectionResponse.
                    val inbound =
                        InboundConnection(
                            transport = server.asConnectedTransport(Medium.WIFI_LAN),
                            secureRandom = SecureRandom("inbound-v0".toByteArray()),
                            safeToDisconnectVersion = 0,
                        )

                    launch {
                        inbound.state.first { it is InboundConnectionState.WaitingForUserConsent }
                        inbound.submitUserConsent(accepted = true)
                    }

                    val inboundResult = inbound.run(factory)
                    val outboundResult = outboundJob.await()

                    assertThat(outboundResult).isEqualTo(OutboundResult.Completed)
                    assertThat(inboundResult).isInstanceOf(InboundResult.Completed::class.java)
                }

                // Bytes still round-tripped intact.
                assertThat(factory.output[payloadId]?.toByteArray()).isEqualTo(fileBytes)
                assertThat(outbound.state.value).isEqualTo(OutboundConnectionState.Completed)

                // The sender captured the peer's version-0 advertisement...
                val log = outboundLog.toList()
                assertThat(log.any { it.contains("safeToDisconnectVersion=0") }).isTrue()
                // ...took the "do NOT send eager Disconnection" branch...
                assertThat(log.any { it.contains("NOT sending eager Disconnection") }).isTrue()
                // ...and never took the Disconnection-sending success branch.
                assertThat(log.any { it.contains("sending Disconnection (peer safeToDisconnectVersion") })
                    .isFalse()
            }
        }

    @Test
    fun `accept path - bandwidth upgrade swaps to provider transport before file payload`() =
        runBlocking {
            withTimeout(WALLCLOCK_TIMEOUT_MS) {
                val (port, accept) = listenAndAcceptInBackground()
                val factory = InMemoryFactory()
                val upgradePair = LoopbackUpgradePair()
                val outbound =
                    OutboundConnection(
                        targetAddress = InetAddress.getLoopbackAddress(),
                        port = port,
                        secureRandom = SecureRandom("outbound-upgrade".toByteArray()),
                        mediumRegistry =
                            MediumRegistry(
                                providers =
                                    listOf(
                                        MediumRegistry.DefaultWifiLan.providerFor(Medium.WIFI_LAN)!!,
                                        upgradePair.clientProvider,
                                    ),
                                ladder = MediumLadderForBluetoothFirst,
                            ),
                    )

                val fileBytes = ByteArray(4096) { (255 - (it and 0xFF)).toByte() }
                val payloadId = 0x5151L
                val files = listOf(bytesSource("upgrade.bin", fileBytes, payloadId))

                try {
                    coroutineScope {
                        val outboundJob = async { outbound.run(files) }

                        val inbound =
                            InboundConnection(
                                socket = accept(),
                                secureRandom = SecureRandom("inbound-upgrade".toByteArray()),
                                mediumRegistry =
                                    MediumRegistry(
                                        providers =
                                            listOf(
                                                MediumRegistry.DefaultWifiLan.providerFor(Medium.WIFI_LAN)!!,
                                                upgradePair.serverProvider,
                                            ),
                                        ladder = MediumLadderForBluetoothFirst,
                                    ),
                            )

                        launch {
                            inbound.state.first { it is InboundConnectionState.WaitingForUserConsent }
                            inbound.submitUserConsent(accepted = true)
                        }

                        val inboundResult = inbound.run(factory)
                        val outboundResult = outboundJob.await()

                        assertThat(outboundResult).isEqualTo(OutboundResult.Completed)
                        assertThat(inboundResult).isInstanceOf(InboundResult.Completed::class.java)
                    }

                    assertThat(factory.output[payloadId]?.toByteArray()).isEqualTo(fileBytes)
                    assertThat(outbound.state.value).isEqualTo(OutboundConnectionState.Completed)
                } finally {
                    upgradePair.close()
                }
            }
        }

    @Test
    fun `preconnected bluetooth bootstrap ignores Wi-Fi LAN placeholder and upgrades to WebRTC`() =
        runBlocking {
            withTimeout(WALLCLOCK_TIMEOUT_MS) {
                val (client, server) = connectedSocketPair()
                val factory = InMemoryFactory()
                val upgradePair = LoopbackUpgradePair(Medium.WEB_RTC)
                val registry =
                    MediumRegistry(
                        providers =
                            listOf(
                                MediumRegistry.DefaultWifiLan.providerFor(Medium.WIFI_LAN)!!,
                                upgradePair.clientProvider,
                            ),
                        ladder = MediumLadder(listOf(Medium.WIFI_LAN, Medium.WEB_RTC)),
                    )
                val outbound =
                    OutboundConnection(
                        transport = client.asConnectedTransport(Medium.BLUETOOTH),
                        secureRandom = SecureRandom("outbound-bt-bootstrap-upgrade".toByteArray()),
                        mediumRegistry = registry,
                    )

                val fileBytes = ByteArray(1024) { (it and 0x7F).toByte() }
                val payloadId = 0x5153L
                val files = listOf(bytesSource("bootstrap-upgrade.bin", fileBytes, payloadId))

                try {
                    coroutineScope {
                        val outboundJob = async { outbound.run(files) }
                        val inbound =
                            InboundConnection(
                                transport = server.asConnectedTransport(Medium.BLUETOOTH),
                                secureRandom = SecureRandom("inbound-bt-bootstrap-upgrade".toByteArray()),
                                mediumRegistry =
                                    MediumRegistry(
                                        providers =
                                            listOf(
                                                MediumRegistry.DefaultWifiLan.providerFor(Medium.WIFI_LAN)!!,
                                                upgradePair.serverProvider,
                                            ),
                                        ladder = MediumLadder(listOf(Medium.WIFI_LAN, Medium.WEB_RTC)),
                                    ),
                            )

                        launch {
                            inbound.state.first { it is InboundConnectionState.WaitingForUserConsent }
                            inbound.submitUserConsent(accepted = true)
                        }

                        val inboundResult = inbound.run(factory)
                        val outboundResult = outboundJob.await()

                        assertThat(outboundResult).isEqualTo(OutboundResult.Completed)
                        assertThat(inboundResult).isInstanceOf(InboundResult.Completed::class.java)
                        assertThat(inbound.activeMedium.value).isEqualTo(Medium.WEB_RTC)
                    }

                    assertThat(factory.output[payloadId]?.toByteArray()).isEqualTo(fileBytes)
                    assertThat(outbound.state.value).isEqualTo(OutboundConnectionState.Completed)
                } finally {
                    upgradePair.close()
                }
            }
        }

    @Test
    fun `bluetooth bootstrap already upgraded to WebRTC does not solicit Wi-Fi Direct`() =
        runBlocking {
            withTimeout(WALLCLOCK_TIMEOUT_MS) {
                val (client, server) = connectedSocketPair()
                val factory = InMemoryFactory()
                val upgradePair = LoopbackUpgradePair(Medium.WEB_RTC)
                val logs = java.util.Collections.synchronizedList(mutableListOf<String>())
                // Sender supports Wi-Fi Direct too, so the upgrade-aware loop
                // runs — but the receiver's step-7 offer upgrades the session
                // to WEB_RTC inside the post-UKEY2 probe, and the loop must
                // NOT then solicit Wi-Fi Direct on the upgraded channel.
                val outbound =
                    OutboundConnection(
                        transport = client.asConnectedTransport(Medium.BLUETOOTH),
                        secureRandom = SecureRandom("outbound-bt-webrtc-no-solicit".toByteArray()),
                        mediumRegistry =
                            MediumRegistry(
                                providers =
                                    listOf(
                                        MediumRegistry.DefaultWifiLan.providerFor(Medium.WIFI_LAN)!!,
                                        upgradePair.clientProvider,
                                        SupportedProvider(Medium.WIFI_DIRECT),
                                    ),
                                ladder = MediumLadder(listOf(Medium.WIFI_LAN, Medium.WEB_RTC)),
                            ),
                        logger = { logs.add(it) },
                    )

                val fileBytes = ByteArray(1024) { (it xor 0x11).toByte() }
                val payloadId = 0x5159L
                val files = listOf(bytesSource("bt-webrtc-no-solicit.bin", fileBytes, payloadId))

                try {
                    coroutineScope {
                        val outboundJob = async { outbound.run(files) }
                        val inbound =
                            InboundConnection(
                                transport = server.asConnectedTransport(Medium.BLUETOOTH),
                                secureRandom = SecureRandom("inbound-bt-webrtc-no-solicit".toByteArray()),
                                mediumRegistry =
                                    MediumRegistry(
                                        providers =
                                            listOf(
                                                MediumRegistry.DefaultWifiLan.providerFor(Medium.WIFI_LAN)!!,
                                                upgradePair.serverProvider,
                                            ),
                                        ladder = MediumLadder(listOf(Medium.WIFI_LAN, Medium.WEB_RTC)),
                                    ),
                            )

                        launch {
                            inbound.state.first { it is InboundConnectionState.WaitingForUserConsent }
                            inbound.submitUserConsent(accepted = true)
                        }

                        val inboundResult = inbound.run(factory)
                        val outboundResult = outboundJob.await()

                        assertThat(outboundResult).isEqualTo(OutboundResult.Completed)
                        assertThat(inboundResult).isInstanceOf(InboundResult.Completed::class.java)
                        assertThat(inbound.activeMedium.value).isEqualTo(Medium.WEB_RTC)
                        assertThat(outbound.activeMedium.value).isEqualTo(Medium.WEB_RTC)
                    }

                    assertThat(factory.output[payloadId]?.toByteArray()).isEqualTo(fileBytes)
                    assertThat(outbound.state.value).isEqualTo(OutboundConnectionState.Completed)
                    assertThat(
                        logs.toList().none { it.contains("requested receiver Wi-Fi Direct upgrade") },
                    ).isTrue()
                } finally {
                    upgradePair.close()
                }
            }
        }

    @Test
    fun `preconnected BLE bootstrap upgrades to Wi-Fi Direct from initial medium advertisement`() =
        runBlocking {
            withTimeout(WALLCLOCK_TIMEOUT_MS) {
                val (client, server) = connectedSocketPair()
                val factory = InMemoryFactory()
                val directUpgradePair = LoopbackUpgradePair(Medium.WIFI_DIRECT)
                val hotspotUpgradePair = LoopbackUpgradePair(Medium.WIFI_HOTSPOT)
                val logs = mutableListOf<String>()
                val ladder =
                    MediumLadder(
                        listOf(
                            Medium.WIFI_HOTSPOT,
                            Medium.WIFI_DIRECT,
                            Medium.WIFI_LAN,
                            Medium.BLE,
                        ),
                    )
                val outbound =
                    OutboundConnection(
                        transport = client.asConnectedTransport(Medium.BLE),
                        secureRandom = SecureRandom("outbound-ble-bootstrap-direct".toByteArray()),
                        mediumRegistry =
                            MediumRegistry(
                                providers =
                                    listOf(
                                        MediumRegistry.DefaultWifiLan.providerFor(Medium.WIFI_LAN)!!,
                                        hotspotUpgradePair.clientProvider,
                                        directUpgradePair.clientProvider,
                                        SupportedProvider(Medium.BLE),
                                        SupportedProvider(Medium.BLE_L2CAP),
                                    ),
                                ladder = ladder,
                            ),
                        logger = logs::add,
                    )

                val fileBytes = ByteArray(1024) { (it and 0x7F).toByte() }
                val payloadId = 0x5154L
                val files = listOf(bytesSource("ble-bootstrap-direct.bin", fileBytes, payloadId))

                try {
                    coroutineScope {
                        val outboundJob = async { outbound.run(files) }
                        val inbound =
                            InboundConnection(
                                transport = server.asConnectedTransport(Medium.BLE),
                                secureRandom = SecureRandom("inbound-ble-bootstrap-direct".toByteArray()),
                                mediumRegistry =
                                    MediumRegistry(
                                        providers =
                                            listOf(
                                                MediumRegistry.DefaultWifiLan.providerFor(Medium.WIFI_LAN)!!,
                                                hotspotUpgradePair.serverProvider,
                                                directUpgradePair.serverProvider,
                                                SupportedProvider(Medium.BLE),
                                                SupportedProvider(Medium.BLE_L2CAP),
                                            ),
                                        ladder = ladder,
                                    ),
                            )

                        launch {
                            inbound.state.first { it is InboundConnectionState.WaitingForUserConsent }
                            inbound.submitUserConsent(accepted = true)
                        }

                        val inboundResult = inbound.run(factory)
                        val outboundResult = outboundJob.await()

                        assertThat(outboundResult).isEqualTo(OutboundResult.Completed)
                        assertThat(inboundResult).isInstanceOf(InboundResult.Completed::class.java)
                        assertWifiDirectMetadata(outbound, inbound, directUpgradePair.wifiFrequencyMhz)
                    }

                    assertThat(factory.output[payloadId]?.toByteArray()).isEqualTo(fileBytes)
                    assertThat(outbound.state.value).isEqualTo(OutboundConnectionState.Completed)
                    assertThat(logs)
                        .contains("medium-upgrade: no pre-UKEY2 upgrade offer; continuing on BLE")
                } finally {
                    directUpgradePair.close()
                    hotspotUpgradePair.close()
                }
            }
        }

    @Test
    fun `preconnected BLE bootstrap fails before payloads when Wi-Fi Direct offer never arrives`() =
        runBlocking {
            withTimeout(WALLCLOCK_TIMEOUT_MS) {
                val (client, server) = connectedSocketPair()
                val factory = InMemoryFactory()
                val logs = mutableListOf<String>()
                val outbound =
                    OutboundConnection(
                        transport = client.asConnectedTransport(Medium.BLE),
                        secureRandom = SecureRandom("outbound-ble-bootstrap-no-direct-offer".toByteArray()),
                        mediumRegistry =
                            MediumRegistry(
                                providers =
                                    listOf(
                                        MediumRegistry.DefaultWifiLan.providerFor(Medium.WIFI_LAN)!!,
                                        SupportedProvider(Medium.WIFI_DIRECT),
                                        SupportedProvider(Medium.BLE),
                                    ),
                                ladder = MediumLadder(listOf(Medium.WIFI_DIRECT, Medium.WIFI_LAN, Medium.BLE)),
                            ),
                        logger = logs::add,
                    )
                val inbound =
                    InboundConnection(
                        transport = server.asConnectedTransport(Medium.BLE),
                        secureRandom = SecureRandom("inbound-ble-bootstrap-no-direct-offer".toByteArray()),
                        mediumRegistry =
                            MediumRegistry(
                                providers = listOf(SupportedProvider(Medium.BLE)),
                                ladder = MediumLadder(listOf(Medium.WIFI_DIRECT, Medium.WIFI_LAN, Medium.BLE)),
                            ),
                    )

                val fileBytes = ByteArray(768) { (it xor 0x55).toByte() }
                val payloadId = 0x5156L
                val files = listOf(bytesSource("ble-no-direct-offer.bin", fileBytes, payloadId))

                coroutineScope {
                    val outboundJob = async { outbound.run(files) }
                    val inboundJob = async { inbound.run(factory) }

                    val consentJob =
                        launch {
                            inbound.state.first { it is InboundConnectionState.WaitingForUserConsent }
                            inbound.submitUserConsent(accepted = true)
                        }

                    // A BLE bootstrap cannot carry payloads, so a receiver
                    // that never offers Wi-Fi Direct must fail the send
                    // instead of streaming into a link that silently drops
                    // everything (#347).
                    val outboundResult = outboundJob.await()
                    assertThat(outboundResult).isInstanceOf(OutboundResult.Failed::class.java)
                    assertThat((outboundResult as OutboundResult.Failed).reason)
                        .contains("Wi-Fi Direct upgrade was required before payload streaming")

                    consentJob.cancel()
                    inbound.cancel()
                    withTimeoutOrNull(5_000) { runCatching { inboundJob.await() } }
                    inboundJob.cancel()
                }

                assertThat(factory.output).isEmpty()
                assertThat(outbound.state.value).isInstanceOf(OutboundConnectionState.Failed::class.java)
                assertThat(
                    logs.any { it.contains("Wi-Fi Direct upgrade was required before payload streaming") },
                ).isTrue()
            }
        }

    @Test
    fun `bluetooth bootstrap solicits Wi-Fi Direct from a receiver that never offers unprompted`() =
        runBlocking {
            withTimeout(WALLCLOCK_TIMEOUT_MS) {
                val (client, server) = connectedSocketPair()
                val (newClient, newServer) = connectedSocketPair()
                val logs = java.util.Collections.synchronizedList(mutableListOf<String>())
                val adoptProvider =
                    object : MediumProvider {
                        override val medium: Medium = Medium.WIFI_DIRECT

                        override fun isSupported(): Boolean = true

                        override suspend fun adoptUpgrade(credentials: UpgradePathCredentials): UpgradedTransport =
                            UpgradedTransport.SocketBacked(Medium.WIFI_DIRECT, newClient)
                    }
                val outbound =
                    OutboundConnection(
                        transport = client.asConnectedTransport(Medium.BLUETOOTH),
                        secureRandom = SecureRandom("outbound-bt-solicit-scripted".toByteArray()),
                        mediumRegistry =
                            MediumRegistry(
                                providers =
                                    listOf(
                                        MediumRegistry.DefaultWifiLan.providerFor(Medium.WIFI_LAN)!!,
                                        adoptProvider,
                                    ),
                                ladder = MediumLadder(listOf(Medium.WIFI_DIRECT, Medium.WIFI_LAN, Medium.BLUETOOTH)),
                            ),
                        logger = { logs.add(it) },
                    )

                val fileBytes = ByteArray(512) { (it and 0x0F).toByte() }
                val files = listOf(bytesSource("bt-solicit-scripted.bin", fileBytes, 0x515AL))

                coroutineScope {
                    val outboundJob = async { outbound.run(files) }
                    // Scripted GMS-like receiver: completes the handshake but
                    // NEVER offers a bandwidth upgrade on its own (stock
                    // advertises autoUpgradeBandwidth=false) — it only answers
                    // the sender's solicited UPGRADE_PATH_REQUEST. A sender
                    // that does not solicit leaves the script stuck waiting
                    // for the request, failing this test via the outer
                    // timeout.
                    val peerJob =
                        async(Dispatchers.IO) {
                            runScriptedNonOfferingReceiver(
                                oldSocket = server,
                                newTransportFramed = FramedConnection(newServer),
                            )
                        }

                    outbound.activeMedium.first { it == Medium.WIFI_DIRECT }
                    val requestedMediums = peerJob.await()
                    assertThat(requestedMediums).contains(Medium.WIFI_DIRECT)
                    val log = logs.toList()
                    assertThat(log.any { it.contains("requested receiver Wi-Fi Direct upgrade") }).isTrue()
                    assertThat(log.any { it.contains("medium-upgrade: client completed WIFI_DIRECT") }).isTrue()

                    // The scripted peer stops after the transport swap; end
                    // the transfer from our side.
                    outbound.cancel()
                    assertThat(outboundJob.await()).isInstanceOf(OutboundResult.Cancelled::class.java)
                }
            }
        }

    /**
     * Drives the receiver side of a Bluetooth-bootstrapped session up to and
     * through the sender-solicited Wi-Fi Direct transport swap, without ever
     * offering an upgrade unprompted. Returns the mediums decoded from the
     * sender's UPGRADE_PATH_REQUEST.
     */
    private suspend fun runScriptedNonOfferingReceiver(
        oldSocket: Socket,
        newTransportFramed: FramedConnection,
    ): Set<Medium> {
        val framed = FramedConnection(oldSocket)
        // Step 1: sender's unencrypted ConnectionRequest.
        val request = OfflineFrame.parseFrom(framed.receiveFrame())
        assertThat(request.v1.type).isEqualTo(V1Frame.FrameType.CONNECTION_REQUEST)
        // Step 2: UKEY2 server handshake.
        val handshake = Ukey2Server.performHandshake(framed)
        // Step 3/4: unencrypted ConnectionResponse exchange (send-first, like
        // stock receivers; the sender sends its own concurrently).
        framed.sendFrame(OfflineFrames.connectionResponse().toByteArray())
        val peerResponse = OfflineFrame.parseFrom(framed.receiveFrame())
        assertThat(peerResponse.isConnectionResponse()).isTrue()
        // Step 5: SERVER-role session keys -> SecureChannel.
        val keys =
            D2DKeyDerivation.derive(
                dhs = handshake.dhs,
                ukeyClientInitMsg = handshake.clientInitMsg,
                ukeyServerInitMsg = handshake.serverInitMsg,
                role = D2DRole.SERVER,
            )
        val channel = SecureChannel(framed, keys, SecureRandom())
        // Real receivers put their PAIRED_KEY_ENCRYPTION on the wire ~30 ms
        // after the ConnectionResponse; the sender's post-UKEY2 offer probe
        // is a blocking read that only returns once SOMETHING arrives. A
        // KEEP_ALIVE stands in for that first frame here — without it the
        // probe parks forever and the test deadlocks.
        channel.sendOfflineFrame(OfflineFrames.keepAlive(ack = false))
        // Read sharing frames (the PKE payload chunks) until the solicited
        // UPGRADE_PATH_REQUEST arrives.
        var requestedMediums: Set<Medium>? = null
        var reads = 0
        while (requestedMediums == null && reads < 8) {
            val frame = channel.receiveOfflineFrame()
            requestedMediums = BandwidthUpgradeFrames.decodeUpgradePathRequestMediums(frame)
            reads++
        }
        val decoded = requireNotNull(requestedMediums) { "sender never sent UPGRADE_PATH_REQUEST" }
        // Answer with the Wi-Fi Direct offer and complete the server side of
        // the transport swap.
        channel.sendOfflineFrame(
            BandwidthUpgradeFrames.upgradePathAvailable(
                UpgradePathCredentials.WifiDirect(
                    ipAddress = byteArrayOf(127, 0, 0, 1),
                    port = 1,
                    ssid = "DIRECT-xy-test",
                    passphrase = "12345678",
                    frequency = 5_180,
                ),
            ),
        )
        val intro = OfflineFrame.parseFrom(newTransportFramed.receiveFrame())
        assertThat(intro.v1.bandwidthUpgradeNegotiation.eventType)
            .isEqualTo(BandwidthUpgradeNegotiationFrame.EventType.CLIENT_INTRODUCTION)
        newTransportFramed.sendFrame(BandwidthUpgradeFrames.clientIntroductionAck().toByteArray())
        // Prior-channel close: sender LAST_WRITE -> ours -> sender
        // SAFE_TO_CLOSE -> ours.
        val senderLastWrite = channel.receiveOfflineFrame()
        assertThat(senderLastWrite.v1.bandwidthUpgradeNegotiation.eventType)
            .isEqualTo(BandwidthUpgradeNegotiationFrame.EventType.LAST_WRITE_TO_PRIOR_CHANNEL)
        channel.sendOfflineFrame(BandwidthUpgradeFrames.lastWriteToPriorChannel())
        val senderSafeToClose = channel.receiveOfflineFrame()
        assertThat(senderSafeToClose.v1.bandwidthUpgradeNegotiation.eventType)
            .isEqualTo(BandwidthUpgradeNegotiationFrame.EventType.SAFE_TO_CLOSE_PRIOR_CHANNEL)
        channel.sendOfflineFrame(BandwidthUpgradeFrames.safeToClosePriorChannel())
        return decoded
    }

    @Test
    fun `preconnected BLE bootstrap declines an upgrade offer for the current medium`() =
        runBlocking {
            withTimeout(WALLCLOCK_TIMEOUT_MS) {
                val (client, server) = connectedSocketPair()
                val logs = java.util.Collections.synchronizedList(mutableListOf<String>())
                val outbound =
                    OutboundConnection(
                        transport = client.asConnectedTransport(Medium.BLE_L2CAP),
                        secureRandom = SecureRandom("outbound-ble-same-medium-offer".toByteArray()),
                        mediumRegistry =
                            MediumRegistry(
                                providers =
                                    listOf(
                                        MediumRegistry.DefaultWifiLan.providerFor(Medium.WIFI_LAN)!!,
                                        SupportedProvider(Medium.WIFI_DIRECT),
                                        SupportedProvider(Medium.BLE),
                                        SupportedProvider(Medium.BLE_L2CAP),
                                    ),
                                ladder =
                                    MediumLadder(
                                        listOf(Medium.WIFI_DIRECT, Medium.WIFI_LAN, Medium.BLE_L2CAP, Medium.BLE),
                                    ),
                            ),
                        logger = logs::add,
                    )
                val files = listOf(bytesSource("ble-same-medium-offer.bin", ByteArray(256), 0x5159L))

                try {
                    coroutineScope {
                        val outboundJob = async { outbound.run(files) }
                        // A receiver whose preferred rung failed to prepare
                        // falls back to offering the bootstrap medium itself.
                        // Adopting that would open a duplicate transport, so
                        // the sender must decline and fail instead of hanging.
                        val peerJob = async(Dispatchers.IO) { runScriptedSameMediumOfferingReceiver(server) }

                        val result = outboundJob.await()
                        assertThat(result).isInstanceOf(OutboundResult.Failed::class.java)
                        assertThat((result as OutboundResult.Failed).reason).contains("stayed on BLE_L2CAP")
                        assertThat(
                            logs.any { it.contains("client declined BLE_L2CAP offer for the current medium") },
                        ).isTrue()
                        peerJob.await()
                    }
                } finally {
                    runCatching { server.close() }
                }
            }
        }

    /**
     * Drives a BLE receiver that completes the handshake and then offers an
     * upgrade to the medium the sender is already on. Returns after asserting
     * the sender declined with `UPGRADE_FAILURE`.
     */
    private suspend fun runScriptedSameMediumOfferingReceiver(oldSocket: Socket) {
        val framed = FramedConnection(oldSocket)
        val request = OfflineFrame.parseFrom(framed.receiveFrame())
        assertThat(request.v1.type).isEqualTo(V1Frame.FrameType.CONNECTION_REQUEST)
        val handshake = Ukey2Server.performHandshake(framed)
        framed.sendFrame(OfflineFrames.connectionResponse().toByteArray())
        val peerResponse = OfflineFrame.parseFrom(framed.receiveFrame())
        assertThat(peerResponse.isConnectionResponse()).isTrue()
        val keys =
            D2DKeyDerivation.derive(
                dhs = handshake.dhs,
                ukeyClientInitMsg = handshake.clientInitMsg,
                ukeyServerInitMsg = handshake.serverInitMsg,
                role = D2DRole.SERVER,
            )
        val channel = SecureChannel(framed, keys, SecureRandom())
        channel.sendOfflineFrame(
            BandwidthUpgradeFrames.upgradePathAvailable(
                UpgradePathCredentials.BleL2cap(
                    macAddress = byteArrayOf(1, 2, 3, 4, 5, 6),
                    psm = 5_000,
                ),
            ),
        )
        // The sender declines on the wire and tears the session down; whether
        // the UPGRADE_FAILURE reaches us before the socket closes is a race we
        // do not depend on here. The sender-side assertions carry the test.
        delay(200L)
    }

    // NOTE: this loopback scenario is satisfied by window-B adoption alone —
    // the Bada loopback receiver offers the upgrade unprompted at its step 7,
    // so it does NOT exercise the sender's solicitation (#259). The scripted
    // test above is the solicitation regression guard; this one covers plain
    // offer adoption on a Bluetooth bootstrap.
    @Test
    fun `preconnected bluetooth bootstrap adopts Wi-Fi Direct offered by the receiver`() =
        runBlocking {
            withTimeout(WALLCLOCK_TIMEOUT_MS) {
                val (client, server) = connectedSocketPair()
                val factory = InMemoryFactory()
                val directUpgradePair = LoopbackUpgradePair(Medium.WIFI_DIRECT)
                val logs = java.util.Collections.synchronizedList(mutableListOf<String>())
                val inboundLogs = java.util.Collections.synchronizedList(mutableListOf<String>())
                val ladder = MediumLadder(listOf(Medium.WIFI_DIRECT, Medium.WIFI_LAN, Medium.BLUETOOTH))
                val outbound =
                    OutboundConnection(
                        transport = client.asConnectedTransport(Medium.BLUETOOTH),
                        secureRandom = SecureRandom("outbound-bt-bootstrap-direct".toByteArray()),
                        mediumRegistry =
                            MediumRegistry(
                                providers =
                                    listOf(
                                        MediumRegistry.DefaultWifiLan.providerFor(Medium.WIFI_LAN)!!,
                                        directUpgradePair.clientProvider,
                                    ),
                                ladder = ladder,
                            ),
                        logger = { logs.add(it) },
                    )

                val fileBytes = ByteArray(2048) { (it and 0x3F).toByte() }
                val payloadId = 0x5157L
                val files = listOf(bytesSource("bt-bootstrap-direct.bin", fileBytes, payloadId))

                try {
                    coroutineScope {
                        val outboundJob = async { outbound.run(files) }
                        val inbound =
                            InboundConnection(
                                transport = server.asConnectedTransport(Medium.BLUETOOTH),
                                secureRandom = SecureRandom("inbound-bt-bootstrap-direct".toByteArray()),
                                mediumRegistry =
                                    MediumRegistry(
                                        providers = listOf(directUpgradePair.serverProvider),
                                        ladder = ladder,
                                    ),
                                logger = { inboundLogs.add(it) },
                            )

                        launch {
                            inbound.state.first { it is InboundConnectionState.WaitingForUserConsent }
                            inbound.submitUserConsent(accepted = true)
                        }

                        val inboundResult = inbound.run(factory)
                        val outboundResult = outboundJob.await()

                        assertThat(outboundResult).isEqualTo(OutboundResult.Completed)
                        assertThat(inboundResult).isInstanceOf(InboundResult.Completed::class.java)
                        assertWifiDirectMetadata(outbound, inbound, directUpgradePair.wifiFrequencyMhz)
                    }

                    assertThat(factory.output[payloadId]?.toByteArray()).isEqualTo(fileBytes)
                    assertThat(outbound.state.value).isEqualTo(OutboundConnectionState.Completed)
                } finally {
                    directUpgradePair.close()
                }
            }
        }

    @Test
    fun `preconnected bluetooth bootstrap stays on Bluetooth when Wi-Fi Direct offer never arrives`() =
        runBlocking {
            withTimeout(WALLCLOCK_TIMEOUT_MS) {
                val (client, server) = connectedSocketPair()
                val factory = InMemoryFactory()
                val logs = java.util.Collections.synchronizedList(mutableListOf<String>())
                val ladder = MediumLadder(listOf(Medium.WIFI_DIRECT, Medium.WIFI_LAN, Medium.BLUETOOTH))
                val outbound =
                    OutboundConnection(
                        transport = client.asConnectedTransport(Medium.BLUETOOTH),
                        secureRandom = SecureRandom("outbound-bt-bootstrap-no-offer".toByteArray()),
                        mediumRegistry =
                            MediumRegistry(
                                providers =
                                    listOf(
                                        MediumRegistry.DefaultWifiLan.providerFor(Medium.WIFI_LAN)!!,
                                        SupportedProvider(Medium.WIFI_DIRECT),
                                    ),
                                ladder = ladder,
                            ),
                        logger = { logs.add(it) },
                    )
                // Emulate a receiver that never offers a bandwidth upgrade
                // (stock GMS advertises autoUpgradeBandwidth=false): its
                // registry has no Wi-Fi Direct provider, so the solicited
                // UPGRADE_PATH_REQUEST goes unanswered.
                val inbound =
                    InboundConnection(
                        transport = server.asConnectedTransport(Medium.BLUETOOTH),
                        secureRandom = SecureRandom("inbound-bt-bootstrap-no-offer".toByteArray()),
                        mediumRegistry =
                            MediumRegistry(
                                providers = listOf(SupportedProvider(Medium.BLUETOOTH)),
                                ladder = ladder,
                            ),
                    )

                val fileBytes = ByteArray(1536) { (it xor 0x2A).toByte() }
                val payloadId = 0x5158L
                val files = listOf(bytesSource("bt-no-offer.bin", fileBytes, payloadId))

                coroutineScope {
                    val outboundJob = async { outbound.run(files) }

                    launch {
                        inbound.state.first { it is InboundConnectionState.WaitingForUserConsent }
                        // Consent that arrives >4s after the entry
                        // UPGRADE_PATH_REQUEST: the pre-payload offer wait must
                        // shrink to the 2.5s residual floor instead of re-spending
                        // the full 5s window against a receiver that will never
                        // offer (issue #261). delay() has at-least semantics, so
                        // elapsed-since-request deterministically exceeds 4s and
                        // the coerceAtLeast floor is what remains.
                        delay(SLOW_CONSENT_DELAY_MS)
                        inbound.submitUserConsent(accepted = true)
                    }

                    val inboundResult = inbound.run(factory)
                    val outboundResult = outboundJob.await()

                    assertThat(outboundResult).isEqualTo(OutboundResult.Completed)
                    assertThat(inboundResult).isInstanceOf(InboundResult.Completed::class.java)
                }

                assertThat(factory.output[payloadId]?.toByteArray()).isEqualTo(fileBytes)
                assertThat(outbound.state.value).isEqualTo(OutboundConnectionState.Completed)
                assertThat(outbound.activeMedium.value).isEqualTo(Medium.BLUETOOTH)
                val log = logs.toList()
                assertThat(log)
                    .contains("medium-upgrade: requested receiver Wi-Fi Direct upgrade (bootstrap=BLUETOOTH)")
                assertThat(log)
                    .contains(
                        "medium-upgrade: waiting up to 2500ms for receiver " +
                            "Wi-Fi Direct offer before streaming payloads",
                    )
                assertThat(log)
                    .contains(
                        "medium-upgrade: Wi-Fi Direct upgrade was not offered before payload streaming; " +
                            "continuing on BLUETOOTH",
                    )
            }
        }

    @Test
    fun `preconnected BLE bootstrap consumes pre-UKEY2 Wi-Fi Direct offer before UKEY2`() =
        runBlocking {
            withTimeout(WALLCLOCK_TIMEOUT_MS) {
                val (client, server) = connectedSocketPair()
                val directUpgradePair = LoopbackUpgradePair(Medium.WIFI_DIRECT)
                val endpointId = "ABCD"
                val logs = mutableListOf<String>()
                val outbound =
                    OutboundConnection(
                        transport = client.asConnectedTransport(Medium.BLE),
                        endpointId = endpointId,
                        secureRandom = SecureRandom("outbound-ble-pre-ukey2-direct".toByteArray()),
                        mediumRegistry =
                            MediumRegistry(
                                providers =
                                    listOf(
                                        MediumRegistry.DefaultWifiLan.providerFor(Medium.WIFI_LAN)!!,
                                        directUpgradePair.clientProvider,
                                        SupportedProvider(Medium.BLE),
                                    ),
                                ladder = MediumLadder(listOf(Medium.WIFI_DIRECT, Medium.WIFI_LAN, Medium.BLE)),
                            ),
                        logger = logs::add,
                    )
                val oldWire = FramedConnection(server.asConnectedTransport(Medium.BLE))

                try {
                    coroutineScope {
                        val outboundJob = async { outbound.run(emptyList()) }
                        val request =
                            OfflineFrame
                                .parseFrom(oldWire.receiveFrame())
                                .v1
                                .connectionRequest

                        assertThat(request.endpointId).isEqualTo(endpointId)
                        oldWire.sendFrame(
                            BandwidthUpgradeFrames
                                .upgradePathAvailable(UpgradePathCredentials.Generic(Medium.WIFI_DIRECT))
                                .toByteArray(),
                        )

                        val upgradedWire = FramedConnection(directUpgradePair.serverProvider.acceptUpgrade()!!)
                        val clientIntro = OfflineFrame.parseFrom(upgradedWire.receiveFrame())
                        assertThat(clientIntro.v1.bandwidthUpgradeNegotiation.eventType)
                            .isEqualTo(BandwidthUpgradeNegotiationFrame.EventType.CLIENT_INTRODUCTION)
                        assertThat(clientIntro.v1.bandwidthUpgradeNegotiation.clientIntroduction.endpointId)
                            .isEqualTo(endpointId)
                        upgradedWire.sendFrame(BandwidthUpgradeFrames.clientIntroductionAck().toByteArray())
                        completeRawPriorChannelClose(oldWire)

                        val ukey2ClientInit = Ukey2Message.parseFrom(upgradedWire.receiveFrame())
                        assertThat(ukey2ClientInit.messageType).isEqualTo(Ukey2Message.Type.CLIENT_INIT)

                        upgradedWire.close()
                        assertThat(outboundJob.await()).isInstanceOf(OutboundResult.Failed::class.java)
                    }

                    assertThat(logs).contains("medium-upgrade: pre-UKEY2 client completed WIFI_DIRECT")
                } finally {
                    runCatching { oldWire.close() }
                    directUpgradePair.close()
                }
            }
        }

    @Test
    fun `preconnected BLE bootstrap sends ClientInit when no pre-UKEY2 offer arrives`() =
        runBlocking {
            withTimeout(WALLCLOCK_TIMEOUT_MS) {
                val (client, server) = connectedSocketPair()
                val directUpgradePair = LoopbackUpgradePair(Medium.WIFI_DIRECT)
                val logs = mutableListOf<String>()
                val outbound =
                    OutboundConnection(
                        transport = client.asConnectedTransport(Medium.BLE),
                        secureRandom = SecureRandom("outbound-ble-no-offer-clientinit".toByteArray()),
                        mediumRegistry =
                            MediumRegistry(
                                providers =
                                    listOf(
                                        MediumRegistry.DefaultWifiLan.providerFor(Medium.WIFI_LAN)!!,
                                        directUpgradePair.clientProvider,
                                        SupportedProvider(Medium.BLE),
                                    ),
                                ladder = MediumLadder(listOf(Medium.WIFI_DIRECT, Medium.WIFI_LAN, Medium.BLE)),
                            ),
                        initialHandshakeTimeoutMillis = SHORT_INITIAL_HANDSHAKE_TIMEOUT_MS,
                        logger = logs::add,
                    )
                val oldWire = FramedConnection(server.asConnectedTransport(Medium.BLE))

                try {
                    coroutineScope {
                        val outboundJob = async { outbound.run(emptyList()) }
                        // Peer reads ConnectionRequest and, like a stock GMS
                        // receiver, sends NO pre-UKEY2 upgrade offer.
                        assertThat(OfflineFrame.parseFrom(oldWire.receiveFrame()).isConnectionRequest()).isTrue()
                        // Issue #216: rather than stalling until the receiver
                        // drops the link, the sender must give up waiting for an
                        // offer and send ClientInit on the BLE medium.
                        val next = Ukey2Message.parseFrom(oldWire.receiveFrame())
                        assertThat(next.messageType).isEqualTo(Ukey2Message.Type.CLIENT_INIT)

                        oldWire.close()
                        assertThat(outboundJob.await()).isInstanceOf(OutboundResult.Failed::class.java)
                    }

                    assertThat(logs).contains("medium-upgrade: no pre-UKEY2 upgrade offer; continuing on BLE")
                } finally {
                    runCatching { oldWire.close() }
                    directUpgradePair.close()
                }
            }
        }

    @Test
    fun `preconnected BLE bootstrap adopts a Wi-Fi Direct offer that arrives after the pre-UKEY2 probe`() =
        runBlocking {
            withTimeout(WALLCLOCK_TIMEOUT_MS) {
                val (client, server) = connectedSocketPair()
                val (newClient, newServer) = connectedSocketPair()
                val logs = java.util.Collections.synchronizedList(mutableListOf<String>())
                val adoptProvider =
                    object : MediumProvider {
                        override val medium: Medium = Medium.WIFI_DIRECT

                        override fun isSupported(): Boolean = true

                        override suspend fun adoptUpgrade(credentials: UpgradePathCredentials): UpgradedTransport =
                            UpgradedTransport.SocketBacked(Medium.WIFI_DIRECT, newClient)
                    }
                val outbound =
                    OutboundConnection(
                        transport = client.asConnectedTransport(Medium.BLE),
                        secureRandom = SecureRandom("outbound-ble-late-offer".toByteArray()),
                        mediumRegistry =
                            MediumRegistry(
                                providers =
                                    listOf(
                                        MediumRegistry.DefaultWifiLan.providerFor(Medium.WIFI_LAN)!!,
                                        adoptProvider,
                                        SupportedProvider(Medium.BLE),
                                    ),
                                ladder = MediumLadder(listOf(Medium.WIFI_DIRECT, Medium.WIFI_LAN, Medium.BLE)),
                            ),
                        logger = logs::add,
                    )
                val files = listOf(bytesSource("ble-late-offer.bin", ByteArray(256), 0x5158L))

                try {
                    coroutineScope {
                        val outboundJob = async { outbound.run(files) }
                        // Scripted receiver: completes the handshake, then
                        // offers Wi-Fi Direct only 1 s after the
                        // ConnectionRequest — past the 400 ms pre-UKEY2 probe,
                        // inside the 3 s post-UKEY2 window.
                        val peerJob =
                            async(Dispatchers.IO) {
                                runScriptedLateOfferingReceiver(
                                    oldSocket = server,
                                    newTransportFramed = FramedConnection(newServer),
                                    offerDelayMillis = 1_000L,
                                )
                            }

                        outbound.activeMedium.first { it == Medium.WIFI_DIRECT }
                        peerJob.await()

                        val log = logs.toList()
                        assertThat(log.any { it.contains("no pre-UKEY2 upgrade offer; continuing on BLE") })
                            .isTrue()
                        assertThat(log.any { it.contains("client completed WIFI_DIRECT") }).isTrue()

                        outbound.cancel()
                        assertThat(outboundJob.await()).isInstanceOf(OutboundResult.Cancelled::class.java)
                    }
                } finally {
                    runCatching { FramedConnection(server).close() }
                    runCatching { FramedConnection(newServer).close() }
                }
            }
        }

    /**
     * Drives a BLE receiver that stays silent through the sender's raw
     * pre-UKEY2 offer probe and only offers Wi-Fi Direct after
     * [offerDelayMillis] on the secure channel, then completes the
     * client-side transport swap.
     */
    private suspend fun runScriptedLateOfferingReceiver(
        oldSocket: Socket,
        newTransportFramed: FramedConnection,
        offerDelayMillis: Long,
    ) {
        val framed = FramedConnection(oldSocket)
        val request = OfflineFrame.parseFrom(framed.receiveFrame())
        assertThat(request.v1.type).isEqualTo(V1Frame.FrameType.CONNECTION_REQUEST)
        val handshake = Ukey2Server.performHandshake(framed)
        framed.sendFrame(OfflineFrames.connectionResponse().toByteArray())
        val peerResponse = OfflineFrame.parseFrom(framed.receiveFrame())
        assertThat(peerResponse.isConnectionResponse()).isTrue()
        val keys =
            D2DKeyDerivation.derive(
                dhs = handshake.dhs,
                ukeyClientInitMsg = handshake.clientInitMsg,
                ukeyServerInitMsg = handshake.serverInitMsg,
                role = D2DRole.SERVER,
            )
        val channel = SecureChannel(framed, keys, SecureRandom())
        delay(offerDelayMillis)
        channel.sendOfflineFrame(
            BandwidthUpgradeFrames.upgradePathAvailable(
                UpgradePathCredentials.WifiDirect(
                    ipAddress = byteArrayOf(127, 0, 0, 1),
                    port = 1,
                    ssid = "DIRECT-xy-test",
                    passphrase = "12345678",
                    frequency = 5_180,
                ),
            ),
        )
        val intro = OfflineFrame.parseFrom(newTransportFramed.receiveFrame())
        assertThat(intro.v1.bandwidthUpgradeNegotiation.eventType)
            .isEqualTo(BandwidthUpgradeNegotiationFrame.EventType.CLIENT_INTRODUCTION)
        newTransportFramed.sendFrame(BandwidthUpgradeFrames.clientIntroductionAck().toByteArray())
        val senderLastWrite = channel.receiveOfflineFrame()
        assertThat(senderLastWrite.v1.bandwidthUpgradeNegotiation.eventType)
            .isEqualTo(BandwidthUpgradeNegotiationFrame.EventType.LAST_WRITE_TO_PRIOR_CHANNEL)
        channel.sendOfflineFrame(BandwidthUpgradeFrames.lastWriteToPriorChannel())
        val senderSafeToClose = channel.receiveOfflineFrame()
        assertThat(senderSafeToClose.v1.bandwidthUpgradeNegotiation.eventType)
            .isEqualTo(BandwidthUpgradeNegotiationFrame.EventType.SAFE_TO_CLOSE_PRIOR_CHANNEL)
        channel.sendOfflineFrame(BandwidthUpgradeFrames.safeToClosePriorChannel())
    }

    /**
     * Issue #353, WIFI_LAN window: the receiver's first secure frame (the
     * PAIRED_KEY_ENCRYPTION data chunk) starts arriving inside the sender's
     * 1.5 s post-UKEY2 offer probe but only completes after it. The probe
     * used to wrap that blocking read in a timeout and drop the decoded
     * frame; the sender then failed on the orphaned LAST_CHUNK. The frame
     * must reach the sharing FSM and the transfer must complete.
     */
    @Test
    fun `WIFI_LAN offer probe delivers a sharing frame that straddles its deadline`() =
        runBlocking {
            withTimeout(WALLCLOCK_TIMEOUT_MS) {
                runWifiLanTransferWithStalledFirstSecureFrame(
                    bytesBeforeStall = FRAME_LENGTH_PREFIX_BYTES,
                    seed = "wifi-lan-probe-straddle",
                )
            }
        }

    /**
     * Issue #353, WIFI_LAN window: a first secure frame that arrives only
     * after the probe deadline must stay on the wire for the receive loop
     * instead of being consumed by a read the probe already gave up on.
     */
    @Test
    fun `WIFI_LAN offer probe leaves a sharing frame that lands after its deadline for the receive loop`() =
        runBlocking {
            withTimeout(WALLCLOCK_TIMEOUT_MS) {
                runWifiLanTransferWithStalledFirstSecureFrame(
                    bytesBeforeStall = 0,
                    seed = "wifi-lan-probe-late",
                )
            }
        }

    private suspend fun runWifiLanTransferWithStalledFirstSecureFrame(
        bytesBeforeStall: Int,
        seed: String,
    ) {
        val (port, accept) = listenAndAcceptInBackground()
        val factory = InMemoryFactory()
        val outbound =
            OutboundConnection(
                targetAddress = InetAddress.getLoopbackAddress(),
                port = port,
                secureRandom = SecureRandom("outbound-$seed".toByteArray()),
            )
        val fileBytes = ByteArray(3000) { (it * 7).toByte() }
        val payloadId = 0x5353L
        val files = listOf(bytesSource("probe-deadline.bin", fileBytes, payloadId))

        coroutineScope {
            val outboundJob = async { outbound.run(files) }
            // Receiver writes: 1 = UKEY2 ServerInit, 2 = ConnectionResponse,
            // 3 = first SecureMessage frame, sent while the sender's probe
            // is waiting. Hold its tail until well past the probe deadline.
            val receiverTransport =
                StallingWriteTransport(
                    socket = accept(),
                    medium = Medium.WIFI_LAN,
                    stalledWriteIndex = FIRST_SECURE_FRAME_WRITE_INDEX,
                    bytesBeforeStall = bytesBeforeStall,
                    stallMillis = BandwidthUpgradeOrchestrator.OFFER_WAIT_TIMEOUT_MILLIS + PROBE_DEADLINE_OVERSHOOT_MS,
                )
            val inbound =
                InboundConnection(
                    transport = receiverTransport,
                    secureRandom = SecureRandom("inbound-$seed".toByteArray()),
                )
            launch {
                inbound.state.first { it is InboundConnectionState.WaitingForUserConsent }
                inbound.submitUserConsent(accepted = true)
            }

            val inboundResult = inbound.run(factory)
            val outboundResult = outboundJob.await()

            assertThat(receiverTransport.stalled).isTrue()
            assertThat(outboundResult).isEqualTo(OutboundResult.Completed)
            assertThat(inboundResult).isInstanceOf(InboundResult.Completed::class.java)
        }
        assertThat(factory.output[payloadId]?.toByteArray()).isEqualTo(fileBytes)
    }

    /**
     * Issue #353, BLE window: the receiver's post-UKEY2
     * `UPGRADE_PATH_AVAILABLE(WIFI_DIRECT)` starts arriving inside the
     * sender's 3 s BLE offer probe and completes after it. The probe used to
     * drop it, so the sender never adopted the offer and failed with
     * "the peer did not offer one". It must be adopted and the transfer
     * must complete over Wi-Fi Direct.
     */
    @Test
    fun `BLE offer probe adopts a Wi-Fi Direct offer that straddles its deadline`() =
        runBlocking {
            withTimeout(WALLCLOCK_TIMEOUT_MS) {
                val (client, server) = connectedSocketPair()
                val factory = InMemoryFactory()
                val directUpgradePair = LoopbackUpgradePair(Medium.WIFI_DIRECT)
                val logs = java.util.Collections.synchronizedList(mutableListOf<String>())
                val ladder = MediumLadder(listOf(Medium.WIFI_DIRECT, Medium.WIFI_LAN, Medium.BLE))
                val outbound =
                    OutboundConnection(
                        transport = client.asConnectedTransport(Medium.BLE),
                        secureRandom = SecureRandom("outbound-ble-probe-straddle".toByteArray()),
                        mediumRegistry =
                            MediumRegistry(
                                providers =
                                    listOf(
                                        MediumRegistry.DefaultWifiLan.providerFor(Medium.WIFI_LAN)!!,
                                        directUpgradePair.clientProvider,
                                        SupportedProvider(Medium.BLE),
                                    ),
                                ladder = ladder,
                            ),
                        logger = logs::add,
                    )
                // Receiver writes: 1 = UKEY2 ServerInit, 2 = ConnectionResponse,
                // 3 = UPGRADE_PATH_AVAILABLE. The receiver sends nothing
                // during the sender's pre-UKEY2 probe.
                val receiverTransport =
                    StallingWriteTransport(
                        socket = server,
                        medium = Medium.BLE,
                        stalledWriteIndex = FIRST_SECURE_FRAME_WRITE_INDEX,
                        bytesBeforeStall = FRAME_LENGTH_PREFIX_BYTES,
                        stallMillis =
                            OutboundConnectionDriver.BLE_WIFI_DIRECT_UPGRADE_TIMEOUT_MILLIS +
                                PROBE_DEADLINE_OVERSHOOT_MS,
                    )
                val fileBytes = ByteArray(1024) { (it xor 0x35).toByte() }
                val payloadId = 0x5354L
                val files = listOf(bytesSource("ble-probe-straddle.bin", fileBytes, payloadId))

                try {
                    coroutineScope {
                        val outboundJob = async { outbound.run(files) }
                        val inbound =
                            InboundConnection(
                                transport = receiverTransport,
                                secureRandom = SecureRandom("inbound-ble-probe-straddle".toByteArray()),
                                mediumRegistry =
                                    MediumRegistry(
                                        providers =
                                            listOf(
                                                MediumRegistry.DefaultWifiLan.providerFor(Medium.WIFI_LAN)!!,
                                                directUpgradePair.serverProvider,
                                                SupportedProvider(Medium.BLE),
                                            ),
                                        ladder = ladder,
                                    ),
                            )
                        launch {
                            inbound.state.first { it is InboundConnectionState.WaitingForUserConsent }
                            inbound.submitUserConsent(accepted = true)
                        }

                        val inboundResult = inbound.run(factory)
                        val outboundResult = outboundJob.await()

                        assertThat(receiverTransport.stalled).isTrue()
                        assertThat(outboundResult).isEqualTo(OutboundResult.Completed)
                        assertThat(inboundResult).isInstanceOf(InboundResult.Completed::class.java)
                        assertWifiDirectMetadata(outbound, inbound, directUpgradePair.wifiFrequencyMhz)
                    }
                    assertThat(factory.output[payloadId]?.toByteArray()).isEqualTo(fileBytes)
                    assertThat(logs.toList())
                        .contains("medium-upgrade: no pre-UKEY2 upgrade offer; continuing on BLE")
                } finally {
                    directUpgradePair.close()
                }
            }
        }

    /**
     * Issue #353, pre-UKEY2 window: the same deadline race applies to the
     * raw 400 ms probe that runs before ClientInit. Its read was gated on
     * buffered input but still ran under the timeout, so an offer whose
     * length prefix arrived before the deadline and whose body arrived after
     * it was dropped. It must be adopted before UKEY2 starts.
     */
    @Test
    fun `pre-UKEY2 offer probe adopts an offer that straddles its deadline`() =
        runBlocking {
            withTimeout(WALLCLOCK_TIMEOUT_MS) {
                val (client, server) = connectedSocketPair()
                val directUpgradePair = LoopbackUpgradePair(Medium.WIFI_DIRECT)
                val logs = java.util.Collections.synchronizedList(mutableListOf<String>())
                val outbound =
                    OutboundConnection(
                        transport = client.asConnectedTransport(Medium.BLE),
                        secureRandom = SecureRandom("outbound-pre-ukey2-straddle".toByteArray()),
                        mediumRegistry =
                            MediumRegistry(
                                providers =
                                    listOf(
                                        MediumRegistry.DefaultWifiLan.providerFor(Medium.WIFI_LAN)!!,
                                        directUpgradePair.clientProvider,
                                        SupportedProvider(Medium.BLE),
                                    ),
                                ladder = MediumLadder(listOf(Medium.WIFI_DIRECT, Medium.WIFI_LAN, Medium.BLE)),
                            ),
                        logger = logs::add,
                    )
                val oldWire = FramedConnection(server.asConnectedTransport(Medium.BLE))

                try {
                    coroutineScope {
                        val outboundJob = async { outbound.run(emptyList()) }
                        assertThat(OfflineFrame.parseFrom(oldWire.receiveFrame()).isConnectionRequest()).isTrue()

                        val offer =
                            BandwidthUpgradeFrames
                                .upgradePathAvailable(UpgradePathCredentials.Generic(Medium.WIFI_DIRECT))
                                .toByteArray()
                        val framedOffer = ByteBuffer.allocate(FRAME_LENGTH_PREFIX_BYTES + offer.size)
                        framedOffer.putInt(offer.size).put(offer)
                        withContext(Dispatchers.IO) {
                            val out = server.getOutputStream()
                            out.write(framedOffer.array(), 0, FRAME_LENGTH_PREFIX_BYTES)
                            out.flush()
                            Thread.sleep(
                                OutboundConnectionDriver.PRE_UKEY2_UPGRADE_OFFER_WAIT_TIMEOUT_MILLIS +
                                    PROBE_DEADLINE_OVERSHOOT_MS,
                            )
                            out.write(framedOffer.array(), FRAME_LENGTH_PREFIX_BYTES, offer.size)
                            out.flush()
                        }

                        val upgradedWire = FramedConnection(directUpgradePair.serverProvider.acceptUpgrade()!!)
                        val clientIntro = OfflineFrame.parseFrom(upgradedWire.receiveFrame())
                        assertThat(clientIntro.v1.bandwidthUpgradeNegotiation.eventType)
                            .isEqualTo(BandwidthUpgradeNegotiationFrame.EventType.CLIENT_INTRODUCTION)
                        upgradedWire.sendFrame(BandwidthUpgradeFrames.clientIntroductionAck().toByteArray())
                        completeRawPriorChannelClose(oldWire)

                        val ukey2ClientInit = Ukey2Message.parseFrom(upgradedWire.receiveFrame())
                        assertThat(ukey2ClientInit.messageType).isEqualTo(Ukey2Message.Type.CLIENT_INIT)

                        upgradedWire.close()
                        assertThat(outboundJob.await()).isInstanceOf(OutboundResult.Failed::class.java)
                    }

                    assertThat(logs.toList()).contains("medium-upgrade: pre-UKEY2 client completed WIFI_DIRECT")
                } finally {
                    runCatching { oldWire.close() }
                    directUpgradePair.close()
                }
            }
        }

    @Test
    fun `preconnected BLE bootstrap times out when pre-UKEY2 peer stays silent`() =
        runBlocking {
            withTimeout(WALLCLOCK_TIMEOUT_MS) {
                val (client, server) = connectedSocketPair()
                val directUpgradePair = LoopbackUpgradePair(Medium.WIFI_DIRECT)
                val outbound =
                    OutboundConnection(
                        transport = client.asConnectedTransport(Medium.BLE),
                        secureRandom = SecureRandom("outbound-ble-pre-ukey2-silent".toByteArray()),
                        mediumRegistry =
                            MediumRegistry(
                                providers =
                                    listOf(
                                        MediumRegistry.DefaultWifiLan.providerFor(Medium.WIFI_LAN)!!,
                                        directUpgradePair.clientProvider,
                                        SupportedProvider(Medium.BLE),
                                    ),
                                ladder = MediumLadder(listOf(Medium.WIFI_DIRECT, Medium.WIFI_LAN, Medium.BLE)),
                            ),
                        initialHandshakeTimeoutMillis = SHORT_INITIAL_HANDSHAKE_TIMEOUT_MS,
                    )
                val oldWire = FramedConnection(server.asConnectedTransport(Medium.BLE))

                try {
                    coroutineScope {
                        val outboundJob = async { outbound.run(emptyList()) }
                        assertThat(OfflineFrame.parseFrom(oldWire.receiveFrame()).isConnectionRequest()).isTrue()
                        val result = outboundJob.await()

                        assertThat(result).isInstanceOf(OutboundResult.Failed::class.java)
                        assertThat((result as OutboundResult.Failed).reason)
                            .contains("Initial handshake timed out")
                    }
                } finally {
                    runCatching { oldWire.close() }
                    directUpgradePair.close()
                }
            }
        }

    @Test
    fun `preconnected BLE bootstrap request advertises LAN marker BLE and Wi-Fi Direct`() =
        runBlocking {
            withTimeout(WALLCLOCK_TIMEOUT_MS) {
                val (client, server) = connectedSocketPair()
                val directUpgradePair = LoopbackUpgradePair(Medium.WIFI_DIRECT)
                val endpointInfo = customEndpointInfo("Bada177Lab")
                val outbound =
                    OutboundConnection(
                        transport = client.asConnectedTransport(Medium.BLE),
                        endpointInfo = endpointInfo.serialize(),
                        secureRandom = SecureRandom("outbound-ble-bootstrap-request".toByteArray()),
                        mediumRegistry =
                            MediumRegistry(
                                providers =
                                    listOf(
                                        MediumRegistry.DefaultWifiLan.providerFor(Medium.WIFI_LAN)!!,
                                        directUpgradePair.clientProvider,
                                        SupportedProvider(Medium.BLE),
                                    ),
                                ladder = MediumLadder(listOf(Medium.WIFI_DIRECT, Medium.WIFI_LAN, Medium.BLE)),
                            ),
                        initialHandshakeTimeoutMillis = SHORT_INITIAL_HANDSHAKE_TIMEOUT_MS,
                    )
                val wire = FramedConnection(server.asConnectedTransport(Medium.BLE))

                try {
                    coroutineScope {
                        val outboundJob = async { outbound.run(emptyList()) }
                        val request =
                            OfflineFrame
                                .parseFrom(wire.receiveFrame())
                                .v1
                                .connectionRequest

                        assertThat(request.mediumsList.map { it.number })
                            .containsExactly(
                                Medium.BLE.wireNumber,
                                Medium.WIFI_LAN.wireNumber,
                                Medium.WIFI_DIRECT.wireNumber,
                            ).inOrder()
                        assertThat(EndpointInfo.parse(request.endpointInfo.toByteArray()))
                            .isEqualTo(endpointInfo)
                        assertThat(EndpointInfo.parse(request.connectionsDevice.endpointInfo.toByteArray()))
                            .isEqualTo(endpointInfo)
                        assertThat(request.mediumMetadata.supportedWifiDirectAuthTypesList)
                            .containsExactly(MediumMetadata.WifiDirectAuthType.WIFI_DIRECT_WITH_PASSWORD)
                        assertThat(request.mediumMetadata.hasMediumRole()).isFalse()

                        wire.close()
                        assertThat(outboundJob.await()).isInstanceOf(OutboundResult.Failed::class.java)
                    }
                } finally {
                    runCatching { wire.close() }
                    directUpgradePair.close()
                }
            }
        }

    @Test
    fun `same Wi-Fi raw LAN bootstrap advertises LAN only and preserves custom sender device name`() =
        runBlocking {
            withTimeout(WALLCLOCK_TIMEOUT_MS) {
                val (client, server) = connectedSocketPair()
                val endpointInfo = customEndpointInfo("BadaSameWifi")
                val logs = mutableListOf<String>()
                val registry =
                    MediumRegistry(
                        providers =
                            listOf(
                                MediumRegistry.DefaultWifiLan.providerFor(Medium.WIFI_LAN)!!,
                                SupportedProvider(Medium.WIFI_DIRECT),
                                SupportedProvider(Medium.WIFI_HOTSPOT),
                                SupportedProvider(Medium.BLE),
                                SupportedProvider(Medium.BLE_L2CAP),
                            ),
                    )
                val outbound =
                    OutboundConnection(
                        transport = client.asConnectedTransport(Medium.WIFI_LAN),
                        endpointInfo = endpointInfo.serialize(),
                        secureRandom = SecureRandom("outbound-lan-custom-name-request".toByteArray()),
                        mediumRegistry = registry,
                        logger = logs::add,
                        initialHandshakeTimeoutMillis = SHORT_INITIAL_HANDSHAKE_TIMEOUT_MS,
                    )
                val wire = FramedConnection(server.asConnectedTransport(Medium.WIFI_LAN))

                try {
                    coroutineScope {
                        val outboundJob = async { outbound.run(emptyList()) }
                        val request =
                            OfflineFrame
                                .parseFrom(wire.receiveFrame())
                                .v1
                                .connectionRequest

                        assertThat(request.mediumsList.map { it.number })
                            .containsExactly(Medium.WIFI_LAN.wireNumber)
                        assertThat(EndpointInfo.parse(request.endpointInfo.toByteArray()))
                            .isEqualTo(endpointInfo)
                        assertThat(EndpointInfo.parse(request.connectionsDevice.endpointInfo.toByteArray()))
                            .isEqualTo(endpointInfo)

                        wire.close()
                        assertThat(outboundJob.await()).isInstanceOf(OutboundResult.Failed::class.java)
                    }

                    assertThat(logs).doesNotContain("medium-upgrade: probing for pre-UKEY2 BLE upgrade offer")
                    assertThat(logs).contains("step 1: advertising mediums=[WIFI_LAN]")
                } finally {
                    runCatching { wire.close() }
                }
            }
        }

    @Test
    fun `sender advertises its Wi-Fi band support and STA frequency in the ConnectionRequest`() =
        runBlocking {
            withTimeout(WALLCLOCK_TIMEOUT_MS) {
                val (port, accept) = listenAndAcceptInBackground()
                val outbound =
                    OutboundConnection(
                        targetAddress = InetAddress.getLoopbackAddress(),
                        port = port,
                        secureRandom = SecureRandom("outbound-wifi-caps".toByteArray()),
                        initialHandshakeTimeoutMillis = SHORT_INITIAL_HANDSHAKE_TIMEOUT_MS,
                        wifiCapabilities =
                            LocalWifiCapabilities(
                                supports5Ghz = true,
                                supports6Ghz = true,
                                staFrequencyMhz = 5_745,
                            ),
                    )

                coroutineScope {
                    val outboundJob = async { outbound.run(emptyList()) }
                    val wire = FramedConnection(accept())
                    try {
                        val request =
                            OfflineFrame
                                .parseFrom(wire.receiveFrame())
                                .v1
                                .connectionRequest
                        // #287: a stock receiver forming the Wi-Fi Direct group
                        // for us picks the band from these fields.
                        assertThat(request.mediumMetadata.supports5Ghz).isTrue()
                        assertThat(request.mediumMetadata.supports6Ghz).isTrue()
                        assertThat(request.mediumMetadata.apFrequency).isEqualTo(5_745)

                        wire.close()
                        assertThat(outboundJob.await()).isInstanceOf(OutboundResult.Failed::class.java)
                    } finally {
                        runCatching { wire.close() }
                    }
                }
            }
        }

    @Test
    fun `same Wi-Fi multiplex LAN bootstrap advertises Wi-Fi only and preserves custom sender device name`() =
        runBlocking {
            withTimeout(WALLCLOCK_TIMEOUT_MS) {
                val (port, accept) = listenAndAcceptInBackground()
                val endpointInfo = customEndpointInfo("BadaSameWifi")
                val logs = mutableListOf<String>()
                val registry =
                    MediumRegistry(
                        providers =
                            listOf(
                                MediumRegistry.DefaultWifiLan.providerFor(Medium.WIFI_LAN)!!,
                                SupportedProvider(Medium.WIFI_DIRECT),
                                SupportedProvider(Medium.WIFI_HOTSPOT),
                                SupportedProvider(Medium.BLE),
                                SupportedProvider(Medium.BLE_L2CAP),
                            ),
                    )
                val outbound =
                    OutboundConnection(
                        targetAddress = InetAddress.getLoopbackAddress(),
                        port = port,
                        endpointInfo = endpointInfo.serialize(),
                        secureRandom = SecureRandom("outbound-lan-multiplex-request".toByteArray()),
                        mediumRegistry = registry,
                        logger = logs::add,
                        useNearbyMultiplexInitialTransport = true,
                        initialHandshakeTimeoutMillis = SHORT_INITIAL_HANDSHAKE_TIMEOUT_MS,
                    )

                coroutineScope {
                    val outboundJob = async { outbound.run(emptyList()) }
                    val physical = accept().asConnectedTransport(Medium.WIFI_LAN)
                    val virtual =
                        withContext(Dispatchers.IO) {
                            probeNearbyMultiplexServerTransport(physical, logs::add)
                        }
                    val wire = FramedConnection(virtual)
                    try {
                        val request =
                            OfflineFrame
                                .parseFrom(wire.receiveFrame())
                                .v1
                                .connectionRequest

                        assertThat(request.mediumsList.map { it.number })
                            .containsExactly(
                                Medium.WIFI_LAN.wireNumber,
                            ).inOrder()
                        assertThat(EndpointInfo.parse(request.endpointInfo.toByteArray()))
                            .isEqualTo(endpointInfo)
                        assertThat(EndpointInfo.parse(request.connectionsDevice.endpointInfo.toByteArray()))
                            .isEqualTo(endpointInfo)

                        wire.close()
                        assertThat(outboundJob.await()).isInstanceOf(OutboundResult.Failed::class.java)
                    } finally {
                        runCatching { wire.close() }
                    }
                }

                assertThat(logs).contains("step 0: Nearby multiplex virtual socket opened over WIFI_LAN")
                assertThat(logs).contains("step 1: advertising mediums=[WIFI_LAN]")
                assertThat(logs).contains("nearby-multiplex: LAN socket using multiplex stream")
            }
        }

    private suspend fun completeRawPriorChannelClose(oldWire: FramedConnection) {
        val clientLastWrite = OfflineFrame.parseFrom(oldWire.receiveFrame())
        assertThat(clientLastWrite.v1.bandwidthUpgradeNegotiation.eventType)
            .isEqualTo(BandwidthUpgradeNegotiationFrame.EventType.LAST_WRITE_TO_PRIOR_CHANNEL)

        oldWire.sendFrame(BandwidthUpgradeFrames.lastWriteToPriorChannel().toByteArray())

        val clientSafeToClose = OfflineFrame.parseFrom(oldWire.receiveFrame())
        assertThat(clientSafeToClose.v1.bandwidthUpgradeNegotiation.eventType)
            .isEqualTo(BandwidthUpgradeNegotiationFrame.EventType.SAFE_TO_CLOSE_PRIOR_CHANNEL)

        oldWire.sendFrame(BandwidthUpgradeFrames.safeToClosePriorChannel().toByteArray())
    }

    @Test
    fun `reject path - peer rejects and sender surfaces Rejected`() =
        runBlocking {
            withTimeout(WALLCLOCK_TIMEOUT_MS) {
                val (port, accept) = listenAndAcceptInBackground()
                val factory = InMemoryFactory()
                val outbound =
                    OutboundConnection(
                        targetAddress = InetAddress.getLoopbackAddress(),
                        port = port,
                        secureRandom = SecureRandom("outbound-reject".toByteArray()),
                    )

                val files = listOf(bytesSource("rejected.bin", ByteArray(100), 99L))

                coroutineScope {
                    val outboundJob = async { outbound.run(files) }

                    val inbound =
                        InboundConnection(
                            socket = accept(),
                            secureRandom = SecureRandom("inbound-reject".toByteArray()),
                        )

                    launch {
                        inbound.state.first { it is InboundConnectionState.WaitingForUserConsent }
                        inbound.submitUserConsent(accepted = false)
                    }

                    val inboundResult = inbound.run(factory)
                    val outboundResult = outboundJob.await()

                    assertThat(outboundResult).isInstanceOf(OutboundResult.Rejected::class.java)
                    assertThat(inboundResult).isEqualTo(InboundResult.Rejected)
                }

                assertThat(outbound.state.value).isInstanceOf(OutboundConnectionState.Rejected::class.java)
            }
        }

    @Test
    fun `state flow emits Connecting Handshaking AwaitingRemoteAcceptance Sending Completed`() =
        runBlocking {
            withTimeout(WALLCLOCK_TIMEOUT_MS) {
                val (port, accept) = listenAndAcceptInBackground()
                val factory = InMemoryFactory()
                val outbound =
                    OutboundConnection(
                        targetAddress = InetAddress.getLoopbackAddress(),
                        port = port,
                        secureRandom = SecureRandom("outbound-states".toByteArray()),
                    )

                val files = listOf(bytesSource("a.bin", ByteArray(2048), 7L))
                val seenStates: MutableList<OutboundConnectionState> = mutableListOf()

                coroutineScope {
                    val collector =
                        launch {
                            outbound.state.collect { s ->
                                seenStates += s
                                if (s.isStateTerminal()) return@collect
                            }
                        }

                    val outboundJob = async { outbound.run(files) }

                    val inbound =
                        InboundConnection(
                            socket = accept(),
                            secureRandom = SecureRandom("inbound-states".toByteArray()),
                        )

                    launch {
                        inbound.state.first { it is InboundConnectionState.WaitingForUserConsent }
                        inbound.submitUserConsent(accepted = true)
                    }

                    inbound.run(factory)
                    val result = outboundJob.await()
                    assertThat(result).isEqualTo(OutboundResult.Completed)
                    collector.cancel()
                }

                // Verify each landmark appeared.
                assertThat(seenStates.any { it is OutboundConnectionState.Idle }).isTrue()
                assertThat(seenStates.any { it is OutboundConnectionState.Connecting }).isTrue()
                assertThat(seenStates.any { it is OutboundConnectionState.Handshaking }).isTrue()
                assertThat(seenStates.any { it is OutboundConnectionState.AwaitingRemoteAcceptance }).isTrue()
                assertThat(seenStates.any { it is OutboundConnectionState.Sending }).isTrue()
                assertThat(seenStates.any { it is OutboundConnectionState.Completed }).isTrue()

                // The PIN surfaced in AwaitingRemoteAcceptance must be 4 digits.
                val pinState =
                    seenStates.first { it is OutboundConnectionState.AwaitingRemoteAcceptance }
                        as OutboundConnectionState.AwaitingRemoteAcceptance
                assertThat(pinState.pin.length).isEqualTo(TransferMetadata.PIN_LENGTH)
                // PIN should be all ASCII digits.
                assertThat(pinState.pin.all { it.isDigit() }).isTrue()
            }
        }

    @Test
    fun `pin parity - sender PIN equals receiver PIN`() =
        runBlocking {
            withTimeout(WALLCLOCK_TIMEOUT_MS) {
                val (port, accept) = listenAndAcceptInBackground()
                val factory = InMemoryFactory()
                val outbound =
                    OutboundConnection(
                        targetAddress = InetAddress.getLoopbackAddress(),
                        port = port,
                        secureRandom = SecureRandom("outbound-pin".toByteArray()),
                    )

                val files = listOf(bytesSource("p.bin", ByteArray(64), 11L))
                var senderPin: String? = null
                var receiverPin: String? = null

                coroutineScope {
                    val outboundJob = async { outbound.run(files) }

                    val inbound =
                        InboundConnection(
                            socket = accept(),
                            secureRandom = SecureRandom("inbound-pin".toByteArray()),
                        )

                    launch {
                        val s =
                            outbound.state.first { it is OutboundConnectionState.AwaitingRemoteAcceptance }
                                as OutboundConnectionState.AwaitingRemoteAcceptance
                        senderPin = s.pin
                    }
                    launch {
                        val s =
                            inbound.state.first { it is InboundConnectionState.WaitingForUserConsent }
                                as InboundConnectionState.WaitingForUserConsent
                        receiverPin = s.metadata.pin
                        inbound.submitUserConsent(accepted = true)
                    }

                    inbound.run(factory)
                    outboundJob.await()
                }

                assertThat(senderPin).isNotNull()
                assertThat(receiverPin).isNotNull()
                assertThat(senderPin).isEqualTo(receiverPin)
            }
        }

    @Test
    fun `peer cancel while awaiting acceptance reports how long the sender waited`() =
        runBlocking {
            withTimeout(WALLCLOCK_TIMEOUT_MS) {
                val (port, accept) = listenAndAcceptInBackground()
                val factory = InMemoryFactory()
                val outbound =
                    OutboundConnection(
                        targetAddress = InetAddress.getLoopbackAddress(),
                        port = port,
                        secureRandom = SecureRandom("outbound-peer-cancel".toByteArray()),
                    )

                val files = listOf(bytesSource("declined.bin", ByteArray(100), 41L))

                coroutineScope {
                    val outboundJob = async { outbound.run(files) }

                    val inbound =
                        InboundConnection(
                            socket = accept(),
                            secureRandom = SecureRandom("inbound-peer-cancel".toByteArray()),
                        )

                    // Models a receiver that refuses the sender without asking
                    // anyone, like Quick Share on Windows limited to its owner's
                    // devices (#319).
                    launch {
                        inbound.state.first { it is InboundConnectionState.WaitingForUserConsent }
                        inbound.cancel()
                    }

                    inbound.run(factory)
                    val outboundResult = outboundJob.await() as OutboundResult.Cancelled

                    assertThat(outboundResult.cause).isEqualTo(CancelCause.PEER)
                    assertThat(outboundResult.awaitingAcceptanceMillis).isNotNull()
                    assertThat(outboundResult.awaitingAcceptanceMillis!!).isAtLeast(0L)
                }

                val terminal = outbound.state.value as OutboundConnectionState.Cancelled
                assertThat(terminal.awaitingAcceptanceMillis).isNotNull()
            }
        }

    @Test
    fun `cancel from user during AwaitingRemoteAcceptance terminates LOCAL`() =
        runBlocking {
            withTimeout(WALLCLOCK_TIMEOUT_MS) {
                val (port, accept) = listenAndAcceptInBackground()
                val factory = InMemoryFactory()
                val outbound =
                    OutboundConnection(
                        targetAddress = InetAddress.getLoopbackAddress(),
                        port = port,
                        secureRandom = SecureRandom("outbound-cancel".toByteArray()),
                    )

                val files = listOf(bytesSource("c.bin", ByteArray(1024), 55L))

                coroutineScope {
                    val outboundJob = async { outbound.run(files) }

                    val inbound =
                        InboundConnection(
                            socket = accept(),
                            secureRandom = SecureRandom("inbound-cancel".toByteArray()),
                        )

                    // Cancel the sender as soon as we see the PIN-display
                    // state — exercises the cancel-during-negotiation path.
                    launch {
                        outbound.state.first { it is OutboundConnectionState.AwaitingRemoteAcceptance }
                        outbound.cancel()
                    }

                    // The receiver will see the CANCEL frame and terminate.
                    val inboundResult = inbound.run(factory)
                    val outboundResult = outboundJob.await()

                    assertThat(outboundResult).isInstanceOf(OutboundResult.Cancelled::class.java)
                    assertThat((outboundResult as OutboundResult.Cancelled).cause).isEqualTo(CancelCause.LOCAL)
                    // The inbound side is expected to observe the cancellation
                    // and surface either Cancelled or Rejected depending on
                    // whether it had reached WaitingForUserConsent yet.
                    assertThat(inboundResult).isAnyOf(
                        InboundResult.Cancelled(CancelCause.PEER),
                        InboundResult.Rejected,
                    )
                }
            }
        }

    @Test
    fun `multi-file accept - two files round-trip in announcement order`() =
        runBlocking {
            withTimeout(LONG_WALLCLOCK_TIMEOUT_MS) {
                val (port, accept) = listenAndAcceptInBackground()
                val factory = InMemoryFactory()
                val outbound =
                    OutboundConnection(
                        targetAddress = InetAddress.getLoopbackAddress(),
                        port = port,
                        secureRandom = SecureRandom("outbound-multi".toByteArray()),
                    )

                val a = ByteArray(4096) { (it and 0xFF).toByte() }
                val b = ByteArray(2048) { ((it + 7) and 0xFF).toByte() }
                val files =
                    listOf(
                        bytesSource("a.bin", a, 100L),
                        bytesSource("b.bin", b, 200L),
                    )

                coroutineScope {
                    val outboundJob = async { outbound.run(files) }

                    val inbound =
                        InboundConnection(
                            socket = accept(),
                            secureRandom = SecureRandom("inbound-multi".toByteArray()),
                        )

                    launch {
                        inbound.state.first { it is InboundConnectionState.WaitingForUserConsent }
                        inbound.submitUserConsent(accepted = true)
                    }

                    val inboundResult = inbound.run(factory)
                    val outboundResult = outboundJob.await()

                    assertThat(outboundResult).isEqualTo(OutboundResult.Completed)
                    assertThat(inboundResult).isInstanceOf(InboundResult.Completed::class.java)
                }

                assertThat(factory.output[100L]?.toByteArray()).isEqualTo(a)
                assertThat(factory.output[200L]?.toByteArray()).isEqualTo(b)
            }
        }

    @Test
    fun `text accept - shared URL round-trips as a BYTES text payload`() =
        runBlocking {
            withTimeout(WALLCLOCK_TIMEOUT_MS) {
                // #301: a link shared from another app (YouTube et al.)
                // ships as one URL text item and no files.
                val (port, accept) = listenAndAcceptInBackground()
                val factory = InMemoryFactory()
                val outbound =
                    OutboundConnection(
                        targetAddress = InetAddress.getLoopbackAddress(),
                        port = port,
                        secureRandom = SecureRandom("outbound-text".toByteArray()),
                    )
                val url =
                    TextSource(
                        text = "https://youtu.be/dQw4w9WgXcQ?si=Bada301",
                        title = "youtu.be",
                        kind = TransferItem.Text.Kind.URL,
                        payloadId = 0x301L,
                    )

                lateinit var announced: TransferMetadata
                lateinit var inboundResult: InboundResult
                coroutineScope {
                    val outboundJob = async { outbound.run(files = emptyList(), texts = listOf(url)) }

                    val inbound =
                        InboundConnection(
                            socket = accept(),
                            secureRandom = SecureRandom("inbound-text".toByteArray()),
                        )

                    launch {
                        val consent =
                            inbound.state.first {
                                it is InboundConnectionState.WaitingForUserConsent
                            } as InboundConnectionState.WaitingForUserConsent
                        announced = consent.metadata
                        inbound.submitUserConsent(accepted = true)
                    }

                    inboundResult = inbound.run(factory)
                    assertThat(outboundJob.await()).isEqualTo(OutboundResult.Completed)
                }

                assertThat(announced.items)
                    .containsExactly(TransferItem.Text(0x301L, "youtu.be", url.size, TransferItem.Text.Kind.URL))
                assertThat(inboundResult).isInstanceOf(InboundResult.Completed::class.java)
                assertThat((inboundResult as InboundResult.Completed).items)
                    .containsExactly(ReceivedItem.Text(0x301L, url.text.toByteArray(Charsets.UTF_8)))
                // Text never touches the file destination factory.
                assertThat(factory.output).isEmpty()
            }
        }

    @Test
    fun `text and file accept - both payloads arrive in one transfer`() =
        runBlocking {
            withTimeout(WALLCLOCK_TIMEOUT_MS) {
                val (port, accept) = listenAndAcceptInBackground()
                val factory = InMemoryFactory()
                val outbound =
                    OutboundConnection(
                        targetAddress = InetAddress.getLoopbackAddress(),
                        port = port,
                        secureRandom = SecureRandom("outbound-mixed".toByteArray()),
                    )
                val fileBytes = ByteArray(3000) { (it and 0xFF).toByte() }
                val note = TextSource("메모: 회의 3시", "메모: 회의 3시", TransferItem.Text.Kind.PLAIN, 0x302L)

                lateinit var inboundResult: InboundResult
                coroutineScope {
                    val outboundJob =
                        async {
                            outbound.run(
                                files = listOf(bytesSource("doc.bin", fileBytes, 0x303L)),
                                texts = listOf(note),
                            )
                        }

                    val inbound =
                        InboundConnection(
                            socket = accept(),
                            secureRandom = SecureRandom("inbound-mixed".toByteArray()),
                        )

                    launch {
                        inbound.state.first { it is InboundConnectionState.WaitingForUserConsent }
                        inbound.submitUserConsent(accepted = true)
                    }

                    inboundResult = inbound.run(factory)
                    assertThat(outboundJob.await()).isEqualTo(OutboundResult.Completed)
                }

                val items = (inboundResult as InboundResult.Completed).items.associateBy { it.payloadId }
                assertThat(items.keys).containsExactly(0x302L, 0x303L)
                assertThat((items.getValue(0x302L) as ReceivedItem.Text).data)
                    .isEqualTo(note.text.toByteArray(Charsets.UTF_8))
                assertThat(factory.output[0x303L]?.toByteArray()).isEqualTo(fileBytes)
            }
        }

    @Test
    fun `run rejects a text payload id that collides with a file payload id`() =
        runBlocking {
            val outbound =
                OutboundConnection(
                    targetAddress = InetAddress.getLoopbackAddress(),
                    port = 1,
                    secureRandom = SecureRandom("outbound-dup".toByteArray()),
                )
            try {
                outbound.run(
                    files = listOf(bytesSource("a.bin", ByteArray(1), 7L)),
                    texts = listOf(TextSource("hi", "hi", TransferItem.Text.Kind.PLAIN, 7L)),
                )
                throw AssertionError("expected IllegalArgumentException")
            } catch (e: IllegalArgumentException) {
                assertThat(e.message).contains("Duplicate TextSource.payloadId 7")
            }
        }

    @Test
    fun `large file accept - chunking across multiple 512 KiB chunks works`() =
        runBlocking {
            withTimeout(LONG_WALLCLOCK_TIMEOUT_MS) {
                val (port, accept) = listenAndAcceptInBackground()
                val factory = InMemoryFactory()
                val outbound =
                    OutboundConnection(
                        targetAddress = InetAddress.getLoopbackAddress(),
                        port = port,
                        secureRandom = SecureRandom("outbound-large".toByteArray()),
                    )

                // 1.5 MiB ⇒ three 512 KiB chunks.
                val payloadId = 333L
                val largeBytes = ByteArray(1_500_000) { ((it * 31) and 0xFF).toByte() }
                val files = listOf(bytesSource("big.bin", largeBytes, payloadId))

                coroutineScope {
                    val outboundJob = async { outbound.run(files) }

                    val inbound =
                        InboundConnection(
                            socket = accept(),
                            secureRandom = SecureRandom("inbound-large".toByteArray()),
                        )

                    launch {
                        inbound.state.first { it is InboundConnectionState.WaitingForUserConsent }
                        inbound.submitUserConsent(accepted = true)
                    }

                    val inboundResult = inbound.run(factory)
                    val outboundResult = outboundJob.await()

                    assertThat(outboundResult).isEqualTo(OutboundResult.Completed)
                    assertThat(inboundResult).isInstanceOf(InboundResult.Completed::class.java)
                }

                val received = factory.output[payloadId]?.toByteArray()
                assertThat(received?.size).isEqualTo(largeBytes.size)
                assertThat(received).isEqualTo(largeBytes)
            }
        }

    @Test
    fun `connect fail - invalid port surfaces Failed`() =
        runBlocking {
            withTimeout(WALLCLOCK_TIMEOUT_MS) {
                // Listen on an ephemeral port and immediately close so we
                // can connect to a port nothing is listening on. We avoid
                // hardcoding "port 1" because some platforms refuse it
                // outright with a different error path.
                val srv = ServerSocket(0, 0, InetAddress.getLoopbackAddress())
                val deadPort = srv.localPort
                srv.close()

                val outbound =
                    OutboundConnection(
                        targetAddress = InetAddress.getLoopbackAddress(),
                        port = deadPort,
                        connectTimeoutMillis = 500,
                        secureRandom = SecureRandom("outbound-fail".toByteArray()),
                    )

                val result = outbound.run(emptyList())
                assertThat(result).isInstanceOf(OutboundResult.Failed::class.java)
                assertThat(outbound.state.value).isInstanceOf(OutboundConnectionState.Failed::class.java)
            }
        }

    @Test
    fun `initial handshake timeout closes a silent preconnected transport`() =
        runBlocking {
            withTimeout(WALLCLOCK_TIMEOUT_MS) {
                val transport = HangingConnectedTransport()
                val logs = mutableListOf<String>()
                val outbound =
                    OutboundConnection(
                        transport = transport,
                        initialHandshakeTimeoutMillis = SHORT_INITIAL_HANDSHAKE_TIMEOUT_MS,
                        secureRandom = SecureRandom("outbound-initial-timeout".toByteArray()),
                        logger = logs::add,
                    )

                val result = outbound.run(emptyList())
                val failedState = outbound.state.value as OutboundConnectionState.Failed

                assertThat(result).isInstanceOf(OutboundResult.Failed::class.java)
                assertThat(failedState.reason).contains("Initial handshake timed out")
                assertThat(transport.closed).isTrue()
                assertThat(logs.any { it.contains("initial handshake timed out") }).isTrue()
            }
        }

    @Test
    fun `double run throws IllegalStateException`() =
        runBlocking {
            withTimeout(WALLCLOCK_TIMEOUT_MS) {
                // Bind a server, capture its port, then close it so the
                // port is guaranteed to refuse connections. Using a port
                // from a still-listening server is unreliable: the kernel
                // accepts the TCP handshake into the backlog and connect
                // succeeds even when no one calls accept(), causing the
                // first outbound.run() to hang on the protocol exchange
                // instead of failing fast.
                val deadPort =
                    withContext(Dispatchers.IO) {
                        ServerSocket(0, 0, InetAddress.getLoopbackAddress()).use { it.localPort }
                    }
                val outbound =
                    OutboundConnection(
                        targetAddress = InetAddress.getLoopbackAddress(),
                        port = deadPort,
                        connectTimeoutMillis = 500,
                        secureRandom = SecureRandom("outbound-double".toByteArray()),
                    )

                // First run fails on connect (port is now closed) but
                // still consumes the started flag.
                val firstResult = outbound.run(emptyList())
                assertThat(firstResult).isInstanceOf(OutboundResult.Failed::class.java)

                try {
                    outbound.run(emptyList())
                    throw AssertionError("expected IllegalStateException")
                } catch (e: IllegalStateException) {
                    assertThat(e.message).contains("only be invoked once")
                }
            }
        }

    /**
     * Whether [OutboundConnectionState] is one of the four terminal
     * variants. Hoisted to a helper so test predicates do not trip
     * detekt's [ComplexCondition] threshold.
     */
    private fun OutboundConnectionState.isStateTerminal(): Boolean =
        when (this) {
            OutboundConnectionState.Completed,
            is OutboundConnectionState.Cancelled,
            is OutboundConnectionState.Failed,
            is OutboundConnectionState.Rejected,
            -> true
            else -> false
        }

    private fun assertWifiDirectMetadata(
        outbound: OutboundConnection,
        inbound: InboundConnection,
        frequencyMhz: Int?,
    ) {
        assertThat(inbound.activeMedium.value).isEqualTo(Medium.WIFI_DIRECT)
        assertThat(outbound.activeMedium.value).isEqualTo(Medium.WIFI_DIRECT)
        assertThat(inbound.activeWifiFrequencyMhz.value).isEqualTo(frequencyMhz)
        assertThat(outbound.activeWifiFrequencyMhz.value).isEqualTo(frequencyMhz)
    }

    private companion object {
        private const val WIFI_DIRECT_TEST_FREQUENCY_MHZ: Int = 5_180

        // Hard wall-clock cap for individual short tests. Real Socket I/O is
        // blocking, so we use [withTimeout] (not runTest's virtual scheduler)
        // to bound each scenario. 30 s leaves plenty of slack on slow CI.
        private const val WALLCLOCK_TIMEOUT_MS: Long = 30_000L

        // Long-running tests (multi-file, multi-MiB) get a generous cap; the
        // 1.5 MiB scenario is still expected to complete in a couple seconds
        // on a modern dev machine.
        private const val LONG_WALLCLOCK_TIMEOUT_MS: Long = 60_000L

        private const val SHORT_INITIAL_HANDSHAKE_TIMEOUT_MS: Long = 50L

        // Issue #353 deadline-race tests. The receiver's stalled frame starts
        // at (or just before) the start of the sender's offer probe, so its
        // tail lands at least this long after the probe deadline. 1 s keeps
        // the "starts before, completes after" ordering independent of
        // scheduler jitter on slow CI.
        private const val PROBE_DEADLINE_OVERSHOOT_MS: Long = 1_000L
        private const val FRAME_LENGTH_PREFIX_BYTES: Int = 4

        // Receiver-side FramedConnection writes before the first secure
        // frame: UKEY2 ServerInit (1) and ConnectionResponse (2).
        private const val FIRST_SECURE_FRAME_WRITE_INDEX: Int = 3

        // Consent delay for the no-offer Bluetooth-bootstrap scenario: long
        // enough (>2.5s, with delay()'s at-least semantics) that the 5s
        // Wi-Fi Direct answer window counted from the entry
        // UPGRADE_PATH_REQUEST has less than the 2.5s floor left at
        // payload time, so the pre-payload wait deterministically lands
        // on the floor (issue #261). 3s keeps a 500ms determinism margin
        // while minimising the scenario's wall time.
        private const val SLOW_CONSENT_DELAY_MS: Long = 3_000L

        private val MediumLadderForBluetoothFirst: MediumLadder =
            MediumLadder(listOf(Medium.BLUETOOTH, Medium.WIFI_LAN))
    }
}
