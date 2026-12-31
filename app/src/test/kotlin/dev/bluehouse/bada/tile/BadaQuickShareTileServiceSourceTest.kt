/*
 * Copyright 2026 Bada contributors.
 *
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package dev.bluehouse.bada.tile

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Source-contract coverage for the Quick Settings tile's receive master
 * switch handling (#366).
 *
 * The original behavior bounced to the app whenever the master switch was
 * off. A plain JVM test cannot instantiate `TileService` without pulling
 * Robolectric into `:app`, so pin the small control-flow contract at its
 * owner: permissions still route to onboarding, an off master switch is
 * turned on and backed by a receiver start, and a rejected start rolls
 * back the visibility bump but leaves the switch on for the app to act on.
 */
class BadaQuickShareTileServiceSourceTest {
    private val source: String by lazy {
        val file = File("src/main/kotlin/dev/bluehouse/bada/tile/BadaQuickShareTileService.kt")
        assertTrue("BadaQuickShareTileService.kt should exist at ${file.absolutePath}", file.exists())
        file.readText()
    }

    @Test
    fun `tile enables the master switch instead of bouncing an off Bada to the app`() {
        assertFalse(
            "The Quick Settings tile must not send an off Bada to the app; tapping it should enable receiving.",
            source.contains("!ReceiverMasterSwitch.isEnabled(this)"),
        )
        assertTrue(source.contains("val master = ReceiverMasterSwitch.from(this)"))
        assertTrue(
            source.contains(
                "if (!masterWasEnabled) {\n            master.setEnabled(true)\n        }",
            ),
        )
    }

    @Test
    fun `tile starts the receiver when the master switch was off even with an active override`() {
        assertTrue(source.contains("if (!priorOverrideActive || receiverMayBeStopped)"))
        assertTrue(source.contains("ReceiverForegroundService.startWithRadios(this)"))
    }

    @Test
    fun `failed receiver start rolls back visibility and keeps the master switch on`() {
        assertTrue(
            source.contains(
                "if (!priorOverrideActive) MdnsVisibilityOverrideHolder.setAlwaysVisible(false)",
            ),
        )
        // The app the tile falls back to only starts the receiver while the
        // master switch is on, so the fallback must not turn it off again.
        assertFalse(source.contains("master.setEnabled(false)"))
    }
}
