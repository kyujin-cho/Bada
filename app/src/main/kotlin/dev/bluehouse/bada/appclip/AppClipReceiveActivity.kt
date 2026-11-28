// Copyright 2026 Bada contributors. Licensed under Apache-2.0.
@file:Suppress("MagicNumber", "ReturnCount")

package dev.bluehouse.bada.appclip

import android.Manifest
import android.content.ComponentName
import android.content.pm.PackageManager
import android.nfc.NfcAdapter
import android.nfc.cardemulation.CardEmulation
import android.os.Build
import android.os.Bundle
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import dev.bluehouse.bada.R
import dev.bluehouse.bada.nfc.BadaNdefApduService
import dev.bluehouse.bada.send.QrBitmapRenderer
import dev.bluehouse.bada.ui.theme.AppThemes
import kotlinx.coroutines.launch

/**
 * Purpose: Receive from iPhone entry, permission prompts, QR invitation, consent and retry UI.
 * Invocation: extra full-width button below the Send/Receive tab's existing file/folder row.
 * Visual: themed title/status, centered black-on-white square QR, horizontal progress, Start/Accept/Decline/Retry/Stop.
 * Contract: observes process-only host state across rotation; secure window prevents invitation capture;
 * foreground NFC preference selects the existing NDEF service and is released on pause.
 * Verification: Android build and Activity UI tests; actual NFC/hotspot/iPhone acceptance is separate.
 */
public class AppClipReceiveActivity : AppCompatActivity() {
    private lateinit var status: TextView
    private lateinit var qr: ImageView
    private lateinit var progress: ProgressBar
    private lateinit var start: Button
    private lateinit var accept: Button
    private lateinit var stop: Button
    private var shownUrl: String? = null
    private val permissions =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
            if (result.values.all { it }) startHost() else status.setText(R.string.app_clip_permissions_denied)
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        AppThemes.applyTo(this)
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        title = getString(R.string.app_clip_title)
        val body =
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                val padding = (24 * resources.displayMetrics.density).toInt()
                setPadding(padding, padding, padding, padding)
            }
        setContentView(ScrollView(this).apply { addView(body) })
        status = TextView(this).apply { textSize = 18f }
        qr =
            ImageView(this).apply {
                contentDescription = getString(R.string.app_clip_qr_description)
                visibility = View.GONE
            }
        progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply { max = 1000 }
        start =
            Button(this).apply {
                setText(R.string.app_clip_start)
                setOnClickListener { requestStart() }
            }
        accept =
            Button(this).apply {
                setText(R.string.app_clip_accept)
                setOnClickListener { AppClipHostService.accept(this@AppClipReceiveActivity) }
            }
        stop =
            Button(this).apply {
                setText(R.string.app_clip_stop)
                setOnClickListener { AppClipHostService.stop(this@AppClipReceiveActivity) }
            }
        listOf(status, qr, progress, start, accept, stop).forEach { body.addView(it) }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                AppClipSession.state.collect(::render)
            }
        }
    }

    private fun requestStart() {
        try {
            AppClipProtocol.validateInvocationBaseUrl(getString(R.string.app_clip_invocation_base_url))
        } catch (
            @Suppress("TooGenericExceptionCaught") _: Exception,
        ) {
            status.setText(R.string.app_clip_configuration_required)
            return
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            status.setText(R.string.app_clip_android_required)
            return
        }
        val needed =
            mutableListOf(
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    Manifest.permission.NEARBY_WIFI_DEVICES
                } else {
                    Manifest.permission.ACCESS_FINE_LOCATION
                },
            )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) needed += Manifest.permission.POST_NOTIFICATIONS
        if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.P) needed += Manifest.permission.WRITE_EXTERNAL_STORAGE
        val missing =
            needed
                .filter {
                    ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
                }.toMutableList()
        // Contract: Android 12 requires the pair even when coarse was previously granted.
        if (Build.VERSION.SDK_INT in Build.VERSION_CODES.S until Build.VERSION_CODES.TIRAMISU &&
            Manifest.permission.ACCESS_FINE_LOCATION in missing
        ) {
            missing += Manifest.permission.ACCESS_COARSE_LOCATION
        }
        if (missing.isEmpty()) startHost() else permissions.launch(missing.toTypedArray())
    }

    private fun startHost() {
        try {
            AppClipHostService.start(this)
        } catch (_: IllegalStateException) {
            status.setText(R.string.app_clip_start_failed)
        } catch (_: SecurityException) {
            status.setText(R.string.app_clip_permissions_denied)
        }
    }

    @Suppress("CyclomaticComplexMethod") // One branch for each visible phase, progress and offer state.
    private fun render(state: AppClipState) {
        status.text =
            buildString {
                append(state.message)
                state.offer?.let { offered ->
                    append("\n\n")
                    offered.files.take(10).forEach { append(it.name).append("\n") }
                    if (offered.files.size > 10) append("…\n")
                    append(offered.totalBytes).append(" bytes")
                }
            }
        val url = AppClipSession.invocationUrl
        if (url != shownUrl) {
            shownUrl = url
            if (url == null) {
                qr.setImageDrawable(null)
            } else {
                val side = minOf(resources.displayMetrics.widthPixels, resources.displayMetrics.heightPixels) * 3 / 4
                qr.setImageBitmap(QrBitmapRenderer.render(url, side))
            }
        }
        qr.visibility = if (url == null) View.GONE else View.VISIBLE
        progress.visibility = if (state.phase == AppClipPhase.RECEIVING) View.VISIBLE else View.GONE
        progress.progress =
            state.offer
                ?.totalBytes
                ?.takeIf { it > 0 }
                ?.let { (state.received * 1000 / it).toInt() } ?: 0
        start.visibility =
            if (state.phase in
                listOf(AppClipPhase.IDLE, AppClipPhase.FAILED, AppClipPhase.COMPLETED)
            ) {
                View.VISIBLE
            } else {
                View.GONE
            }
        accept.visibility =
            if (state.phase in listOf(AppClipPhase.OFFER, AppClipPhase.RETRY)) View.VISIBLE else View.GONE
        accept.setText(if (state.phase == AppClipPhase.RETRY) R.string.app_clip_retry else R.string.app_clip_accept)
        stop.visibility = if (start.visibility == View.VISIBLE) View.GONE else View.VISIBLE
        stop.setText(if (state.phase == AppClipPhase.OFFER) R.string.app_clip_decline else R.string.app_clip_stop)
    }

    override fun onResume() {
        super.onResume()
        val adapter = NfcAdapter.getDefaultAdapter(this) ?: return
        if (!packageManager.hasSystemFeature(PackageManager.FEATURE_NFC_HOST_CARD_EMULATION)) return
        runCatching {
            CardEmulation
                .getInstance(
                    adapter,
                ).setPreferredService(this, ComponentName(this, BadaNdefApduService::class.java))
        }
    }

    override fun onPause() {
        NfcAdapter.getDefaultAdapter(this)?.let { adapter ->
            if (packageManager.hasSystemFeature(PackageManager.FEATURE_NFC_HOST_CARD_EMULATION)) {
                runCatching { CardEmulation.getInstance(adapter).unsetPreferredService(this) }
            }
        }
        super.onPause()
    }

    override fun onDestroy() {
        if (isFinishing &&
            !isChangingConfigurations &&
            AppClipSession.state.value.phase !in listOf(AppClipPhase.IDLE, AppClipPhase.COMPLETED, AppClipPhase.FAILED)
        ) {
            AppClipHostService.stop(this)
        }
        shownUrl = null
        super.onDestroy()
    }
}
