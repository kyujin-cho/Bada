/*
 * Copyright 2026 Bada contributors.
 *
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package dev.bluehouse.bada.ui.sheet

import android.content.Context
import android.view.Gravity
import android.view.animation.OvershootInterpolator
import android.widget.LinearLayout
import android.widget.TextView
import dev.bluehouse.bada.R
import dev.bluehouse.bada.protocol.endpoint.DeviceType
import dev.bluehouse.bada.ui.theme.AppThemes

/**
 * One discovered device in the
 * send sheet, rendered as a circular [RingProgressView] icon, the device
 * name below it, and a status line ("Connecting", "Sending"). Tapping
 * plays a bounce so the user sees the tap registered.
 *
 * [peerId] carries the discovered peer's stable identity so the host can
 * route this chip's click back through the unchanged selection path.
 * `peerNameLabel` is the centered peer-name label shown directly below the 64dp
 * circular device icon in both the external share sheet and the in-app send
 * screen. It renders up to two 13sp lines and inherits the activity theme's
 * primary text color, keeping it dark in day mode and light in night mode.
 * [SendPeerPickerController] creates the view whenever discovery renders a
 * connectable peer; the disc icon reflects [deviceType] via
 * [iconResIdFor] (#277). [DeviceIconViewSourceTest] guards the
 * no-hardcoded-color contract; rendered day/night behavior still requires
 * an on-device UI check.
 *
 * Programmatic custom view: dp sizes, text sizes, and ARGB colour components are
 * inherently numeric layout constants, so MagicNumber is suppressed.
 */
@Suppress("MagicNumber")
public class DeviceIconView(
    context: Context,
    public val peerId: String,
    name: String,
    /** Advertised device type; drives the disc icon via [iconResIdFor]. Defaults to UNKNOWN. */
    deviceType: DeviceType = DeviceType.UNKNOWN,
) : LinearLayout(context) {
    private val ring: RingProgressView
    private val peerNameLabel: TextView
    private val statusView: TextView

    init {
        val d = context.resources.displayMetrics.density
        orientation = VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        // Make each peer chip explicitly keyboard / D-Pad focusable across all
        // supported API levels and show a rounded focus ring only when focused
        // (transparent in touch mode, so touchscreen appearance is unchanged, #363).
        isFocusable = true
        isClickable = true
        background = context.getDrawable(R.drawable.device_icon_focus_background)
        val pad = (8 * d).toInt()
        setPadding(pad, pad, pad, pad)

        ring = RingProgressView(context)
        ring.setIconResId(iconResIdFor(deviceType))
        val size = (64 * d).toInt()
        addView(ring, LayoutParams(size, size))

        // peerNameLabel — stationary, borderless peer-name text centered 6dp
        // below the blue 64dp device circle in both send pickers. Discovery
        // supplies the visible device name; the label itself has no tap action
        // or animation. Its TextView default must retain Theme.Bada's stateful
        // day/night text color, so do not replace it with a fixed ARGB value.
        peerNameLabel =
            TextView(context).apply {
                text = name
                textSize = 13f
                gravity = Gravity.CENTER
                setPadding(0, (6 * d).toInt(), 0, 0)
                maxLines = 2
                ellipsize = android.text.TextUtils.TruncateAt.END
            }
        addView(peerNameLabel, LayoutParams((96 * d).toInt(), LayoutParams.WRAP_CONTENT))

        // Bada keeps its fixed blue; the Expressive theme uses its primary
        // color, wallpaper colors included, like RoundedProgressBar.
        statusView =
            TextView(context).apply {
                setTextColor(
                    if (AppThemes.isExpressive(context)) {
                        AppThemes.color(context, androidx.appcompat.R.attr.colorPrimary)
                    } else {
                        STATUS_COLOR
                    },
                )
                textSize = 11f
                gravity = Gravity.CENTER
            }
        addView(statusView)
    }

    /** Bounce the icon to acknowledge a tap. */
    public fun bounce() {
        ring
            .animate()
            .scaleX(BOUNCE_DOWN_SCALE)
            .scaleY(BOUNCE_DOWN_SCALE)
            .setDuration(BOUNCE_DOWN_MS)
            .withEndAction {
                ring
                    .animate()
                    .scaleX(1f)
                    .scaleY(1f)
                    .setInterpolator(OvershootInterpolator(BOUNCE_TENSION))
                    .setDuration(BOUNCE_UP_MS)
                    .start()
            }.start()
    }

    /** Transfer complete: icon morphs to a green check, with a little bounce. */
    public fun complete() {
        ring.setComplete()
        bounce()
    }

    public fun setStatus(status: String?) {
        statusView.text = status ?: ""
    }

    public fun setProgress(percent: Int) {
        ring.setProgress(percent)
    }

    public fun setName(name: String) {
        peerNameLabel.text = name
    }

    public companion object {
        private const val STATUS_COLOR = 0xFF0A84FF.toInt()
        private const val BOUNCE_DOWN_SCALE = 0.82f
        private const val BOUNCE_DOWN_MS = 90L
        private const val BOUNCE_UP_MS = 320L
        private const val BOUNCE_TENSION = 3.5f

        /**
         * Maps the peer's advertised device type to the icon resource
         * drawn inside the ring (#277). The wire field only lets us
         * distinguish computer vs phone/tablet; CAR / FOLDABLE / XR
         * would need their own drawables and fall back to the
         * smartphone glyph together with UNKNOWN for now.
         */
        internal fun iconResIdFor(deviceType: DeviceType): Int =
            when (deviceType) {
                DeviceType.LAPTOP -> R.drawable.ic_device_laptop_24
                DeviceType.TABLET -> R.drawable.ic_device_tablet_24
                else -> R.drawable.ic_device_smartphone_24
            }
    }
}
