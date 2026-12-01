/*
 * Copyright 2026 Bada contributors.
 *
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package dev.bluehouse.bada.update

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.app.NotificationCompat
import dev.bluehouse.bada.R

/**
 * `fdroid` flavor: the update notification's **"Open F-Droid"** action.
 *
 * F-Droid signs this build with its own key, so the GitHub release APK cannot
 * install over it, and F-Droid's inclusion policy rules out downloading
 * executables behind its back. The F-Droid build therefore never downloads or
 * installs an APK (#335): this action opens the app's F-Droid listing, where
 * F-Droid delivers the update once it has built the release. The notification's
 * other action ("View on GitHub") still opens the release notes.
 *
 * The `github` flavor's `UpdateNotificationFlavorAction` (same signature)
 * offers "Download & install" instead.
 */
internal object UpdateNotificationFlavorAction {
    /**
     * The F-Droid listing. Hard-coded rather than built from the
     * applicationId so debug builds (`.debug` suffix) still open the real page.
     */
    const val FDROID_LISTING_URL = "https://f-droid.org/packages/dev.bluehouse.bada/"

    /** Always present; [apkAssetUrl] is ignored because nothing is downloaded. */
    @Suppress("UNUSED_PARAMETER", "UnusedParameter")
    fun build(
        context: Context,
        version: String,
        releaseUrl: String,
        apkAssetUrl: String?,
    ): NotificationCompat.Action {
        val intent =
            Intent(Intent.ACTION_VIEW, Uri.parse(FDROID_LISTING_URL))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return NotificationCompat.Action(
            0,
            context.getString(R.string.update_notification_action_fdroid),
            PendingIntent.getActivity(
                context,
                UpdateNotifier.REQ_FLAVOR_ACTION,
                intent,
                UpdateNotifier.immutableFlags(),
            ),
        )
    }
}
