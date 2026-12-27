/*
 * Copyright 2026 Bada contributors.
 *
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package dev.bluehouse.bada.service.receiver

import android.content.Context
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Process-wide one-shot record of a **temporary** receiver-visibility
 * elevation performed by the Quick Settings tile (Phase 2).
 *
 * ### Why
 *
 * The Phase 2 tile no longer toggles the persistent "always visible"
 * override. Instead a tap opens the receive bottom sheet
 * ([dev.bluehouse.bada.consent.ConsentTrampolineActivity]) and bumps the
 * receiver to visible **only for the lifetime of that sheet**. When the
 * sheet is dismissed the prior state must be restored exactly:
 *
 *  - if the override was already active (the device was already
 *    discoverable), the tile leaves visibility untouched and there is no
 *    visibility restore to perform;
 *  - if the override was off, the tile turns the override on (and starts
 *    the service when needed), and on dismissal turns the override back
 *    off. While the receive master switch is on, the receiver service
 *    stays running and only the temporary radio lease is released; when
 *    the switch is off, the service is stopped instead.
 *
 * The sheet activity lives in `:app` and the tile in `:app`, but the
 * restore must survive the activity reporting its own dismissal back
 * without either side holding a reference to the other. This holder is
 * that rendezvous: the tile [arm]s it with the captured prior state at
 * elevation time, and the activity calls [restoreIfArmed] from its
 * `finish` path. It is also disarmed by the receiver service's own
 * teardown so a process that dies with the sheet open does not leave a
 * stale armed flag that would later stop a legitimately-running service.
 *
 * ### Robustness to process death
 *
 * The record is in-memory only. If the process is killed while the sheet
 * is open, the [MdnsVisibilityOverrideHolder] override (also in-memory)
 * resets to `false` on the next process start anyway, so the elevation
 * does not persist — the system is in the same place a fresh process
 * would be. Best-effort by design.
 */
public object TileVisibilityElevationHolder {
    /** `true` between [arm] and [restoreIfArmed] / [disarm]. */
    private val armed = AtomicBoolean(false)

    /**
     * Snapshot of [MdnsVisibilityOverrideHolder.isActive] captured at
     * [arm] time. Only meaningful while [armed] is `true`.
     */
    @Volatile
    private var priorOverrideActive: Boolean = false

    /**
     * `true` when [arm] started the receiver service for the tile tap.
     * Drives whether [restoreIfArmed] must release the temporary radio
     * lease or stop the service. Only meaningful while [armed].
     */
    @Volatile
    private var elevatedService: Boolean = false

    /**
     * Record a tile elevation. [priorOverride] is the override state the
     * tile observed *before* it bumped visibility; [startedService] is
     * whether the tile started the receiver service as part of the bump.
     *
     * Idempotent against a double-arm (e.g. a rapid double tap): the
     * first armed snapshot wins so the restore still targets the true
     * pre-elevation state.
     */
    public fun arm(
        priorOverride: Boolean,
        startedService: Boolean,
    ) {
        if (armed.compareAndSet(false, true)) {
            priorOverrideActive = priorOverride
            elevatedService = startedService
        }
    }

    /** `true` while an elevation is outstanding. */
    public val isArmed: Boolean
        get() = armed.get()

    /**
     * Restore the pre-elevation receiver state if an elevation is
     * outstanding, then disarm. No-op when not armed (so a duplicate
     * dismissal, or a dismissal of a sheet that was opened by an
     * incoming transfer rather than the tile, does nothing).
     *
     * When the prior override was already active, the override is left
     * untouched. Otherwise it is set back to `false`. If the tile also
     * started the service, the temporary radio lease is released when
     * the master switch is on (keeping the receiver running, as the
     * switch promises); if the switch is off, the service is stopped.
     */
    public fun restoreIfArmed(context: Context) {
        if (!armed.compareAndSet(true, false)) return
        if (!priorOverrideActive) {
            MdnsVisibilityOverrideHolder.setAlwaysVisible(false)
        }
        if (!elevatedService) return
        if (ReceiverMasterSwitch.isEnabled(context)) {
            ReceiverForegroundService.restoreWakeRadios(context)
        } else {
            ReceiverForegroundService.stop(context)
        }
    }

    /**
     * Clear the armed flag without restoring. Used by the receiver
     * service's own teardown so a later sheet dismissal cannot stop /
     * re-toggle a service the user has since controlled by other means.
     */
    public fun disarm() {
        armed.set(false)
    }
}
