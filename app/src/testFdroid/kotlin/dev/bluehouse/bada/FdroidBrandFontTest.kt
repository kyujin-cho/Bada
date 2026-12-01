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
import androidx.core.content.res.ResourcesCompat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * The fdroid flavor bundles Roboto Flex as `@font/brand_sans` and must not
 * reference the GMS Downloadable Fonts provider anywhere in what it ships
 * (#336): F-Droid treats that reference as a non-free network dependency.
 * Checked against the variant's merged manifest and linked resource APK, not
 * against one source set, so a stray reference from any overlay fails here.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class FdroidBrandFontTest {
    // Getters, not fields: JUnit reflects over the test class's fields on
    // the plain JVM class loader, where android.jar stubs cannot be defined.
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val resources: Resources get() = context.resources

    @Test
    fun `brand_sans is a bundled Roboto Flex family with the weights the themes use`() {
        val attributes = MergedBuildOutputs.xmlAttributes(resources, R.font.brand_sans)
        assertTrue(
            "brand_sans must not be a provider font: $attributes",
            attributes.none { (_, name, _) -> name.startsWith("fontProvider") },
        )
        val fonts =
            attributes
                .filter { (element, name, _) -> element == "font" && name == "font" }
                .map { (_, _, value) -> fontEntryName(checkNotNull(value)) }
                .toSet()
        assertEquals(setOf("roboto_flex_regular", "roboto_flex_medium", "roboto_flex_bold"), fonts)
        val weights =
            attributes
                .filter { (element, name, _) -> element == "font" && name == "fontWeight" }
                .map { (_, _, value) -> value }
                .toSet()
        assertEquals(setOf("400", "500", "700"), weights)
    }

    @Test
    fun `brand_sans loads synchronously from the APK`() {
        assertNotNull(ResourcesCompat.getFont(context, R.font.brand_sans))
    }

    @Test
    fun `no GMS font provider resources are merged`() {
        for (name in listOf(
            "com_google_android_gms_fonts_certs",
            "com_google_android_gms_fonts_certs_dev",
            "preloaded_fonts",
        )) {
            assertEquals(
                "array/$name must not exist in fdroid",
                0,
                resources.getIdentifier(name, "array", context.packageName),
            )
        }
        for (needle in listOf("com.google.android.gms.fonts", "com.google.android.gms", "Google Sans Flex")) {
            assertFalse("fdroid resources must not contain '$needle'", MergedBuildOutputs.resourceApkContains(needle))
        }
    }

    @Test
    fun `merged manifest does not preload a downloadable font`() {
        val manifest = MergedBuildOutputs.manifestText()
        assertFalse(manifest.contains("preloaded_fonts"))
        assertFalse(manifest.contains("com.google.android.gms.fonts"))
        val metaData =
            context.packageManager
                .getApplicationInfo(context.packageName, PackageManager.GET_META_DATA)
                .metaData
        assertFalse(metaData?.containsKey("preloaded_fonts") ?: false)
    }

    private fun fontEntryName(value: String): String {
        val id = value.removePrefix("@").toIntOrNull()
        return if (id != null) resources.getResourceEntryName(id) else value.substringAfterLast('/')
    }
}
