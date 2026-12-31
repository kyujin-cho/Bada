/*
 * Copyright 2026 Bada contributors.
 *
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package dev.bluehouse.bada.protocol.qr

import dev.bluehouse.bada.protocol.ukey2.Ukey2Crypto
import java.math.BigInteger
import java.security.GeneralSecurityException
import java.security.KeyFactory
import java.security.PublicKey
import java.security.Signature
import java.security.spec.ECFieldFp
import java.security.spec.ECPoint
import java.security.spec.ECPublicKeySpec

/**
 * Receiver side of [QrHandshakeSigner]: checks that the sender's
 * `qr_code_handshake_data` is a valid ECDSA P-256 signature of the UKEY2
 * `authString`, made with the private key of the QR code this device
 * scanned.
 *
 * A valid signature proves the connecting peer is the device that showed
 * the QR code, which is what lets a receiver accept the transfer without a
 * prompt, as stock Quick Share does.
 *
 * The QR payload `00 00 <prefix> <X>` carries the public key as a SEC 1
 * compressed point: `prefix` is `0x02` for even Y and `0x03` for odd Y.
 */
public object QrHandshakeVerifier {
    private const val COORD_LEN: Int = 32
    private const val SIGNATURE_LEN: Int = 2 * COORD_LEN
    private const val EVEN_Y_PREFIX: Int = 0x02
    private const val ODD_Y_PREFIX: Int = 0x03
    private const val SIGNATURE_ALGORITHM: String = "SHA256withECDSA"
    private const val DER_SEQUENCE_TAG: Int = 0x30
    private const val DER_INTEGER_TAG: Int = 0x02

    /**
     * True when [senderData], the sender's `qr_code_handshake_data`,
     * proves it showed the code [key] came from: an ECDSA signature for a
     * Google public key, a MAC for a Samsung symmetric key. Never throws
     * on bad peer data.
     */
    public fun verify(
        key: QrScannedKey,
        ukey2AuthKey: ByteArray,
        senderData: ByteArray,
    ): Boolean =
        when (key) {
            is QrScannedKey.PublicKey -> verify(key.keyData, ukey2AuthKey, senderData)
            is QrScannedKey.Symmetric -> QrReceiverHandshake.verifySymmetricSender(key, ukey2AuthKey, senderData)
        }

    /**
     * True when [signature] (IEEE P1363 `R || S`) is a valid signature of
     * [ukey2AuthKey] under the public key in [keyData]. Never throws on bad
     * peer data.
     */
    @Suppress("ReturnCount", "SwallowedException") // Bad peer data means "not verified", never an error.
    public fun verify(
        keyData: QrKeyData,
        ukey2AuthKey: ByteArray,
        signature: ByteArray,
    ): Boolean {
        if (signature.size != SIGNATURE_LEN) return false
        val publicKey = decompress(keyData) ?: return false
        return try {
            val verifier = Signature.getInstance(SIGNATURE_ALGORITHM)
            verifier.initVerify(publicKey)
            verifier.update(ukey2AuthKey)
            verifier.verify(p1363ToDer(signature))
        } catch (e: GeneralSecurityException) {
            false
        }
    }

    /** The P-256 public key of [keyData], or null when it is not a curve point. */
    @Suppress("ReturnCount", "SwallowedException") // Each invalid-point case simply yields null.
    internal fun decompress(keyData: QrKeyData): PublicKey? {
        val oddY =
            when (keyData.versionByte) {
                EVEN_Y_PREFIX -> false
                ODD_Y_PREFIX -> true
                else -> return null
            }
        val params = Ukey2Crypto.p256Parameters()
        val p = (params.curve.field as ECFieldFp).p
        val x = BigInteger(1, keyData.xCoordinate)
        if (x >= p) return null
        // y^2 = x^3 + a*x + b; P-256 has p = 3 (mod 4), so sqrt = rhs^((p+1)/4).
        val rhs =
            x
                .multiply(x)
                .multiply(x)
                .add(params.curve.a.multiply(x))
                .add(params.curve.b)
                .mod(p)
        var y = rhs.modPow(p.add(BigInteger.ONE).shiftRight(2), p)
        if (y.multiply(y).mod(p) != rhs) return null
        if (y.testBit(0) != oddY) y = p.subtract(y)
        return try {
            KeyFactory.getInstance("EC").generatePublic(ECPublicKeySpec(ECPoint(x, y), params))
        } catch (e: GeneralSecurityException) {
            null
        }
    }

    /** `R || S` to ASN.1 DER `SEQUENCE { INTEGER r, INTEGER s }`. */
    private fun p1363ToDer(signature: ByteArray): ByteArray {
        val r = derInteger(signature.copyOfRange(0, COORD_LEN))
        val s = derInteger(signature.copyOfRange(COORD_LEN, SIGNATURE_LEN))
        return byteArrayOf(DER_SEQUENCE_TAG.toByte(), (r.size + s.size).toByte()) + r + s
    }

    private fun derInteger(unsigned: ByteArray): ByteArray {
        // BigInteger.toByteArray is minimal two's complement: it strips
        // leading zeros and adds a 0x00 sign byte when the high bit is set.
        val value = BigInteger(1, unsigned).toByteArray()
        return byteArrayOf(DER_INTEGER_TAG.toByte(), value.size.toByte()) + value
    }
}
