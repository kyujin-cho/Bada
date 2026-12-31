/*
 * Copyright 2026 Bada contributors.
 *
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package dev.bluehouse.bada.receive

import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.LuminanceSource
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.ReaderException
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader

/**
 * Finds a QR code in one camera frame's luminance plane (the Y plane of a
 * YUV_420_888 image, which CameraX's ImageAnalysis delivers by default).
 * Pure JVM, so it is unit-tested by rendering codes with ZXing's encoder.
 *
 * QR codes are rotation-invariant, so the frame is decoded as delivered.
 * A light-on-dark code is retried inverted. Not thread-safe: use one
 * instance per analysis thread.
 */
internal class QrFrameDecoder {
    private val reader = QRCodeReader()
    private val hints = mapOf(DecodeHintType.TRY_HARDER to true)

    /**
     * Text of the QR code in the [width] x [height] frame whose rows start
     * every [rowStride] bytes of [luma], or null when there is none.
     */
    fun decode(
        luma: ByteArray,
        rowStride: Int,
        width: Int,
        height: Int,
    ): String? {
        // The last row of a camera plane may stop at `width` rather than
        // `rowStride`; ZXing wants a full rowStride x height buffer.
        val data = if (luma.size >= rowStride * height) luma else luma.copyOf(rowStride * height)
        val source = PlanarYUVLuminanceSource(data, rowStride, height, 0, 0, width, height, false)
        return decode(source) ?: decode(source.invert())
    }

    private fun decode(source: LuminanceSource): String? =
        try {
            reader.decode(BinaryBitmap(HybridBinarizer(source)), hints).text
        } catch (_: ReaderException) {
            null
        } finally {
            reader.reset()
        }
}
