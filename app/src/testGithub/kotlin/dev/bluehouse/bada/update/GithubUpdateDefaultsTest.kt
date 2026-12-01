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
 * `github` flavor: on a fresh install (nothing stored) the background GitHub
 * update check and the launch-time badge refresh are on (#335). Uses the
 * production default, `BuildConfig.AUTO_UPDATE_CHECK_DEFAULT`.
 */
class GithubUpdateDefaultsTest {
    private fun freshInstall() = UpdatePreferences(FakeSharedPreferences())

    @Test
    fun `automatic update check defaults to on`() {
        assertTrue(freshInstall().autoCheckEnabled())
    }

    @Test
    fun `launch-time update check defaults to on`() {
        assertTrue(freshInstall().launchCheckEnabled())
    }

    @Test
    fun `turning the background check off leaves the launch check on`() {
        val prefs = freshInstall()
        prefs.setAutoCheckEnabled(false)
        assertFalse(prefs.autoCheckEnabled())
        assertTrue(prefs.launchCheckEnabled())
    }
}
