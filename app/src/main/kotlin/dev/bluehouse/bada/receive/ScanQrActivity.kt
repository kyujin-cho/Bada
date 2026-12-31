/*
 * Copyright 2026 Bada contributors.
 *
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package dev.bluehouse.bada.receive

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.widget.Space
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.content.ContextCompat
import dev.bluehouse.bada.R
import dev.bluehouse.bada.consent.ConsentTrampolineActivity
import dev.bluehouse.bada.databinding.ActivityScanQrBinding
import dev.bluehouse.bada.protocol.qr.QrScannedKey
import dev.bluehouse.bada.service.receiver.ReceiverForegroundService
import dev.bluehouse.bada.service.receiver.ReceiverMasterSwitch
import dev.bluehouse.bada.service.receiver.consent.ConsentIntents
import dev.bluehouse.bada.ui.theme.AppThemes
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * Receive by scanning the Quick Share QR code a sender shows (#20).
 *
 * Stock Android hands `https://quickshare.google/qrcode#key=...` to Quick
 * Share through Play services; without them (Huawei, Chinese-market phones)
 * the camera app opens the link in a browser, where it does nothing. This
 * screen scans the code with the camera (CameraX + ZXing, no Play services)
 * and also handles the link itself when another app opens it with Bada.
 * A Galaxy's Quick Share shows a different link
 * (`https://qr.quickshare.samsungcloud.com/<id>`); both kinds are accepted
 * here, see [QrScannedKey].
 *
 * A valid code starts [ReceiverForegroundService.startQrReceive]: the
 * receiver advertises the code's token over mDNS and the sender connects on
 * its own. A sender that proves it showed the code is accepted without a
 * prompt; any other one gets the usual consent prompt. A link (rather than a
 * scan) is only acted on after the user taps Receive, so another app cannot
 * make this device advertise without the user knowing.
 */
internal class ScanQrActivity : AppCompatActivity() {
    private lateinit var binding: ActivityScanQrBinding
    private var analysisExecutor: ExecutorService? = null
    private var cameraProvider: ProcessCameraProvider? = null

    /** Set once a code has started a receive session; later frames are ignored. */
    private var sessionStarted = false

    private val cameraPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) startCamera() else showStatus(R.string.scan_qr_camera_denied)
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        AppThemes.applyTo(this) // Settings > Theme; must precede super.onCreate().
        super.onCreate(savedInstanceState)
        binding = ActivityScanQrBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.scanQrCancel.setOnClickListener {
            if (sessionStarted) ReceiverForegroundService.cancelQrReceive(this)
            finish()
        }

        val link = intent?.dataString
        if (link != null && QrScannedKey.parse(link) != null) {
            confirmLink(link)
        } else if (checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            startCamera()
        } else {
            cameraPermission.launch(Manifest.permission.CAMERA)
        }
    }

    override fun onDestroy() {
        analysisExecutor?.shutdown()
        super.onDestroy()
    }

    /** Opened from a QR-code link: no camera, ask before advertising. */
    private fun confirmLink(link: String) {
        binding.scanQrPreview.visibility = View.GONE
        binding.scanQrViewfinder.visibility = View.GONE
        showStatus(R.string.scan_qr_link_body)
        showConfirm(R.string.scan_qr_receive) { startSession(link) }
    }

    private fun startCamera() {
        val executor = analysisExecutor ?: Executors.newSingleThreadExecutor().also { analysisExecutor = it }
        val future = ProcessCameraProvider.getInstance(this)
        future.addListener(
            {
                @Suppress("TooGenericExceptionCaught") // CameraX reports every bind failure this way.
                try {
                    val provider = future.get()
                    cameraProvider = provider
                    val preview =
                        Preview.Builder().build().also { it.surfaceProvider = binding.scanQrPreview.surfaceProvider }
                    val analysis =
                        ImageAnalysis
                            .Builder()
                            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                            .build()
                    val decoder = QrFrameDecoder()
                    analysis.setAnalyzer(executor) { image -> analyze(image, decoder) }
                    provider.unbindAll()
                    provider.bindToLifecycle(this, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis)
                } catch (e: Exception) {
                    Log.w(TAG, "camera start failed", e)
                    showStatus(R.string.scan_qr_camera_error)
                }
            },
            ContextCompat.getMainExecutor(this),
        )
    }

    /** Runs on [analysisExecutor]; hands a decoded code to the main thread. */
    private fun analyze(
        image: ImageProxy,
        decoder: QrFrameDecoder,
    ) {
        val text =
            image.use {
                val plane = it.planes[0]
                val buffer = plane.buffer
                val luma = ByteArray(buffer.remaining()).also(buffer::get)
                decoder.decode(luma, plane.rowStride, it.width, it.height)
            } ?: return
        runOnUiThread { onScanned(text) }
    }

    private fun onScanned(text: String) {
        if (sessionStarted || isFinishing) return
        if (QrScannedKey.parse(text.trim()) == null) {
            showStatus(R.string.scan_qr_not_quick_share)
            return
        }
        startSession(text.trim())
    }

    private fun startSession(url: String) {
        if (!ReceiverMasterSwitch.isEnabled(this)) {
            showStatus(R.string.scan_qr_master_off)
            return
        }
        sessionStarted = true
        cameraProvider?.unbindAll()
        ReceiverForegroundService.startQrReceive(this, url)
        Log.i(TAG, "QR receive session started")
        // Hand over to the regular receive sheet: it waits for the sender,
        // then shows the transfer's progress and result in place.
        startActivity(
            Intent(this, ConsentTrampolineActivity::class.java).apply {
                action = ConsentIntents.ACTION_OPEN_RECEIVE_SHEET
                putExtra(ConsentIntents.EXTRA_QR_WAITING, true)
                addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
            },
        )
        finish()
    }

    private fun showStatus(
        @StringRes text: Int,
    ) {
        binding.scanQrStatus.setText(text)
    }

    private fun showConfirm(
        @StringRes label: Int,
        onClick: () -> Unit,
    ) {
        binding.scanQrConfirm.setText(label)
        binding.scanQrConfirm.setOnClickListener { onClick() }
        binding.scanQrConfirm.visibility = View.VISIBLE
        // The Expressive theme turns the button row into a BadaButtonGroup, which
        // drops the Space, so it cannot be a required ViewBinding id.
        val row = binding.scanQrConfirm.parent as ViewGroup
        for (i in 0 until row.childCount) {
            row.getChildAt(i).takeIf { it is Space }?.visibility = View.VISIBLE
        }
    }

    private companion object {
        const val TAG = "BadaScanQr"
    }
}
