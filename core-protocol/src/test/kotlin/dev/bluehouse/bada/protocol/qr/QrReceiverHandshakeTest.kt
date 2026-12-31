/*
 * Copyright 2026 Bada contributors.
 *
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package dev.bluehouse.bada.protocol.qr

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class QrReceiverHandshakeTest {
    private fun hex(s: String): ByteArray =
        ByteArray(s.length / 2) { s.substring(it * 2, it * 2 + 2).toInt(16).toByte() }

    /**
     * Vector captured on 2026-12-27: Bada showed this QR code, a Pixel 6
     * (GMS 26.49) scanned it and received a file; the Pixel's
     * PairedKeyEncryption carried the expected tag for this UKEY2 authString.
     */
    @Test
    fun `matches the value stock Quick Share sends as receiver`() {
        val keyData =
            QrUrl.parse(
                "https://quickshare.google/qrcode#key=AAACIZjD5jAcTDpdVGTUSLx0pdB7V5fAOQJtXygriK5EF5E",
            )!!
        val authString = hex("38955e67a06b3527f203721d0abe30d0bfab3c28aee08052de89de429887e1a6")

        val data = QrReceiverHandshake.compute(keyData, authString)

        assertThat(data).isEqualTo(hex("044ea0950c682ff7cb21da466f1ead4b"))
    }

    @Test
    fun `depends on the authString`() {
        val keyData = QrKeyData(versionByte = 0x02, xCoordinate = ByteArray(QrKeyData.X_COORDINATE_LEN) { 7 })

        val a = QrReceiverHandshake.compute(keyData, ByteArray(32) { 1 })
        val b = QrReceiverHandshake.compute(keyData, ByteArray(32) { 2 })

        assertThat(a).hasLength(QrReceiverHandshake.TAG_LEN)
        assertThat(a).isNotEqualTo(b)
    }

    /**
     * Vector captured on 2026-12-31: a Galaxy Z Fold7 (Samsung Quick Share
     * on GMS 26.49.34) showed this QR code and Bada received a text from
     * it. The Galaxy's PairedKeyEncryption carried `senderData` for this
     * UKEY2 authString, and the Galaxy accepted `receiverData` from Bada.
     */
    @Test
    fun `matches the values exchanged with a Samsung Quick Share sender`() {
        val key = QrScannedKey.parse(SAMSUNG_QR) as QrScannedKey.Symmetric
        val authString = hex("48800a2d7cb15432efd4f3cb3088a648b5ce3d197cf5f3eadfba2aff7885741f")
        val senderData = hex("5542a7a40c5d937f7a114b5436e2b25c")

        assertThat(QrReceiverHandshake.verifySymmetricSender(key, authString, senderData)).isTrue()
        assertThat(QrReceiverHandshake.compute(key, authString)).isEqualTo(hex("57ec2bb98ecc8bee98fa9f47a6d650d6"))
    }

    @Test
    fun `a symmetric sender must hold the scanned key and use this authString`() {
        val key = QrScannedKey.parse(SAMSUNG_QR) as QrScannedKey.Symmetric
        val other = QrScannedKey.parse("https://qr.quickshare.samsungcloud.com/jkxea1MxWyv5") as QrScannedKey.Symmetric
        val authString = hex("48800a2d7cb15432efd4f3cb3088a648b5ce3d197cf5f3eadfba2aff7885741f")
        val senderData = hex("5542a7a40c5d937f7a114b5436e2b25c")

        assertThat(QrReceiverHandshake.verifySymmetricSender(other, authString, senderData)).isFalse()
        assertThat(QrReceiverHandshake.verifySymmetricSender(key, ByteArray(32), senderData)).isFalse()
        assertThat(QrReceiverHandshake.verifySymmetricSender(key, authString, ByteArray(0))).isFalse()
        // The receiver's own tag is not a valid sender proof: the roles are bound into the MAC.
        val receiverData = QrReceiverHandshake.compute(key, authString)
        assertThat(QrReceiverHandshake.verifySymmetricSender(key, authString, receiverData)).isFalse()
    }

    private companion object {
        const val SAMSUNG_QR = "https://qr.quickshare.samsungcloud.com/jkxea1MxWyv4"
    }
}
