/*
 * Copyright 2026 Bada contributors.
 *
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package dev.bluehouse.bada

import org.junit.Assert.assertFalse
import org.junit.Test

/**
 * `fdroid` flavor: F-Droid delivers updates, so the build never downloads or
 * installs an APK (#335). Its merged manifest must not request the install
 * permission or declare the install components, and the install classes must
 * not be compiled in.
 */
class FdroidMergedManifestTest {
    @Test
    fun `in-app update install declarations are absent`() {
        MergedManifest.IN_APP_INSTALL_ENTRIES.forEach { entry ->
            assertFalse("$entry must not be in the fdroid merged manifest", MergedManifest.text.contains(entry))
        }
    }

    @Test
    fun `in-app update install classes are not compiled in`() {
        MergedManifest.IN_APP_INSTALL_CLASSES.forEach { name ->
            assertFalse("$name must not ship in the fdroid build", MergedManifest.isCompiledIn(name))
        }
    }
}
