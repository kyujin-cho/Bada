/*
 * Copyright 2026 Bada contributors.
 *
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package dev.bluehouse.bada

import java.io.File
import java.util.Properties

/**
 * The merged `AndroidManifest.xml` of the variant under test (for example
 * `fdroidDebug`), as text.
 *
 * `testOptions.unitTests.isIncludeAndroidResources = true` makes AGP put
 * `com/android/tools/test_config.properties` on the unit-test classpath; its
 * `android_merged_manifest` entry is the path of this variant's merged
 * manifest (main + flavor + library manifests). Per-flavor manifest tests read
 * it so they check what actually ships, not the `src/main` source file.
 */
internal object MergedManifest {
    private const val TEST_CONFIG = "com/android/tools/test_config.properties"
    private const val MERGED_MANIFEST_KEY = "android_merged_manifest"

    val text: String by lazy {
        val stream =
            checkNotNull(MergedManifest::class.java.classLoader?.getResourceAsStream(TEST_CONFIG)) {
                "$TEST_CONFIG is not on the test classpath (isIncludeAndroidResources off?)"
            }
        val properties = stream.use { Properties().apply { load(it) } }
        val path =
            checkNotNull(properties.getProperty(MERGED_MANIFEST_KEY)) {
                "$TEST_CONFIG has no $MERGED_MANIFEST_KEY entry"
            }
        val file = File(path)
        check(file.isFile) { "Merged manifest not found at ${file.absolutePath}" }
        // The merger keeps source comments, and comments name these entries.
        file.readText().replace(XML_COMMENT, "")
    }

    private val XML_COMMENT = Regex("<!--.*?-->", RegexOption.DOT_MATCHES_ALL)

    /** Entries that exist only for the github flavor's in-app APK install (#335). */
    val IN_APP_INSTALL_ENTRIES: List<String> =
        listOf(
            "android.permission.REQUEST_INSTALL_PACKAGES",
            "android.permission.FOREGROUND_SERVICE_DATA_SYNC",
            "dev.bluehouse.bada.update.UpdateInstallActivity",
            "dev.bluehouse.bada.update.UpdateInstallReceiver",
            "android:foregroundServiceType=\"dataSync\"",
        )

    /** Classes that exist only for the github flavor's in-app APK install (#335). */
    val IN_APP_INSTALL_CLASSES: List<String> =
        listOf(
            "dev.bluehouse.bada.update.UpdateInstallActivity",
            "dev.bluehouse.bada.update.UpdateInstallReceiver",
            "dev.bluehouse.bada.update.UpdateInstallWorker",
            "dev.bluehouse.bada.update.UpdateDownloadInstaller",
        )

    /**
     * Whether the variant under test compiled [className]. Looks up the class
     * file instead of loading the class, which would pull in the android.jar
     * stubs of its Android superclasses outside a Robolectric sandbox.
     */
    fun isCompiledIn(className: String): Boolean =
        MergedManifest::class.java.classLoader?.getResource(className.replace('.', '/') + ".class") != null
}
