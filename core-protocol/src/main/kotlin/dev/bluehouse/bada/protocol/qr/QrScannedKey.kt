/*
 * Copyright 2026 Bada contributors.
 *
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package dev.bluehouse.bada.protocol.qr

import java.nio.charset.StandardCharsets

/**
 * The key a receiver takes from a scanned Quick Share QR code.
 *
 * Two kinds of sender exist. A stock Google sender (Pixel) shows a P-256
 * public key ([PublicKey]) and proves itself with an ECDSA signature. A
 * Samsung Quick Share sender (Galaxy) shows a link whose id is a shared
 * secret ([Symmetric]); GMS calls this a `SYMMETRIC_KEY` QR session and
 * both sides prove themselves with a MAC.
 *
 * Both kinds feed the same HKDF derivations through [keyMaterial]. See
 * [QrKeyDerivation] and [QrReceiverHandshake].
 */
public sealed class QrScannedKey {
    /** HKDF input keying material; freshly allocated on every call. */
    public abstract fun keyMaterial(): ByteArray

    /** A Google QR code: the sender's P-256 public key. */
    public class PublicKey(
        public val keyData: QrKeyData,
    ) : QrScannedKey() {
        override fun keyMaterial(): ByteArray = keyData.encode()

        override fun equals(other: Any?): Boolean = other is PublicKey && keyData == other.keyData

        override fun hashCode(): Int = keyData.hashCode()
    }

    /**
     * A Samsung QR code: [secret] is the link id, at least
     * [MIN_SECRET_LEN] bytes. GMS (26.49) zero-pads a secret shorter than
     * [PADDED_LEN] bytes before using it as key material and uses a longer
     * one as it is.
     */
    public class Symmetric(
        secret: ByteArray,
    ) : QrScannedKey() {
        private val secret: ByteArray = secret.copyOf()

        init {
            require(secret.size >= MIN_SECRET_LEN) {
                "symmetric QR secret must be at least $MIN_SECRET_LEN bytes, got ${secret.size}"
            }
        }

        override fun keyMaterial(): ByteArray =
            if (secret.size >=
                PADDED_LEN
            ) {
                secret.copyOf()
            } else {
                secret.copyOf(PADDED_LEN)
            }

        override fun equals(other: Any?): Boolean = other is Symmetric && secret.contentEquals(other.secret)

        override fun hashCode(): Int = secret.contentHashCode()

        /** Never prints the secret. */
        override fun toString(): String = "Symmetric(${secret.size} bytes)"
    }

    public companion object {
        /** Shortest symmetric secret GMS accepts. */
        public const val MIN_SECRET_LEN: Int = 12

        /** Length a shorter symmetric secret is zero-padded to. */
        public const val PADDED_LEN: Int = 32

        /** Host of the link a Samsung Quick Share sender puts in its QR code. */
        public const val SAMSUNG_QR_HOST: String = "qr.quickshare.samsungcloud.com"

        private const val SAMSUNG_QR_PREFIX: String = "https://$SAMSUNG_QR_HOST/"

        /**
         * Parses the text of a scanned QR code, or of a link opened with
         * Bada. Returns null when it is neither a Google
         * `https://quickshare.google/qrcode#key=...` code nor a Samsung
         * `https://qr.quickshare.samsungcloud.com/<id>` code.
         */
        public fun parse(text: String): QrScannedKey? = QrUrl.parse(text)?.let(::PublicKey) ?: parseSamsung(text)

        /**
         * Samsung Quick Share hands GMS the text after the last `/` of the
         * link as the session's symmetric key, as UTF-8 bytes. Only the
         * `qr.` host is a QR code: the same id under
         * `quickshare.samsungcloud.com` is the cloud download page a
         * sender can also send to someone far away.
         */
        @Suppress("ReturnCount")
        private fun parseSamsung(text: String): QrScannedKey? {
            if (!text.startsWith(SAMSUNG_QR_PREFIX)) return null
            val id = text.substring(SAMSUNG_QR_PREFIX.length)
            if (id.length < MIN_SECRET_LEN || !id.all { it.isLetterOrDigit() && it.code < ASCII_LIMIT }) return null
            return Symmetric(id.toByteArray(StandardCharsets.US_ASCII))
        }

        private const val ASCII_LIMIT: Int = 0x80
    }
}
