// Copyright 2026 Bada contributors. Licensed under Apache-2.0.
@file:Suppress("MagicNumber", "TooGenericExceptionCaught", "ReturnCount")

package dev.bluehouse.bada.appclip

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import androidx.core.content.ContextCompat
import com.google.location.nearby.connections.proto.OfflineWireFormatsProto.PayloadTransferFrame.PayloadHeader
import dev.bluehouse.bada.R
import dev.bluehouse.bada.discovery.wifi.hotspot.AndroidLocalOnlyHotspotController
import dev.bluehouse.bada.discovery.wifi.hotspot.HotspotReservation
import dev.bluehouse.bada.service.downloads.DownloadsWriterFactory
import dev.bluehouse.bada.service.downloads.MediaStoreDownloadsFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.security.SecureRandom
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Purpose: foreground owner of Receive from iPhone, using Bada's hotspot and save-destination owners.
 * Invocation: the receive Activity starts, accepts, retries or stops this non-exported service.
 * Contract: one attempt per service; main-thread state, IO-only sockets/files, retained state on rotation,
 * redacted notifications, generation-checked terminal gate, and idempotent cancellation/cleanup.
 * A late hotspot reservation is released even when the user stopped during platform acquisition.
 * Verification: Android build/protocol tests; signed iOS/hotspot/NFC transfer is a physical-device gate.
 */
