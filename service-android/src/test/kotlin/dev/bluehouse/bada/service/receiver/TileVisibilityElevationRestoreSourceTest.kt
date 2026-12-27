/*
 * Copyright 2026 Bada contributors.
 *
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package dev.bluehouse.bada.service.receiver

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test
import java.io.File

/**
 * Source-contract coverage for restoring a tile-opened receive sheet
 * (#366).
 *
 * The restore runs in `:service-android` through Android `Context` and a
 * foreground-service intent. A plain JVM test cannot drive that without
 * Robolectric, so pin the routing contract: while the master switch is
 * on, the receiver service stays up and only the temporary radio lease is
 * released; if the switch is off, the service is stopped as before.
 */
class TileVisibilityElevationRestoreSourceTest {
    private val holderSource: String by lazy {
        val file =
            File(
                "src/main/kotlin/dev/bluehouse/bada/service/receiver/TileVisibilityElevationHolder.kt",
            )
        assertThat(file.exists()).isTrue()
        file.readText()
    }

    private val serviceSource: String by lazy {
        val file =
            File(
                "src/main/kotlin/dev/bluehouse/bada/service/receiver/ReceiverForegroundService.kt",
            )
        assertThat(file.exists()).isTrue()
        file.readText()
    }

    @Test
    fun `keeps receiver running and releases radios while master switch is on`() {
        assertThat(holderSource).contains("if (ReceiverMasterSwitch.isEnabled(context))")
        assertThat(holderSource).contains("ReceiverForegroundService.restoreWakeRadios(context)")
        assertThat(holderSource).contains("ReceiverForegroundService.stop(context)")
        assertThat(serviceSource).contains("public fun restoreWakeRadios(context: Context)")
        assertThat(serviceSource).contains("if (intent?.action == ACTION_RESTORE_RADIOS)")
    }
}
