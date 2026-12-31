/*
 * Copyright 2026 Bada contributors.
 *
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package dev.bluehouse.bada

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.text.SpannableString
import android.text.Spanned
import android.util.Log
import android.view.Menu
import android.view.MenuItem
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import androidx.core.view.updatePadding
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.navigation.NavigationBarView
import com.google.android.material.navigationrail.NavigationRailView
import com.google.android.material.transition.MaterialFadeThrough
import dev.bluehouse.bada.battery.BatteryOptimizationOemHelper
import dev.bluehouse.bada.battery.BatteryOptimizationPreferences
import dev.bluehouse.bada.bugreport.BugReportFlowSupport
import dev.bluehouse.bada.consent.FullScreenIntentPermission
import dev.bluehouse.bada.consent.FullScreenIntentPreferences
import dev.bluehouse.bada.onboarding.PermissionRequirements
import dev.bluehouse.bada.onboarding.PermissionsOnboardingActivity
import dev.bluehouse.bada.receive.ScanQrActivity
import dev.bluehouse.bada.service.receiver.ReceiverForegroundService
import dev.bluehouse.bada.service.receiver.ReceiverMasterSwitch
import dev.bluehouse.bada.ui.CreditActivity
import dev.bluehouse.bada.ui.ElasticBottomNavigationView
import dev.bluehouse.bada.ui.SendReceiveFragment
import dev.bluehouse.bada.ui.SettingsFragment
import dev.bluehouse.bada.ui.theme.AppThemes
import dev.bluehouse.bada.ui.theme.ExpressiveMotion
import dev.bluehouse.bada.update.CenteredImageSpan
import dev.bluehouse.bada.update.CheckForUpdatesActivity
import dev.bluehouse.bada.update.UpdatePreferences
import dev.bluehouse.bada.update.UpdateRepository
import dev.bluehouse.bada.update.UpdateState
import kotlinx.coroutines.launch

/**
 * Top-level launcher activity. Splits the UI into:
 *
 *   * A top app bar ([MaterialToolbar]) that carries the app title
 *     and the kebab overflow menu (a single "Credit" entry today,
 *     opening [CreditActivity]).
 *   * Two bottom-navigation tabs:
 *     - [SendReceiveFragment] — file/folder send entry points, the
 *       always-visible toggle, and the conditional battery (#47) and
 *       legacy-WhenVivoMeetsGoogle (#145) onboarding banners.
 *     - [SettingsFragment] — save-location override (#42) and
 *       advertised Quick Share device name (#141).
 *
 * The activity owns three pieces of cross-tab state:
 *
 *   * The permissions gate: if any of the runtime permissions Phase 1
 *     needs (#26) is missing on cold start, route the user to
 *     [PermissionsOnboardingActivity] before any tab content is shown.
 *     Onboarding does not block proceeding when only optional
 *     permissions remain denied — see the activity for the policy.
 *   * The receiver foreground-service kick (#33 / #34): start the
 *     service on every onStart so the BLE pulse scanner, mDNS-publish
 *     gate, and TCP listener are running while the launcher is
 *     visible. Idempotent on the service side.
 *   * Tab restoration: the currently-selected tab id is persisted in
 *     [savedInstanceState] so a configuration change does not snap the
 *     user back to the default.
 */
class MainActivity : AppCompatActivity() {
    /**
     * Latched once we've routed to the onboarding screen for this
     * activity instance, so that pressing back from onboarding does
     * not bounce the user straight back into it on every onStart.
     * The next cold start (process death / fresh task) re-evaluates.
     */
    private var onboardingLaunched: Boolean = false

    /**
     * Latched once the battery-optimization dialog has been shown in
     * this MainActivity instance. Saved into instance state so a
     * configuration change (rotate / theme switch) does not re-raise
     * the dialog after the user has already seen it once. A cold
     * start (no `savedInstanceState`) clears the latch and the
     * dialog re-evaluates against [BatteryOptimizationPreferences];
     * once the user taps Skip or Open Settings the prefs are marked
     * dismissed and the dialog never raises again.
     */
    private var batteryDialogShownThisSession: Boolean = false

