/*
 * Copyright 2026 Bada contributors.
 *
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package dev.bluehouse.bada

import android.app.Application
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Resources
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * The github flavor keeps Google Sans Flex from GMS Downloadable Fonts as
 * `@font/brand_sans`, with the same provider query and install-time preload as
 * before #336. Also the positive control for [MergedBuildOutputs]: the fdroid
 * flavor's "no GMS reference" assertions would pass vacuously if these lookups
 * could not see the provider where it does exist.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class GithubBrandFontTest {
    // Getters, not fields: JUnit reflects over the test class's fields on
    // the plain JVM class loader, where android.jar stubs cannot be defined.
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val resources: Resources get() = context.resources

    @Test
    fun `brand_sans queries Google Sans Flex from the GMS font provider`() {
        val attributes =
            MergedBuildOutputs
                .xmlAttributes(resources, R.font.brand_sans)
                .associate { (_, name, value) -> name to value }
        assertEquals("com.google.android.gms.fonts", attributes["fontProviderAuthority"])
        assertEquals("com.google.android.gms", attributes["fontProviderPackage"])
        assertEquals("Google Sans Flex", attributes["fontProviderQuery"])
    }

    @Test
    fun `provider certificates and preload list are merged`() {
        for (name in listOf("com_google_android_gms_fonts_certs", "preloaded_fonts")) {
            assertNotEquals(
                "array/$name must exist in github",
                0,
                resources.getIdentifier(name, "array", context.packageName),
            )
        }
        assertTrue(MergedBuildOutputs.resourceApkContains("com.google.android.gms.fonts"))
    }

    @Test
    fun `merged manifest preloads brand_sans`() {
        assertTrue(MergedBuildOutputs.manifestText().contains("preloaded_fonts"))
        val metaData =
            context.packageManager
                .getApplicationInfo(context.packageName, PackageManager.GET_META_DATA)
                .metaData
        val preload = resources.obtainTypedArray(metaData.getInt("preloaded_fonts"))
        try {
            assertEquals(R.font.brand_sans, preload.getResourceId(0, 0))
        } finally {
            preload.recycle()
        }
    }
}
