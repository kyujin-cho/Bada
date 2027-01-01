/*
 * Copyright 2026 Bada contributors.
 *
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package dev.bluehouse.bada.discovery.ble

/**
 * Keeps the process under Android's BLE scan-start limit.
 *
 * Android lets one app start a scan five times in 30 seconds. The next
 * start is refused ("App is scanning too frequently"), and on some
 * versions the refusal never reaches `ScanCallback.onScanFailed`, so the
 * caller is left with a scan that delivers nothing (#381). The limit is
 * per app: the receiver's pulse scanner and the send sheet's
 * fast-advertisement scanner share it.
 *
 * Every scan start in the process goes through [reserve], which books
 * the start and says how long to wait before making it. A start the
 * platform would refuse is delayed until the window has room instead.
 *
 * The count is conservative. The platform only counts scans that have
 * since stopped; this class counts every start.
 */
public class BleScanStartBudget(
    private val maxStarts: Int = MAX_STARTS,
    private val windowMillis: Long = WINDOW_MILLIS,
    private val nowMillis: () -> Long = { System.nanoTime() / NANOS_PER_MILLI },
) {
    private val starts = ArrayDeque<Long>()
    private var blockedUntil: Long = Long.MIN_VALUE

    /**
     * Books one scan start and returns how many milliseconds to wait
     * before making it: 0 when the start may go ahead now.
     */
    public fun reserve(): Long =
        synchronized(starts) {
            val now = nowMillis()
            prune(now)
            var at = maxOf(now, blockedUntil)
            if (starts.size >= maxStarts) {
                // The start is allowed once the oldest of the last
                // [maxStarts] bookings has left the window.
                at = maxOf(at, starts[starts.size - maxStarts] + windowMillis)
            }
            starts.addLast(at)
            at - now
        }

    /**
     * True when [reserve] would return 0 and still leave [keepFree]
     * immediate starts for other callers. Optional starts (a scan-mode
     * change) check this so they never use up the room a discovery scan
     * needs.
     */
    public fun hasRoom(keepFree: Int = 0): Boolean =
        synchronized(starts) {
            val now = nowMillis()
            prune(now)
            now >= blockedUntil && starts.size + keepFree < maxStarts
        }

    /**
     * Records that the platform refused a start as too frequent. No
     * start is allowed for one full window from now.
     */
    public fun noteRefused() {
        synchronized(starts) {
            blockedUntil = nowMillis() + windowMillis
        }
    }

    private fun prune(now: Long) {
        while (starts.isNotEmpty() && starts.first() <= now - windowMillis) {
            starts.removeFirst()
        }
    }

    public companion object {
        /** Scan starts Android allows one app inside [WINDOW_MILLIS]. */
        public const val MAX_STARTS: Int = 5

        /** Android's window is 30 s; one more second absorbs timer drift. */
        public const val WINDOW_MILLIS: Long = 31_000L

        /** `ScanCallback.SCAN_FAILED_SCANNING_TOO_FREQUENTLY` (API 30). */
        public const val SCAN_FAILED_SCANNING_TOO_FREQUENTLY: Int = 6

        private const val NANOS_PER_MILLI: Long = 1_000_000L

        /** The one budget every scanner in the process shares. */
        @JvmField
        public val shared: BleScanStartBudget = BleScanStartBudget()
    }
}
