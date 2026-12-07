/*
 * Copyright 2026 Bada contributors.
 *
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package dev.bluehouse.bada.protocol.connection

import com.google.common.truth.Truth.assertThat
import com.google.location.nearby.connections.proto.OfflineWireFormatsProto.KeepAliveFrame
import com.google.location.nearby.connections.proto.OfflineWireFormatsProto.OfflineFrame
import com.google.location.nearby.connections.proto.OfflineWireFormatsProto.V1Frame
import dev.bluehouse.bada.protocol.crypto.D2DKeyDerivation
import dev.bluehouse.bada.protocol.crypto.D2DRole
import dev.bluehouse.bada.protocol.crypto.D2DSessionKeys
import dev.bluehouse.bada.protocol.crypto.securemessage.SecureChannel
import dev.bluehouse.bada.protocol.crypto.securemessage.SecureMessageCodec
import dev.bluehouse.bada.protocol.transport.FramedConnection
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Timeout
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.ByteBuffer
import java.security.SecureRandom
import java.util.Collections
import java.util.concurrent.TimeUnit

@Timeout(value = 30, unit = TimeUnit.SECONDS, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
class DualChannelFrameReaderTest {
    private val serverSockets = mutableListOf<ServerSocket>()
    private val openedSockets = mutableListOf<Socket>()

    @AfterEach
    fun tearDown() {
        openedSockets.forEach { runCatching { it.close() } }
        serverSockets.forEach { runCatching { it.close() } }
    }

    @Test
    fun `reader buffers upgraded-channel frame until missing prior-channel sequence arrives`() =
        runBlocking {
            val (oldClientSocket, oldServerSocket) = connectedSocketPair()
            val (newClientSocket, newServerSocket) = connectedSocketPair()
            val oldClient = FramedConnection(oldClientSocket)
            val newClient = FramedConnection(newClientSocket)
            val oldServer =
                SecureChannel(
                    FramedConnection(oldServerSocket),
                    freshSessionKeys(D2DRole.SERVER),
                    SecureRandom(),
                )
            val newServer = oldServer.withTransport(FramedConnection(newServerSocket))
            val logs = Collections.synchronizedList(mutableListOf<String>())
            val reader =
                BandwidthUpgradeOrchestrator.DualChannelFrameReader(
                    oldChannel = oldServer,
                    newChannel = newServer,
                    logger = logs::add,
                )
            val firstFrame = keepAliveFrame(ack = false)
            val secondFrame = keepAliveFrame(ack = true)

            newClient.sendSequencedFrame(sequenceNumber = 2, frame = secondFrame)

            coroutineScope {
                val firstRead = async { reader.receiveNextFrame("first interleaved frame") }
                waitForLog(logs, "seq=2 from upgraded")
                assertThat(firstRead.isCompleted).isFalse()

                oldClient.sendSequencedFrame(sequenceNumber = 1, frame = firstFrame)

                assertThat(firstRead.await()).isEqualTo(firstFrame)
                assertThat(reader.receiveNextFrame("second interleaved frame")).isEqualTo(secondFrame)
            }

            assertThat(oldServer.nextReceiveSequenceNumber).isEqualTo(2L)
            assertThat(logs.joinToString("\n")).contains("delivered KEEP_ALIVE seq=1 from prior")
            assertThat(logs.joinToString("\n")).contains("delivered KEEP_ALIVE seq=2 from upgraded")
        }

    /**
     * Issue #353: the server's optional SAFE_TO_CLOSE wait is a short window
     * during which the peer's first application frames arrive. A frame whose
     * bytes straddle the window's deadline must be returned, not cut off
     * mid-read and dropped.
     */
    @Test
    fun `timed receive returns a frame that straddles its deadline`() =
        runBlocking {
            val (oldClientSocket, oldServerSocket) = connectedSocketPair()
            val (newClientSocket, newServerSocket) = connectedSocketPair()
            val oldServer =
                SecureChannel(
                    FramedConnection(oldServerSocket),
                    freshSessionKeys(D2DRole.SERVER),
                    SecureRandom(),
                )
            val newServer = oldServer.withTransport(FramedConnection(newServerSocket))
            val reader =
                BandwidthUpgradeOrchestrator.DualChannelFrameReader(
                    oldChannel = oldServer,
                    newChannel = newServer,
                    logger = {},
                )
            val frame = keepAliveFrame(ack = false)
            val sealed = sealSequencedFrame(sequenceNumber = 1, frame = frame)
            val wire =
                ByteBuffer
                    .allocate(LENGTH_PREFIX_BYTES + sealed.size)
                    .putInt(sealed.size)
                    .put(sealed)
                    .array()

            coroutineScope {
                val timedRead = async { reader.receiveNextFrameWithin(STRADDLE_WINDOW_MILLIS) }
                withContext(Dispatchers.IO) {
                    val out = newClientSocket.getOutputStream()
                    out.write(wire, 0, LENGTH_PREFIX_BYTES)
                    out.flush()
                    Thread.sleep(STRADDLE_WINDOW_MILLIS + STRADDLE_OVERSHOOT_MILLIS)
                    out.write(wire, LENGTH_PREFIX_BYTES, sealed.size)
                    out.flush()
                }
                assertThat(timedRead.await()).isEqualTo(frame)
            }
            assertThat(oldServer.nextReceiveSequenceNumber).isEqualTo(1L)
            runCatching { oldClientSocket.close() }
        }

    @Test
    fun `timed receive returns null without consuming anything when the window passes idle`() =
        runBlocking {
            val (_, oldServerSocket) = connectedSocketPair()
            val (newClientSocket, newServerSocket) = connectedSocketPair()
            val oldServer =
                SecureChannel(
                    FramedConnection(oldServerSocket),
                    freshSessionKeys(D2DRole.SERVER),
                    SecureRandom(),
                )
            val newServer = oldServer.withTransport(FramedConnection(newServerSocket))
            val reader =
                BandwidthUpgradeOrchestrator.DualChannelFrameReader(
                    oldChannel = oldServer,
                    newChannel = newServer,
                    logger = {},
                )

            assertThat(reader.receiveNextFrameWithin(STRADDLE_WINDOW_MILLIS)).isNull()

            val frame = keepAliveFrame(ack = true)
            FramedConnection(newClientSocket).sendSequencedFrame(sequenceNumber = 1, frame = frame)
            assertThat(reader.receiveNextFrame("frame after idle window")).isEqualTo(frame)
        }

    private suspend fun waitForLog(
        logs: List<String>,
        needle: String,
    ) {
        repeat(LOG_WAIT_ATTEMPTS) {
            if (logs.any { it.contains(needle) }) return
            delay(LOG_WAIT_DELAY_MILLIS)
        }
        error("Timed out waiting for log containing '$needle'; logs=$logs")
    }

    private suspend fun FramedConnection.sendSequencedFrame(
        sequenceNumber: Int,
        frame: OfflineFrame,
    ) {
        sendFrame(sealSequencedFrame(sequenceNumber, frame))
    }

    private fun sealSequencedFrame(
        sequenceNumber: Int,
        frame: OfflineFrame,
    ): ByteArray {
        val keys = freshSessionKeys(D2DRole.CLIENT).forRole()
        val payload =
            SecureMessageCodec.wrapDeviceToDeviceMessage(
                offlineFrame = frame.toByteArray(),
                sequenceNumber = sequenceNumber,
            )
        return SecureMessageCodec.encryptAndSign(
            payload = payload,
            encryptKey = keys.sendEncryptKey,
            hmacKey = keys.sendHmacKey,
            iv = SecureMessageCodec.randomIv(SecureRandom()),
        )
    }

    private fun connectedSocketPair(): Pair<Socket, Socket> {
        val serverSocket = ServerSocket(0, 0, InetAddress.getLoopbackAddress())
        serverSockets += serverSocket
        val client = Socket(InetAddress.getLoopbackAddress(), serverSocket.localPort)
        val server = serverSocket.accept()
        openedSockets += client
        openedSockets += server
        return client to server
    }

    private fun freshSessionKeys(role: D2DRole): D2DSessionKeys {
        val dhs = ByteArray(D2DKeyDerivation.KEY_SIZE) { (it + 0x20).toByte() }
        val clientInit = "dual-reader-client-init".toByteArray()
        val serverInit = "dual-reader-server-init".toByteArray()
        return D2DKeyDerivation.derive(dhs, clientInit, serverInit, role)
    }

    private fun keepAliveFrame(ack: Boolean): OfflineFrame =
        OfflineFrame
            .newBuilder()
            .setVersion(OfflineFrame.Version.V1)
            .setV1(
                V1Frame
                    .newBuilder()
                    .setType(V1Frame.FrameType.KEEP_ALIVE)
                    .setKeepAlive(KeepAliveFrame.newBuilder().setAck(ack)),
            ).build()

    private companion object {
        const val LOG_WAIT_ATTEMPTS = 50
        const val LOG_WAIT_DELAY_MILLIS = 10L
        const val LENGTH_PREFIX_BYTES = 4
        const val STRADDLE_WINDOW_MILLIS = 200L
        const val STRADDLE_OVERSHOOT_MILLIS = 500L
    }
}
