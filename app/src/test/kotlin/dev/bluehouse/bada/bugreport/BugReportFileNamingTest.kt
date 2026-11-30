/*
 * Copyright 2026 Bada contributors.
 *
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package dev.bluehouse.bada.bugreport

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Instant

class BugReportFileNamingTest {
    @Test
    fun archiveName_usesUtcTimestampFormat() {
        assertEquals(
            "bada-bugreport-20260505-103500Z.zip",
            BugReportFileNaming.archiveName(Instant.parse("2026-05-05T10:35:00Z")),
        )
    }
}
