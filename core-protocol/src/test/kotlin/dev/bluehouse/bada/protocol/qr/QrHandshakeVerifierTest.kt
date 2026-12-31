/*
 * Copyright 2026 Bada contributors.
 *
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package dev.bluehouse.bada.protocol.qr

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class QrHandshakeVerifierTest {
    private val authString = ByteArray(32) { it.toByte() }

    @Test
    fun `accepts signatures from the QR key pair for both Y parities`() {
        val parities = mutableSetOf<Int>()
        repeat(24) {
            val generated = QrKeyData.generate()
            parities += generated.qrKeyData.versionByte
            val signature = QrHandshakeSigner.sign(generated.keyPair.private, authString)

            assertThat(QrHandshakeVerifier.verify(generated.qrKeyData, authString, signature)).isTrue()
        }
        // 24 random keys all sharing one parity has probability 2^-23.
        assertThat(parities).containsExactly(0x02, 0x03)
    }

    @Test
    fun `rejects a signature over a different authString`() {
        val generated = QrKeyData.generate()
        val signature = QrHandshakeSigner.sign(generated.keyPair.private, authString)

        assertThat(QrHandshakeVerifier.verify(generated.qrKeyData, ByteArray(32), signature)).isFalse()
    }

    @Test
    fun `rejects a signature from another key`() {
        val shown = QrKeyData.generate()
        val other = QrKeyData.generate()
        val signature = QrHandshakeSigner.sign(other.keyPair.private, authString)

        assertThat(QrHandshakeVerifier.verify(shown.qrKeyData, authString, signature)).isFalse()
    }

    @Test
    fun `rejects malformed data without throwing`() {
        val generated = QrKeyData.generate()

        assertThat(QrHandshakeVerifier.verify(generated.qrKeyData, authString, ByteArray(0))).isFalse()
        assertThat(QrHandshakeVerifier.verify(generated.qrKeyData, authString, ByteArray(64))).isFalse()
        val badPrefix = generated.qrKeyData.copy(versionByte = 0x04)
        val signature = QrHandshakeSigner.sign(generated.keyPair.private, authString)
        assertThat(QrHandshakeVerifier.verify(badPrefix, authString, signature)).isFalse()
    }
}
