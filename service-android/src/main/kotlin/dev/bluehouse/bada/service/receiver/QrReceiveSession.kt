/*
 * Copyright 2026 Bada contributors.
 *
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package dev.bluehouse.bada.service.receiver

import dev.bluehouse.bada.protocol.connection.InboundConnectionState
import dev.bluehouse.bada.protocol.connection.OutboundConnection
import dev.bluehouse.bada.protocol.connection.isTerminal
import dev.bluehouse.bada.protocol.endpoint.EndpointInfo
import dev.bluehouse.bada.protocol.endpoint.TlvRecord
import dev.bluehouse.bada.protocol.qr.QrKeyDerivation
import dev.bluehouse.bada.protocol.qr.QrScannedKey
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Receiver side of the Quick Share QR-code path: this device scanned the
 * QR code a sender is showing: a Google code
 * (`https://quickshare.google/qrcode#key=...`) or a Samsung Quick Share
 * code (`https://qr.quickshare.samsungcloud.com/<id>`), see [QrScannedKey].
 *
 * Per NearDrop's PROTOCOL.md, the scanning device derives the 16-byte
 * advertising token from the code's key (HKDF, [QrKeyDerivation]) and adds
 * it to its EndpointInfo as a type-1 TLV record while it advertises over
 * mDNS. The sender showing the code checks every discovered EndpointInfo
 * for that token ([dev.bluehouse.bada.protocol.qr.QrTlvMatcher] is the same
 * check on Bada's own sender side) and connects to the match on its own.
 * Bada advertises in visible mode, so the TLV value is the raw token.
 *
 * This object holds the token of the active scan. [ReceiverForegroundService]
 * sets it on [ReceiverForegroundService.ACTION_QR_RECEIVE], folds it into the
 * advertised identity with [applyTo], and turns [QrSessionActiveHolder] on so
 * [MdnsAdvertisementGate] publishes without waiting for a BLE pulse. Both are
 * cleared when the transfer is accepted, the session window expires or the
 * user cancels.
 */
public object QrReceiveSession {
    @Volatile
    private var advertisingToken: ByteArray? = null

    /**
     * Key of the scanned QR code. Inbound connections use it to add the QR
     * handshake tag to their PairedKeyEncryption, which the sender showing
     * the code requires before it sends anything.
     */
    @Volatile
    private var scannedKey: QrScannedKey? = null

    /**
     * Endpoint id advertised while the session is active. Fresh for every
     * scan: a sender that already listed this device under its regular id
     * does not re-read the updated EndpointInfo, so it would never see the
     * QR record. A new id (and so a new mDNS instance name) makes it a new
     * device to the sender.
     */
    @Volatile
    private var sessionEndpointId: ByteArray? = null

    private val mutableBleHeld = MutableStateFlow(false)

    /**
     * True while BLE advertising waits for mDNS to go first. The fresh id
     * makes this device new to the sender, which connects to the first
     * sighting: when that is BLE and both devices share a network, the
     * session goes through a Bluetooth bootstrap whose Wi-Fi Direct upgrade
     * can stall for 30 s instead of using the LAN.
     */
    internal val bleHeld: StateFlow<Boolean> = mutableBleHeld.asStateFlow()

    /** True while a scanned QR code's token is being advertised. */
    public val isActive: Boolean
        get() = advertisingToken != null

    /**
     * Derives and stores the advertising token of the QR code [url].
     * Returns false, leaving any current session untouched, when [url] is
     * not a Quick Share QR-code URL. [holdBle] turns [bleHeld] on until
     * [releaseBleAfterLanAttempt] ends or [clear].
     */
    internal fun start(
        url: String,
        holdBle: Boolean = false,
    ): Boolean {
        val keyData = QrScannedKey.parse(url.trim()) ?: return false
        scannedKey = keyData
        sessionEndpointId = OutboundConnection.generateEndpointId().toByteArray(Charsets.US_ASCII)
        advertisingToken = QrKeyDerivation.deriveKeys(keyData).advertisingToken
        mutableBleHeld.value = holdBle
        return true
    }

    /**
     * Lets BLE advertising start (see [bleHeld]) after [holdMillis], or,
     * when one of [connectionStates] arrives within that time, once that
     * connection has also ended. Starting BLE while the sender is already
     * connected would show it a second match, and it would connect again.
     */
    internal suspend fun releaseBleAfterLanAttempt(
        connectionStates: Flow<StateFlow<InboundConnectionState>>,
        holdMillis: Long,
    ) {
        coroutineScope {
            launch { delay(holdMillis) }
            withTimeoutOrNull(holdMillis) { connectionStates.firstOrNull() }?.first { it.isTerminal() }
        }
        mutableBleHeld.value = false
    }

    /** Ends the session: [applyTo] stops adding the QR record. */
    internal fun clear() {
        advertisingToken = null
        scannedKey = null
        sessionEndpointId = null
        mutableBleHeld.value = false
    }

    /**
     * Endpoint id to advertise during the active session, or null when no
     * session is active. [BleEndpointIdHolder.bytesFor] returns it in place
     * of the regular id, so BLE, the GATT bootstrap and mDNS stay on one id.
     */
    internal fun endpointIdOverride(): ByteArray? = sessionEndpointId?.copyOf()

    /** Key of the active session's QR code, or null when no session is active. */
    internal fun keyData(): QrScannedKey? = scannedKey

    /** [info] with the active session's QR record, or without any QR record. */
    internal fun applyTo(info: EndpointInfo): EndpointInfo = withQrToken(info, advertisingToken)

    /**
     * [info] with every QR-code TLV record (type 1) replaced by one carrying
     * [token], or with none when [token] is null. Other records are kept in
     * order. Returns [info] itself when nothing changes, so the service's
     * "identity changed" check does not republish for nothing.
     */
    internal fun withQrToken(
        info: EndpointInfo,
        token: ByteArray?,
    ): EndpointInfo {
        val kept = info.tlvRecords.filter { it.type != EndpointInfo.TLV_TYPE_QR_CODE }
        val records = if (token == null) kept else kept + TlvRecord(EndpointInfo.TLV_TYPE_QR_CODE, token.copyOf())
        return if (records == info.tlvRecords) info else info.copy(tlvRecords = records)
    }
}
