/*
 * Copyright 2026 Bada contributors.
 *
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package dev.bluehouse.bada.send

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.text.InputType
import android.widget.EditText
import androidx.appcompat.app.AlertDialog
import dev.bluehouse.bada.R
import java.net.URI

/** Optional, user-configured local web destination for URL-only shares. */
internal object LocalShareForwarding {
    private const val PREFS = "local_share_forwarding"
    private const val TEMPLATE = "url_template"
    private const val PLACEHOLDER = "{url}"
    private const val MARKER = "bada-local-share-placeholder"

    private val linkPattern = Regex("https?://[^\\s<>\\\"']+", RegexOption.IGNORE_CASE)

    fun template(context: Context): String =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(TEMPLATE, "").orEmpty()

    private fun store(context: Context, value: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(TEMPLATE, value).apply()
    }

    private fun webUri(value: String): URI? =
        runCatching { URI(value) }.getOrNull()?.takeIf {
            it.scheme?.lowercase() in setOf("http", "https") && it.host != null && it.userInfo == null
        }

    fun isValidTemplate(value: String): Boolean {
        if (value.count { it == '{' } != 1 || value.count { it == '}' } != 1 ||
            !value.contains(PLACEHOLDER) || value.contains(MARKER)
        ) return false
        val parsed = webUri(value.replace(PLACEHOLDER, MARKER)) ?: return false
        // Never allow the shared URL to replace the destination host or scheme.
        return parsed.rawQuery.orEmpty().contains(MARKER) || parsed.rawFragment.orEmpty().contains(MARKER)
    }

    fun sharedUrl(text: CharSequence?): String? {
        val matches = linkPattern.findAll(text.orEmpty()).take(2).toList()
        val candidate = matches.singleOrNull()?.value ?: return null
        return candidate.takeIf { webUri(it) != null }
    }

    fun destination(template: String, url: String): String? {
        if (!isValidTemplate(template) || webUri(url) == null) return null
        return template.replace(PLACEHOLDER, Uri.encode(url))
    }

    fun destinationFor(context: Context, intent: Intent): String? {
        if (intent.action != Intent.ACTION_SEND || intent.type != "text/plain" ||
            intent.hasExtra(Intent.EXTRA_STREAM)
        ) return null
        val clips = intent.clipData
        if (clips != null && (0 until clips.itemCount).any { clips.getItemAt(it).uri != null }) return null
        val url = sharedUrl(intent.getCharSequenceExtra(Intent.EXTRA_TEXT)) ?: return null
        return destination(template(context), url)
    }

    fun showSettings(context: Context) {
        val input = EditText(context).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            setSingleLine(true)
            setText(template(context))
            hint = context.getString(R.string.local_forwarding_hint)
        }
        val dialog = AlertDialog.Builder(context)
            .setTitle(R.string.local_forwarding_title)
            .setMessage(R.string.local_forwarding_description)
            .setView(input)
            .setPositiveButton(R.string.local_forwarding_save, null)
            .setNeutralButton(R.string.local_forwarding_disable) { _, _ -> store(context, "") }
            .setNegativeButton(android.R.string.cancel, null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val value = input.text.toString().trim()
                if (isValidTemplate(value)) {
                    store(context, value)
                    dialog.dismiss()
                } else {
                    input.error = context.getString(R.string.local_forwarding_invalid)
                }
            }
        }
        dialog.show()
    }
}