    /**
     * Session latch for the full-screen-intent first-launch prompt,
     * mirroring [batteryDialogShownThisSession]. Survives configuration
     * changes via `savedInstanceState`; a fresh cold start clears it and
     * the dialog re-evaluates against [FullScreenIntentPreferences].
     */
    private var fsiDialogShownThisSession: Boolean = false

    /**
     * Shake-to-report bug flow (#166). Lives at the activity level
     * because the support class registers a process-lifetime
     * SensorEventListener, hooks the activity's
     * [androidx.lifecycle.Lifecycle], and owns the SAF
     * `CreateDocument` launcher used to save the diagnostic ZIP.
     * The preference toggle that gates the listener is wired up by
     * [dev.bluehouse.bada.ui.SettingsFragment].
     */
    private lateinit var bugReportFlowSupport: BugReportFlowSupport

    /**
     * Toolbar reference kept on the instance so the [UpdateRepository]
     * state observer can swap [MaterialToolbar.overflowIcon] between
     * the no-dot and red-dot kebab variants when a new GitHub release
     * is detected (or cleared after an in-app upgrade).
     */
    private var mainToolbar: MaterialToolbar? = null
    private var toolbarWordmark: View? = null

    // NOTE (Name Card): MainActivity deliberately does NOT arm NFC reader-mode. Doing so on plain
    // home-screen resume suppressed this phone's own card emulation (BadaTapHceService's
    // APP_FOREGROUND tap-to-open and any wallet HCE) whenever the home screen was open. The Name
    // Card tap works through the OS's own NFC dispatch (NDEF + AAR served by BadaNdefApduService)
    // and needs no foreground reader here.

    /**
     * Bottom-nav reference kept on the instance so the [UpdateRepository]
     * state observer can also paint a small red dot on the **Settings** tab
     * ([R.id.nav_settings]) when a new GitHub release is detected — so the
     * "update available" hint is visible without opening the overflow menu —
     * and remove it once up to date.
     */
    private var mainBottomNav: NavigationBarView? = null

    /** Theme picker offset to restore after a theme switch; see consumeThemePickerOffset. */
    private var pendingThemePickerOffset: Int? = null

    /** False until the first tab is shown, so the opening tab does not play the tab transition. */
    private var tabTransitionsEnabled: Boolean = false

    /** Last "update available" state for the Settings tab dot, re-applied on tab changes. */
    private var settingsTabDotWanted: Boolean = false

