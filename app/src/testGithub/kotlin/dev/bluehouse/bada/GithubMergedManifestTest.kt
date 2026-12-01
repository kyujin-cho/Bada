/*
 * Copyright 2026 Bada contributors.
 *
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package dev.bluehouse.bada

import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * `github` flavor: the merged manifest keeps every declaration the in-app
 * "Download & install" update flow needs (moved to
 * `src/github/AndroidManifest.xml` by #335).
 */
class GithubMergedManifestTest {
    @Test
    fun `in-app update install declarations are present`() {
        // Without REQUEST_INSTALL_PACKAGES the platform rejects the
        // PackageInstaller session commit outright; without the dataSync FGS
        // permission + type the expedited download worker crashes at
        // startForeground() on API 34+.
        MergedManifest.IN_APP_INSTALL_ENTRIES.forEach { entry ->
            assertTrue("$entry must be in the github merged manifest", MergedManifest.text.contains(entry))
        }
    }

    @Test
    fun `in-app update install classes are compiled in`() {
        MergedManifest.IN_APP_INSTALL_CLASSES.forEach { name ->
            assertTrue("$name must ship in the github build", MergedManifest.isCompiledIn(name))
        }
    }
}
