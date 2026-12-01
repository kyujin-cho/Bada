/*
 * Copyright 2026 Bada contributors.
 *
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package dev.bluehouse.bada

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pins the `github` flavor's distribution [BuildConfig] flags (#332). The
 * follow-ups under #331 change the per-flavor values deliberately; any other
 * change to these flags is a regression in the GitHub-release build.
 */
class GithubDistributionFlagsTest {
    @Test
    fun `distribution names the github flavor`() {
        assertEquals("github", BuildConfig.DISTRIBUTION)
    }

    @Test
    fun `background update check defaults to on`() {
        assertTrue(BuildConfig.AUTO_UPDATE_CHECK_DEFAULT)
    }

    @Test
    fun `in-app update install is enabled`() {
        assertTrue(BuildConfig.IN_APP_UPDATE_INSTALL_ENABLED)
    }
}
