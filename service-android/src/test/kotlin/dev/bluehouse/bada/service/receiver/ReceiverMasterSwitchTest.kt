/*
 * Copyright 2026 Bada contributors.
 *
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package dev.bluehouse.bada.service.receiver

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class ReceiverMasterSwitchTest {
    @Test
    fun `defaults to on so existing installs keep receiving`() {
        assertThat(ReceiverMasterSwitch(FakeSharedPreferences()).isEnabled()).isTrue()
    }

    @Test
    fun `off persists and reads back`() {
        val prefs = FakeSharedPreferences()
        ReceiverMasterSwitch(prefs).setEnabled(false)
        assertThat(ReceiverMasterSwitch(prefs).isEnabled()).isFalse()
        ReceiverMasterSwitch(prefs).setEnabled(true)
        assertThat(ReceiverMasterSwitch(prefs).isEnabled()).isTrue()
    }

    @Test
    fun `defaults to the on scan mode`() {
        assertThat(ReceiverMasterSwitch(FakeSharedPreferences()).mode()).isEqualTo(ReceiveMode.ON_SCAN)
    }

    @Test
    fun `a switch that was turned off before modes existed reads as off`() {
        val prefs = FakeSharedPreferences()
        ReceiverMasterSwitch(prefs).setEnabled(false)
        assertThat(ReceiverMasterSwitch(prefs).mode()).isEqualTo(ReceiveMode.OFF)
    }

    @Test
    fun `every mode round trips and only off disables`() {
        val prefs = FakeSharedPreferences()
        ReceiveMode.entries.forEach { mode ->
            ReceiverMasterSwitch(prefs).setMode(mode)
            assertThat(ReceiverMasterSwitch(prefs).mode()).isEqualTo(mode)
            assertThat(ReceiverMasterSwitch(prefs).isEnabled()).isEqualTo(mode != ReceiveMode.OFF)
        }
    }

    @Test
    fun `turning back on returns to the mode picked before off`() {
        val prefs = FakeSharedPreferences()
        val master = ReceiverMasterSwitch(prefs)
        master.setMode(ReceiveMode.WHILE_OPEN)
        master.setMode(ReceiveMode.OFF)
        master.setEnabled(true)
        assertThat(master.mode()).isEqualTo(ReceiveMode.WHILE_OPEN)
    }

    @Test
    fun `while open and always keep the device visible`() {
        assertThat(ReceiveMode.entries.filter { it.keepsVisible })
            .containsExactly(ReceiveMode.WHILE_OPEN, ReceiveMode.ALWAYS)
    }
}
