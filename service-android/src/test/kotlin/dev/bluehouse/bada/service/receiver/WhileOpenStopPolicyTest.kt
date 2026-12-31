/*
 * Copyright 2026 Bada contributors.
 *
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package dev.bluehouse.bada.service.receiver

import com.google.common.truth.Truth.assertThat
import dev.bluehouse.bada.protocol.connection.CancelCause
import dev.bluehouse.bada.protocol.connection.InboundConnectionState
import org.junit.jupiter.api.Test

class WhileOpenStopPolicyTest {
    private fun stops(
        mode: ReceiveMode = ReceiveMode.WHILE_OPEN,
        isForeground: Boolean = false,
        liveConnections: Int = 0,
        nfcWakeWindowOpen: Boolean = false,
    ): Boolean = WhileOpenStopPolicy.shouldStop(mode, isForeground, liveConnections, nfcWakeWindowOpen)

    @Test
    fun `stops when while-open has no screen, no transfer and no NFC window`() {
        assertThat(stops()).isTrue()
    }

    @Test
    fun `a visible screen keeps the receiver`() {
        assertThat(stops(isForeground = true)).isFalse()
        assertThat(WhileOpenStopPolicy.shouldCountDown(ReceiveMode.WHILE_OPEN, isForeground = true)).isFalse()
    }

    @Test
    fun `a live inbound connection holds the stop back`() {
        assertThat(stops(liveConnections = 1)).isFalse()
        // The countdown still runs; the stop is re-evaluated when the connection ends.
        assertThat(WhileOpenStopPolicy.shouldCountDown(ReceiveMode.WHILE_OPEN, isForeground = false)).isTrue()
    }

    @Test
    fun `an open NFC wake window holds the stop back`() {
        assertThat(stops(nfcWakeWindowOpen = true)).isFalse()
    }

    @Test
    fun `only the while open mode counts down or stops`() {
        listOf(ReceiveMode.ALWAYS, ReceiveMode.ON_SCAN, ReceiveMode.OFF).forEach { mode ->
            assertThat(stops(mode = mode)).isFalse()
            assertThat(WhileOpenStopPolicy.shouldCountDown(mode, isForeground = false)).isFalse()
        }
    }

    @Test
    fun `only a system restart with no screen is refused`() {
        fun refused(
            mode: ReceiveMode,
            foreground: Boolean,
            restart: Boolean,
        ) = WhileOpenStopPolicy.refusesStart(mode, foreground, restart)
        assertThat(refused(ReceiveMode.WHILE_OPEN, foreground = false, restart = true)).isTrue()
        // Tile and NFC starts arrive before any screen is visible.
        assertThat(refused(ReceiveMode.WHILE_OPEN, foreground = false, restart = false)).isFalse()
        assertThat(refused(ReceiveMode.WHILE_OPEN, foreground = true, restart = true)).isFalse()
        assertThat(refused(ReceiveMode.ALWAYS, foreground = false, restart = true)).isFalse()
    }

    @Test
    fun `only terminal states end a connection`() {
        assertThat(InboundConnectionState.Rejected.endsConnection()).isTrue()
        assertThat(InboundConnectionState.Cancelled(CancelCause.LOCAL).endsConnection()).isTrue()
        assertThat(InboundConnectionState.Handshaking.endsConnection()).isFalse()
    }
}
