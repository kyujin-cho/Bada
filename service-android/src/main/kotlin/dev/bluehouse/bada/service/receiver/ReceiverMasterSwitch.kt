/*
 * Copyright 2026 Bada contributors.
 *
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package dev.bluehouse.bada.service.receiver

import android.annotation.SuppressLint
import android.content.Context
import android.content.SharedPreferences

/**
 * Master on/off for Bada's receive side (#239).
 *
 * Off means the receiver foreground service does not run: no mDNS
 * publish, no BLE advertisement, no TCP listener, so the device is not
 * discoverable and nothing is received until the user turns it back on.
 * Every path that starts [ReceiverForegroundService] (launcher, settings
 * identity refresh, Quick Settings tile, NFC wake) checks this first, and
 * the service itself refuses to come up while it is off so a stray
 * `startForegroundService` cannot resurrect it. Sending is unaffected.
 *
 * While on, [ReceiveMode] says how open the receiver is (#348):
 * [ReceiveMode.WHILE_OPEN] runs it only while a Bada screen is visible
 * (see [WhileOpenStopPolicy]); [ReceiveMode.ON_SCAN] and
 * [ReceiveMode.ALWAYS] keep it running in the background, visible only
 * while a nearby device scans or all the time. The choice is stored next
 * to the on/off flag, so turning Bada back on returns to the mode last
 * picked.
 *
 * Default is on and on scan, matching the behaviour before modes existed.
 */
public class ReceiverMasterSwitch(
    private val prefs: SharedPreferences,
) {
    public fun isEnabled(): Boolean = prefs.getBoolean(KEY_ENABLED, true)

    /** Synchronous on purpose: a rare user action whose loss (process killed right after) would be confusing. */
    @SuppressLint("ApplySharedPref")
    public fun setEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_ENABLED, enabled).commit()
    }

    public fun mode(): ReceiveMode = if (isEnabled()) modeWhenOn() else ReceiveMode.OFF

    /** The mode in effect while Bada is on, and the one it returns to after an off. */
    public fun modeWhenOn(): ReceiveMode =
        when {
            prefs.getBoolean(KEY_WHILE_OPEN_ONLY, false) -> ReceiveMode.WHILE_OPEN
            prefs.getBoolean(KEY_ALWAYS_VISIBLE, false) -> ReceiveMode.ALWAYS
            else -> ReceiveMode.ON_SCAN
        }

    /**
     * Persist [mode]. [ReceiveMode.OFF] only clears the on/off flag, so the
     * mode picked before is what [setEnabled] `true` (the Quick Settings
     * tile) comes back to.
     */
    @SuppressLint("ApplySharedPref")
    public fun setMode(mode: ReceiveMode) {
        val editor = prefs.edit().putBoolean(KEY_ENABLED, mode != ReceiveMode.OFF)
        if (mode != ReceiveMode.OFF) {
            editor.putBoolean(KEY_WHILE_OPEN_ONLY, mode == ReceiveMode.WHILE_OPEN)
            editor.putBoolean(KEY_ALWAYS_VISIBLE, mode == ReceiveMode.ALWAYS)
        }
        editor.commit()
    }

    public companion object {
        private const val PREFS_NAME = "bada.receiver_master"
        private const val KEY_ENABLED = "enabled"
        private const val KEY_WHILE_OPEN_ONLY = "while_open_only"
        private const val KEY_ALWAYS_VISIBLE = "always_visible"

        public fun from(context: Context): ReceiverMasterSwitch =
            ReceiverMasterSwitch(
                context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE),
            )

        /** Convenience for the start-path guards. */
        public fun isEnabled(context: Context): Boolean = from(context).isEnabled()

        public fun mode(context: Context): ReceiveMode = from(context).mode()
    }
}

/** How open Bada's receive side is. See [ReceiverMasterSwitch]. */
public enum class ReceiveMode {
    /** The receiver does not run. */
    OFF,

    /** The receiver runs only while a Bada screen is visible, and is visible for that time. */
    WHILE_OPEN,

    /** The receiver keeps running in the background, visible only while a nearby device scans. */
    ON_SCAN,

    /** The receiver keeps running in the background and is always visible. */
    ALWAYS,
    ;

    /**
     * Whether this mode keeps the mDNS record published without waiting
     * for a nearby scan ([MdnsVisibilityOverrideHolder]).
     */
    public val keepsVisible: Boolean
        get() = this == WHILE_OPEN || this == ALWAYS
}