    override fun onCreate(savedInstanceState: Bundle?) {
        AppThemes.applyTo(this) // Settings > Theme; must precede super.onCreate().
        super.onCreate(savedInstanceState)
        // Bada: activity_main. Expressive: activity_main_m3e, which swaps the
        // landscape floating pill for a navigation rail (badaMainLayout).
        setContentView(AppThemes.resourceId(this, R.attr.badaMainLayout))

        // Install the shake-to-report bug-flow support (#166). Has to
        // happen before any fragment transaction so the flow's
        // CreateDocument result launcher is registered while the
        // activity is in CREATED — registering after would throw.
        bugReportFlowSupport = BugReportFlowSupport.install(this)

        // Saved state on a recreate; the intent extras when Settings > Theme
        // restarted the activity (restartForThemeChange), so the session
        // latches survive a theme switch either way.
        (savedInstanceState ?: intent.extras)?.let {
            onboardingLaunched = it.getBoolean(STATE_ONBOARDING_LAUNCHED, false)
            batteryDialogShownThisSession = it.getBoolean(STATE_BATTERY_DIALOG_SHOWN, false)
            fsiDialogShownThisSession = it.getBoolean(STATE_FSI_DIALOG_SHOWN, false)
        }

        val toolbar = findViewById<MaterialToolbar>(R.id.main_toolbar)
        // Override the toolbar overflow icon with the vivo / OriginOS-style
        // 2-dot kebab. Setting it programmatically (rather than via the
        // `app:overflowIcon` XML attribute) avoids a styleable lookup
        // mismatch we hit on the appcompat-resources build that ships with
        // AGP 8.7.3 / appcompat 1.7.0; the runtime setter has been stable
        // since the ToolbarWidgetWrapper landed in support-v7 and works on
        // every minSdk we target.
        toolbar.overflowIcon = ContextCompat.getDrawable(this, AppThemes.resourceId(this, R.attr.badaOverflowIcon))
        setSupportActionBar(toolbar)
        mainToolbar = toolbar
        toolbarWordmark = findViewById(R.id.main_toolbar_wordmark)
        applyToolbarTitle(R.id.nav_send_receive)

        // Update-check pipeline (issue #211). Seed the state from the
        // cached "latest known release" so the red dot is correct from
        // the very first frame even when the device is offline; then
        // kick a one-shot background refresh against GitHub so the dot
        // also reflects any release published since the last cold start.
        // The fdroid flavor skips the refresh unless the user opted in to
        // automatic checks (#335); github always runs it.
        UpdateRepository.seedFromCache(this)
        if (UpdatePreferences.from(this).launchCheckEnabled()) {
            lifecycleScope.launch { UpdateRepository.refresh(this@MainActivity) }
        }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                UpdateRepository.state.collect { applyUpdateBadge(it) }
            }
        }

        val bottomNav = findViewById<NavigationBarView>(R.id.main_bottom_nav)
        // Keep a reference so applyUpdateBadge() can toggle the Settings-tab
        // red dot from the UpdateRepository state flow.
        mainBottomNav = bottomNav
        bottomNav.setOnItemSelectedListener { item ->
            val fragment =
                when (item.itemId) {
                    R.id.nav_send_receive -> SendReceiveFragment()
                    R.id.nav_settings -> SettingsFragment()
                    else -> return@setOnItemSelectedListener false
                }
            applyToolbarTitle(item.itemId)
            bottomNav.post { applySettingsTabDot(settingsTabDotWanted) }
            if (tabTransitionsEnabled && AppThemes.isExpressive(this)) {
                // M3 top-level navigation pattern: the exiting tab fades out,
                // then the entering tab fades in (no lateral slide).
                fragment.enterTransition = MaterialFadeThrough()
                fragment.exitTransition = MaterialFadeThrough()
            }
            supportFragmentManager
                .beginTransaction()
                .replace(R.id.main_fragment_container, fragment)
                .commit()
            true
        }

        // Only seed the initial fragment on the very first creation; on
        // configuration change the FragmentManager has already restored
        // the previous fragment and the BottomNavigationView restores
        // its own selected-item state from saved instance state.
        if (savedInstanceState == null) {
            if (intent.hasExtra(EXTRA_THEME_PICKER_OFFSET)) {
                pendingThemePickerOffset = intent.getIntExtra(EXTRA_THEME_PICKER_OFFSET, 0)
            }
            bottomNav.selectedItemId =
                if (intent.getBooleanExtra(EXTRA_OPEN_SETTINGS, false)) R.id.nav_settings else R.id.nav_send_receive
        }
        tabTransitionsEnabled = true

        // The internal item views are only attached after the
        // BottomNavigationView finishes inflating its menu, which
        // happens during the first measure pass — `post` defers the
        // hookup to the next run-loop tick so children definitely
        // exist by the time we reach for them.
        bottomNav.post { installItemPressAnimations(bottomNav) }

        if (AppThemes.isExpressive(this)) extendNavigationBehindSystemBars(bottomNav)

        // Landscape floats the nav as a frosted-glass pill: blur whatever
        // content sits behind it. Portrait inflates a plain
        // BottomNavigationView, so the cast is null there and this is a
        // no-op. The activity content frame is the hierarchy to capture.
        (bottomNav as? ElasticBottomNavigationView)?.let { pill ->
            (findViewById<View>(android.R.id.content) as? ViewGroup)?.let(pill::attachBackdropBlur)
        }
    }

    /**
     * Material 3 Expressive theme: the navigation bar's container color runs
     * behind the gesture bar ("The navigation bar ... span[s] the full length
     * of the window" with "a color fill"), and the rail's runs from the top
     * of the window to the bottom. The shared layouts let the root column
     * absorb every system-bar inset as padding (fitsSystemWindows), which
     * leaves the page color under the gesture bar. Here the root keeps only
     * the insets the navigation does not own, and the navigation view pads
     * its own items: MDC navigation bars and rails apply system-bar insets
     * themselves. The Bada theme keeps the original transparent bar.
     */
    private fun extendNavigationBehindSystemBars(nav: NavigationBarView) {
        val root = nav.parent as? ViewGroup ?: return
        val rail = nav is NavigationRailView
        if (!rail) nav.updateLayoutParams<ViewGroup.LayoutParams> { height = ViewGroup.LayoutParams.WRAP_CONTENT }
        val content = if (rail) root.getChildAt(root.indexOfChild(nav) + 1) else null
        root.fitsSystemWindows = false
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val bars =
                insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            if (rail) {
                // Rail: its own top/bottom insets; the content column keeps clear of both bars.
                view.updatePadding(left = bars.left, top = 0, right = bars.right, bottom = 0)
                content?.updatePadding(top = bars.top, bottom = bars.bottom)
            } else {
                // Bottom bar: the bar takes the bottom inset, everything else stays clear of the top.
                view.updatePadding(left = bars.left, top = bars.top, right = bars.right, bottom = 0)
            }
            insets
        }
        ViewCompat.requestApplyInsets(root)
    }

    /**
     * Applies a new Settings > Theme choice. A plain recreate() would restore
     * the old view hierarchy's saved state into the new theme's widgets, and
     * the themes inflate different classes for the same ids (a MaterialButton
     * under Expressive, an AppCompat button under Bada), which throws "Wrong
     * state class". So start a fresh MainActivity on the Settings tab instead,
     * carrying over this session's one-time prompt latches.
     */
    fun restartForThemeChange(themePickerOffset: Int?) {
        val restart =
            Intent(this, MainActivity::class.java)
                .putExtra(EXTRA_OPEN_SETTINGS, true)
                .apply { themePickerOffset?.let { putExtra(EXTRA_THEME_PICKER_OFFSET, it) } }
                .putExtra(STATE_ONBOARDING_LAUNCHED, onboardingLaunched)
                .putExtra(STATE_BATTERY_DIALOG_SHOWN, batteryDialogShownThisSession)
                .putExtra(STATE_FSI_DIALOG_SHOWN, fsiDialogShownThisSession)
        startActivity(restart)
        finish()
        // Fade the new screen in place instead of the platform's sliding
        // activity transition.
        @Suppress("DEPRECATION")
        overridePendingTransition(R.anim.theme_switch_fade_in, R.anim.theme_switch_hold)
    }

    /**
     * The theme picker's on-screen offset handed over by restartForThemeChange,
     * once: SettingsFragment scrolls to it so the switch keeps the picker where
     * the user tapped it.
     */
    fun consumeThemePickerOffset(): Int? = pendingThemePickerOffset.also { pendingThemePickerOffset = null }

    override fun onPostCreate(savedInstanceState: Bundle?) {
        super.onPostCreate(savedInstanceState)
        // BottomNavigationView restores its selected tab after onCreate
        // (view-state restore), so re-apply the toolbar title for it here;
        // otherwise a rotation on Settings came back showing the home brand.
        mainBottomNav?.let { applyToolbarTitle(it.selectedItemId) }
    }

    /**
     * Swap the toolbar title per tab so the page identity is explicit.
     * Home shows the "bada" wordmark (the app's root surface) instead of
     * title text; Settings shows its tab title so the toolbar reads as
     * page context, matching how the dedicated send/consent activities
     * title themselves rather than carrying the brand. The wordmark has a
     * drawable-night variant, so the light/dark switch needs no code.
     */
    private fun applyToolbarTitle(selectedItemId: Int) {
        val home = selectedItemId != R.id.nav_settings
        toolbarWordmark?.isVisible = home
        supportActionBar?.apply {
            setDisplayShowTitleEnabled(!home)
            if (!home) title = getString(R.string.nav_settings_title)
        }
    }

    /**
     * Replace BottomNavigationView's stock ripple/highlight press
     * effect with the vivo-style release-bounce animation: the icon
     * stays at full size while the user is holding the tab down,
     * and on finger-release the icon shrinks to 85% then springs
     * back to 100% as a single chained animation. Label is never
     * touched — the size and color of the text stay constant. A
     * drag-out (`ACTION_CANCEL`) intentionally does NOT trigger
     * the bounce, matching click-feedback semantics.
     *
     * The implementation reaches into the BottomNavigationView's
     * private menu container to grab each item's icon `ImageView`
     * (id `navigation_bar_item_icon_view`, defined by the Material
     * library and stable since 1.4.0). An OnTouchListener on the
     * item view kicks the bounce on `ACTION_UP` and returns `false`
     * so the View's own onTouchEvent still routes the click to the
     * BottomNavigationView's selection handler.
     */
    private fun installItemPressAnimations(bottomNav: NavigationBarView) {
        val menuView = bottomNav.getChildAt(0) as? ViewGroup ?: return
        // Expressive theme: the same release bounce, but driven by the M3
        // fast spatial spring (small component) so it overshoots and
        // settles like the rest of the theme's motion.
        val expressive = AppThemes.isExpressive(this)
        for (i in 0 until menuView.childCount) {
            val itemView = menuView.getChildAt(i)
            val icon =
                itemView.findViewById<ImageView>(
                    com.google.android.material.R.id.navigation_bar_item_icon_view,
                ) ?: continue
            itemView.setOnTouchListener { _, event ->
                if (event.actionMasked == MotionEvent.ACTION_UP) {
                    if (expressive) {
                        ExpressiveMotion.popScale(icon, PRESSED_ICON_SCALE)
                    } else {
                        playIconBounce(icon)
                    }
                }
                false
            }
        }
    }

    /**
     * Run a quick scale-down then scale-up animation on the bottom-nav
     * icon. Cancels any in-flight animation and resets the scale to
     * 1.0 first so a rapid double-tap always plays the bounce from
     * the rest state, never from a half-shrunk frame.
     */
    private fun playIconBounce(icon: View) {
        icon.animate().cancel()
        icon.scaleX = RESTING_ICON_SCALE
        icon.scaleY = RESTING_ICON_SCALE
        icon
            .animate()
            .scaleX(PRESSED_ICON_SCALE)
            .scaleY(PRESSED_ICON_SCALE)
            .setDuration(ICON_PRESS_DURATION_MS)
            .withEndAction {
                icon
                    .animate()
                    .scaleX(RESTING_ICON_SCALE)
                    .scaleY(RESTING_ICON_SCALE)
                    .setDuration(ICON_PRESS_DURATION_MS)
                    .start()
            }.start()
    }

    override fun onResume() {
        super.onResume()
        // The Quick Settings tile can turn Bada on while this activity is
        // only paused behind the receive sheet; repaint the power action.
        invalidateOptionsMenu()
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        menuInflater.inflate(R.menu.main_overflow_menu, menu)
        return true
    }

    override fun onPrepareOptionsMenu(menu: Menu): Boolean {
        // Append a vertically-centred red dot to the "Check for
        // updates" menu item when UpdateRepository surfaces
        // UpdateAvailable, so the in-popup indicator matches the red
        // dot painted on the kebab.
        prepareReceivePowerItem(menu)
        val item = menu.findItem(R.id.menu_check_updates)
        if (item != null) {
            val rawTitle = getString(R.string.menu_check_updates)
            item.title =
                if (UpdateRepository.hasPendingUpdate()) {
                    rawTitle.withTrailingBadgeOrPlain()
                } else {
                    rawTitle
                }
        }
        return super.onPrepareOptionsMenu(menu)
    }

    /**
     * Toolbar power action (#239, #348): the icon takes the accent color
     * while Bada receives and the plain icon color while it is off, and the
     * title names what a tap does.
     */
    private fun prepareReceivePowerItem(menu: Menu) {
        val item = menu.findItem(R.id.menu_receive_power) ?: return
        val on = ReceiverMasterSwitch.isEnabled(this)
        item.setTitle(if (on) R.string.menu_receive_power_off else R.string.menu_receive_power_on)
        val tint = AppThemes.color(this, if (on) R.attr.badaColorAccent else android.R.attr.textColorSecondary)
        item.icon = ContextCompat.getDrawable(this, R.drawable.ic_power_24)?.mutate()?.apply { setTint(tint) }
    }

    /**
     * Turn Bada's receive side off or back on. Off stops the receiver right
     * away; on starts it in the mode picked before, which the receive tab's
     * control keeps showing.
     */
    private fun toggleReceivePower() {
        val master = ReceiverMasterSwitch.from(this)
        val on = !master.isEnabled()
        master.setEnabled(on)
        if (on) ReceiverForegroundService.start(this) else ReceiverForegroundService.stop(this)
        invalidateOptionsMenu()
        supportFragmentManager.fragments.forEach { (it as? SendReceiveFragment)?.refreshReceiveMode() }
    }

    /**
     * Returns this title with a trailing vertically-centred badge dot
     * spanned in, or the plain title if the badge drawable cannot be
     * resolved. Extracted from [onPrepareOptionsMenu] to keep the
     * menu hook flat for detekt's NestedBlockDepth.
     */
    private fun String.withTrailingBadgeOrPlain(): CharSequence {
        val badge =
            ContextCompat
                .getDrawable(this@MainActivity, R.drawable.update_badge_dot)
                ?.apply { setBounds(0, 0, intrinsicWidth, intrinsicHeight) }
                ?: return this
        return SpannableString("$this  ").apply {
            setSpan(
                CenteredImageSpan(badge),
                length - 1,
                length,
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
            )
        }
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean =
        when (item.itemId) {
            R.id.menu_check_updates -> {
                startActivity(Intent(this, CheckForUpdatesActivity::class.java))
                true
            }
            R.id.menu_credit -> {
                startActivity(Intent(this, CreditActivity::class.java))
                true
            }
            R.id.menu_receive_power -> {
                toggleReceivePower()
                true
            }
            R.id.menu_scan_qr -> {
                startActivity(Intent(this, ScanQrActivity::class.java))
                true
            }
            else -> super.onOptionsItemSelected(item)
        }

    /**
     * Re-render the toolbar's overflow indicator for the current
     * [UpdateState]. Swapping the kebab drawable updates the at-a-glance
     * red dot; `invalidateOptionsMenu()` triggers a re-prepare so the
     * matching dot next to the menu item text follows the same
     * transition without the user having to close and re-open the popup.
     */
    private fun applyUpdateBadge(state: UpdateState) {
        val updateAvailable = state is UpdateState.UpdateAvailable
        val drawableRes =
            AppThemes.resourceId(
                this,
                if (updateAvailable) R.attr.badaOverflowIconWithBadge else R.attr.badaOverflowIcon,
            )
        mainToolbar?.overflowIcon = ContextCompat.getDrawable(this, drawableRes)
        applySettingsTabDot(updateAvailable)
        invalidateOptionsMenu()
    }

    /**
     * Show or hide a small red dot on the bottom-nav **Settings** tab
     * ([R.id.nav_settings]) — a Material [com.google.android.material.badge.BadgeDrawable]
     * with no number, anchored to the tab icon's top-right. Mirrors the
     * overflow-menu kebab dot so a pending update is visible even when the
     * overflow menu is closed. Cleared (badge removed) once up to date.
     *
     * No-op until [mainBottomNav] is assigned (set in onCreate before the
     * lifecycle-STARTED state collector first emits), so the safe call never
     * misses the badge.
     */
    private fun applySettingsTabDot(show: Boolean) {
        val nav = mainBottomNav ?: return
        settingsTabDotWanted = show
        // Material 3 Expressive: "In navigation bars, hide the badge once the
        // destination has been selected." The Bada theme keeps the dot.
        val hiddenBySelection = AppThemes.isExpressive(this) && nav.selectedItemId == R.id.nav_settings
        if (show && !hiddenBySelection) {
            // getOrCreateBadge with no .number renders as a plain red dot.
            nav.getOrCreateBadge(R.id.nav_settings).isVisible = true
        } else {
            nav.removeBadge(R.id.nav_settings)
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(STATE_ONBOARDING_LAUNCHED, onboardingLaunched)
        outState.putBoolean(STATE_BATTERY_DIALOG_SHOWN, batteryDialogShownThisSession)
        outState.putBoolean(STATE_FSI_DIALOG_SHOWN, fsiDialogShownThisSession)
    }

    override fun onStart() {
        super.onStart()
        // Route to onboarding at most once per activity instance. Once
        // #21 lands, the foreground service will re-check at start time
        // and surface a dismissible error instead of relaunching
        // onboarding from here.
        if (!onboardingLaunched &&
            !PermissionRequirements.allGranted(this) &&
            !PermissionRequirements.onlyOptionalMissing(this)
        ) {
            onboardingLaunched = true
            startActivity(Intent(this, PermissionsOnboardingActivity::class.java))
            return
        }

        // Bring up the receiver foreground service so the BLE pulse
        // scanner (#33), mDNS-publish gate (#34), and TCP listener are
        // running while the user has the launcher visible. Without this
        // call the production code had no other entry point that ever
        // started the service, so the receiver pipeline was effectively
        // dead-code on real devices — found while running the
        // BLE-trigger interop runbook against a Vivo X300 Ultra. The
        // service handles repeated startService calls idempotently.
        //
        // We only reach this point when the mandatory permissions are
        // granted (the early-return above bounces the user to onboarding
        // first). If the user denied an optional permission like
        // POST_NOTIFICATIONS, BleQuickShareScanner.start() and the
        // mDNS publish path each re-check their own permissions
        // internally and gracefully no-op rather than crash.
        // Master switch (#239): an explicit off must survive reopening the app.
        if (ReceiverMasterSwitch.isEnabled(this)) {
            ReceiverForegroundService.start(this)
        }

        // First-launch prompts (#47 battery, full-screen-intent). Show at
        // most one per onStart so the user never faces stacked dialogs:
        // the battery exemption takes priority, and the full-screen-intent
        // prompt only raises when the battery one did not. Each is gated
        // by its own session latch + persisted dismissal flag, so the
        // skipped one still gets its turn on a later cold start.
        if (!maybeShowBatteryOptimizationDialog()) {
            maybeShowFullScreenIntentDialog()
        }
    }

    /**
     * Raise the battery-optimization dialog at most once per
     * MainActivity instance, gated by the same conditions that
     * previously controlled the banner: device not already exempt,
     * user has not chosen Skip / Open Settings before, and the
     * OEM helper has at least one Settings activity to route to.
     *
     * Skip → mark the prefs dismissed and surface a Toast pointing
     *        the user at the Settings tab so they know how to
     *        re-trigger the prompt. The dialog will never raise
     *        again on this device.
     * Open Settings → walk the OEM-aware intent list and open the
     *                 first one that resolves; mark the prefs
     *                 dismissed regardless (treat sending the user
     *                 to the system page as the user having
     *                 acknowledged the prompt).
     * System back / outside-tap → cancellable, no preference
     *                             change. The session latch still
     *                             prevents re-show in the same
     *                             instance, but a fresh cold start
     *                             will re-prompt.
     */
    @Suppress("ReturnCount")
    private fun maybeShowBatteryOptimizationDialog(): Boolean {
        if (batteryDialogShownThisSession) return false
        if (BatteryOptimizationPreferences.from(this).hasBeenDismissed()) return false
        if (BatteryOptimizationOemHelper.isAlreadyExempt(this)) return false
        if (BatteryOptimizationOemHelper.intentsForCurrentDevice(this).isEmpty()) return false

        batteryDialogShownThisSession = true

        AppThemes
            .alertDialogBuilder(this)
            .setTitle(R.string.main_battery_banner_title)
            .setMessage(R.string.main_battery_banner_body)
            .setPositiveButton(R.string.main_battery_banner_open) { _, _ ->
                openBatterySettings(this)
                BatteryOptimizationPreferences.from(this).markDismissed()
            }.setNegativeButton(R.string.main_battery_banner_skip) { _, _ ->
                BatteryOptimizationPreferences.from(this).markDismissed()
                Toast
                    .makeText(this, R.string.dialog_battery_skip_toast, Toast.LENGTH_LONG)
                    .show()
            }.setCancelable(true)
            .show()
        return true
    }

    /**
     * Raise the full-screen-intent first-launch prompt at most once per
     * MainActivity instance. Only relevant on Android 14+, where
     * `USE_FULL_SCREEN_INTENT` became a special access that is
     * auto-denied for non-calendar/alarm apps — without it the
     * incoming-transfer consent prompt cannot pop full-screen while Bada
     * is backgrounded and degrades to a heads-up notification.
     *
     * Gated identically to the battery prompt: session latch + persisted
     * dismissal. Only shows when the access is actually requestable
     * (API 34+ and not yet granted).
     *
     * Open Settings → route to the system page and mark dismissed.
     * Skip → mark dismissed and Toast that it lives in the Settings tab.
     *
     * @return true when the dialog was shown this call.
     */
    @Suppress("ReturnCount")
    private fun maybeShowFullScreenIntentDialog(): Boolean {
        if (fsiDialogShownThisSession) return false
        if (FullScreenIntentPreferences.from(this).hasBeenDismissed()) return false
        if (!FullScreenIntentPermission.isRequestable(this)) return false

        fsiDialogShownThisSession = true

        AppThemes
            .alertDialogBuilder(this)
            .setTitle(R.string.settings_fsi_title)
            .setMessage(R.string.fsi_dialog_body)
            .setPositiveButton(R.string.settings_fsi_open) { _, _ ->
                FullScreenIntentPermission.openSettings(this)
                FullScreenIntentPreferences.from(this).markDismissed()
            }.setNegativeButton(R.string.main_battery_banner_skip) { _, _ ->
                FullScreenIntentPreferences.from(this).markDismissed()
                Toast
                    .makeText(this, R.string.fsi_dialog_skip_toast, Toast.LENGTH_LONG)
                    .show()
            }.setCancelable(true)
            .show()
        return true
    }

    internal companion object {
        private const val TAG = "BadaMain"
        private const val STATE_ONBOARDING_LAUNCHED = "bada.main.onboardingLaunched"
        private const val EXTRA_OPEN_SETTINGS = "bada.main.openSettings"
        private const val EXTRA_THEME_PICKER_OFFSET = "bada.main.themePickerOffset"
        private const val STATE_BATTERY_DIALOG_SHOWN = "bada.main.batteryDialogShown"
        private const val STATE_FSI_DIALOG_SHOWN = "bada.main.fsiDialogShown"

        // Bottom-nav icon scale on press (matches vivo native).
        private const val PRESSED_ICON_SCALE = 0.85f
        private const val RESTING_ICON_SCALE = 1.0f
        private const val ICON_PRESS_DURATION_MS = 100L

        /**
         * Open the system battery-optimization settings list so the
         * user can locate this app and toggle its exemption manually.
         *
         * We deliberately do NOT use
         * `ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` — that action
         * surfaces a one-tap "Allow this app to ignore battery
         * optimizations?" dialog, but on some OEM ROMs (notably vivo
         * OriginOS) tapping Allow on that dialog does not actually
         * flip [PowerManager.isIgnoringBatteryOptimizations]. The user
         * sees a popup, taps grant, and nothing changes — which is
         * exactly the broken-button feel we want to avoid. The full
         * settings list page is always interactive and the toggle
         * inside it does flip the platform flag, so the status label
         * in the Settings tab updates correctly when the user returns.
         *
         * Vendor activities (vivo BgStartUpManager etc.) are kept as
         * fall-through entries so devices on which the standard
         * Settings list page unexpectedly fails to resolve still
         * have somewhere to land.
         */
        internal fun openBatterySettings(context: Context) {
            val primaryIntent =
                Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            val vendorIntents = BatteryOptimizationOemHelper.intentsForCurrentDevice(context)
            val candidates = listOf(primaryIntent) + vendorIntents
            for (intent in candidates) {
                try {
                    context.startActivity(intent)
                    return
                } catch (e: ActivityNotFoundException) {
                    // Vendor activities can disappear between ROM versions
                    // even when resolveActivity reported them present, so
                    // we keep walking the list.
                    Log.w(TAG, "Battery-exemption intent not launchable: ${intent.component}", e)
                } catch (e: SecurityException) {
                    // Some MIUI / EMUI builds protect their internal
                    // activities behind permissions only their first-party
                    // launcher holds.
                    Log.w(TAG, "Battery-exemption intent denied: ${intent.component}", e)
                }
            }
            Toast
                .makeText(context, R.string.main_battery_banner_unavailable, Toast.LENGTH_LONG)
                .show()
        }
    }
}
