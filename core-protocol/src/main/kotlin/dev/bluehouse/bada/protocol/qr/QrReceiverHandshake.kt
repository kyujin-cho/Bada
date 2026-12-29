/*
 * Copyright 2026 Bada contributors.
 *
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package dev.bluehouse.bada.protocol.qr

import dev.bluehouse.bada.protocol.crypto.Hkdf
import java.nio.charset.StandardCharsets
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * Builds the `qr_code_handshake_data` value the receiving device (the one
 * that scanned the sender's QR code) must place in its
 * `PairedKeyEncryptionFrame`.
 *
 * A stock GMS sender showing a QR code requires this field from the
 * receiver it auto-connected to and fails the connection with
 * `AUTH_FAILURE` when it is missing ("QR Code verification failed:
 * hasQrCodeAuthenticator=true, hasQrCodeHandshakeData=false").
 *
 * GMS (26.49) builds it with Tink: a PRF-based key derivation over an
 * HKDF-SHA256 PRF keyed with the QR key bytes yields a 16-byte HMAC-SHA256
 * key, with "authKey" as the HKDF info; the value is that HMAC over the UKEY2 `authString`,
 * truncated to a 16-byte tag. Written out:
 *
 * ```
 * macKey = HKDF-SHA256(ikm=keyData, salt="", info="authKey", L=16)
 * data   = HMAC-SHA256(macKey, authString)[0, 16)
 * ```
 *
 * Pinned by a vector captured from a Pixel 6 (GMS 26.49) acting as the
 * receiver; see `QrReceiverHandshakeTest`.
 */
public object QrReceiverHandshake {
    /** Length of the MAC key and of the emitted tag, in bytes. */
    public const val TAG_LEN: Int = 16

    private const val MAC_ALGORITHM: String = "HmacSHA256"

    private val AUTH_KEY_INFO: ByteArray = "authKey".toByteArray(StandardCharsets.US_ASCII)

    /** Returns the 16-byte receiver handshake data for [ukey2AuthKey]. */
    public fun compute(
        keyData: QrKeyData,
        ukey2AuthKey: ByteArray,
    ): ByteArray {
        val macKey =
            Hkdf.derive(
                ikm = keyData.encode(),
                salt = ByteArray(0),
                info = AUTH_KEY_INFO,
                length = TAG_LEN,
            )
        val mac = Mac.getInstance(MAC_ALGORITHM)
        mac.init(SecretKeySpec(macKey, MAC_ALGORITHM))
        return mac.doFinal(ukey2AuthKey).copyOf(TAG_LEN)
    }
}
