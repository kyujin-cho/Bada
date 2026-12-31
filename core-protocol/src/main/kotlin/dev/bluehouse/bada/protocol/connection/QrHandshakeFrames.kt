/*
 * Copyright 2026 Bada contributors.
 *
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package dev.bluehouse.bada.protocol.connection

import com.google.protobuf.ByteString
import dev.bluehouse.bada.protocol.sharing.PairedKeyEncryptionFrame
import dev.bluehouse.bada.protocol.sharing.SharingFrame
import dev.bluehouse.bada.protocol.sharing.SharingFrameType
import dev.bluehouse.bada.protocol.sharing.SharingFrameVersion
import dev.bluehouse.bada.protocol.sharing.SharingV1Frame

/**
 * Returns [frame] with `qr_code_handshake_data` set to [qrBytes] when it is
 * a `PAIRED_KEY_ENCRYPTION` frame, and [frame] unchanged otherwise. The
 * original `secret_id_hash` and `signed_data` fill bytes are kept, so the
 * frame is otherwise identical to a non-QR PKE.
 *
 * Both roles use it: the sender attaches its ECDSA signature
 * ([dev.bluehouse.bada.protocol.qr.QrHandshakeSigner]) and the receiver its
 * HMAC tag ([dev.bluehouse.bada.protocol.qr.QrReceiverHandshake]). The
 * sharing FSMs stay unaware of QR codes.
 */
internal fun withQrHandshakeData(
    frame: SharingFrame,
    qrBytes: ByteArray,
): SharingFrame {
    if (frame.v1.type != SharingFrameType.PAIRED_KEY_ENCRYPTION) return frame
    val originalPke = frame.v1.pairedKeyEncryption
    val newPke =
        PairedKeyEncryptionFrame
            .newBuilder()
            .setSecretIdHash(originalPke.secretIdHash)
            .setSignedData(originalPke.signedData)
            .setQrCodeHandshakeData(ByteString.copyFrom(qrBytes))
            .build()
    return SharingFrame
        .newBuilder()
        .setVersion(SharingFrameVersion.V1)
        .setV1(
            SharingV1Frame
                .newBuilder()
                .setType(SharingFrameType.PAIRED_KEY_ENCRYPTION)
                .setPairedKeyEncryption(newPke)
                .build(),
        ).build()
}
