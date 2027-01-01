package com.kei.pulse.appwatch

import com.kei.pulse.model.AppSettings
import com.kei.pulse.model.RgbMode

/**
 * Decides whether the foreground-watcher service should run.
 *
 * The watcher drives two kinds of feature:
 *  - **foreground-dependent** — per-app profiles, AutoTDP, and the OSD overlay all read the foreground
 *    app via UsageStats, so they need the "Usage access" special permission to do anything;
 *  - **foreground-free** — the global Fan mode and joystick RGB just re-assert global hardware state
 *    every tick and never look at the foreground, so they need no permission at all.
 *
 * Gating the *whole* service on Usage Access (the old behaviour) silently killed the global Fan/RGB on a
 * fresh install — and across a reboot — even though they don't need it. Centralising the decision here
 * keeps the service's keep-alive ([ForegroundAppMonitorService]) and the boot restart
 * ([com.kei.pulse.boot.BootCompletedReceiver]) in lock-step so they can never drift apart again.
 */
object WatcherActivation {

    /**
     * Whether the watcher should run, given which features are active and whether Usage Access is granted.
     *
     * Foreground-free features (global Fan / RGB) run with no permission. Foreground-dependent features
     * (per-app, AutoTDP, OSD) can't do anything without Usage Access, so on their own they do NOT keep the
     * service alive without it — there's nothing for it to do but spin.
     */
    fun shouldRun(
        perAppEnabled: Boolean,
        hasPerAppConfigs: Boolean,
        settings: AppSettings,
        hasUsageAccess: Boolean,
    ): Boolean {
        val needsForeground = needsForeground(perAppEnabled, hasPerAppConfigs, settings)
        val foregroundFree = settings.rgbMode != RgbMode.OFF || settings.managedFanMode != null
        return foregroundFree || (needsForeground && hasUsageAccess)
    }

    /**
     * Does opening PULSE start the watcher? Whenever something that is on needs it: after a force-stop, or right after
     * Usage access was granted from the banner, only a saved per-game profile used to start it, so AutoTDP, the Custom
     * fan, the lights and the overlay read "on" with nothing running (2026-12-21 review).
     */
    fun startsOnOpen(perAppEnabled: Boolean, hasPerAppConfigs: Boolean, settings: AppSettings, hasUsageAccess: Boolean): Boolean =
        settings.pulseEnabled && shouldRun(perAppEnabled, hasPerAppConfigs, settings, hasUsageAccess)

    /** Is any feature on that needs to know the app in front (and so needs Usage Access)? */
    fun needsForeground(perAppEnabled: Boolean, hasPerAppConfigs: Boolean, settings: AppSettings): Boolean =
        perAppEnabled || hasPerAppConfigs ||
            settings.autoTdpDefaultEnabled || settings.overlayEnabled || settings.quickAccessEnabled

    /**
     * Show the "PULSE needs Usage Access" banner? Only when something that needs it is ON and the permission
     * is missing — those features then silently did nothing (the toggles showed on, the watcher never ran
     * for them), and a declined first prompt or a later revoke left no trace in the UI (2026-11-14 audit).
     */
    fun usageAccessMissing(
        perAppEnabled: Boolean,
        hasPerAppConfigs: Boolean,
        settings: AppSettings,
        hasUsageAccess: Boolean,
    ): Boolean = !hasUsageAccess && needsForeground(perAppEnabled, hasPerAppConfigs, settings)

    /**
     * Show the "PULSE needs Display over other apps" banner? When the overlay or the Quick Access bar is ON and the
     * permission is missing, both silently draw nothing — and Android's prompt only fires when the toggle is
     * switched on, so a revoke, a restored backup (allowBackup=true carries the toggles to a new device, never
     * the grant) or a reinstall left no trace in the UI (2026-11-15, Portal settings restore).
     */
    fun overlayPermissionMissing(settings: AppSettings, canDrawOverlays: Boolean): Boolean =
        !canDrawOverlays && (settings.overlayEnabled || settings.quickAccessEnabled)
}
