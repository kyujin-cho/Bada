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
import androidx.core.app.NotificationManagerCompat
import dev.bluehouse.bada.R

/**
 * WHAT THIS IS
 * -----------
 * `UpdateNotifier` — builds and posts the **"Update available"** status-bar
 * notification for the automatic update check. Invoked by [UpdateCheckWorker]
 * when its periodic GitHub poll finds a release newer than the installed
 * `BuildConfig.VERSION_NAME`.
 *
 * WHAT THE USER SEES (the notification)
 * -------------------------------------
 * - Small icon: the platform download glyph (`stat_sys_download`).
 * - Title "Bada update available", text "Version <v> is ready to install".
 * - Tapping the BODY opens the in-app [CheckForUpdatesActivity].
 * - Action **"View on GitHub"** — always present — opens the release page
 *   (`html_url`) in a browser.
 * - A second, distribution-specific action from [UpdateNotificationFlavorAction]
 *   (one implementation per `distribution` flavor, #335):
 *   - `github`: **"Download & install"**, present ONLY when the release has an
 *     `.apk` asset attached. Launches `UpdateInstallActivity`, which downloads
 *     that APK and fires the system installer for a drop-in update. When no
 *     APK is attached the notification offers GitHub-only.
 *   - `fdroid`: **"Open F-Droid"**, which opens the app's F-Droid listing. The
 *     F-Droid build never downloads or installs an APK itself; F-Droid
 *     delivers the update.
 *
 * WHY IT EXISTS
 * -------------
 * Extends the pre-existing MANUAL update flow (overflow-menu → screen, #211)
 * with a proactive "a new version is out" alert.
 *
 * POST_NOTIFICATIONS (API 33+) is already requested by onboarding; if denied
 * the notification is silently dropped (degraded, by design).
 */
internal object UpdateNotifier {
    private const val NOTIFICATION_ID = 0x5544_4154 // "UDAT"

    /**
     * Post (or refresh) the "update available" notification.
     *
     * @param version     the newer release version, e.g. `20260701.01`.
     * @param releaseUrl  GitHub release page — the "View on GitHub" target.
     * @param apkAssetUrl direct `.apk` download URL, or `null` when the release
     *                    has no APK attached (then the `github` flavor offers
     *                    no "Download & install").
     */
    fun notifyUpdateAvailable(
        context: Context,
        version: String,
        releaseUrl: String,
        apkAssetUrl: String?,
    ) {
        val appContext = context.applicationContext
        UpdateNotificationChannel.ensure(appContext)

        val builder =
            NotificationCompat
                .Builder(appContext, UpdateNotificationChannel.ID)
                .setSmallIcon(android.R.drawable.stat_sys_download)
                .setContentTitle(appContext.getString(R.string.update_notification_title))
                .setContentText(
                    appContext.getString(R.string.update_notification_text, version),
                ).setAutoCancel(true)
                .setContentIntent(openUpdateScreenIntent(appContext))
                .addAction(
                    0,
                    appContext.getString(R.string.update_notification_action_github),
                    viewOnGitHubIntent(appContext, releaseUrl),
                )

        // github: "Download & install", only when the release hosts the APK.
        // fdroid: "Open F-Droid"; that build never downloads an APK itself.
        UpdateNotificationFlavorAction
            .build(appContext, version, releaseUrl, apkAssetUrl)
            ?.let(builder::addAction)

        // notify() no-ops if POST_NOTIFICATIONS is not granted on 33+.
        NotificationManagerCompat.from(appContext).notify(NOTIFICATION_ID, builder.build())
    }

    /** Clear the alert once the user has acted on it from the trampoline. */
    fun cancel(context: Context) {
        NotificationManagerCompat.from(context.applicationContext).cancel(NOTIFICATION_ID)
    }

    /** Body tap → the in-app "Check for updates" screen. */
    private fun openUpdateScreenIntent(context: Context): PendingIntent {
        val intent =
            Intent(context, CheckForUpdatesActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        return PendingIntent.getActivity(context, REQ_OPEN_SCREEN, intent, immutableFlags())
    }

    /** "View on GitHub" → release page in a browser. */
    private fun viewOnGitHubIntent(
        context: Context,
        releaseUrl: String,
    ): PendingIntent {
        val intent =
            Intent(Intent.ACTION_VIEW, Uri.parse(releaseUrl))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return PendingIntent.getActivity(context, REQ_VIEW_GITHUB, intent, immutableFlags())
    }

    /** Shared with [UpdateNotificationFlavorAction] so every action uses the same flags. */
    fun immutableFlags(): Int = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT

    private const val REQ_OPEN_SCREEN = 1
    private const val REQ_VIEW_GITHUB = 2

    /** Request code of the flavor action's PendingIntent (was the download action's). */
    const val REQ_FLAVOR_ACTION = 3
}
