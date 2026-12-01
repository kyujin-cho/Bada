/*
 * Copyright 2026 Bada contributors.
 *
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package dev.bluehouse.bada.update

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import dev.bluehouse.bada.R

/**
 * `github` flavor: the update notification's **"Download & install"** action.
 *
 * The `fdroid` flavor has its own `UpdateNotificationFlavorAction` with the
 * same signature that opens the F-Droid listing instead (#335); the install
 * classes this one launches live only in this source set.
 */
internal object UpdateNotificationFlavorAction {
    /**
     * The action, or `null` when the release has no `.apk` asset (then the
     * notification offers GitHub-only).
     */
    fun build(
        context: Context,
        version: String,
        releaseUrl: String,
        apkAssetUrl: String?,
    ): NotificationCompat.Action? {
        if (apkAssetUrl == null) return null
        return NotificationCompat.Action(
            0,
            context.getString(R.string.update_notification_action_download),
            downloadAndInstallIntent(context, apkAssetUrl, version, releaseUrl),
        )
    }

    /**
     * "Download & install" → the trampoline that gates + starts the install.
     * The release URL rides along so debug builds (which cannot self-install
     * the release APK) can fall back to opening the release page.
     */
    private fun downloadAndInstallIntent(
        context: Context,
        apkAssetUrl: String,
        version: String,
        releaseUrl: String,
    ): PendingIntent {
        val intent =
            Intent(context, UpdateInstallActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra(UpdateInstallActivity.EXTRA_APK_URL, apkAssetUrl)
                .putExtra(UpdateInstallActivity.EXTRA_VERSION, version)
                .putExtra(UpdateInstallActivity.EXTRA_RELEASE_URL, releaseUrl)
        return PendingIntent.getActivity(
            context,
            UpdateNotifier.REQ_FLAVOR_ACTION,
            intent,
            UpdateNotifier.immutableFlags(),
        )
    }
}
