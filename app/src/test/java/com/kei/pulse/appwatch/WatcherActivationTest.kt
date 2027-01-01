package com.kei.pulse.appwatch

import com.kei.pulse.model.AppSettings
import com.kei.pulse.model.RgbMode
import com.kei.pulse.data.FanController
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The watcher-activation decision. Foreground-free features (global Fan / RGB) must run with no
 * permission; foreground-dependent features (per-app, AutoTDP, OSD) need Usage Access. This is the
 * exact logic that, when over-broad, silently killed the global Fan/RGB on a fresh install and across
 * a reboot — so the truth table is locked down here.
 */
class WatcherActivationTest {

    private val nothing = AppSettings(
        rgbMode = RgbMode.OFF,
        managedFanMode = null,
        autoTdpDefaultEnabled = false,
        overlayEnabled = false,
    )

    private fun shouldRun(
        settings: AppSettings,
        hasUsageAccess: Boolean,
        perAppEnabled: Boolean = false,
        hasPerAppConfigs: Boolean = false,
    ) = WatcherActivation.shouldRun(
        perAppEnabled = perAppEnabled,
        hasPerAppConfigs = hasPerAppConfigs,
        settings = settings,
        hasUsageAccess = hasUsageAccess,
    )

    @Test
    fun freshInstallWithNothingEnabledDoesNotRun() {
        assertFalse(shouldRun(nothing, hasUsageAccess = false))
    }

    @Test
    fun nothingEnabledDoesNotRunEvenWithUsageAccess() {
        assertFalse(shouldRun(nothing, hasUsageAccess = true))
    }

    @Test
    fun globalFanRunsWithoutUsageAccess() {
        val fanOnly = nothing.copy(managedFanMode = FanController.CUSTOM)
        assertTrue(shouldRun(fanOnly, hasUsageAccess = false))
    }

    @Test
    fun globalRgbRunsWithoutUsageAccess() {
        val rgbOnly = nothing.copy(rgbMode = RgbMode.BATTERY)
        assertTrue(shouldRun(rgbOnly, hasUsageAccess = false))
    }

    @Test
    fun autoTdpAloneDoesNotRunWithoutUsageAccess() {
        val autoOnly = nothing.copy(autoTdpDefaultEnabled = true)
        assertFalse(shouldRun(autoOnly, hasUsageAccess = false))
    }

    @Test
    fun autoTdpRunsWithUsageAccess() {
        val autoOnly = nothing.copy(autoTdpDefaultEnabled = true)
        assertTrue(shouldRun(autoOnly, hasUsageAccess = true))
    }

    @Test
    fun overlayAloneDoesNotRunWithoutUsageAccess() {
        val overlayOnly = nothing.copy(overlayEnabled = true)
        assertFalse(shouldRun(overlayOnly, hasUsageAccess = false))
    }

    @Test
    fun overlayRunsWithUsageAccess() {
        val overlayOnly = nothing.copy(overlayEnabled = true)
        assertTrue(shouldRun(overlayOnly, hasUsageAccess = true))
    }

    @Test
    fun quickAccessAloneDoesNotRunWithoutUsageAccess() {
        val qaOnly = nothing.copy(quickAccessEnabled = true)
        assertFalse(shouldRun(qaOnly, hasUsageAccess = false))
    }

    @Test
    fun quickAccessRunsWithUsageAccess() {
        val qaOnly = nothing.copy(quickAccessEnabled = true)
        assertTrue(shouldRun(qaOnly, hasUsageAccess = true))
    }

    @Test
    fun perAppEnabledAloneDoesNotRunWithoutUsageAccess() {
        assertFalse(shouldRun(nothing, hasUsageAccess = false, perAppEnabled = true))
    }

    @Test
    fun perAppConfigsRunWithUsageAccess() {
        assertTrue(shouldRun(nothing, hasUsageAccess = true, hasPerAppConfigs = true))
    }

    @Test
    fun globalFanKeepsServiceAliveWhileAutoTdpWaitsForPermission() {
        // Fan (foreground-free) + AutoTDP (foreground-dependent), no Usage Access: the service must stay
        // up to drive the fan; AutoTDP simply stays dormant until permission is granted.
        val fanAndAuto = nothing.copy(managedFanMode = FanController.CUSTOM, autoTdpDefaultEnabled = true)
        assertTrue(shouldRun(fanAndAuto, hasUsageAccess = false))
    }

