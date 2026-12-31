/*
 * Copyright 2026 Bada contributors.
 *
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package dev.bluehouse.bada.receive

import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import dev.bluehouse.bada.protocol.qr.QrKeyData
import dev.bluehouse.bada.protocol.qr.QrUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class QrFrameDecoderTest {
    private val url = QrUrl.build(QrKeyData.generate().qrKeyData)

    /** Renders [text] as a QR code into a [width] x [height] luma frame with row padding. */
    private fun frame(
        text: String,
        width: Int = 640,
        height: Int = 480,
        rowStride: Int = 704,
        inverted: Boolean = false,
        trimLastRow: Boolean = false,
    ): ByteArray {
        val size = 300
        val matrix = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, size, size, mapOf(EncodeHintType.MARGIN to 2))
        val dark: Byte = if (inverted) 0xE0.toByte() else 0x10
        val light: Byte = if (inverted) 0x10 else 0xE0.toByte()
        val luma = ByteArray(rowStride * height) { light }
        val left = (width - size) / 2
        val top = (height - size) / 2
        for (y in 0 until size) {
            for (x in 0 until size) {
                if (matrix[x, y]) luma[(top + y) * rowStride + left + x] = dark
            }
        }
        return if (trimLastRow) luma.copyOf(rowStride * (height - 1) + width) else luma
    }

    @Test
    fun `finds a Quick Share code in a padded camera frame`() {
        assertEquals(url, QrFrameDecoder().decode(frame(url), 704, 640, 480))
    }

    @Test
    fun `accepts a plane whose last row stops at the frame width`() {
        assertEquals(url, QrFrameDecoder().decode(frame(url, trimLastRow = true), 704, 640, 480))
    }

    @Test
    fun `finds a light-on-dark code`() {
        assertEquals(url, QrFrameDecoder().decode(frame(url, inverted = true), 704, 640, 480))
    }

    @Test
    fun `returns null for a frame without a code`() {
        assertNull(QrFrameDecoder().decode(ByteArray(704 * 480) { 0x40 }, 704, 640, 480))
    }
}
