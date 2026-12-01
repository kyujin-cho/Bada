/*
 * Copyright 2026 Bada contributors.
 *
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package dev.bluehouse.bada.update

import android.content.SharedPreferences
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Flavor-independent behavior of the auto-check preference (#335): the
 * default is injected (`BuildConfig.AUTO_UPDATE_CHECK_DEFAULT` in production),
 * and an explicitly stored choice always wins over it. The per-flavor defaults
 * are pinned in `testGithub/` and `testFdroid/`.
 */
class UpdatePreferencesTest {
    private lateinit var prefs: SharedPreferences

    @Before
    fun setUp() {
        prefs = FakeSharedPreferences()
    }

    @Test
    fun `unset preference falls back to the injected default`() {
        assertTrue(UpdatePreferences(prefs, autoCheckDefault = true).autoCheckEnabled())
        assertFalse(UpdatePreferences(prefs, autoCheckDefault = false).autoCheckEnabled())
    }

    @Test
    fun `explicit choice wins over an opt-in default`() {
        UpdatePreferences(prefs, autoCheckDefault = false).setAutoCheckEnabled(true)
        assertTrue(UpdatePreferences(prefs, autoCheckDefault = false).autoCheckEnabled())
    }

    @Test
    fun `explicit choice wins over an opt-out default`() {
        UpdatePreferences(prefs, autoCheckDefault = true).setAutoCheckEnabled(false)
        assertFalse(UpdatePreferences(prefs, autoCheckDefault = true).autoCheckEnabled())
    }

    @Test
    fun `launch check always runs where automatic checks default to on`() {
        val updatePrefs = UpdatePreferences(prefs, autoCheckDefault = true)
        assertTrue(updatePrefs.launchCheckEnabled())
        // Unchanged github behavior: turning the background check off never
        // stopped the launch-time badge refresh.
        updatePrefs.setAutoCheckEnabled(false)
        assertTrue(updatePrefs.launchCheckEnabled())
    }

    @Test
    fun `launch check follows the toggle where automatic checks are opt-in`() {
        val updatePrefs = UpdatePreferences(prefs, autoCheckDefault = false)
        assertFalse(updatePrefs.launchCheckEnabled())
        updatePrefs.setAutoCheckEnabled(true)
        assertTrue(updatePrefs.launchCheckEnabled())
    }
}
