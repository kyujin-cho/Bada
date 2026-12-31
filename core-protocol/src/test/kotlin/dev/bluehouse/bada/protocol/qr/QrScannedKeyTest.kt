/*
 * Copyright 2026 Bada contributors.
 *
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package dev.bluehouse.bada.protocol.qr

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class QrScannedKeyTest {
    @Test
    fun `a Google code parses to its public key`() {
        val keyData = QrKeyData.generate().qrKeyData

        val parsed = QrScannedKey.parse(QrUrl.build(keyData))

        assertThat(parsed).isEqualTo(QrScannedKey.PublicKey(keyData))
        assertThat(parsed!!.keyMaterial()).isEqualTo(keyData.encode())
    }

    @Test
    fun `a Samsung code parses to the link id zero-padded to 32 bytes`() {
        val parsed = QrScannedKey.parse("https://qr.quickshare.samsungcloud.com/jkxea1MxWyv4")

        assertThat(parsed).isInstanceOf(QrScannedKey.Symmetric::class.java)
        val expected = "jkxea1MxWyv4".toByteArray(Charsets.US_ASCII).copyOf(QrScannedKey.PADDED_LEN)
        assertThat(parsed!!.keyMaterial()).isEqualTo(expected)
    }

    @Test
    fun `a symmetric secret of 32 bytes or more is used unpadded`() {
        val secret = ByteArray(40) { (it + 1).toByte() }

        assertThat(QrScannedKey.Symmetric(secret).keyMaterial()).isEqualTo(secret)
    }

    @Test
    fun `a symmetric secret shorter than 12 bytes is refused`() {
        assertThrows<IllegalArgumentException> { QrScannedKey.Symmetric(ByteArray(11)) }
    }

    @Test
    fun `text that is neither kind of code parses to null`() {
        val rejected =
            listOf(
                "",
                "hello",
                "https://example.com/jkxea1MxWyv4",
                // The cloud download page of the same share is not a QR code.
                "https://quickshare.samsungcloud.com/jkxea1MxWyv4",
                "http://qr.quickshare.samsungcloud.com/jkxea1MxWyv4",
                "https://qr.quickshare.samsungcloud.com/",
                "https://qr.quickshare.samsungcloud.com/short",
                "https://qr.quickshare.samsungcloud.com/jkxea1MxWyv4/extra",
                "https://qr.quickshare.samsungcloud.com/jkxea1MxWyv4?x=1",
                "https://qr.quickshare.samsungcloud.com.evil.example/jkxea1MxWyv4",
            )

        for (text in rejected) {
            assertThat(QrScannedKey.parse(text)).isNull()
        }
    }

    @Test
    fun `both kinds derive distinct advertising tokens from their key material`() {
        val samsung = QrScannedKey.parse("https://qr.quickshare.samsungcloud.com/jkxea1MxWyv4")!!
        val other = QrScannedKey.parse("https://qr.quickshare.samsungcloud.com/jkxea1MxWyv5")!!

        val keys = QrKeyDerivation.deriveKeys(samsung)

        assertThat(keys.advertisingToken).hasLength(QrKeyDerivation.DERIVED_KEY_LEN)
        assertThat(keys.advertisingToken).isNotEqualTo(QrKeyDerivation.deriveKeys(other).advertisingToken)
    }

    @Test
    fun `the symmetric key never prints its secret`() {
        val key = QrScannedKey.parse("https://qr.quickshare.samsungcloud.com/jkxea1MxWyv4")!!

        assertThat(key.toString()).doesNotContain("jkxea1MxWyv4")
    }
}