    // --- the Usage Access banner (2026-11-14 audit) ---

    @Test
    fun bannerShowsWhenAForegroundFeatureIsOnWithoutUsageAccess() {
        assertTrue(WatcherActivation.usageAccessMissing(true, false, nothing, hasUsageAccess = false))
        assertTrue(WatcherActivation.usageAccessMissing(false, true, nothing, hasUsageAccess = false))
        assertTrue(WatcherActivation.usageAccessMissing(false, false, nothing.copy(autoTdpDefaultEnabled = true), false))
        assertTrue(WatcherActivation.usageAccessMissing(false, false, nothing.copy(overlayEnabled = true), false))
    }

    @Test
    fun noBannerWhenGrantedOrWhenNothingNeedsIt() {
        assertFalse(WatcherActivation.usageAccessMissing(true, true, nothing, hasUsageAccess = true))
        assertFalse(WatcherActivation.usageAccessMissing(false, false, nothing, hasUsageAccess = false))
        // the global fan / RGB need no permission, so they never raise the banner
        assertFalse(WatcherActivation.usageAccessMissing(false, false, nothing.copy(managedFanMode = FanController.CUSTOM), false))
    }

    // --- the "Display over other apps" banner (2026-11-15, Portal: a settings restore left the overlay ON without the
    //     permission — nothing drew and nothing said why; the prompt only fires when the toggle is switched on) ---

    @Test
    fun overlayBannerShowsWhenTheOverlayOrBarIsOnWithoutThePermission() {
        assertTrue(WatcherActivation.overlayPermissionMissing(nothing.copy(overlayEnabled = true), canDrawOverlays = false))
        assertTrue(WatcherActivation.overlayPermissionMissing(nothing.copy(quickAccessEnabled = true), canDrawOverlays = false))
    }

    @Test
    fun noOverlayBannerWhenGrantedOrWhenNothingDrawsOverGames() {
        assertFalse(WatcherActivation.overlayPermissionMissing(nothing.copy(overlayEnabled = true, quickAccessEnabled = true), canDrawOverlays = true))
        assertFalse(WatcherActivation.overlayPermissionMissing(nothing, canDrawOverlays = false))
        // the fan / LEDs / AutoTDP draw nothing over games, so they never raise it
        assertFalse(WatcherActivation.overlayPermissionMissing(nothing.copy(managedFanMode = FanController.CUSTOM, autoTdpDefaultEnabled = true), canDrawOverlays = false))
    }

    // Opening PULSE used to start the watcher only when a per-game profile existed, so after a force-stop (or after
    // granting Usage access from the banner) AutoTDP, the Custom fan and the overlay read "on" with nothing running.
    private fun startsOnOpen(settings: AppSettings, usage: Boolean = true, perAppEnabled: Boolean = false, configs: Boolean = false) =
        WatcherActivation.startsOnOpen(perAppEnabled, configs, settings, usage)

    @Test
    fun openingPulseStartsWhateverIsOn() {
        assertTrue(startsOnOpen(nothing.copy(autoTdpDefaultEnabled = true)))
        assertTrue(startsOnOpen(nothing.copy(managedFanMode = FanController.CUSTOM), usage = false))
        assertTrue(startsOnOpen(nothing.copy(rgbMode = RgbMode.HEAT), usage = false))
        assertTrue(startsOnOpen(nothing, perAppEnabled = true, configs = true))
    }

    @Test
    fun openingPulseStartsNothingWhileItIsOffOrHasNoWork() {
        assertFalse(startsOnOpen(nothing.copy(pulseEnabled = false, managedFanMode = FanController.CUSTOM)))
        assertFalse(startsOnOpen(nothing.copy(pulseEnabled = false), perAppEnabled = true, configs = true))
        assertFalse(startsOnOpen(nothing))
        assertFalse(startsOnOpen(nothing.copy(autoTdpDefaultEnabled = true), usage = false))
    }
}
