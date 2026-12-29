/*
 * Copyright 2026 Bada contributors.
 *
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package dev.bluehouse.bada.service.receiver

import com.google.common.truth.Truth.assertThat
import dev.bluehouse.bada.protocol.endpoint.BleServiceData
import dev.bluehouse.bada.protocol.qr.QrKeyData
import dev.bluehouse.bada.protocol.qr.QrUrl
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

class BleEndpointIdHolderTest {
    @BeforeEach
    fun setUp() {
        BleEndpointIdHolder.clear()
    }

    @AfterEach
    fun tearDown() {
        QrReceiveSession.clear()
        BleEndpointIdHolder.clear()
    }

    @Test
    fun `rotate replaces the cached endpoint id used by future lookups`() {
        val cached = "!!!!".toByteArray(Charsets.US_ASCII)
        BleEndpointIdHolder.restore(cached)

        assertThat(BleEndpointIdHolder.bytesFor()).isEqualTo(cached)

        val rotated = BleEndpointIdHolder.rotate()

        assertThat(rotated.size).isEqualTo(BleServiceData.ENDPOINT_ID_LEN)
        assertThat(rotated).isNotEqualTo(cached)
        assertThat(BleEndpointIdHolder.bytesFor()).isEqualTo(rotated)
        assertThat(rotated.all { byte -> byte.toInt().toChar().isLetterOrDigit() }).isTrue()
    }

    @Test
    fun `a QR receive session advertises its own id and restores the regular one when it ends`() {
        val regular = "!!!!".toByteArray(Charsets.US_ASCII)
        BleEndpointIdHolder.restore(regular)

        QrReceiveSession.start(QrUrl.build(QrKeyData.generate().qrKeyData))
        val sessionId = BleEndpointIdHolder.bytesFor()

        assertThat(sessionId).isEqualTo(QrReceiveSession.endpointIdOverride())
        assertThat(sessionId).isNotEqualTo(regular)
        assertThat(BleEndpointIdHolder.snapshot()).isEqualTo(regular)

        QrReceiveSession.clear()

        assertThat(BleEndpointIdHolder.bytesFor()).isEqualTo(regular)
    }
}
