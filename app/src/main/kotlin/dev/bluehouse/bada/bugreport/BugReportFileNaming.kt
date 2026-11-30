/*
 * Copyright 2026 Bada contributors.
 *
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package dev.bluehouse.bada.bugreport

import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

internal object BugReportFileNaming {
    private val archiveFormatter: DateTimeFormatter =
        DateTimeFormatter
            .ofPattern("yyyyMMdd-HHmmss")
            .withZone(ZoneOffset.UTC)

    fun archiveName(now: Instant): String = "bada-bugreport-${archiveFormatter.format(now)}Z.zip"
}
