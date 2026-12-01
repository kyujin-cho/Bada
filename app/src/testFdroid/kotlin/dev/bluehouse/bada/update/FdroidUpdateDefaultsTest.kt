/*
 * Copyright 2026 Bada contributors.
 *
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package dev.bluehouse.bada.update

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * `fdroid` flavor: on a fresh install (nothing stored) the background GitHub
 * update check and the launch-time badge refresh are off (#335). Uses the
 * production default, `BuildConfig.AUTO_UPDATE_CHECK_DEFAULT`.
 */
class FdroidUpdateDefaultsTest {
    private fun freshInstall() = UpdatePreferences(FakeSharedPreferences())

    @Test
    fun `automatic update check defaults to off`() {
        assertFalse(freshInstall().autoCheckEnabled())
    }

    @Test
    fun `launch-time update check defaults to off`() {
        assertFalse(freshInstall().launchCheckEnabled())
    }

    @Test
    fun `opting in from Settings enables both checks`() {
        val prefs = freshInstall()
        prefs.setAutoCheckEnabled(true)
        assertTrue(prefs.autoCheckEnabled())
        assertTrue(prefs.launchCheckEnabled())
    }
}
