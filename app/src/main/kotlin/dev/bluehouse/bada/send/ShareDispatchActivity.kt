/*
 * Copyright 2026 Bada contributors.
 *
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package dev.bluehouse.bada.send

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Bundle

/**
 * Dispatches an external share before starting nearby discovery.
 * Files, non-URL text and disabled/failed local forwarding retain the existing sender flow.
 */
public class ShareDispatchActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState != null) {
            finish()
            return
        }

        val destination = LocalShareForwarding.destinationFor(this, intent)
        if (destination == null || !openLocalDestination(destination)) {
            val nearby = Intent(intent.action).apply {
                setClass(this@ShareDispatchActivity, SendActivity::class.java)
                setDataAndType(intent.data, intent.type)
                putExtras(intent)
                clipData = intent.clipData
                flags = intent.flags and (Intent.FLAG_GRANT_READ_URI_PERMISSION or
                    Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION or
                    Intent.FLAG_GRANT_PREFIX_URI_PERMISSION)
            }
            startActivity(nearby)
        }
        finish()
    }

    private fun openLocalDestination(destination: String): Boolean =
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(destination)).addCategory(Intent.CATEGORY_BROWSABLE))
            true
        } catch (_: ActivityNotFoundException) {
            false
        } catch (_: SecurityException) {
            false
        }
}