public class AppClipHostService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val active = AtomicBoolean(true)
    private var generation = 0L
    private var started = false
    private var startedAt = 0L
    private var worker: Job? = null
    private var expiry: Job? = null
    private var reservation: HotspotReservation? = null
    private var bootstrap: AppClipBootstrapServer? = null
    private var peer: AppClipBootstrapResult? = null
    private var client: AppClipDownloadClient? = null
    private var factory: MediaStoreDownloadsFactory? = null
    private var offer: AppClipOffer? = null
    private val saved = mutableSetOf<String>()
    private val sessionId = ByteArray(16).also(SecureRandom()::nextBytes)
    private val key = ByteArray(32).also(SecureRandom()::nextBytes)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(
        intent: Intent?,
        flags: Int,
        startId: Int,
    ): Int {
        when (intent?.action) {
            START -> if (!started) begin()
            ACCEPT -> receive()
            else -> finishSession(AppClipState(), notifyPeer = true)
        }
        return START_NOT_STICKY
    }

    @Suppress("LongMethod") // Keep the ordered acquisition/ownership transaction visible in one method.
    private fun begin() {
        started = true
        startedAt = SystemClock.elapsedRealtime()
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, "Receive from iPhone", NotificationManager.IMPORTANCE_LOW),
        )
        val notification = notification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
        } else {
            startForeground(NOTIFICATION, notification)
        }
        AppClipSession.publish(AppClipState(AppClipPhase.STARTING, "Starting the private Wi-Fi connection…"))
        try {
            AppClipProtocol.validateInvocationBaseUrl(getString(R.string.app_clip_invocation_base_url))
        } catch (_: Exception) {
            fail("The iOS App Clip link has not been configured for this build.")
            return
        }
        val attempt = generation
        worker =
            scope.launch {
                try {
                    // Do not lose an OS reservation at a coroutine cancellation boundary.
                    val owned =
                        withContext(NonCancellable + Dispatchers.IO) {
                            AndroidLocalOnlyHotspotController(
                                applicationContext,
                                requireNewAddress = true,
                                onHotspotStopped = {
                                    scope.launch {
                                        // An authoritative user/platform stop follows explicit cancellation teardown.
                                        finishSession(
                                            AppClipState(message = "The private hotspot stopped. Start again."),
                                        )
                                    }
                                },
                            ).start()
                                .also { reservation = it }
                        }
                    if (!active.get() || generation != attempt) {
                        withContext(NonCancellable + Dispatchers.IO) { owned?.teardown?.invoke() }
                        return@launch
                    }
                    if (owned == null) {
                        fail(
                            "The private hotspot could not start. Check Wi-Fi, Location and nearby-device permissions.",
                        )
                        return@launch
                    }
                    reservation = owned
                    val credentials = owned.credentials
                    val server =
                        withContext(Dispatchers.IO) {
                            AppClipBootstrapServer(
                                sessionId,
                                key,
                                owned.serverSocket,
                                onAccepted = ::connected,
                                onFatalError = {
                                    scope.launch { fail("The private connection stopped. Start again.") }
                                },
                            ).also { bootstrap = it }
                        }
                    AppClipSession.invocationUrl =
                        AppClipProtocol.buildInvocationUrl(
                            getString(R.string.app_clip_invocation_base_url),
                            sessionId,
                            key,
                            credentials.ssid,
                            credentials.passphrase,
                            listOf(credentials.gateway),
                            server.port,
                            "Bada",
                        )
                    AppClipSession.publish(
                        AppClipState(AppClipPhase.READY, "Tap the unlocked iPhone or scan this QR code."),
                    )
                    expireAfter(READY_MILLIS)
                } catch (_: Exception) {
                    if (active.get()) fail("The private connection could not be prepared. Start again.")
                }
            }
    }

    private fun connected(value: AppClipBootstrapResult) {
        scope.launch {
            if (!active.get() || peer != null) return@launch
            peer = value
            AppClipSession.invocationUrl = null
            expiry?.cancel()
            AppClipSession.publish(AppClipState(AppClipPhase.STARTING, "Reading the iPhone's file offer…"))
            val gateway = reservation?.credentials?.gateway ?: return@launch fail("The private network stopped.")
            val transport = AppClipDownloadClient(value, gateway)
            client = transport
            expireAfter(APPROVAL_MILLIS)
            worker =
                scope.launch {
                    try {
                        val incoming = withContext(Dispatchers.IO) { transport.prepare() }
                        if (!active.get()) return@launch
                        offer = incoming
                        AppClipSession.publish(
                            AppClipState(
                                AppClipPhase.OFFER,
                                "${incoming.files.size} item(s) offered by iPhone.",
                                incoming,
                            ),
                        )
                    } catch (_: Exception) {
                        if (active.get()) fail("The iPhone's offer could not be read. Keep it open and start again.")
                    }
                }
        }
    }

    @Suppress("CyclomaticComplexMethod") // Receive/commit/retry branches preserve per-file disposal semantics.
    private fun receive() {
        if (worker?.isActive == true || !active.get()) return
        val incoming = offer ?: return
        val transport = client ?: return
        expiry?.cancel()
        val attempt = generation
        AppClipSession.publish(AppClipState(AppClipPhase.RECEIVING, "Receiving…", incoming))
        worker =
            scope.launch {
                try {
                    withContext(Dispatchers.IO) {
                        val destinations =
                            factory ?: DownloadsWriterFactory.create(applicationContext).also { factory = it }
                        var received = incoming.files.filter { it.id in saved }.sumOf { it.size }
                        for (file in incoming.files.filter { it.id !in saved }) {
                            val id = SecureRandom().nextLong()
                            val header =
                                PayloadHeader
                                    .newBuilder()
                                    .setId(
                                        id,
                                    ).setFileName(file.name)
                                    .setTotalSize(file.size)
                                    .build()
                            val previous = received
                            try {
                                destinations.open(header).use { output ->
                                    transport.download(incoming, file, output) { bytes ->
                                        scope.launch {
                                            if (active.get() && generation == attempt) {
                                                AppClipSession.publish(
                                                    AppClipState(
                                                        AppClipPhase.RECEIVING,
                                                        "Receiving…",
                                                        incoming,
                                                        previous + bytes,
                                                    ),
                                                )
                                            }
                                        }
                                    }
                                }
                                check(destinations.commit(id)) { "Destination was not committed" }
                                saved += file.id
                                received += file.size
                            } catch (error: Exception) {
                                destinations.abort(id)
                                throw error
                            }
                        }
                        transport.acknowledge(incoming)
                    }
                    if (active.get()) {
                        finishSession(
                            AppClipState(AppClipPhase.COMPLETED, "All items saved.", incoming, incoming.totalBytes),
                        )
                    }
                } catch (_: Exception) {
                    if (active.get()) {
                        val message =
                            if (saved.size == incoming.files.size) {
                                "Files saved. Retry to confirm completion on the iPhone."
                            } else {
                                "The transfer stopped. Keep the iPhone open and retry; " +
                                    "saved files will not be duplicated."
                            }
                        AppClipSession.publish(AppClipState(AppClipPhase.RETRY, message, incoming))
                        expireAfter(READY_MILLIS)
                    }
                }
            }
    }

    private fun expireAfter(window: Long) {
        expiry?.cancel()
        val attempt = generation
        expiry =
            scope.launch {
                delay(window)
                if (active.get() && generation == attempt) fail("This private session expired. Start again.")
            }
    }

    /** Central failure gate: transient setup states get a full ten seconds from operation start. */
    private fun fail(message: String) {
        val attempt = generation
        scope.launch {
            delay((SETTLE_MILLIS - (SystemClock.elapsedRealtime() - startedAt)).coerceAtLeast(0))
            if (active.get() &&
                generation == attempt
            ) {
                finishSession(AppClipState(AppClipPhase.FAILED, message), notifyPeer = true)
            }
        }
    }

    @Suppress("ComplexCondition") // Cancellation notification requires all four authenticated session inputs.
    private fun finishSession(
        finalState: AppClipState,
        notifyPeer: Boolean = false,
    ) {
        if (!active.compareAndSet(true, false)) return
        generation++
        AppClipSession.invocationUrl = null
        expiry?.cancel()
        val currentWorker = worker
        val remote = peer
        val gateway = reservation?.credentials?.gateway
        val incoming = offer
        client?.close()
        AppClipSession.publish(finalState)
        scope.launch(NonCancellable) {
            currentWorker?.cancelAndJoin()
            withContext(Dispatchers.IO) {
                if (notifyPeer && remote != null && gateway != null && incoming != null) {
                    runCatching { AppClipDownloadClient(remote, gateway).use { it.decline(incoming) } }
                }
                runCatching { bootstrap?.close() }
                runCatching { factory?.abortAll() }
                runCatching { reservation?.teardown?.invoke() }
                sessionId.fill(0)
                key.fill(0)
            }
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    private fun notification(): Notification {
        val show =
            PendingIntent.getActivity(
                this,
                0,
                Intent(this, AppClipReceiveActivity::class.java),
                PendingIntent.FLAG_IMMUTABLE,
            )
        val stop =
            PendingIntent.getService(
                this,
                1,
                Intent(this, AppClipHostService::class.java).setAction(STOP),
                PendingIntent.FLAG_IMMUTABLE,
            )
        return Notification
            .Builder(this, CHANNEL)
            .setContentTitle("Receive from iPhone")
            .setContentText("Private transfer active. Tap to open Bada.")
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentIntent(show)
            .setOngoing(true)
            .addAction(0, "Stop", stop)
            .build()
    }

    override fun onDestroy() {
        if (active.get()) finishSession(AppClipState())
        // Cleanup remains in NonCancellable and owns any late reservation; ordinary children stop here.
        scope.cancel()
        super.onDestroy()
    }

    public companion object {
        private const val START = "dev.bluehouse.bada.appclip.START"
        private const val ACCEPT = "dev.bluehouse.bada.appclip.ACCEPT"
        private const val STOP = "dev.bluehouse.bada.appclip.STOP"
        private const val CHANNEL = "bada_app_clip"
        private const val NOTIFICATION = 4721
        private const val READY_MILLIS = 600_000L
        private const val APPROVAL_MILLIS = 120_000L
        private const val SETTLE_MILLIS = 10_000L

        public fun start(context: Context) {
            ContextCompat.startForegroundService(
                context,
                Intent(context, AppClipHostService::class.java).setAction(START),
            )
        }

        public fun accept(context: Context) {
            context.startService(Intent(context, AppClipHostService::class.java).setAction(ACCEPT))
        }

        public fun stop(context: Context) {
            context.startService(Intent(context, AppClipHostService::class.java).setAction(STOP))
        }
    }
}
