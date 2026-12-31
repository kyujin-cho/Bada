/*
 * Copyright 2026 Bada contributors.
 *
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package dev.bluehouse.bada.ui.sheet

import android.app.Application
import android.content.ComponentName
import android.content.Context
import android.content.pm.ActivityInfo
import android.graphics.drawable.StateListDrawable
import android.os.Looper
import android.view.FocusFinder
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.appcompat.app.AppCompatActivity
import dev.bluehouse.bada.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File

/**
 * Regression guards for D-Pad and keyboard arrow-key focus navigation on
 * the consent sheet (`ConsentTrampolineActivity`) and send sheet
 * (`SendActivity`) (#363).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class SheetDpadFocusNavigationTest {
    @Test
    fun `consent sheet scrim and container stay out of D-Pad focus order`() {
        for (theme in listOf(R.style.Theme_Bada_ReceiveSheet, R.style.Theme_Bada_Expressive_ReceiveSheet)) {
            val activity = hostActivity(theme)
            val root = activity.layoutInflater.inflate(R.layout.activity_consent_trampoline, null) as FrameLayout
            val scrim = root.findViewById<View>(R.id.consent_sheet_scrim)
            val sheet = root.findViewById<DraggableSheetLayout>(R.id.consent_sheet)

            // Mirror ConsentTrampolineActivity.wireBottomSheet().
            scrim.setOnClickListener { }
            scrim.isFocusable = false
            scrim.isFocusableInTouchMode = false

            assertTrue("Scrim must remain clickable for touch-outside dismiss.", scrim.isClickable)
            assertFalse("Scrim must not steal D-Pad / keyboard focus.", scrim.isFocusable)
            assertTrue("Sheet card must consume stray taps.", sheet.isClickable)
            assertFalse("Sheet container must not steal D-Pad / keyboard focus.", sheet.isFocusable)
            assertEquals(ViewGroup.FOCUS_AFTER_DESCENDANTS, sheet.descendantFocusability)

            val host = layoutInNonTouchHost(activity, root, widthDp = 411, heightDp = 891)

            val focusables = ArrayList<View>()
            host.addFocusables(focusables, View.FOCUS_FORWARD, View.FOCUSABLES_ALL)
            assertFalse("Scrim must not appear in focusables.", scrim in focusables)
            assertFalse("Sheet container must not appear in focusables.", sheet in focusables)

            val reject = root.findViewById<View>(R.id.consent_reject_button)
            val accept = root.findViewById<View>(R.id.consent_accept_button)
            assertTrue("Reject button must be focusable.", reject in focusables)
            assertTrue("Accept button must be focusable.", accept in focusables)

            val finder = FocusFinder.getInstance()
            assertSame(
                "Right from Reject must focus Accept.",
                accept,
                finder.findNextFocus(host, reject, View.FOCUS_RIGHT),
            )
            assertSame(
                "Left from Accept must focus Reject.",
                reject,
                finder.findNextFocus(host, accept, View.FOCUS_LEFT),
            )
            assertNotEquals(
                "Up from Reject must not land on scrim.",
                scrim,
                finder.findNextFocus(host, reject, View.FOCUS_UP),
            )
            assertNotEquals(
                "Up from Reject must not land on sheet.",
                sheet,
                finder.findNextFocus(host, reject, View.FOCUS_UP),
            )
            assertNotEquals(
                "Down from Accept must not land on scrim.",
                scrim,
                finder.findNextFocus(host, accept, View.FOCUS_DOWN),
            )
            assertNotEquals(
                "Down from Accept must not land on sheet.",
                sheet,
                finder.findNextFocus(host, accept, View.FOCUS_DOWN),
            )
        }
    }

    @Test
    fun `send sheet scrim and container stay out of D-Pad focus order in portrait and landscape`() {
        for (qualifiers in listOf("notnight", "land")) {
            RuntimeEnvironment.setQualifiers(qualifiers)
            val isLand = qualifiers == "land"
            for (theme in listOf(R.style.Theme_Bada_SendSheet, R.style.Theme_Bada_Expressive_SendSheet)) {
                val activity = hostActivity(theme)
                val root = activity.layoutInflater.inflate(R.layout.activity_send, null) as FrameLayout
                val scrim = root.findViewById<View>(R.id.send_sheet_scrim)
                val sheet = root.findViewById<DraggableSheetLayout>(R.id.send_sheet)

                // Mirror SendActivity.wireBottomSheet().
                scrim.setOnClickListener { }
                scrim.isFocusable = false
                scrim.isFocusableInTouchMode = false

                assertTrue("Send scrim must remain clickable for touch-outside dismiss.", scrim.isClickable)
                assertFalse("Send scrim must not steal D-Pad / keyboard focus.", scrim.isFocusable)
                assertTrue("Send sheet must consume stray taps.", sheet.isClickable)
                assertFalse("Send sheet container must not steal D-Pad / keyboard focus.", sheet.isFocusable)
                assertEquals(ViewGroup.FOCUS_AFTER_DESCENDANTS, sheet.descendantFocusability)

                val peerList = root.findViewById<FlowLayout>(R.id.send_peer_list)
                val peerOne = DeviceIconView(activity, "peer-1", "Pixel 9")
                val peerTwo = DeviceIconView(activity, "peer-2", "Galaxy S25")
                peerList.addView(peerOne)
                peerList.addView(peerTwo)

                val host =
                    layoutInNonTouchHost(
                        activity = activity,
                        root = root,
                        widthDp = if (isLand) 891 else 411,
                        heightDp = if (isLand) 411 else 891,
                    )

                val focusables = ArrayList<View>()
                host.addFocusables(focusables, View.FOCUS_FORWARD, View.FOCUSABLES_ALL)
                assertFalse("Send scrim must not appear in focusables.", scrim in focusables)
                assertFalse("Send sheet container must not appear in focusables.", sheet in focusables)
                assertTrue("First peer must appear in focusables.", peerOne in focusables)
                assertTrue("Second peer must appear in focusables.", peerTwo in focusables)

                val finder = FocusFinder.getInstance()
                assertSame(
                    "Right from first peer must reach second peer.",
                    peerTwo,
                    finder.findNextFocus(host, peerOne, View.FOCUS_RIGHT),
                )
                assertSame(
                    "Left from second peer must reach first peer.",
                    peerOne,
                    finder.findNextFocus(host, peerTwo, View.FOCUS_LEFT),
                )

                val downTarget = finder.findNextFocus(host, peerOne, View.FOCUS_DOWN)
                assertNotEquals("Down from peer must not land on scrim.", scrim, downTarget)
                assertNotEquals("Down from peer must not land on sheet.", sheet, downTarget)

                val cancel = root.findViewById<View>(R.id.send_cancel_button)
                assertTrue("Cancel button must appear in focusables.", cancel in focusables)
                val upFromCancel = finder.findNextFocus(host, cancel, View.FOCUS_UP)
                assertNotEquals("Up from Cancel must not land on scrim.", scrim, upFromCancel)
                assertNotEquals("Up from Cancel must not land on sheet.", sheet, upFromCancel)
            }
        }
    }

    @Test
    fun `device icon view is focusable and exposes a distinct focused drawable state`() {
        val activity = hostActivity(R.style.Theme_Bada_SendSheet)
        val icon = DeviceIconView(activity, "peer-1", "Pixel 9")

        assertTrue("DeviceIconView must be explicitly focusable for D-Pad navigation.", icon.isFocusable)
        assertTrue("DeviceIconView must be clickable.", icon.isClickable)
        assertFalse("DeviceIconView must stay non-focusable in touch mode.", icon.isFocusableInTouchMode)
        assertEquals("DeviceIconView must keep its 3 child views unchanged.", 3, icon.childCount)

        val background = icon.background as? StateListDrawable
        assertTrue("DeviceIconView should use a StateListDrawable focus background.", background != null)
        background!!.state = intArrayOf()
        val unfocusedDrawable = background.current
        background.state = intArrayOf(android.R.attr.state_focused)
        val focusedDrawable = background.current
        assertNotEquals(
            "Focused state must render a distinct indicator from the transparent unfocused state.",
            unfocusedDrawable,
            focusedDrawable,
        )
    }

    @Test
    fun `custom button and chip drawables declare a state_focused indicator`() {
        val drawables =
            listOf(
                "btn_frosted_background.xml",
                "btn_frosted_outline_background.xml",
                "qr_button_subtle_background.xml",
                "btn_banner_action_background.xml",
                "btn_visibility_on_background.xml",
                "m3e_tonal_button_background.xml",
                "m3e_icon_button_background.xml",
                "device_icon_focus_background.xml",
                "text_link_focus_background.xml",
            )
        val missing =
            drawables.filter { name ->
                val file = File("src/main/res/drawable/$name")
                !file.exists() || !file.readText().contains("android:state_focused=\"true\"")
            }
        assertTrue(
            "These custom interactive drawables must declare android:state_focused=\"true\" (#363): $missing",
            missing.isEmpty(),
        )
    }

    private fun layoutInNonTouchHost(
        activity: AppCompatActivity,
        root: ViewGroup,
        widthDp: Int,
        heightDp: Int,
    ): ViewGroup {
        val density = activity.resources.displayMetrics.density
        val widthPx = (widthDp * density).toInt()
        val heightPx = (heightDp * density).toInt()
        val host =
            NonTouchModeHost(activity).apply {
                addView(root, FrameLayout.LayoutParams(widthPx, heightPx))
            }
        activity.setContentView(host)
        host.measure(
            View.MeasureSpec.makeMeasureSpec(widthPx, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(heightPx, View.MeasureSpec.EXACTLY),
        )
        host.layout(0, 0, widthPx, heightPx)
        shadowOf(Looper.getMainLooper()).idle()
        return host
    }

    private class NonTouchModeHost(
        context: Context,
    ) : FrameLayout(context) {
        override fun isInTouchMode(): Boolean = false
    }

    private fun hostActivity(theme: Int): AppCompatActivity {
        val application = RuntimeEnvironment.getApplication()
        val component = ComponentName(application, FocusTestHostActivity::class.java)
        shadowOf(application.packageManager).addOrUpdateActivity(
            ActivityInfo().apply {
                name = component.className
                packageName = component.packageName
                this.theme = theme
            },
        )
        return Robolectric.buildActivity(FocusTestHostActivity::class.java).create().get()
    }
}

/** Bare host activity for [SheetDpadFocusNavigationTest]; exists only on the test classpath. */
class FocusTestHostActivity : AppCompatActivity()
