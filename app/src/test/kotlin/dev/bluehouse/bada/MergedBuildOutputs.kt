/*
 * Copyright 2026 Bada contributors.
 *
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package dev.bluehouse.bada

import android.content.res.Resources
import android.content.res.XmlResourceParser
import org.xmlpull.v1.XmlPullParser
import java.io.File
import java.util.Properties
import java.util.zip.ZipFile

/**
 * Reads the variant's merged build outputs the way AGP hands them to
 * Robolectric (`com/android/tools/test_config.properties`, written because
 * `isIncludeAndroidResources = true`), so flavor tests can assert on what
 * actually ships rather than on one source set.
 */
object MergedBuildOutputs {
    private val config: Properties by lazy {
        val stream =
            checkNotNull(javaClass.classLoader?.getResourceAsStream("com/android/tools/test_config.properties")) {
                "test_config.properties missing; is isIncludeAndroidResources enabled?"
            }
        Properties().apply { stream.use { load(it) } }
    }

    /** Text of the variant's merged AndroidManifest.xml. */
    fun manifestText(): String = File(requireProperty("android_merged_manifest")).readText()

    /**
     * Whether any entry of the variant's linked resource APK (resources.arsc,
     * compiled XML, raw files) contains [needle], in UTF-8 or UTF-16LE (the two
     * string-pool encodings aapt2 writes).
     */
    fun resourceApkContains(needle: String): Boolean {
        // ISO-8859-1 maps every byte to one char, so a String search is a byte search.
        val patterns =
            listOf(Charsets.UTF_8, Charsets.UTF_16LE).map { String(needle.toByteArray(it), Charsets.ISO_8859_1) }
        return ZipFile(File(requireProperty("android_resource_apk"))).use { zip ->
            zip.entries().asSequence().any { entry ->
                val bytes = String(zip.getInputStream(entry).use { it.readBytes() }, Charsets.ISO_8859_1)
                patterns.any { bytes.contains(it) }
            }
        }
    }

    /** Every attribute of every element in a compiled XML resource, as (element, attribute, raw value). */
    fun xmlAttributes(
        resources: Resources,
        id: Int,
    ): List<Triple<String, String, String?>> {
        val out = mutableListOf<Triple<String, String, String?>>()
        val parser: XmlResourceParser = resources.getXml(id)
        parser.use {
            while (it.next() != XmlPullParser.END_DOCUMENT) {
                if (it.eventType != XmlPullParser.START_TAG) continue
                for (i in 0 until it.attributeCount) {
                    out += Triple(it.name, it.getAttributeName(i), it.getAttributeValue(i))
                }
            }
        }
        return out
    }

    private fun requireProperty(key: String): String =
        checkNotNull(config.getProperty(key)) { "test_config.properties has no $key" }
}
