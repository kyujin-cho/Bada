/*
 * Copyright 2026 Bada contributors.
 *
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package dev.bluehouse.bada.send

import android.app.KeyguardManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import dev.bluehouse.bada.R
import dev.bluehouse.bada.protocol.connection.ReceivedItem
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction

/** A successfully completed, explicitly enabled single-link receive. */
internal object ReceivedUrlForwarding {
    private const val CHANNEL = "bada_received_url"
    private const val MAX_TEXT_BYTES = 8192
    private const val NOTIFICATION_ID = 0x4255524c

    fun onCompleted(context: Context, items: List<ReceivedItem>) {
        val text = items.singleOrNull() as? ReceivedItem.Text ?: return
        if (text.data.size > MAX_TEXT_BYTES) return
        val decoded = runCatching {
            Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(text.data)).toString()
        }.getOrNull() ?: return
        val url = LocalShareForwarding.sharedUrl(decoded) ?: return
        val destination = LocalShareForwarding.destination(LocalShareForwarding.template(context), url) ?: return
        val open = Intent(Intent.ACTION_VIEW, Uri.parse(destination))
            .addCategory(Intent.CATEGORY_BROWSABLE)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

        // Background activity starts may be silently blocked by Android.
        // Always retain a tap-to-open notification for a background receive.
        val foreground = ProcessLifecycleOwner.get().lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
        val locked = context.getSystemService(KeyguardManager::class.java)?.isDeviceLocked == true
        if (!foreground || locked) postOpenNotification(context, open)
        if (!locked) {
            val launched = runCatching { context.startActivity(open) }.isSuccess
            if (!launched && foreground) postOpenNotification(context, open)
        }
    }

    @android.annotation.SuppressLint("MissingPermission")
    private fun postOpenNotification(context: Context, open: Intent) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.getSystemService(NotificationManager::class.java)?.createNotificationChannel(
                NotificationChannel(CHANNEL, context.getString(R.string.local_forwarding_title), NotificationManager.IMPORTANCE_HIGH),
            )
        }
        val pending = PendingIntent.getActivity(
            context, NOTIFICATION_ID, open,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle(context.getString(R.string.local_forwarding_received))
            .setContentText(context.getString(R.string.local_forwarding_open))
            .setContentIntent(pending)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .build()
        runCatching { NotificationManagerCompat.from(context).notify(NOTIFICATION_ID, notification) }
    }
}
