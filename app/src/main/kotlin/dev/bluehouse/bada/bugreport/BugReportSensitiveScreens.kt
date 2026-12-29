/*
 * Copyright 2026 Bada contributors.
 *
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package dev.bluehouse.bada.bugreport

import androidx.appcompat.app.AppCompatActivity

/**
 * Sensitive-screen matcher for screenshot redaction.
 *
 * The policy is intentionally conservative: every screen that can expose the
 * 4-digit consent PIN or QR handshake material is treated as sensitive and
 * therefore receives a placeholder bitmap in bug reports.
 */
internal object BugReportSensitiveScreens {
    private val sensitiveClassNames: Set<String> =
        setOf(
            "dev.bluehouse.bada.consent.ConsentTrampolineActivity",
            // Its camera preview shows the sender's QR code.
            "dev.bluehouse.bada.receive.ScanQrActivity",
            "dev.bluehouse.bada.send.ShowQrActivity",
            "dev.bluehouse.bada.send.SendActivity",
        )

    fun shouldRedact(activity: AppCompatActivity): Boolean = shouldRedact(activity.javaClass.name)

    fun shouldRedact(className: String): Boolean = className in sensitiveClassNames
}
