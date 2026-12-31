/*
 * Copyright 2026 Bada contributors.
 *
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package dev.bluehouse.bada.service.receiver

import dev.bluehouse.bada.protocol.connection.InboundConnectionState

/**
 * Decides when [ReceiverForegroundService] goes away in
 * [ReceiveMode.WHILE_OPEN] (#348).
 *
 * The receiver stops once no Bada screen has been visible for
 * [GRACE_MILLIS], but never under a transfer: an inbound connection that
 * has not reached a terminal state (which includes one waiting for the
 * user's consent) keeps it up, and so does an open NFC tap-to-receive
 * window, because the tap started the receiver on purpose with no screen
 * showing. The grace period covers the gap between two Bada screens (one
 * closing as the next opens, the Quick Settings tile's receive sheet still
 * on its way up) so the receiver does not flap. It is kept short on
 * purpose: ROMs that freeze a process shortly after it leaves the screen
 * (vivo OriginOS) stop in-process timers with it, and a longer countdown
 * then ends only when the service's backup alarm thaws the process, tens
 * of seconds late. Coming back to Bada starts the receiver again.
 *
 * Pure so the rule is unit-tested without Android; the service owns the
 * timer and feeds it the current facts.
 */
internal object WhileOpenStopPolicy {
    /** How long every Bada screen must be gone before the receiver stops. */
    const val GRACE_MILLIS: Long = 5_000L

    /**
     * Whether a stop countdown should be running: the mode asks for it and
     * no Bada screen is visible. Transfers and the NFC window do not cancel
     * the countdown; [shouldStop] holds the stop back when it ends.
     */
    fun shouldCountDown(
        mode: ReceiveMode,
        isForeground: Boolean,
    ): Boolean = mode == ReceiveMode.WHILE_OPEN && !isForeground

    /** Whether the receiver stops now that the countdown has run out. */
    fun shouldStop(
        mode: ReceiveMode,
        isForeground: Boolean,
        liveConnections: Int,
        nfcWakeWindowOpen: Boolean,
    ): Boolean = shouldCountDown(mode, isForeground) && liveConnections <= 0 && !nfcWakeWindowOpen

    /**
     * Whether a start request is refused. Only a `START_STICKY` restart
     * (null intent) with no screen visible is: the system bringing the
     * service back after a process death would otherwise run the receiver
     * in the background. Explicit starts (launcher, tile, NFC tap) are
     * always honoured; the countdown takes care of them afterwards.
     */
    fun refusesStart(
        mode: ReceiveMode,
        isForeground: Boolean,
        isSystemRestart: Boolean,
    ): Boolean = isSystemRestart && shouldCountDown(mode, isForeground)
}

/** Completed, rejected, cancelled or failed: the connection needs the receiver no longer. */
internal fun InboundConnectionState.endsConnection(): Boolean =
    when (this) {
        is InboundConnectionState.Completed,
        is InboundConnectionState.Cancelled,
        is InboundConnectionState.Failed,
        InboundConnectionState.Rejected,
        -> true
        else -> false
    }
