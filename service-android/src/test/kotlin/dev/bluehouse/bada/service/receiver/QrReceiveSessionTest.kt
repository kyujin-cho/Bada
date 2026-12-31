/*
 * Copyright 2026 Bada contributors.
 *
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package dev.bluehouse.bada.service.receiver

import com.google.common.truth.Truth.assertThat
import dev.bluehouse.bada.protocol.connection.InboundConnectionState
import dev.bluehouse.bada.protocol.endpoint.BleServiceData
import dev.bluehouse.bada.protocol.endpoint.DeviceType
import dev.bluehouse.bada.protocol.endpoint.EndpointInfo
import dev.bluehouse.bada.protocol.endpoint.TlvRecord
import dev.bluehouse.bada.protocol.qr.QrKeyData
import dev.bluehouse.bada.protocol.qr.QrKeyDerivation
import dev.bluehouse.bada.protocol.qr.QrScannedKey
import dev.bluehouse.bada.protocol.qr.QrTlvMatcher
import dev.bluehouse.bada.protocol.qr.QrUrl
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test

@OptIn(ExperimentalCoroutinesApi::class)
class QrReceiveSessionTest {
    private val vendorRecord = TlvRecord(EndpointInfo.TLV_TYPE_VENDOR_ID, byteArrayOf(0x01))

    private fun endpoint(records: List<TlvRecord> = emptyList()): EndpointInfo =
        EndpointInfo(
            version = 0,
            hidden = false,
            deviceType = DeviceType.PHONE,
            reserved = false,
            metadata = ByteArray(16) { it.toByte() },
            deviceName = "HED-LX9",
            tlvRecords = records,
        )

    @AfterEach
    fun tearDown() {
        QrReceiveSession.clear()
    }

    @Test
    fun `a scanned code makes the advertised endpoint match the sender showing it`() {
        val sender = QrKeyData.generate()
        val url = QrUrl.build(sender.qrKeyData)

        assertThat(QrReceiveSession.start(url)).isTrue()
        val advertised = QrReceiveSession.applyTo(endpoint(listOf(vendorRecord)))

        // The sender's own matcher (Bada's send path) recognises the record.
        val senderKeys = QrKeyDerivation.deriveKeys(sender.qrKeyData)
        assertThat(QrTlvMatcher.matches(advertised, senderKeys))
            .isEqualTo(QrTlvMatcher.QrMatchResult.VisibleMatch)
        // Other records are kept, and the endpoint survives the wire round-trip.
        assertThat(advertised.tlvRecords.first()).isEqualTo(vendorRecord)
        assertThat(EndpointInfo.parse(advertised.serialize())).isEqualTo(advertised)
    }

    @Test
    fun `a Samsung code starts a session that advertises its symmetric key's token`() {
        val url = "https://qr.quickshare.samsungcloud.com/jkxea1MxWyv4"

        assertThat(QrReceiveSession.start(url)).isTrue()
        val advertised = QrReceiveSession.applyTo(endpoint(listOf(vendorRecord)))

        val senderKeys = QrKeyDerivation.deriveKeys(QrScannedKey.parse(url)!!)
        assertThat(QrTlvMatcher.matches(advertised, senderKeys))
            .isEqualTo(QrTlvMatcher.QrMatchResult.VisibleMatch)
        assertThat(QrReceiveSession.keyData()).isInstanceOf(QrScannedKey.Symmetric::class.java)
    }

    @Test
    fun `text that is not a Quick Share QR code is ignored`() {
        assertThat(QrReceiveSession.start("https://example.com/qrcode#key=abc")).isFalse()
        assertThat(QrReceiveSession.isActive).isFalse()
    }

    @Test
    fun `clearing the session removes the QR record and keeps the rest`() {
        QrReceiveSession.start(QrUrl.build(QrKeyData.generate().qrKeyData))
        val withQr = QrReceiveSession.applyTo(endpoint(listOf(vendorRecord)))

        QrReceiveSession.clear()

        assertThat(QrReceiveSession.applyTo(withQr).tlvRecords).containsExactly(vendorRecord)
    }

    @Test
    fun `an endpoint without a session is returned unchanged`() {
        val info = endpoint(listOf(vendorRecord))

        assertThat(QrReceiveSession.applyTo(info)).isSameInstanceAs(info)
    }

    @Test
    fun `a new token replaces the previous QR record`() {
        val first = ByteArray(QrKeyDerivation.DERIVED_KEY_LEN) { 1 }
        val second = ByteArray(QrKeyDerivation.DERIVED_KEY_LEN) { 2 }

        val updated = QrReceiveSession.withQrToken(QrReceiveSession.withQrToken(endpoint(), first), second)

        assertThat(updated.tlvRecords).containsExactly(TlvRecord(EndpointInfo.TLV_TYPE_QR_CODE, second))
    }

    @Test
    fun `every scan gets a fresh endpoint id that clearing removes`() {
        assertThat(QrReceiveSession.endpointIdOverride()).isNull()

        QrReceiveSession.start(QrUrl.build(QrKeyData.generate().qrKeyData))
        val first = QrReceiveSession.endpointIdOverride()
        QrReceiveSession.start(QrUrl.build(QrKeyData.generate().qrKeyData))
        val second = QrReceiveSession.endpointIdOverride()

        assertThat(first).hasLength(BleServiceData.ENDPOINT_ID_LEN)
        assertThat(second).isNotEqualTo(first)

        QrReceiveSession.clear()

        assertThat(QrReceiveSession.endpointIdOverride()).isNull()
        assertThat(QrReceiveSession.keyData()).isNull()
    }

    @Test
    fun `BLE is held only when asked and until cleared`() {
        val url = QrUrl.build(QrKeyData.generate().qrKeyData)

        QrReceiveSession.start(url)
        assertThat(QrReceiveSession.bleHeld.value).isFalse()

        QrReceiveSession.start(url, holdBle = true)
        assertThat(QrReceiveSession.bleHeld.value).isTrue()
        QrReceiveSession.clear()
        assertThat(QrReceiveSession.bleHeld.value).isFalse()
    }

    @Test
    fun `BLE is released after the hold when no sender connects`() =
        runTest {
            QrReceiveSession.start(QrUrl.build(QrKeyData.generate().qrKeyData), holdBle = true)
            launch { QrReceiveSession.releaseBleAfterLanAttempt(MutableSharedFlow(), HOLD_MILLIS) }

            advanceTimeBy(HOLD_MILLIS - 1)
            assertThat(QrReceiveSession.bleHeld.value).isTrue()
            advanceTimeBy(2)
            assertThat(QrReceiveSession.bleHeld.value).isFalse()
            assertThat(QrReceiveSession.isActive).isTrue()
        }

    @Test
    fun `BLE stays held while the sender is connected`() =
        runTest {
            QrReceiveSession.start(QrUrl.build(QrKeyData.generate().qrKeyData), holdBle = true)
            val state = MutableStateFlow<InboundConnectionState>(InboundConnectionState.Handshaking)
            launch { QrReceiveSession.releaseBleAfterLanAttempt(flowOf(state), HOLD_MILLIS) }

            advanceTimeBy(HOLD_MILLIS * 5)
            assertThat(QrReceiveSession.bleHeld.value).isTrue()

            state.value = InboundConnectionState.Rejected
            runCurrent()
            assertThat(QrReceiveSession.bleHeld.value).isFalse()
        }

    @Test
    fun `a connection that ends at once does not cut the hold short`() =
        runTest {
            QrReceiveSession.start(QrUrl.build(QrKeyData.generate().qrKeyData), holdBle = true)
            val probe = MutableStateFlow<InboundConnectionState>(InboundConnectionState.Rejected)
            launch { QrReceiveSession.releaseBleAfterLanAttempt(flowOf(probe), HOLD_MILLIS) }

            advanceTimeBy(HOLD_MILLIS - 1)
            assertThat(QrReceiveSession.bleHeld.value).isTrue()
            advanceTimeBy(2)
            assertThat(QrReceiveSession.bleHeld.value).isFalse()
        }

    private companion object {
        const val HOLD_MILLIS = 3_000L
    }
}
