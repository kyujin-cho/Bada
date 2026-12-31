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
}
