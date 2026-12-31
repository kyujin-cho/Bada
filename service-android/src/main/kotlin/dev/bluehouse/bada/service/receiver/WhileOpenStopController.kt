/*
 * Copyright 2026 Bada contributors.
 *
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package dev.bluehouse.bada.service.receiver

import android.app.AlarmManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.os.SystemClock
import dev.bluehouse.bada.discovery.diagnostics.DiagnosticLog
import dev.bluehouse.bada.service.receiver.foreground.AppForegroundState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Runs the [ReceiveMode.WHILE_OPEN] stop countdown for
 * [ReceiverForegroundService] (#348): the timer, its backup alarm and the
 * foreground listener. The rule itself is [WhileOpenStopPolicy].
 *
 * Every method runs on the main thread. [reschedule] is called whenever one
 * of the policy's facts changes: a start request, a foreground change, an
 * inbound connection ending, the NFC wake window closing. The mode is read
 * there and again when the countdown ends, so a change of mode needs no
 * extra signal.
 */
internal class WhileOpenStopController(
    private val service: Service,
    private val scope: CoroutineScope,
    private val foregroundState: () -> AppForegroundState,
    private val liveConnections: () -> Int,
    private val nfcWakeWindowOpen: () -> Boolean,
    private val runOnMainThread: (() -> Unit) -> Unit,
    private val stopReceiver: () -> Unit,
) {
    private var job: Job? = null

    /** `elapsedRealtime` at which the running countdown began, or `null`. */
    private var countdownStartedAt: Long? = null
    private var foregroundSubscription: AppForegroundState.Subscription? = null

    /** Subscribe once to foreground changes so [reschedule] follows them. */
    fun watchForeground() {
        if (foregroundSubscription != null) return
        foregroundSubscription = foregroundState().addListener { reschedule() }
    }

    /** (Re)start or cancel the countdown from the current mode and foreground state. */
    fun reschedule() {
        job?.cancel()
        job = null
        cancelAlarm()
        val counting =
            WhileOpenStopPolicy.shouldCountDown(
                mode = ReceiverMasterSwitch.mode(service),
                isForeground = foregroundState().isForeground,
            )
        if (!counting) {
            countdownStartedAt = null
            return
        }
        countdownStartedAt = SystemClock.elapsedRealtime()
        job =
            scope.launch {
                delay(WhileOpenStopPolicy.GRACE_MILLIS)
                runOnMainThread { evaluate() }
            }
        // Some ROMs freeze the process once it leaves the screen, foreground
        // service or not (vivo OriginOS: nothing in the process ran for
        // minutes after HOME, so a 30 s delay never fired and the receiver,
        // with its notification, stayed). An alarm is delivered by the
        // system and thaws the process, so it backs the delay up.
        service.getSystemService(AlarmManager::class.java)?.set(
            AlarmManager.ELAPSED_REALTIME_WAKEUP,
            SystemClock.elapsedRealtime() + WhileOpenStopPolicy.GRACE_MILLIS + ALARM_MARGIN_MILLIS,
            alarmIntent(),
        )
    }

    /**
     * End of the countdown, reached from the delay or the backup alarm,
     * whichever runs first. A check that arrives with no countdown running,
     * or before it has run its length (a stale alarm), does nothing.
     */
    fun evaluate() {
        val startedAt = countdownStartedAt
        val ranItsLength =
            startedAt != null &&
                SystemClock.elapsedRealtime() - startedAt >= WhileOpenStopPolicy.GRACE_MILLIS
        val stop =
            ranItsLength &&
                WhileOpenStopPolicy.shouldStop(
                    mode = ReceiverMasterSwitch.mode(service),
                    isForeground = foregroundState().isForeground,
                    liveConnections = liveConnections(),
                    nfcWakeWindowOpen = nfcWakeWindowOpen(),
                )
        // Held back by a transfer or the NFC window: their ending calls
        // reschedule, which starts a new countdown.
        if (!stop) return
        DiagnosticLog.w(TAG, "while-open: no screen visible; stopping the receiver")
        stopReceiver()
    }

    /** Receiver teardown: drop the listener, the countdown and the alarm. */
    fun clear() {
        foregroundSubscription?.cancel()
        foregroundSubscription = null
        job = null
        countdownStartedAt = null
        cancelAlarm()
    }

    private fun alarmIntent(): PendingIntent =
        PendingIntent.getService(
            service,
            ALARM_REQUEST_CODE,
            Intent(service, service.javaClass).apply { action = ACTION_CHECK },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

    private fun cancelAlarm() {
        service.getSystemService(AlarmManager::class.java)?.cancel(alarmIntent())
    }

    companion object {
        /**
         * Action of the alarm that backs up the countdown. A plain
         * `startService`, answered by the service without `startForeground`.
         * Not exported (package-internal control intent).
         */
        const val ACTION_CHECK: String = "dev.bluehouse.bada.service.receiver.ACTION_WHILE_OPEN_CHECK"
        private const val ALARM_REQUEST_CODE: Int = 348

        /** The alarm trails the in-process delay so the delay wins when the process is awake. */
        private const val ALARM_MARGIN_MILLIS: Long = 2_000L
        private const val TAG: String = "BadaWhileOpen"
    }
}
