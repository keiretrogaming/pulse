package com.kei.pulse.appwatch

import android.app.AppOpsManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.view.inputmethod.InputMethodManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Process
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import android.media.AudioManager
import androidx.core.content.getSystemService
import com.kei.pulse.AppContainer
import com.kei.pulse.MainActivity
import com.kei.pulse.R
import com.kei.pulse.data.AutoTuneController
import com.kei.pulse.data.CapLedger
import com.kei.pulse.data.FanController
import com.kei.pulse.data.FanCurveController
import com.kei.pulse.data.FpsReader
import com.kei.pulse.data.FrameLimiter
import com.kei.pulse.data.GovernorController
import com.kei.pulse.data.RefreshRateController
import com.kei.pulse.data.RgbController
import com.kei.pulse.data.SocDetector
import com.kei.pulse.data.TelemetryReader
import com.kei.pulse.data.TelemetrySnapshot
import com.kei.pulse.model.AppSettings
import com.kei.pulse.model.AutoTdpBias
import com.kei.pulse.model.CapMechanism
import com.kei.pulse.model.CustomFanGate
import com.kei.pulse.model.CustomFanState
import com.kei.pulse.model.DeviceProfiles
import com.kei.pulse.model.FanAction
import com.kei.pulse.model.FpsEnforcementPlan
import com.kei.pulse.model.FanArbiter
import com.kei.pulse.model.FanCurve
import com.kei.pulse.model.FanTempController
import com.kei.pulse.model.CpuPolicyInfo
import com.kei.pulse.model.PerAppConfig
import com.kei.pulse.model.PerAppRestoreState
import com.kei.pulse.model.PowerTier
import com.kei.pulse.model.ProfileStateResolver
import com.kei.pulse.model.RgbMode
import com.kei.pulse.model.TilePlan
import com.kei.pulse.overlay.OverlayUnlock
import com.kei.pulse.overlay.AutoTdpReadout
import com.kei.pulse.overlay.OverlayConfig
import com.kei.pulse.overlay.OverlayStats
import com.kei.pulse.overlay.PerformanceOverlay
import com.kei.pulse.overlay.QuickAccessAction
import com.kei.pulse.overlay.QuickAccessActions
import com.kei.pulse.overlay.QuickAccessOverlay
import com.kei.pulse.overlay.QuickAccessPerApp
import com.kei.pulse.overlay.QuickAccessScope
import com.kei.pulse.overlay.QuickAccessDispatch
import com.kei.pulse.overlay.MINUTES_SMOOTH_ALPHA
import com.kei.pulse.overlay.batteryMinutesToFull
import com.kei.pulse.overlay.displayMinutes
import com.kei.pulse.overlay.smoothMinutes
import com.kei.pulse.tile.QuickSettingsTileRefresher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlin.math.roundToInt

/**
 * Watches the foreground app via UsageStats (needs the "Usage access" special permission) and
 * applies the bound per-app config when a configured app launches, restoring the pre-launch
 * state when it leaves. Mirrors the sleep monitor's structure: foreground service, mutex-guarded
 * transitions, persisted restore snapshot so a service restart mid-game can still revert.
 */
class ForegroundAppMonitorService : Service() {

    // The handler keeps one failed one-shot job from killing the process (see BackgroundErrors).
    private val serviceScope =
        CoroutineScope(SupervisorJob() + Dispatchers.IO + com.kei.pulse.data.BackgroundErrors.handler("PulseWatcher"))
    private val transitionMutex = com.kei.pulse.data.SessionLock.mutex // shared with the Tune page's mode picks
    private val container by lazy { AppContainer(this) }
    // The in-app settings read is resolved at call time (the service's contentResolver exists by then), and is
    // used only once the DirectReadGate has seen it match the root read (master plan 1.3).
    private val fanController = FanController { key -> android.provider.Settings.System.getString(contentResolver, key) }
    // Every duty write goes through writeFanDuty: the fan agent's target while one runs, and the node itself (root)
    // unless a live agent owns it (master plan 1.4).
    private val fanCurveController = FanCurveController(writeDuty = { duty -> writeFanDuty(duty) })
    private val fanTempController = FanTempController() // closed-loop temp-target PI (Smart Custom-fan mode)

    /** The root fan agent (master plan 1.4) — the 120 ms duty check without a root call per check. */
    private val fanAgent by lazy { com.kei.pulse.data.FanAgentRunner(rootScriptsDir, android.os.Process.myPid()) }

    /** The Quick Access combo agent's device side (master plan 1.6) — process-lifetime, so a device that can't run it is found once. */
    private val comboAgentIo by lazy { com.kei.pulse.data.ComboAgentIo(rootScriptsDir, android.os.Process.myPid()) }

    private fun writeFanDuty(duty: Int) {
        fanAgent.setDuty(duty, android.os.SystemClock.elapsedRealtime()) // no-op unless an agent runs
        if (!fanAgent.owns) FanCurveController.writeDutyToDevice(duty)
    }

    /** The duty the Custom fan means to hold right now (what the slew last wrote). */
    private fun intendedFanDuty(): Int =
        FanCurve.percentToDuty(fanCurveController.appliedPercent, fanCurveController.period)
    private var customFanSupportedCache: Boolean? = null // null = not yet probed (Odin-only node check)
    @Volatile private var customFanRunning = false
    /**
     * PULSE stopped driving the Custom fan and asked for vendor Smart, but no readback has CONFIRMED the fan
     * left manual passthrough yet. Until it does, the fan still counts as held: the deadman stays armed, so a
     * hand-back write that failed (a broken root channel) can't leave `fan_mode=6` with no one watching
     * (2026-11-14 audit — the old fire-and-forget write cleared the hold before the write had even run).
     */
    @Volatile private var fanReleasePending = false
    private var fanReleaseRetryTicks = 0
    /** Consecutive Custom-fan ticks with NO temperature reading at all (both sensors failed). */
    private var fanTempMissingTicks = 0
    /** Edge latch for the "heartbeat withheld" breadcrumb. */
    private var heartbeatWithheld = false
    /**
     * Android's own thermal status (`PowerManager.THERMAL_STATUS_*`), pushed by the system listener. Sets a
     * minimum Custom-fan duty when the OS says the device is hot (GitHub #27 — see [ThermalFanFloor]).
     */
    @Volatile private var thermalStatus = 0
    private var lastThermalFloor = 0
    private val thermalStatusListener = android.os.PowerManager.OnThermalStatusChangedListener { status ->
        thermalStatus = status
    }

    /**
     * THERMAL_BUDGET only: Android's thermal headroom FORECAST ([HEADROOM_FORECAST_SEC] ahead; 1.0 = severe throttling), read
     * at most every [HEADROOM_PERIOD_MS] — the API returns NaN when called more often. Null = unsupported or not read yet.
     */
    private var thermalHeadroom: Float? = null
    private var headroomReadAtMs = 0L

    /** The deadman: hands the device back if PULSE dies or freezes while holding it (GitHub #32). */
    private val deadman by lazy { com.kei.pulse.data.DeadmanWatchdog(this) }
    private var fanLoopJob: Job? = null // fast duty slew loop (drives the Custom curve smoothly)
    private var smoothedFanTempC: Float? = null // EMA of the SoC temp so curve targeting ignores ±1°C noise
    // IDLE-ON-SMART gate (global Custom fan only): engage fan_mode=6 only when active cooling is needed, else
    // leave the fan on vendor Smart so a dead PULSE can't strand the duty loud. See [CustomFanGate].
    private var customFanGate = CustomFanState()
    private val refreshRateController get() = container.refreshRateController // context-aware (Screen-2 fix)
    private val governorController = GovernorController()
    // Lazy: filesDir is not available while the service is being constructed. The script dir makes every tick's
    // telemetry ONE root call instead of ~12 (master plan 1.2).
    private val telemetryReader by lazy { TelemetryReader(rootScriptsDir) }

    /** The app-private dir the stock PServer root shell reads our script files from. Lazy: filesDir needs a context. */
    private val rootScriptsDir by lazy { java.io.File(filesDir, "root-scripts") }
    // A second screen (Thor, Duo Lite Plus): count the game's own presents, not the second screen's too
    // (see FpsReader.buildLayerTimestatsScript).
    private val fpsReader by lazy { FpsReader(this, gameLayerOnly = refreshRateController.hasSecondScreen) }
    private val overlay by lazy { PerformanceOverlay(this) }
    private val switchBanner by lazy { com.kei.pulse.overlay.SwitchBannerOverlay(this) }
    private val quickAccessLazy = lazy {
        // The bar's "Frame target" chips must show THIS device's AutoTDP options — same source AND same
        // effective-panel input as the main UI and the session's snap, so the surfaces can't drift. Kept
        // current afterwards by [refreshQaFpsOptions] + [applyAutoTdpRegulation].
        QuickAccessOverlay(
            this,
            PerAppConfig.fpsTargetsFor(
                container.repository.socModel(),
                refreshRateController.effectivePanelRates(),
            ),
        ).also { bar ->
            // Opening the bar ends an overlay move: the move bar sits above it and would keep the controller.
            bar.onOpened = { overlay.endMoving() }
            // The bar always draws above the overlay (an overlay window added after it used to cover the open panel).
            overlay.onWindowAdded = { bar.outrankedBy() }
        }
    }
    private val quickAccess by quickAccessLazy
    private var qaFpsRefreshTick = 0

    /**
     * Re-derive the bar's frame-target chips while it can be shown — DUAL-INTERNAL ONLY (the Thor), the one
     * topology whose grid moves at runtime: the vendor tile / AYN's dual-screen assistant switch the panel
     * ceiling 120↔60, and the grid follows it ({30,40,60,120} ↔ {30,60}). Single-panel devices have a fixed
     * mode list, so they skip this entirely (no extra root reads). One `settings get` every
     * [QA_FPS_REFRESH_TICKS] ticks.
     */
    private fun refreshQaFpsOptions() {
        if (!refreshRateController.isDualInternal) return
        if (qaFpsRefreshTick++ % QA_FPS_REFRESH_TICKS != 0) return
        quickAccess.updateFpsOptions(
            PerAppConfig.fpsTargetsFor(container.repository.socModel(), refreshRateController.effectivePanelRates()),
        )
    }
    private var comboJob: Job? = null // getevent detect loop for the Quick Access combo (when set + enabled)
    private var comboWatching: String? = null // the combo string the live comboJob is watching
    // The combo watcher stays ARMED whenever the bar is enabled+permitted (surviving neutral-foreground
    // blips — Settings, home — which used to kill it and cost a ~1 s re-arm on return); only the ACTION is
    // gated on the bar being showable, so the combo still opens nothing outside a game. Screen-off disarms
    // it (the TOTAL-sleep one-shot), killing the getevent producer for the night.
    @Volatile
    private var qaComboActionAllowed = false
    // TOTAL-sleep gate edge tracking ([SleepGate]): true at start (the service starts from user interaction).
    private var screenWasOn = true
    private var qaSettingsJob: Job? = null // reactive settings feed for the QA bar (replaces per-tick snapshots)
    private var loggingJob: Job? = null // reactive feed that starts/stops the detailed on-disk logger
    private var logMirrorTick = 0 // paces the ~30s root mirror of the detailed log to /storage/emulated/0/PULSE
    // Quick Access Bar (experimental). Default-OFF, so inert unless the user enables it. AutoTDP controls
    // target the FOREGROUND game's per-app profile; fan/RGB/OSD are global. Either way we push the updated
    // state straight back to the overlay so the panel reflects instantly (no poll-tick lag).
    private val quickAccessActions = QuickAccessActions { action ->
        serviceScope.launch { applyQuickAccessAction(action) }
    }

    private suspend fun applyQuickAccessAction(action: QuickAccessAction) {
        if (abRun != null) abAbortRequest = "quick-access" // the user took over: the A/B ends on their choice
        if (sweepRun != null) sweepAbortRequest = "quick-access"
        if (govRun != null) govAbortRequest = "quick-access"
        if (QuickAccessPerApp.isPerAppAction(action)) {
            val settings = QuickAccessScope.shown(
                container.settingsStorage.settings.first(), container.perAppConfigStorage.switchedOff.first(),
            )
            // SteamOS-style scope: "All games" routes the perf edit to the GLOBAL default instead of the
            // foreground game's per-app profile (pure decision in QuickAccessScope; the device apply reuses the
            // verified foreground/AutoTDP/tier paths).
            val target = boundPackage ?: lastForeground
            // The routing decision is the pure, matrix-tested QuickAccessDispatch.route.
            val route = QuickAccessDispatch.route(action, settings.quickAccessPerGameScope, target, boundPackage)
            if (route == QuickAccessDispatch.Route.Global) {
                applyGlobalPerfAction(action)
                return
            }
            val pkg = target ?: return
            val perAppStore = container.perAppConfigStorage
            val existing = perAppStore.configs.first().firstOrNull { it.packageName == pkg }
            // The toggle needs the global AutoTDP default to flip the EFFECTIVE state (so turning off writes an
            // explicit AUTO_OFF that overrides a global-on, not a null that re-inherits it — QA bug #1).
            val globalDefault = settings.autoTdpDefaultEnabled
            val updated = QuickAccessPerApp.applyPerAppAction(existing, pkg, action, globalDefault)
            // OPTIMISTIC UI — reflect the pick in the panel IMMEDIATELY, before the slow part (a DataStore write
            // + the root device apply under transitionMutex). This is what makes mode-switching feel Deck-snappy:
            // the chip highlights at once and the device catches up a beat later. The in-memory `boundConfig` is
            // updated inside applyLiveEdit UNDER transitionMutex (the only other writer is handleForegroundChange,
            // also under the lock) so the bound state is never mutated lock-free.
            quickAccess.updatePerApp(updated)
            perAppStore.saveConfig(updated)
            perAppStore.persistEnabled(true) // per-app must be on for the profile to take effect
            // AUDIT: one line per applied action — the ten-second answer to "why did X change?" (the
            // bias=SMOOTH incident took a DataStore autopsy because nothing logged applied actions).
            com.kei.pulse.data.PulseLog.i("PulseQA", "${com.kei.pulse.overlay.QuickAccess.auditLabel(action)} → $pkg (per-game)")
            // Make the edit take effect on the RUNNING game NOW — the poll loop only re-binds on a foreground
            // CHANGE, so without this a pick would wait for an alt-tab (QA bug #2).
            when (route) {
                QuickAccessDispatch.Route.LiveEdit -> applyLiveEdit(pkg, updated, action, globalDefault)
                // The game was NOT bound (no profile, following a global tier): run the bind path so the
                // profile just saved takes over now — it snapshots the pre-game state on entry, so leaving the
                // game still restores the global tier. Called OUTSIDE transitionMutex (it takes the lock
                // itself and is not reentrant — the applyScopeCommit pattern). Field bug 2026-11-12.
                QuickAccessDispatch.Route.Bind -> handleForegroundChange(pkg)
                else -> Unit
            }
            return
        }
        // Global system controls (set-and-leave, like the Deck) — applied directly to the device; the panel
        // reflects the live value from telemetry (read each poll into OverlayStats), not AppSettings.
        when (action) {
            // Brightness/Volume stay on raw android.util.Log (logcat-only) BY CHOICE: they fire per 5% step, so
            // a single drag emits ~20 lines — the deliberately-excluded high-frequency case (like the per-tick
            // fan steady-state lines). The durable QA audit trail above is the incident-class actions only
            // (mode/tier/scope/power/gpu). Keep these `android.util.Log.d` so the completeness guard skips them.
            is QuickAccessAction.SetBrightness -> {
                android.util.Log.d("PulseQA", com.kei.pulse.overlay.QuickAccess.auditLabel(action))
                applyBrightnessPercent(action.percent)
                return
            }
            is QuickAccessAction.SetVolume -> {
                android.util.Log.d("PulseQA", com.kei.pulse.overlay.QuickAccess.auditLabel(action))
                applyVolumePercent(action.percent)
                return
            }
            // Close the bar and hand the controller to the overlay's move bar.
            QuickAccessAction.MoveOverlay -> {
                com.kei.pulse.data.PulseLog.i("PulseQA", com.kei.pulse.overlay.QuickAccess.auditLabel(action))
                quickAccess.close("move-overlay")
                setOverlayLocked(false, "quick-access")
                return
            }
            else -> Unit
        }
        val store = container.settingsStorage
        val next = com.kei.pulse.overlay.QuickAccess.reduce(store.settings.first(), action)
        // No optimistic updateSettings push here: the panel's settings come from the REACTIVE feed, which
        // emits within ms of the persist below. An optimistic push raced other persists' re-emissions (any
        // mid-session settings write re-emits the whole snapshot) and could revert the chip for a frame.
        when (action) {
            is QuickAccessAction.SetFanMode -> store.persistManagedFanMode(next.managedFanMode)
            is QuickAccessAction.SetFanTargetTemp -> store.persistFanTargetTemp(next.fanTargetTempC)
            is QuickAccessAction.SetFanBias -> store.persistFanBias(next.fanBias)
            is QuickAccessAction.SetFanSmart -> store.persistFanSmartEnabled(next.fanSmartEnabled)
            is QuickAccessAction.SetRgbMode -> {
                store.persistRgbMode(next.rgbMode)
                // A lit mode switches the joystick lights on, once, now (Off puts the switch back via off()).
                if (next.rgbMode != RgbMode.OFF) rgbController.switchLightsOnForPick()
            }
            is QuickAccessAction.SetRgbColor ->
                store.persistRgbManualStick(com.kei.pulse.model.RgbStick.BOTH, next.rgbManualLeftColor, next.rgbManualLeftBrightness)
            is QuickAccessAction.SetOverlayEnabled -> store.persistOverlayEnabled(next.overlayEnabled)
            is QuickAccessAction.SetOverlayPreset -> {
                store.persistOverlayPreset(next.overlayPreset)
                store.persistOverlayElements(next.overlayElements)
            }
            is QuickAccessAction.SetOverlayScale ->
                store.persistOverlayScale(action.preset, com.kei.pulse.model.OverlayScale.of(next, action.preset))
            is QuickAccessAction.SetOverlayAnchor -> {
                val group = com.kei.pulse.model.OverlayPlacement.groupOf(action.preset)
                store.persistOverlaySpot(group, com.kei.pulse.model.OverlayPlacement.of(next, group))
            }
            QuickAccessAction.MoveOverlay -> Unit // handled above
            is QuickAccessAction.SetScope -> {
                store.persistQuickAccessPerGameScope(next.quickAccessPerGameScope)
                applyScopeCommit(action.perGame)
            }
            is QuickAccessAction.SetPowerTarget -> applyQaPowerTarget(next.powerTargetPercent, next.powerTargetEnabled)
            is QuickAccessAction.SetGpuCap -> applyQaGpuCap(action.freqKhz)
            is QuickAccessAction.SetBrightness, is QuickAccessAction.SetVolume -> Unit // global system, handled above
            is QuickAccessAction.ToggleAutoTdp, is QuickAccessAction.SetTier, is QuickAccessAction.SetStockMode,
            is QuickAccessAction.SetFpsTarget, is QuickAccessAction.SetBias,
            is QuickAccessAction.SetAggressivePark -> Unit // perf, handled above (per-app or global)
        }
        com.kei.pulse.data.PulseLog.i("PulseQA", "${com.kei.pulse.overlay.QuickAccess.auditLabel(action)} (global)")
    }

    /**
     * Apply a Quick Access PERFORMANCE edit in GLOBAL scope ("All games"): write the global default + reflect
     * it in the bar, then make it take effect on the running foreground game by reusing the already-verified
     * paths (the foreground bind reconciler / the AutoTDP re-push / the device-wide tier apply). A game with
     * its OWN per-app binding is never disturbed — the edit-switch model is non-destructive (see
     * [QuickAccessScope.followsGlobal]). NOTE: the live device behavior here (esp. the tier vs. the bound-game
     * restore snapshot) is the on-device verification target for this feature — the routing/reduce is unit-tested.
     */
    private suspend fun applyGlobalPerfAction(action: QuickAccessAction) {
        val store = container.settingsStorage
        val next = QuickAccessScope.globalReduce(store.settings.first(), action)
        // (No optimistic updateSettings — the reactive settings feed reflects the persist within ms.)
        when (action) {
            is QuickAccessAction.ToggleAutoTdp, is QuickAccessAction.SetStockMode -> if (next.autoTdpDefaultEnabled) {
                // The tile's path: it also lets go of the tier's caps, which used to stay on between games.
                applyTileMode(TilePlan.Mode.AUTO_TDP)
            } else {
                store.persistAutoTdpDefaultEnabled(false)
                // Reconcile the foreground game's AutoTDP bind state to the new default via the SAME path a
                // foreground change uses (it owns its snapshot/restore). A per-app-bound game is a no-op.
                (boundPackage ?: lastForeground)?.let { handleForegroundChange(it) }
            }
            is QuickAccessAction.SetFpsTarget -> {
                store.persistAutoTdpFpsTarget(next.autoTdpFpsTarget)
                repushGlobalAutoTdp(QuickAccessScope.GlobalPerfField.FPS)
            }
            is QuickAccessAction.SetBias -> {
                store.persistAutoTdpBias(next.autoTdpBias)
                repushGlobalAutoTdp(QuickAccessScope.GlobalPerfField.BIAS)
            }
            is QuickAccessAction.SetAggressivePark -> {
                store.persistAutoTdpAggressivePark(next.autoTdpAggressivePark)
                repushGlobalAutoTdp(QuickAccessScope.GlobalPerfField.PARK)
            }
            is QuickAccessAction.SetTier -> {
                store.persistAutoTdpDefaultEnabled(false)
                store.persistActiveTierLabel(action.tier.label)
                applyGlobalTier(action.tier)
            }
            else -> Unit
        }
        com.kei.pulse.data.PulseLog.i("PulseQA", "${com.kei.pulse.overlay.QuickAccess.auditLabel(action)} (global default)")
    }

    /**
     * Re-push the global AutoTDP target/bias/park to a RUNNING session that DERIVES [field] from the global —
     * a following-global game, or an AUTO_BINDING game whose per-app value for that field is null (its
     * `effective*` falls back to the global; gating on followsGlobal alone missed those). Passes the bound
     * config so the session's OTHER per-app values stay in force.
     */
    private suspend fun repushGlobalAutoTdp(field: QuickAccessScope.GlobalPerfField) {
        transitionMutex.withLock {
            val pkg = autoTdpPackage ?: return
            if (QuickAccessScope.receivesGlobalPerfEdit(boundConfig, field)) applyAutoTdpRegulation(pkg, boundConfig)
        }
    }

    /**
     * The Quick Access Power Target slider — the SACRED apply path, mirroring the in-app slider exactly:
     * caps from the shared [com.kei.pulse.model.PowerTargetMath], applied via
     * `repository.applyValues(persistAsCustom = true)`, and — the part the vendor daemon punishes you for
     * skipping — [captureBoundReassertCaps] afterwards so the per-tick re-assert holds the NEW caps instead
     * of stomping them back to the old ones. Persist mirrors the in-app persistTuning pair (live tuning state
     * + the Custom side-control snapshot, so preset⟷Custom cycling restores the knob). While an AutoTDP
     * session owns the clocks the device write is SKIPPED (persist-only) — AutoTDP re-asserts its own caps
     * every tick and would fight any direct write.
     */
    private suspend fun applyQaPowerTarget(percent: Int, enabled: Boolean) {
        val store = container.settingsStorage
        val s = store.settings.first()
        store.persistTuningState(
            powerTargetEnabled = enabled,
            powerTargetPercent = percent,
            powerTargetCpuOnly = s.powerTargetCpuOnly,
            gpuLocked = s.gpuLocked,
            gpuFloorPercent = s.gpuFloorPercent,
            cpuFloorPercent = s.cpuFloorPercent,
            activeTierLabel = PowerTier.CUSTOM.label, // a Power Target edit is a Custom-tier edit, as in-app
            primeCoreBoostLimited = s.primeCoreBoostLimited,
        )
        store.persistCustomTuning(
            store.customTuning.first().copy(powerTargetEnabled = enabled, powerTargetPercent = percent),
        )
        transitionMutex.withLock {
            if (autoTdpPackage != null) {
                com.kei.pulse.data.PulseLog.i("PulseQA", "SetPowerTarget $percent% persisted only — AutoTDP owns the clocks")
                return
            }
            val policies = ensurePolicies()
            if (policies.isEmpty()) return
            container.repository.applyPowerTarget(
                policies = policies,
                percent = percent,
                cpuOnly = s.powerTargetCpuOnly,
                // A Power Target edit is a Custom edit: the saved Custom lock/floor must survive it
                // (GitHub #24 — the in-app slider and this bar both lost the GPU floor on every step).
                floors = container.repository.customFloors(),
            )
            if (boundPackage != null) captureBoundReassertCaps()
        }
    }

    /**
     * The Quick Access GPU-cap stepper. The merge-with-saved-Custom logic lives in
     * [com.kei.pulse.data.PerformanceRepository.applyGpuCap] (a partial persistAsCustom map would wipe the
     * saved CPU values); this wraps it with the same AutoTDP guard + re-assert capture as the Power Target.
     */
    private suspend fun applyQaGpuCap(freqKhz: Int) {
        transitionMutex.withLock {
            if (autoTdpPackage != null) {
                com.kei.pulse.data.PulseLog.i("PulseQA", "SetGpuCap ${freqKhz / 1000}MHz skipped — AutoTDP owns the clocks")
                return
            }
            container.repository.applyGpuCap(freqKhz)
            if (boundPackage != null) captureBoundReassertCaps()
        }
    }

    /**
     * The scope switch's REAL semantics (user-chosen 2026-07-03, committed via an explicit A-press on the
     * bar): "Global" DELETES the foreground game's per-app profile so it truly follows the global defaults;
     * "Per-Game" creates one seeded from the current effective global mode. The plan is the pure, tested
     * [QuickAccessScope.scopeCommitPlan]; the device re-resolve reuses [handleForegroundChange] — which owns
     * transitionMutex and the snapshot/restore contract, so do NOT wrap this in the mutex (not reentrant) —
     * with force=true so a same-package rebind isn't skipped. The pre-game snapshot lives in separate storage
     * and is untouched by the profile delete, so game-exit still restores it.
     */
    private suspend fun applyScopeCommit(perGame: Boolean) {
        val pkg = boundPackage ?: lastForeground
        val stored = pkg?.let { p -> container.perAppConfigStorage.configs.first().firstOrNull { it.packageName == p } }
        val profilesOn = container.perAppConfigStorage.enabled.first()
        if (perGame && stored != null && !profilesOn) {
            // Its own profile is saved but the per-game switch is off: Per-Game turns the switch on and that profile is back.
            container.perAppConfigStorage.persistEnabled(true)
            quickAccess.updatePerApp(stored)
            handleForegroundChange(stored.packageName, force = true)
            com.kei.pulse.data.PulseLog.i("PulseQA", "ScopeCommit PER-GAME: per-game profiles on again, using ${stored.packageName}'s")
            return
        }
        // A profile that isn't in force must not be deleted by a switch that says nothing about it.
        val existing = stored.takeIf { profilesOn }
        val settings = container.settingsStorage.settings.first()
        when (val plan = QuickAccessScope.scopeCommitPlan(perGame, pkg, existing, settings)) {
            is QuickAccessScope.ScopeCommit.DeleteProfile -> {
                container.perAppConfigStorage.removeConfig(plan.packageName)
                quickAccess.updatePerApp(null) // optimistic — the reactive rebind catches up a beat later
                handleForegroundChange(plan.packageName, force = true)
                com.kei.pulse.data.PulseLog.i("PulseQA", "ScopeCommit GLOBAL: removed profile for ${plan.packageName}")
            }
            is QuickAccessScope.ScopeCommit.CreateSeeded -> {
                container.perAppConfigStorage.saveConfig(plan.config)
                container.perAppConfigStorage.persistEnabled(true) // per-app must be on for the profile to bind
                quickAccess.updatePerApp(plan.config)
                handleForegroundChange(plan.config.packageName, force = true)
                com.kei.pulse.data.PulseLog.i(
                    "PulseQA",
                    "ScopeCommit PER-GAME: created profile for ${plan.config.packageName} (${plan.config.profileBinding})",
                )
            }
            QuickAccessScope.ScopeCommit.FlagOnly ->
                com.kei.pulse.data.PulseLog.i("PulseQA", "ScopeCommit ${if (perGame) "PER-GAME" else "GLOBAL"}: flag only (pkg=$pkg)")
        }
    }

    /**
     * Apply a power tier device-wide (the set-and-leave main-UI path). NON-DESTRUCTIVE: when a game with its
     * OWN per-app binding is foreground, only the persisted default changes — writing the device would just be
     * stomped back by the bound game's cap re-assert ~2s later (a pure UI-vs-device divergence flicker). The
     * tier lands when a following-global context is next active. A following-global AutoTDP session is stopped
     * first so it doesn't fight the tier's caps.
     */
    private suspend fun applyGlobalTier(tier: PowerTier): TilePlan.Outcome {
        transitionMutex.withLock {
            val bound = boundPackage != null
            if (bound && !QuickAccessScope.followsGlobal(boundConfig)) {
                // The game keeps its OWN profile (writing the device now would be stomped by its cap
                // re-assert). The new global tier lands when the game is left — so the snapshot that exit
                // restores must point at it, or the pick is silently lost (it used to be).
                container.settingsStorage.persistAmbientTier(tier)
                retargetRestore(tier)
                return TilePlan.Outcome.GAME_KEEPS_OWN
            }
            if (autoTdpPackage != null) {
                stopAutoTdp()
                clearBoundReassert()
            }
            // The device now holds [tier]: make the persisted side-control flags say so too (a preset
            // releases Power Target / GPU lock+floor / CPU floor; Custom restores the saved ones), or the
            // main app shows chips for controls the device no longer holds.
            val outcome = settleTier(container, tier, applyAmbientTier(tier))
            // Still bound (a game on the global AutoTDP default): its session snapshot would put the OLD
            // tier back on exit.
            if (bound && outcome == TilePlan.Outcome.APPLIED) retargetRestore(tier)
            return outcome
        }
    }

    /** Apply [tier] device-wide the way the main app does. True when the clocks were written. */
    private suspend fun applyAmbientTier(tier: PowerTier): Boolean = container.repository.applyAmbientTier(tier).isSuccess

    /**
     * A mode picked on the Quick Settings tile while the watcher runs: the GLOBAL mode, whatever Quick Access's scope
     * says. A tier takes the same path as Quick Access's "All games"; AutoTDP starts for the game in front, unless that
     * game has a profile of its own ([TilePlan.autoTdpRoute]).
     */
    private suspend fun applyTileMode(mode: TilePlan.Mode): TilePlan.Outcome {
        val store = container.settingsStorage
        mode.tier?.let { tier ->
            store.persistGlobalMode(autoTdp = false, tierLabel = tier.label)
            return applyGlobalTier(tier)
        }
        store.persistGlobalMode(autoTdp = true, tierLabel = null)
        var opened = true
        val route = transitionMutex.withLock {
            TilePlan.autoTdpRoute(
                gameBound = boundPackage != null,
                gameFollowsGlobal = QuickAccessScope.followsGlobal(boundConfig),
                sessionRunning = autoTdpPackage != null,
            ).also { r ->
                when (r) {
                    TilePlan.AutoTdpRoute.FROM_HOME -> opened = container.repository.releaseForAutoTdp().isSuccess
                    // Leaving the game lands on AutoTDP's open clocks, not on the tier the snapshot holds.
                    TilePlan.AutoTdpRoute.RESTART_GAME, TilePlan.AutoTdpRoute.AFTER_GAME -> retargetRestoreToOpenClocks()
                    TilePlan.AutoTdpRoute.ALREADY_ON -> Unit
                }
            }
        }
        // Outside the lock: the bind path takes it itself.
        when (route) {
            TilePlan.AutoTdpRoute.FROM_HOME -> lastForeground?.let { handleForegroundChange(it) }
            TilePlan.AutoTdpRoute.RESTART_GAME -> boundPackage?.let { handleForegroundChange(it, force = true) }
            else -> Unit
        }
        return when {
            !opened -> TilePlan.Outcome.FAILED
            route == TilePlan.AutoTdpRoute.AFTER_GAME -> TilePlan.Outcome.GAME_KEEPS_OWN
            else -> TilePlan.Outcome.APPLIED
        }
    }

    /** Point the stored game-exit snapshot at AutoTDP's open clocks (see [PerAppRestoreState.retargetedToOpenClocks]). */
    private suspend fun retargetRestoreToOpenClocks() {
        val moved = container.perAppConfigStorage.retargetRestore {
            it.retargetedToOpenClocks(container.repository.openClocks(), container.repository.stockGovernor(it.governor))
        }
        if (!moved) return
        com.kei.pulse.data.PulseLog.i("PulseXition", "retarget pkg=${boundPackage ?: "-"} exit-tier=open-clocks")
    }

    /** Point the stored game-exit snapshot at [tier] (see [PerAppRestoreState.retargetedTo]). */
    private suspend fun retargetRestore(tier: PowerTier) {
        if (!container.perAppConfigStorage.retargetRestore { it.retargetedTo(tier) }) return
        com.kei.pulse.data.PulseLog.i("PulseXition", "retarget pkg=${boundPackage ?: "-"} exit-tier=${tier.label}")
    }

    /**
     * Apply a Quick Access per-app edit to the ALREADY-RUNNING foreground game so it takes effect now (the poll
     * loop only re-binds on a foreground CHANGE). Handles: AutoTDP toggled on/off live; a switch to a power
     * TIER (stop AutoTDP, apply the tier's caps, hold them); and a live AutoTDP value edit (re-push
     * target/bias/park + frame cap). Held under [transitionMutex] so it can't race a concurrent foreground
     * bind/unbind. The pre-game restore snapshot was captured on ENTRY and is left untouched here, so leaving
     * the game still restores cleanly no matter how many times the mode was switched mid-session.
     */
    private suspend fun applyLiveEdit(
        pkg: String,
        config: PerAppConfig,
        action: QuickAccessAction,
        globalDefault: Boolean,
    ) {
        transitionMutex.withLock {
            if (pkg != boundPackage) return // foreground moved on while we were saving — let the bind path handle it
            val bindBefore = enterBindLabel(boundConfig)
            boundConfig = config // update the bound state UNDER the lock — the only writers are here + handleForegroundChange
            val effectiveOn = QuickAccessPerApp.effectiveAutoTdpOn(config, globalDefault)
            val running = autoTdpPackage == pkg
            when {
                action is QuickAccessAction.ToggleAutoTdp && effectiveOn && !running -> {
                    clearBoundReassert() // drop any prior tier/Custom cap-hold before AutoTDP takes the clocks
                    startAutoTdp(pkg, config)
                }
                action is QuickAccessAction.ToggleAutoTdp && !effectiveOn && running -> {
                    // Turned AutoTDP OFF for the running game → stop tuning, reopening the clocks to stock. The
                    // pre-game snapshot is restored when the game is actually left (the unbind path).
                    stopAutoTdp()
                    clearBoundReassert()
                }
                action is QuickAccessAction.SetTier -> {
                    // Live mode switch to a power tier: drop AutoTDP if it was running (reopens the clocks), drop
                    // any prior cap-hold + locks, apply the tier's caps + governor (+ fan/refresh extras) via the
                    // SAME path the foreground-bind uses, then hold those caps against the vendor daemon each
                    // tick. The pre-game snapshot is untouched, so leaving the game restores cleanly.
                    if (running) stopAutoTdp()
                    clearBoundReassert()
                    applyConfig(config)
                    captureBoundReassertCaps()
                }
                action is QuickAccessAction.SetStockMode -> {
                    // "Stock — don't tune" live: PULSE hands off this game. Stop AutoTDP (reopens the clocks)
                    // and release any held tier/Custom caps + locks back to stock. The pre-game snapshot still
                    // restores on exit; the AUTO_OFF binding keeps the game hands-off on future launches.
                    if (running) stopAutoTdp()
                    clearBoundReassert()
                    applyStock(config.profileBinding)
                }
                running -> applyAutoTdpRegulation(pkg, config) // live AutoTDP value edit (fps / bias / park)
            }
            // The transition audit answers "what did PULSE apply to this game, and when?" — but `enter` is
            // written once, at bind time, so a Quick Access mode switch four seconds later left the trail
            // naming a binding the device was no longer running (field log 2026-07-24: `bind=Power_Saving`
            // while AutoTDP ran for 13 minutes). Record the switch so the trail stays true on its own.
            val bindAfter = enterBindLabel(config)
            if (bindAfter != bindBefore) {
                com.kei.pulse.data.PulseLog.i("PulseXition", "rebind pkg=$pkg from=$bindBefore to=$bindAfter")
            }
        }
    }

    /**
     * Start/stop the getevent combo-detect loop to match the current state: run it only while the Quick
     * Access bar is active AND a combo is set, restart it if the combo changed, and cancel it otherwise.
     */
    /** Apply screen brightness (0..100) globally via root: disable auto-brightness, set the 0..255 value.
     *  Two separate commands per the per-node convention (never compound PServer writes); the slider's
     *  telemetry reconcile is the read-back. */
    private fun applyBrightnessPercent(percent: Int) {
        val v = (percent.coerceIn(0, 100) * 255 / 100).coerceIn(1, 255)
        com.kei.pulse.root.RootSupport.runRootCommand("settings put system screen_brightness_mode 0")
        com.kei.pulse.root.RootSupport.runRootCommand("settings put system screen_brightness $v")
    }

    /** Apply media volume (0..100) via AudioManager (no root needed). */
    private fun applyVolumePercent(percent: Int) {
        val am = getSystemService<AudioManager>() ?: return
        val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        if (max <= 0) return
        val index = com.kei.pulse.model.VolumeSteps.toIndex(percent, max, am.getStreamVolume(AudioManager.STREAM_MUSIC))
        am.setStreamVolume(AudioManager.STREAM_MUSIC, index, 0)
    }

    /** Current screen brightness as 0..100 (manual value), for the System slider; null if unreadable. */
    private fun readBrightnessPercent(): Int? = try {
        val v = android.provider.Settings.System.getInt(contentResolver, android.provider.Settings.System.SCREEN_BRIGHTNESS)
        (v * 100 / 255).coerceIn(0, 100)
    } catch (e: Exception) { // noqa: BLE001 — Settings read can throw SettingNotFoundException; just show "unknown"
        null
    }

    /** Current media volume as 0..100, for the System slider; null if unreadable. */
    private fun readVolumePercent(): Int? {
        val am = getSystemService<AudioManager>() ?: return null
        val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        return if (max > 0) com.kei.pulse.model.VolumeSteps.toPercent(am.getStreamVolume(AudioManager.STREAM_MUSIC), max) else null
    }

    private fun ensureComboWatcher(settings: AppSettings, active: Boolean) {
        val combo = settings.quickAccessCombo
        val want = active && !combo.isNullOrBlank()
        if (!want) {
            comboJob?.cancel()
            comboJob = null
            comboWatching = null
            return
        }
        if (comboJob?.isActive == true && comboWatching == combo) return
        comboJob?.cancel()
        comboWatching = combo
        val keys = com.kei.pulse.data.InputComboParser.decode(combo)
        comboJob = serviceScope.launch {
            // Stream-capable watcher: the producer script needs the file-based runner (PServer inline
            // truncation). The action gate keeps the combo in-game-only even though detection stays armed.
            com.kei.pulse.data.InputComboWatcher(
                runScript = { contents ->
                    com.kei.pulse.root.RootSupport.runGeneratedScript(this@ForegroundAppMonitorService, "qa_combo_producer.sh", contents)
                },
                fastPoll = { qaComboActionAllowed },
                agent = comboAgentIo,
            ).detect(keys) { if (qaComboActionAllowed) quickAccess.toggle() }
        }
    }

    /**
     * Feed the Quick Access bar its settings REACTIVELY (the DataStore flow emits only on an actual change)
     * instead of re-pushing a `.first()` snapshot every poll tick. The per-tick snapshot raced the optimistic
     * update: a tick landing in the ~persist window shoved the OLD value back for a beat (the fan-mode "jumps
     * back for a second" flicker). The flow only ever moves old→new, so it can never revert an optimistic pick.
     */
    private fun ensureQuickAccessSettingsFeed(active: Boolean) {
        if (!active) {
            qaSettingsJob?.cancel()
            qaSettingsJob = null
            return
        }
        if (qaSettingsJob?.isActive == true) return
        qaSettingsJob = serviceScope.launch {
            kotlinx.coroutines.flow.combine(
                container.settingsStorage.settings, container.perAppConfigStorage.switchedOff, QuickAccessScope::shown,
            ).collect { quickAccess.updateSettings(it) }
        }
    }

    /**
     * Reactively start/stop the durable on-disk logger from the `detailedLoggingEnabled` setting. Always
     * running while the service is alive (independent of the QA feed): flips the writer the instant the
     * Settings toggle changes, screen on or off. Default OFF ⇒ no writer instance, and [PulseLog] is a
     * plain logcat passthrough with a one-null-check tax.
     */
    private fun ensureDetailedLoggingFeed() {
        if (loggingJob?.isActive == true) return
        loggingJob = serviceScope.launch {
            var loggingOn = false
            container.settingsStorage.settings.collect { s ->
                if (s.detailedLoggingEnabled != loggingOn) {
                    loggingOn = s.detailedLoggingEnabled
                    applyDetailedLogging(loggingOn)
                    if (loggingOn) {
                        // Every session FILE gets its own header, written the moment the writer exists — not
                        // on the next awake poll tick. A file born while the screen is off (or a process
                        // that dies before its first awake tick) used to be anonymous: no device, no
                        // version, no PRIOR-EXIT.
                        sessionHeaderEmitted.set(false)
                        runCatching { emitLogOneShots(s) }
                    }
                }
            }
        }
    }

    private fun applyDetailedLogging(enabled: Boolean) {
        if (enabled) {
            if (com.kei.pulse.data.PulseLog.writer == null) {
                com.kei.pulse.data.PulseLog.writer =
                    com.kei.pulse.data.PulseFileLogger(java.io.File(applicationContext.filesDir, "logs"))
                        .also { it.start() }
            }
        } else {
            val w = com.kei.pulse.data.PulseLog.writer
            com.kei.pulse.data.PulseLog.writer = null // stop new offers immediately
            if (w != null) {
                Thread {
                    runCatching { w.stop() } // drain+join off-main
                    runCatching { mirrorDetailedLogs() } // one final mirror so /PULSE has the complete file
                }.start()
            }
        }
    }

    /**
     * Copy the newest detailed-log session file to /storage/emulated/0/PULSE/ (Main Storage, PULSE folder) so
     * the user can grab/share it on-device with a file manager — no PC, no "All files access" permission.
     * The fast writer stays on app-private storage (root-free hot path); this mirrors via PServer root at a
     * ~30 s cadence (see the poll loop) + once on toggle-off. `chmod 0644` makes it file-manager-readable;
     * a 14-day `find -mtime` prune keeps the folder in step with [LogRetention]. Best-effort — a mirror
     * failure never affects logging or tuning.
     */
    private fun mirrorDetailedLogs() {
        val logsDir = java.io.File(applicationContext.filesDir, "logs").absolutePath
        val d = "${'$'}" // a literal shell '$' — kept out of Kotlin's string-template parser
        val script = """
            mkdir -p /storage/emulated/0/PULSE
            newest=${d}(ls -t "$logsDir"/pulse-session-*.log 2>/dev/null | head -1)
            if [ -n "${d}newest" ]; then
              cp "${d}newest" /storage/emulated/0/PULSE/ 2>/dev/null
              chmod 0644 "/storage/emulated/0/PULSE/${d}(basename "${d}newest")" 2>/dev/null
            fi
            find /storage/emulated/0/PULSE -name 'pulse-session-*.log' -mtime +14 -delete 2>/dev/null
        """.trimIndent()
        runCatching {
            com.kei.pulse.root.RootSupport.runGeneratedScript(applicationContext, "pulse-log-mirror.sh", script)
        }
    }
    private val rgbController by lazy { RgbController(applicationContext) }
    private var rgbOn = false
    // Last OSD decision breadcrumb — logs only on a (show, reason, shown-pkg) change so the durable log
    // gets one PulseOsd line per transition, never per-tick spam. The pkg is part of the key only while
    // SHOWING (a direct game→game switch logs) — while suppressed, home/systemUI churn must not re-log.
    private var lastOsdLogKey: Triple<Boolean, String?, String?>? = null
    private var overlayPolicies: List<CpuPolicyInfo> = emptyList()
    private var overlaySoc: String? = null
    private var overlayProfileLabel: String = ""
    private var overlayDrawEma: Float? = null
    // Smoothed charge rate (W into the battery) while plugged in — kept separate from the discharge EMA so the
    // two never cross-contaminate across a plug/unplug. Each branch of overlayPower nulls the other.
    private var overlayChargeEma: Float? = null
    // Slow EMA of the time-to-FULL minutes while plugged in (output-domain smoothing), quantized for display.
    // Re-seeds on a plug/unplug.
    private var overlayMinutesEma: Float? = null
    private var overlayMinutesDischarging: Boolean? = null
    // The on-battery time-left, worked out like the app's side rail (see TimeLeftTracker).
    private val overlayTimeLeft = com.kei.pulse.overlay.TimeLeftTracker()
    private var overlayTimeLeftAtMs = 0L
    // Full-battery energy (Wh) for the overlay's "LEFT" estimate. Constant, so it's cached on the first
    // successful read; a null (transient PServer-not-ready) just retries next poll rather than latching dead.
    private var overlayCapacityWh: Float? = null
    // Overlay session timer: accumulates foreground play time for the current bound game and
    // resumes (does not reset) when you minimize and return; only a different game resets it.
    private var sessionPackage: String? = null
    private var sessionAccumulatedMs: Long = 0L
    private var sessionResumeAt: Long = 0L
    @Volatile private var overlayLocked = true
    // When an unlock was asked for while the overlay was hidden (0 = none waiting): see OverlayUnlock.
    @Volatile private var overlayUnlockWaitingSinceMs = 0L
    // The app a move is happening over (the first app the unlocked overlay showed over); poll loop only.
    private var overlayMovePkg: String? = null
    // The pending save of a dragged overlay place (debounced: a drag reports every frame). Main thread.
    private var overlayPlaceJob: kotlinx.coroutines.Job? = null
    /** The overlay config last handed to the live overlay (see OverlayConfigSync). Poll-loop only. */
    private var lastOverlayConfig: OverlayConfig? = null
    private var pollJob: Job? = null

    /** The newest start request. The loop stops the service only if none came in since it decided to ([supervisedPollLoop]). */
    @Volatile internal var latestStartId = 0
        private set

    /** [revertToStock] ran in this process and nothing put the picked mode back since. */
    private var handedBackToStock = false
    private var lastForeground: String? = null
    @Volatile private var boundPackage: String? = null
    private var boundConfig: PerAppConfig? = null
    // Bug 9: the caps a non-AutoTDP per-app binding (saved Custom profile / power tier) actually wrote, held by
    // re-asserting them ~every 2s so the vendor game-boost daemon can't stomp them back up (AutoTDP already
    // self-protects this way; Custom/tier bindings didn't). policyId -> kHz; empty = nothing held. Its locks
    // (including the prime scaling_min) are released back to stock when the binding leaves.
    @Volatile private var boundReassertFreqs: Map<Int, Int> = emptyMap()
    /** The GPU floor the bound binding's apply left pinned — re-asserted WITH the caps (see [reassertBoundCaps]). */
    @Volatile private var boundReassertGpuPin: com.kei.pulse.model.FloorPlan.GpuPin = com.kei.pulse.model.FloorPlan.GpuPin.None
    @Volatile private var boundCpuFloorRaised = false // the bound mode raised a CPU floor (see [clearBoundReassert])
    private var boundReassertTick = 0
    // Vendor QS-tile coexistence: armed when the managed fan changes, so the override notice fires once per value.
    private var fanReapplyNotice = com.kei.pulse.model.FanReapplyNotice()
    // FanArbiter release latch: PULSE normalizes the fan ONCE on a managed→unmanaged edge, then goes hands-off.
    // Starts TRUE (= never-managed) so a fan PULSE wasn't managing is never touched — a user's deliberate system
    // tile choice, or a vendor whose boot default isn't Smart, must not be "corrected" at service start.
    @Volatile private var fanReleasedToVendor = true
    // DIAG (fan investigation): dedupe the per-tick fan-decision log so a steady state logs once, not every poll.
    @Volatile private var lastFanDecisionLog: String? = null
    @Volatile private var lastDriftLogMs = 0L // throttle the fast-loop "vendor re-pinned the duty" diagnostic
    private var ticksSincePersist = 0
    private var lastActiveLoadPercent = 0 // max(cpu,gpu) load from the last tick — gates per-app draw tracking
    // The TelemetrySnapshot tick() read THIS iteration, shared with the draw-tracker + RGB so they don't re-read
    // the battery/telemetry nodes again. Null when tick() didn't read this tick (overlay + AutoTDP both off);
    // consumers then fall back to their own cheap read so behavior in that case is unchanged.
    @Volatile private var tickTelemetry: TelemetrySnapshot? = null
    // Debounce state: a newly-seen foreground package must be observed on two consecutive polls
    // before we act on it (see pollLoop).
    private var candidatePackage: String? = null
    private var candidateConfirmCount = 0
    // Current foreground package, used to drive a standalone overlay (no per-app binding).
    private var overlayForeground: String? = null
    private var foregroundLooks = ForegroundLooks()

    // ── AutoTDP: dynamic CPU→GPU clock trimming that holds the game's refresh-rate FPS ──
    /**
     * The CPU clusters AutoTDP writes `scaling_max` to — the first cluster only (see
     * [AutoTuneController.autoTdpMaxWriteIds]: exactly what landed through 1.19.6; the RP6 A/B of letting the
     * perf + prime caps bite was strictly worse), and none at all on the SD 8 Gen 2
     * ([com.kei.pulse.model.DeviceProfile.autoTdpWritesCpuMax]). Always computed from the FULL policy list: the controller's
     * writers receive it; the per-tick prime re-assert (which passes only the prime) computes it from `policies`.
     */
    private val autoTune = AutoTuneController(
        writeCaps = { p, c -> AutoTuneController.applyCapsToDevice(p, c, autoTdpMaxWrites(p)) },
        releaseCaps = { AutoTuneController.releaseCapsToDevice(it, autoTdpMaxWrites(it)) },
    )

    /** DEV-ONLY: a [com.kei.pulse.model.CapSweep] with primemax=1 also writes the prime's max (null = every cluster). */
    @Volatile private var devPrimeMaxWrite = false

    /** DEV-ONLY: the session's write set from `files/pulse_ab/maxw` ([com.kei.pulse.model.AbRun.parseMaxWrite]); null = the rule. */
    @Volatile private var devMaxWriteIds: Set<Int>? = null

    /** This device's rule ([com.kei.pulse.model.DeviceProfile.autoTdpWritesCpuMax]): the SD 8 Gen 2 writes no CPU max. */
    private val autoTdpWritesCpuMax: Boolean by lazy {
        com.kei.pulse.model.DeviceProfiles.forSoc(container.repository.socModel()).autoTdpWritesCpuMax
    }

    private fun autoTdpMaxWrites(p: List<CpuPolicyInfo>): Set<Int>? =
        if (devPrimeMaxWrite) null else devMaxWriteIds ?: AutoTuneController.autoTdpMaxWriteIds(p, autoTdpWritesCpuMax)

    /**
     * DEV-ONLY: `files/pulse_ab/nocap` present = this AutoTDP session sends NO fps cap (and clears one). For the Thor
     * finding of 2026-11-22: Thronefall paces itself at ~59 fps, and with the A13 override on top it ran ~47 late/min vs
     * ~17 with no cap. Read at each session start, like the other dev overrides; unreachable for a user.
     */
    @Volatile private var devNoCap = false

    private fun abNoCapOverride(): Boolean = java.io.File(abDir, "nocap").exists().also {
        if (it) com.kei.pulse.data.PulseLog.w("PulseAB", "cap override from files/pulse_ab/nocap: AutoTDP sends no fps cap")
    }

    /** DEV-ONLY: read `files/pulse_ab/maxw` at a session start (logged; unreachable for a user). */
    private fun abMaxWriteOverride(): Set<Int>? {
        val f = java.io.File(abDir, "maxw")
        if (!f.exists()) return null
        return com.kei.pulse.model.AbRun.parseMaxWrite(runCatching { f.readText() }.getOrNull())?.also {
            com.kei.pulse.data.PulseLog.w("PulseAB", "write-set override from files/pulse_ab/maxw: $it")
        }
    }

    // ── Diagnostics black box (Detailed Logging only) ──
    // The whole-device PulseSnap stream + its volume-bounding emit policy. lastAutoAction/lastDrawW cache the
    // freshest AutoTDP values (set in logAutoTdp) so the cross-subsystem snapshot can carry them.
    private val diagnosticsEmitPolicy = com.kei.pulse.model.DiagnosticsEmitPolicy()
    // The in-app anomaly engine (M2). Built once (device-static context) on first use; ticks every OTHER poll
    // cycle (~2s — see [diagPollParity]) so its debouncers advance on the cadence the sustain/window constants
    // were tuned for, emitting one PulseDiag ANOMALY/RESOLVED per fault edge.
    @Volatile private var selfDiagnostics: com.kei.pulse.model.SelfDiagnostics? = null
    private var diagTick = 0L
    // CADENCE GATE: the poll loop runs at POLL_INTERVAL_MS (~1s), but the diagnostics snapshot + engine are
    // meant to advance at the ~2s AutoTDP cadence the constants assume (THERMAL_SUSTAIN=5 ⇒ 10s, periodicTicks
    // =30 ⇒ 60s). This counter halves the diag tick to that 2s cadence (the emit method runs every other call).
    private var diagPollParity = 0L
    @Volatile private var lastAutoAction = "-"
    @Volatile private var lastDrawW = -1f
    // M3 live-rule caches: the cap-stomp comparison (refreshed every ~10 AutoTDP steps in logAutoTdp, reusing
    // its existing scaling_max readback — no new root reads) and the actual vendor fan-mode read (fan-strand
    // rule; refreshed every ~10 poll ticks only while the custom loop is idle, so a strand is even possible).
    @Volatile private var capStompLive = false
    @Volatile private var capStompEvidenceLive = ""
    private var capStompReadbackConfirm = 0 // need 2 consecutive stomping READBACKS to latch (kills the write-in-flight transient)
    @Volatile private var capReadCache = "-"
    @Volatile private var lastReadFanMode = -1
    // restore-miss rule (A): set at a game-exit restore when the stable-trio readback shows the device did NOT
    // return to its captured pre-game state; latched until the next clean restore flips it false ⇒ RESOLVED.
    @Volatile private var restoreMissLive = false
    @Volatile private var restoreMissEvidenceLive = ""
    // One-shots, atomic because BOTH the poll loop and the logging-feed collector may fire them (whichever
    // sees the writer first) and a session file must carry exactly one header.
    private val exitForensicsReported = java.util.concurrent.atomic.AtomicBoolean(false) // prior process's death
    private val sessionHeaderEmitted = java.util.concurrent.atomic.AtomicBoolean(false) // device/identity header
    private var autoTdpPackage: String? = null
    private var autoTdpTick = 0

    /**
     * The PC game the AutoTDP session's container app is running ([com.kei.pulse.model.GameIdentity]), read at session
     * start and re-checked every [GAME_CHECK_STEPS] steps; part of the knee-memory key so every game inside DroidDeck /
     * GameNative keeps its own memory. Null = no game named (a native app, or the container's own menus).
     */
    private var sessionGameId: String? = null

    /** The A13 shell fps override + its reset clear: the SD 8 Gen 2 row ([DeviceProfile.a13ShellFpsOverride]). */
    private val capShellOverride: Boolean by lazy { DeviceProfiles.forSoc(container.repository.socModel()).a13ShellFpsOverride }
    private var gameCheckedStep = -1 // the step the last game check ran on (the poll loop runs twice per step)

    /** Controller steps actually EXECUTED this session (autoTdpTick counts polls, half of which return early). */
    private var autoTdpSteps = 0

    /** Every poll's late-frame count, summed for the controller's step (B1; see [com.kei.pulse.data.LateFrameWindow]). */
    private val lateWindow = com.kei.pulse.data.LateFrameWindow()
    private var autoTdpLogTick = 0
    // Session-outcome accumulator (the black box's MEMORY half): armed per AutoTDP session/segment under the
    // resolved (pkg, bias, target) key, fed one cheap in-memory fold per controller tick in stepAutoTdp, and
    // emitted as ONE durable PulseOutcome line at stopAutoTdp (or on a live mid-session bias/target edit,
    // which segments it). Null while no session runs.
    private var outcomeAcc: com.kei.pulse.model.SessionOutcome.Accumulator? = null
    // The session key's efficiency baseline, PRELOADED at session start / segment change (DataStore reads
    // are async; the compare at stop must be synchronous) — persisted back async after each fold.
    private var sessionBaseline: com.kei.pulse.model.EfficiencyBaseline? = null
    // efficiency-regression latch for the diagnostics engine: set when a session ends outside its game's
    // baseline, cleared by the next CLEAN (or rebaselined) session of the SAME key — a different game's
    // clean session must not resolve another game's regression.
    @Volatile private var efficiencyRegLive = false
    @Volatile private var efficiencyRegEvidenceLive = ""
    @Volatile private var efficiencyRegKey: String? = null

    /**
     * Emit a completed outcome segment as a durable one-line record (null build = segment too short), then
     * judge it against the preloaded per-game [com.kei.pulse.model.EfficiencyBaseline]: fold/streak per the
     * discipline, drive the efficiency-regression latch, and persist the folded baseline async.
     */
    // ── B2 (2026-11-21): the in-app AutoTDP↔Stock A/B — see [com.kei.pulse.model.AbRun] ─────────────────────────
    // Dev tool, started only by a private trigger file written with `adb shell run-as` during an AutoTDP session:
    //   run-as com.kei.pulse sh -c 'mkdir -p files/pulse_ab; echo "blocks=16 sec=90" > files/pulse_ab/start'
    // A STOCK block is the normal unbound path (unbindBoundApp: no caps, the pre-game governor/fan/refresh restored),
    // keeping AutoTDP's per-app fps cap unless the trigger says cap=0; an AUTO block is a fresh bind. Nothing is
    // persisted. Every way out — a Quick Access action, leaving the game, screen-off, master off, a stop file, a
    // service restart — ends the run, and a run cut off in a STOCK block re-binds the user's saved binding.
    // State below is owned by the poll-loop coroutine; other coroutines only post [abAbortRequest].

    @Volatile private var abRun: com.kei.pulse.model.AbRun? = null
    @Volatile private var abAbortRequest: String? = null
    private var abRebindPkg: String? = null
    private var abRestartPkg: String? = null // a bias-override run ended in an AUTO block: restart on the user's bias
    /** DEV-ONLY: what `files/pulse_ab/bias` held when the running AutoTDP session started (null = no file). */
    private var devBiasFileSeen: String? = null
    private var abStockCapFps: Int? = null // the cap a STOCK block re-applied (null = none)
    /**
     * `stock=vendor` (the default): the user's own pre-game snapshot, taken when the run started and HELD for its
     * whole length — every STOCK block's unbind restores and deletes the stored snapshot, and every AUTO block's fresh
     * bind would otherwise capture the vendor-stock state the STOCK block left, so a game exit after the run would
     * hand the user vendor stock instead of their own setup. While held it is re-persisted after each STOCK unbind and
     * no bind may overwrite it ([keepUnrestoredSnapshot]); the run's end puts it back.
     */
    @Volatile private var abHeldSnapshot: PerAppRestoreState? = null
    private var abLastSample: FpsReader.FpsSample? = null // the reader returns the same object inside its cadence
    private var outcomeAccIsAb = false
    private var abOutcomeBlock = -1 // the block the current A/B outcome accumulator belongs to
    private val abDir by lazy { java.io.File(filesDir, "pulse_ab") }

    private fun abLog(msg: String) = com.kei.pulse.data.PulseLog.i("PulseAB", "t=${System.currentTimeMillis()} $msg")

    // DEV-ONLY dose-response sweep ([com.kei.pulse.model.CapSweep]). Poll-loop owned; others only post the abort.
    @Volatile private var sweepRun: com.kei.pulse.model.CapSweep.Run? = null
    @Volatile private var sweepAbortRequest: String? = null
    private var sweepSlotLogged = -1

    private fun sweepLog(msg: String) = com.kei.pulse.data.PulseLog.i("PulseSweep", "t=${System.currentTimeMillis()} $msg")

    /**
     * Drive a [com.kei.pulse.model.CapSweep]: one File.exists per tick while an AutoTDP session runs and no A/B does.
     * Each slot sets the controller's [AutoTuneController.devHoldCaps]; the end (or any abort) clears it and restarts
     * the session, so nothing the frozen controller saw leaks into its learned state.
     */
    private suspend fun sweepTick() {
        val run = sweepRun
        if (run == null) {
            val pkg = autoTdpPackage ?: return
            if (abRun != null || govRun != null) return
            val file = java.io.File(abDir, "sweep")
            if (!file.exists()) return
            val text = runCatching { file.readText() }.getOrNull()
            file.delete()
            java.io.File(abDir, "stop").delete()
            val config = com.kei.pulse.model.CapSweep.parse(text)
            if (config == null) {
                sweepLog("rejected config=${text?.trim()?.take(120)}")
                return
            }
            if (config.steps.any { com.kei.pulse.model.DdrCap.DOMAIN_ID in it }) {
                // a memory step: capture every voter first, so the end (or any abort) can put it back exactly
                val voters = readDdrVoters()
                val available = readDdrInts("available_frequencies")
                val hwMax = readDdrInts("hw_max_freq").firstOrNull() ?: 0
                if (voters == null || available.isEmpty() || hwMax <= 0) {
                    sweepLog("rejected ddr=unreadable")
                    return
                }
                sweepDdrVoters = voters
                sweepDdrAvailable = available
                sweepDdrHwMax = hwMax
                sweepDdrCappedKhz = null
                sweepLog(
                    "ddr hwmax=$hwMax voters=" +
                        voters.joinToString(",") { "${it.dir.substringAfterLast('/')}:${it.minKhz}-${it.maxKhz}" },
                )
            }
            sweepRun = com.kei.pulse.model.CapSweep.Run(pkg, config, System.currentTimeMillis())
            devPrimeMaxWrite = config.primeMax
            sweepAbortRequest = null
            sweepSlotLogged = -1
            outcomeAccIsAb = true // a sweep is not a real session: never judged against, or folded into, the baseline
            sweepLog("start pkg=$pkg tgt=${autoTune.targetFps} bias=${autoTune.bias} slots=${sweepRun?.order?.size} sec=${config.stepSec}")
            return
        }
        val now = System.currentTimeMillis()
        val hotC = tickTelemetry?.let { maxOf(it.cpuTempC ?: 0, it.gpuTempC ?: 0) } ?: 0
        val abort = when {
            java.io.File(abDir, "stop").exists() -> "stop-file"
            // a held cap bypasses every thermal rule: hand back to the controller well before its 90 C hard trip
            hotC >= SWEEP_ABORT_C -> "hot=${hotC}C"
            sweepAbortRequest != null -> sweepAbortRequest
            autoTdpPackage != run.pkg -> "session-ended"
            lastForeground != run.pkg -> "foreground=${lastForeground ?: "-"}"
            else -> null
        }
        val slot = if (abort == null) run.slotAt(now) else null
        if (slot == null) {
            if (sweepSlotLogged >= 0) sweepLog("slot=$sweepSlotLogged end ${ddrReadback()}")
            java.io.File(abDir, "stop").delete()
            sweepRun = null
            sweepAbortRequest = null
            autoTune.devHoldCaps = null
            releaseSweepDdr()?.let { sweepLog(it) } // the memory voters go back first, whatever ended the sweep
            sweepLog(abort?.let { "abort reason=$it" } ?: "done")
            if (autoTdpPackage == run.pkg) {
                transitionMutex.withLock {
                    if (autoTdpPackage == run.pkg) {
                        stopAutoTdp() // its release still writes every max the sweep wrote (devPrimeMaxWrite is on)
                        devPrimeMaxWrite = false
                        startAutoTdp(run.pkg, boundConfig, gameId = sessionGameId)
                    }
                }
            }
            // (a session that ended under the sweep already released every max it wrote: stopAutoTdp ran with the flag on)
            devPrimeMaxWrite = false
            return
        }
        if (slot != sweepSlotLogged) {
            if (sweepSlotLogged >= 0) sweepLog("slot=$sweepSlotLogged end ${ddrReadback()}")
            val ddr = applySweepDdr(run.capsAt(slot)[com.kei.pulse.model.DdrCap.DOMAIN_ID])
            sweepLog("slot=$slot start caps=${run.label(slot)}${ddr?.let { " $it" } ?: ""}")
            sweepSlotLogged = slot
        }
        autoTune.devHoldCaps = run.capsAt(slot)
    }

    // DEV-ONLY memory step of the cap sweep ([com.kei.pulse.model.DdrCap]): the voters captured at the sweep's start, the
    // clock table, and the cap currently written (null = the voters are as captured).
    private var sweepDdrVoters: List<com.kei.pulse.model.DdrCap.Voter>? = null
    private var sweepDdrAvailable: List<Int> = emptyList()
    private var sweepDdrHwMax = 0
    private var sweepDdrCappedKhz: Int? = null

    /** The bus_dcvs memlat voters (app-readable cpu sysfs), or null when the tree is missing or unreadable. */
    private fun readDdrVoters(): List<com.kei.pulse.model.DdrCap.Voter>? {
        val dirs = java.io.File(com.kei.pulse.model.DdrCap.ROOT).listFiles()
            ?.filter { it.isDirectory && com.kei.pulse.model.DdrCap.isSafeName(it.name) }
            ?: return null
        val voters = dirs.mapNotNull { d ->
            val min = runCatching { java.io.File(d, "min_freq").readText().trim().toInt() }.getOrNull()
            val max = runCatching { java.io.File(d, "max_freq").readText().trim().toInt() }.getOrNull()
            if (min == null || max == null) null else com.kei.pulse.model.DdrCap.Voter(d.absolutePath, min, max)
        }
        return voters.takeIf { it.isNotEmpty() }
    }

    private fun readDdrInts(name: String): List<Int> = runCatching {
        java.io.File(com.kei.pulse.model.DdrCap.ROOT, name).readText().trim().split(Regex("\\s+")).mapNotNull { it.toIntOrNull() }
    }.getOrDefault(emptyList())

    /** Write a step's memory cap (or put the voters back when the step has none); the slot line's `ddr=` part, or null. */
    private fun applySweepDdr(pct: Int?): String? {
        val voters = sweepDdrVoters ?: return null
        if (pct == null) {
            if (sweepDdrCappedKhz != null) {
                com.kei.pulse.root.RootSupport.runRootStatements(com.kei.pulse.model.DdrCap.restoreStatements(voters))
                sweepDdrCappedKhz = null
            }
            return "ddr=free"
        }
        val khz = com.kei.pulse.model.DdrCap.targetKhz(sweepDdrAvailable, sweepDdrHwMax, pct) ?: return "ddr=n/a"
        if (sweepDdrCappedKhz != khz) {
            com.kei.pulse.root.RootSupport.runRootStatements(com.kei.pulse.model.DdrCap.capStatements(voters, khz))
            sweepDdrCappedKhz = khz
        }
        return "ddr=$khz"
    }

    /** The slot end's proof: the live memory clock and the lowest voter max (empty when no memory step ran). */
    private fun ddrReadback(): String {
        if (sweepDdrVoters == null) return ""
        val maxes = readDdrVoters()?.map { it.maxKhz }.orEmpty()
        return "ddrCur=${readDdrInts("cur_freq").firstOrNull() ?: -1} ddrMax=${maxes.minOrNull() ?: -1}"
    }

    /** Put the memory voters back as captured (if a cap was written) and forget them; the log line, or null. */
    private fun releaseSweepDdr(): String? {
        val voters = sweepDdrVoters ?: return null
        val wasCapped = sweepDdrCappedKhz != null
        if (wasCapped) com.kei.pulse.root.RootSupport.runRootStatements(com.kei.pulse.model.DdrCap.restoreStatements(voters))
        sweepDdrVoters = null
        sweepDdrCappedKhz = null
        val back = readDdrVoters()?.joinToString(",") { "${it.dir.substringAfterLast('/')}:${it.minKhz}-${it.maxKhz}" }
        return "ddr restored=${if (wasCapped) "yes" else "not-capped"} now=${back ?: "unreadable"}"
    }

    /** The governor this AutoTDP session set, held against a vendor mode switch; null = not held (other rows, no session). */
    @Volatile private var sessionGovernor: String? = null
    private var governorHolds = 0
    private var governorUnreadableLogged = false

    private val holdsSessionGovernor: Boolean by lazy {
        DeviceProfiles.forSoc(container.repository.socModel()).holdsSessionGovernor
    }

    /**
     * [com.kei.pulse.model.GovernorHold]: if a vendor mode switch moved a CPU cluster off the session's governor, put it
     * back. The read is the app's own (cpufreq is app-readable): no root call unless something changed it. A parked or
     * unreadable cluster is never a drift. The dev governor A/B owns the governor while it runs.
     */
    private fun holdSessionGovernor(policies: List<CpuPolicyInfo>) {
        val want = sessionGovernor ?: return
        if (govRun != null) return
        val cpu = policies.filterNot { it.isGpu }
        val live = cpu.associate { p ->
            p.id to runCatching { java.io.File("${p.policyPath}/scaling_governor").readText().trim() }.getOrNull()
        }
        if (live.values.all { it == null }) {
            if (!governorUnreadableLogged) {
                governorUnreadableLogged = true
                com.kei.pulse.data.PulseLog.w("PulseReassert", "governor hold: no cluster's governor is readable here")
            }
            return
        }
        val moved = com.kei.pulse.model.GovernorHold.drifted(want, live)
        if (moved.isEmpty()) return
        governorController.setGovernorRaw(policies, want)
        governorHolds++
        if (com.kei.pulse.model.GovernorHold.shouldLog(governorHolds)) {
            com.kei.pulse.data.PulseLog.i(
                "PulseReassert",
                "governor held: ${moved.entries.joinToString(",") { "${it.key}:${it.value}" }} -> $want (n=$governorHolds)",
            )
        }
    }

    // AYANEO only: WALT between games while PULSE is on ([com.kei.pulse.model.DeviceProfile.waltBetweenGames]).
    private val waltBetweenGames: Boolean by lazy {
        DeviceProfiles.forSoc(container.repository.socModel()).waltBetweenGames
    }
    private var kernelGovernors: List<String> = emptyList() // read once
    private var waltPuts = 0
    private var stockGovernorPuts = 0

    /**
     * The app in front when this watcher started, looked up once: the poll sees only the last 10 s, so after a restart in the
     * middle of a game (Android closed PULSE for memory) nothing is known until the user switches. Null = not looked up.
     */
    private var foregroundAtStart: String? = null

    /** A CPU cluster runs PULSE's walt right now — what closing PULSE has to undo on that device. */
    @Volatile private var waltLive = false

    /** What [governorOnClose] answered, for the state it was read in (it costs one root read). */
    private var closingGovernor: Pair<String, String?>? = null

    /** Each cluster's governor, read by the app itself (no root); null = offline or unreadable. */
    private fun liveGovernors(cpu: List<CpuPolicyInfo>): Map<CpuPolicyInfo, String?> = cpu.associateWith { p ->
        runCatching { java.io.File("${p.policyPath}/scaling_governor").readText().trim() }.getOrNull()
    }

    /**
     * Every awake tick: swap the vendor mode's schedutil for walt while no game is bound (a bound game, tuned or "Stock",
     * and the dev A/B runs own the governor themselves). A Stock game not taken over yet gets the vendor's governor back
     * instead. The reads are the app's own; a root call only when it writes.
     */
    private suspend fun keepWaltBetweenGames() {
        if (!waltBetweenGames || !container.repository.isRootAvailable) return
        val cpu = ensurePolicies().filterNot { it.isGpu }
        val live = liveGovernors(cpu)
        waltLive = live.values.any { it == com.kei.pulse.model.GovernorHold.WALT }
        if (boundPackage != null || sessionGovernor != null) return
        if (abRun != null || govRun != null || sweepRun != null) return
        val inFront = lastForeground
            ?: foregroundAtStart
            ?: currentForegroundPackage(ForegroundLooks.LONGEST_MS).orEmpty().also { foregroundAtStart = it }
        if (com.kei.pulse.model.StockBinding.inFront(inFront, container.perAppConfigStorage.activeConfigs.first())) {
            if (waltLive) {
                container.repository.applyStockGovernor()
                stockGovernorPuts++
                if (com.kei.pulse.model.GovernorHold.shouldLog(stockGovernorPuts)) {
                    com.kei.pulse.data.PulseLog.i(
                        "PulseReassert",
                        "Stock game $inFront: walt -> the vendor's own governor (n=$stockGovernorPuts)",
                    )
                }
            }
            return
        }
        if (kernelGovernors.isEmpty()) {
            kernelGovernors = cpu.firstOrNull()?.let { governorController.availableGovernors(it) }.orEmpty()
        }
        val swap = live.filter { (_, gov) -> com.kei.pulse.model.GovernorHold.betweenGames(gov, kernelGovernors) != gov }
        if (swap.isEmpty()) return
        governorController.setGovernorRaw(swap.keys.toList(), com.kei.pulse.model.GovernorHold.WALT)
        waltLive = true
        waltPuts++
        if (com.kei.pulse.model.GovernorHold.shouldLog(waltPuts)) {
            com.kei.pulse.data.PulseLog.i(
                "PulseReassert",
                "between games: ${swap.entries.joinToString(",") { "${it.key.id}:${it.value}" }} -> walt (n=$waltPuts)",
            )
        }
    }

    /**
     * The governor the device goes back to if PULSE dies now: the vendor's current mode's, while PULSE's walt is on. Null =
     * nothing to undo. Read again when a session starts or ends, or the mode button moved the governor.
     */
    private suspend fun governorOnClose(): String? {
        if (!waltBetweenGames || !waltLive) {
            closingGovernor = null // walt is gone (Eco, Max, a Stock game): the vendor's mode may differ when it is back
            return null
        }
        val state = "$autoTdpPackage/$governorHolds/$waltPuts"
        closingGovernor?.takeIf { it.first == state }?.let { return it.second }
        val own = container.repository.stockGovernor()?.takeUnless { it == com.kei.pulse.model.GovernorHold.WALT }
        closingGovernor = state to own
        return own
    }

    // AYANEO's stuck Qualcomm CPU floor ([com.kei.pulse.model.StuckFloor]) — that device row only.
    private val clearsStuckVendorFloor: Boolean by lazy {
        DeviceProfiles.forSoc(container.repository.socModel()).clearsStuckVendorFloor
    }
    private var stuckFloorTick = 0
    private var stuckFloorStreak = 0
    private var stuckFloorRestarted = false
    private var stuckFloorLimitLogged = false

    /**
     * Every [com.kei.pulse.model.StuckFloor.CHECK_EVERY_TICKS] awake ticks: read Qualcomm's CPU floor and, once it has held
     * at the top for 10 s with the maximum open (the display service's leaked request), restart the perf2 HAL — at most
     * [com.kei.pulse.model.StuckFloor.MAX_RESTARTS_PER_BOOT] times per boot, counted across process restarts. One short
     * root read per check; nothing at all on any other device.
     */
    private suspend fun clearStuckVendorFloor() {
        if (!clearsStuckVendorFloor || stuckFloorTick++ % com.kei.pulse.model.StuckFloor.CHECK_EVERY_TICKS != 0) return
        if (!container.repository.isRootAvailable) return
        val reply = com.kei.pulse.root.RootSupport.runRootCommand(com.kei.pulse.model.StuckFloor.READ_COMMAND)
        val (min, max) = com.kei.pulse.model.StuckFloor.parseReply(reply) ?: return
        val stuck = com.kei.pulse.model.StuckFloor.isStuck(min, max, ensurePolicies())
        if (stuckFloorRestarted) {
            stuckFloorRestarted = false
            com.kei.pulse.data.PulseLog.i(
                "PulseFloor",
                if (stuck) "AYANEO CPU floor still at the top after the perf service restart" else "AYANEO CPU floor cleared",
            )
        }
        val prefs = getSharedPreferences(STUCK_FLOOR_PREFS, MODE_PRIVATE)
        val boot = currentBootCount()
        val storedBoot = prefs.getInt(KEY_FLOOR_BOOT, -1).takeIf { it >= 0 }
        val done = com.kei.pulse.model.StuckFloor.restartsThisBoot(storedBoot, prefs.getInt(KEY_FLOOR_RESTARTS, 0), boot)
        val step = com.kei.pulse.model.StuckFloor.step(stuckFloorStreak, stuck, done)
        stuckFloorStreak = step.streak
        if (step.restart) {
            val ok = com.kei.pulse.root.RootSupport.runRootCommandResult(com.kei.pulse.model.StuckFloor.RESTART_COMMAND).isSuccess
            prefs.edit().putInt(KEY_FLOOR_BOOT, boot ?: -1).putInt(KEY_FLOOR_RESTARTS, done + 1).apply()
            stuckFloorRestarted = true
            com.kei.pulse.data.PulseLog.i(
                "PulseFloor",
                "AYANEO CPU floor held at the top for 10 s (main ${min[0]} prime ${min.maxByOrNull { it.key }?.value} kHz): " +
                    "restarted Qualcomm's perf service (${done + 1}/${com.kei.pulse.model.StuckFloor.MAX_RESTARTS_PER_BOOT}) ok=$ok",
            )
        } else if (stuck && done >= com.kei.pulse.model.StuckFloor.MAX_RESTARTS_PER_BOOT && !stuckFloorLimitLogged) {
            stuckFloorLimitLogged = true
            com.kei.pulse.data.PulseLog.w("PulseFloor", "AYANEO CPU floor stuck again; no more restarts this boot")
        }
    }

    // DEV-ONLY governor A/B ([com.kei.pulse.model.GovSweep]). Poll-loop owned (under whenNoTransition); others only post
    // the abort. The controller keeps running — only the CPU governor changes per slot.
    @Volatile private var govRun: com.kei.pulse.model.GovSweep.Run? = null
    @Volatile private var govAbortRequest: String? = null
    private var govSlotLogged = -1
    private var govSlotReasserts = 0

    private fun govLog(msg: String) = com.kei.pulse.data.PulseLog.i("PulseGov", "t=${System.currentTimeMillis()} $msg")

    /**
     * Drive a [com.kei.pulse.model.GovSweep]: one File.exists per tick while an AutoTDP session runs and no A/B or sweep
     * does. Each slot writes its governor to every CPU policy and holds it (a session restart sets Balanced again; a
     * vendor write could too — both are re-asserted and counted in the slot's end line). The end puts back the governor
     * the session had at the start, unless the session already ended (its own restore put back the pre-game one).
     */
    private suspend fun govTick() {
        val run = govRun
        if (run == null) {
            val pkg = autoTdpPackage ?: return
            if (abRun != null || sweepRun != null) return
            val file = java.io.File(abDir, "gov")
            if (!file.exists()) return
            val text = runCatching { file.readText() }.getOrNull()
            file.delete()
            java.io.File(abDir, "stop").delete()
            val config = com.kei.pulse.model.GovSweep.parse(text)
            if (config == null) {
                govLog("rejected config=${text?.trim()?.take(120)}")
                return
            }
            val cpu = ensurePolicies().filterNot { it.isGpu }
            val first = cpu.firstOrNull() ?: return
            val available = governorController.availableGovernors(first)
            val missing = com.kei.pulse.model.GovSweep.missing(config, available)
            if (missing.isNotEmpty()) {
                govLog("rejected missing=${missing.joinToString(",")} available=${available.joinToString(",")}")
                return
            }
            val restore = governorController.readGovernor(first)
            val started = com.kei.pulse.model.GovSweep.Run(pkg, config, System.currentTimeMillis(), restore)
            govRun = started
            govAbortRequest = null
            govSlotLogged = -1
            govSlotReasserts = 0
            outcomeAccIsAb = true // a governor run is not a real session: never judged against, or folded into, the baseline
            govLog(
                "start pkg=$pkg tgt=${autoTune.targetFps} bias=${autoTune.bias} govs=${config.governors.joinToString(",")} " +
                    "slots=${started.order.size} sec=${config.slotSec} restore=${restore ?: "-"}",
            )
            return
        }
        val abort = when {
            java.io.File(abDir, "stop").exists() -> "stop-file"
            govAbortRequest != null -> govAbortRequest
            autoTdpPackage != run.pkg -> "session-ended"
            lastForeground != run.pkg -> "foreground=${lastForeground ?: "-"}"
            else -> null
        }
        val slot = if (abort == null) run.slotAt(System.currentTimeMillis()) else null
        val policies = ensurePolicies()
        if (slot == null) {
            if (govSlotLogged >= 0) govEndSlot(policies)
            java.io.File(abDir, "stop").delete()
            govRun = null
            govAbortRequest = null
            // Only while the session still runs: once it ended, its restore already put back the pre-game governor.
            val restored = run.restoreGovernor?.takeIf { autoTdpPackage == run.pkg }
            restored?.let { governorController.setGovernorRaw(policies, it) }
            govLog((abort?.let { "abort reason=$it" } ?: "done") + " restored=${restored ?: "-"}")
            return
        }
        val want = run.governorAt(slot)
        if (slot != govSlotLogged) {
            if (govSlotLogged >= 0) govEndSlot(policies)
            governorController.setGovernorRaw(policies, want)
            govSlotReasserts = 0
            govSlotLogged = slot
            govLog("slot=$slot start gov=$want")
            return
        }
        // A parked (all-offline) cluster's governor reads null: that is parking, not a changed arm — skip it.
        if (policies.filterNot { it.isGpu }.any { p -> governorController.readGovernor(p).let { it != null && it != want } }) {
            governorController.setGovernorRaw(policies, want)
            govSlotReasserts++
        }
    }

    private fun govEndSlot(policies: List<CpuPolicyInfo>) {
        val live = policies.filterNot { it.isGpu }.joinToString(",") { "${it.id}:${governorController.readGovernor(it) ?: "?"}" }
        govLog("slot=$govSlotLogged end live=$live reasserts=$govSlotReasserts")
    }

    /** DEV-ONLY: the raw text of `files/pulse_ab/bias` (null = no file). */
    private fun abBiasFileText(): String? =
        java.io.File(abDir, "bias").takeIf { it.exists() }?.let { f -> runCatching { f.readText().trim() }.getOrNull() }

    private suspend fun abTick() {
        // DEV-ONLY bias rotation: the file changed (written, edited or deleted) since this session started — restart the
        // session so it runs on the file's bias, or on the user's own once the file is gone. Idle cost: one File.exists.
        autoTdpPackage?.let { pkg ->
            val now = abBiasFileText()
            if (now != devBiasFileSeen && abRun == null) {
                transitionMutex.withLock {
                    if (autoTdpPackage == pkg) {
                        abLog("restart pkg=$pkg (files/pulse_ab/bias: ${devBiasFileSeen ?: "-"} -> ${now ?: "-"})")
                        stopAutoTdp()
                        startAutoTdp(pkg, boundConfig, gameId = sessionGameId)
                    }
                }
            }
        }
        abRestartPkg?.let { pkg ->
            abRestartPkg = null
            // a run with a bias override ended inside an AutoTDP block: restart the session on the user's own bias
            if (autoTdpPackage == pkg) {
                transitionMutex.withLock {
                    if (autoTdpPackage == pkg) {
                        abLog("restart pkg=$pkg (the run's bias override ends)")
                        stopAutoTdp()
                        startAutoTdp(pkg, boundConfig, gameId = sessionGameId)
                    }
                }
            }
        }
        abRebindPkg?.let { pkg ->
            abRebindPkg = null
            if (boundPackage == null && lastForeground == pkg) {
                abLog("rebind pkg=$pkg (the run ended in a STOCK block: back to the saved binding)")
                handleForegroundChange(pkg, force = true)
            }
        }
        val now = System.currentTimeMillis()
        if (abRun == null) {
            val pkg = autoTdpPackage ?: return
            if (sweepRun != null || govRun != null) return
            val start = java.io.File(abDir, "start")
            if (!start.exists()) return
            val text = runCatching { start.readText() }.getOrNull()
            start.delete()
            java.io.File(abDir, "stop").delete()
            val run = com.kei.pulse.model.AbRun(pkg, autoTune.targetFps, com.kei.pulse.model.AbRun.parseConfig(text), now)
            abRun = run
            abAbortRequest = null // a request posted for an earlier run must not end this one
            runCatching { java.io.File(abDir, "active").writeText("$pkg $now\n") }
            abLog(
                "start pkg=$pkg tgt=${run.targetFps} bias=${autoTune.bias} blocks=${run.config.blocks} " +
                    "sec=${run.config.blockSec} stockcap=${if (run.config.stockCap) 1 else 0} cap=${appliedCapFps ?: -1} " +
                    "stock=${if (run.config.vendorStock) "vendor" else "ambient"}",
            )
            if (run.config.vendorStock) {
                val held = container.perAppConfigStorage.restoreState.first()
                if (held == null) {
                    // nothing to put back at the end: the run would leave the user on vendor stock
                    abAbort("no pre-game snapshot to put back (stock=vendor)")
                    return
                }
                abHeldSnapshot = held
            }
        }
        val run = abRun ?: return
        abAbortRequest?.let { reason ->
            abAbortRequest = null
            abAbort(reason)
            return
        }
        if (java.io.File(abDir, "stop").exists()) {
            java.io.File(abDir, "stop").delete()
            abAbort("stop-file")
            return
        }
        if (lastForeground != run.pkg) {
            abAbort("foreground=${lastForeground ?: "-"}")
            return
        }
        if (!run.due(now)) return
        if (run.block >= 0) abLog("block=${run.block} arm=${run.arm} end ${run.blockSummary()?.serialize() ?: "n=0"}")
        when (val step = run.next(now)) {
            is com.kei.pulse.model.AbRun.Step.Start -> abStartBlock(run, step)
            com.kei.pulse.model.AbRun.Step.Finished -> {
                abRun = null
                java.io.File(abDir, "active").delete()
                abLog("done blocks=${run.config.blocks} sec=${run.config.blockSec}")
                if (run.arm == com.kei.pulse.model.AbRun.Arm.STOCK) abEndStock(run)
                abReleaseHeldSnapshot()
                if (run.config.bias != null && run.arm == com.kei.pulse.model.AbRun.Arm.AUTO) abRestartPkg = run.pkg
                abCutOutcome()
            }
            com.kei.pulse.model.AbRun.Step.None -> Unit
        }
    }

    private suspend fun abStartBlock(run: com.kei.pulse.model.AbRun, step: com.kei.pulse.model.AbRun.Step.Start) {
        when (step.arm) {
            com.kei.pulse.model.AbRun.Arm.AUTO -> {
                // a Quick Access pick that raced this switch ends the run instead (its own transition owns the game)
                if (abAbortRequest != null) return
                abStockCapFps = null // AutoTDP's own session sends (and owns) the cap from here
                handleForegroundChange(run.pkg, force = true)
            }
            com.kei.pulse.model.AbRun.Arm.STOCK -> if (boundPackage == run.pkg) {
                val cap = appliedCapFps?.takeIf { it != FrameLimiter.CLEARED }
                // re-checked UNDER the transition lock: a Quick Access action posts its abort before it takes the lock,
                // so a pick that won the race is never unbound by the block switch (review fix)
                var vendorNote: String? = null
                val unbound = transitionMutex.withLock {
                    if (abAbortRequest == null && abRun === run && boundPackage == run.pkg) {
                        unbindBoundApp(notify = false)
                        if (run.config.vendorStock) vendorNote = abApplyVendorStock()
                        true
                    } else {
                        false
                    }
                }
                vendorNote?.let { abLog("block=${step.index} vendor-stock $it") }
                if (!unbound) return
                if (run.config.stockCap && cap != null) {
                    noteCapApplied(run.pkg)
                    val applied = FrameLimiter.setCap(capMechanism, run.pkg, cap, capShellOverride)
                    if (!FrameLimiter.isRejection(applied)) abStockCapFps = cap
                }
            }
        }
        abLog(
            "block=${step.index} arm=${step.arm} start bound=${boundPackage ?: "-"} auto=${autoTdpPackage != null} " +
                "cap=${if (step.arm == com.kei.pulse.model.AbRun.Arm.AUTO) appliedCapFps ?: -1 else abStockCapFps ?: -1} " +
                "fan=${fanController.readMode() ?: -1}",
        )
    }

    /** End a run now. A run cut off in a STOCK block drops its cap (unless AutoTDP owns it again) and re-binds. */
    private suspend fun abAbort(reason: String) {
        val run = abRun ?: return
        abRun = null
        abAbortRequest = null
        java.io.File(abDir, "active").delete()
        if (run.block >= 0) abLog("block=${run.block} arm=${run.arm} end(abort) ${run.blockSummary()?.serialize() ?: "n=0"}")
        abLog("abort reason=$reason block=${run.block}")
        if (run.block >= 0 && run.arm == com.kei.pulse.model.AbRun.Arm.STOCK) abEndStock(run)
        abReleaseHeldSnapshot()
        if (run.config.bias != null && run.block >= 0 && run.arm == com.kei.pulse.model.AbRun.Arm.AUTO) abRestartPkg = run.pkg
        // whatever session runs now (this block's, or another game's that started while the run was live) is
        // ordinary play from here on
        abCutOutcome()
    }

    /**
     * The run ended inside an AutoTDP block that keeps running as normal play: close that block's outcome record
     * now (to the A/B log) and keep accumulating the rest of the session as an ordinary record.
     */
    private fun abCutOutcome() {
        val acc = outcomeAcc ?: return
        if (!outcomeAccIsAb) return
        emitSessionOutcome(acc)
        outcomeAcc = com.kei.pulse.model.SessionOutcome.Accumulator(acc.pkg, acc.bias, acc.targetFps)
        outcomeAccIsAb = false
    }

    private suspend fun abEndStock(run: com.kei.pulse.model.AbRun) {
        if (abStockCapFps != null && autoTdpPackage != run.pkg) clearCapFor(run.pkg)
        abStockCapFps = null
        if (abHeldSnapshot != null) {
            // stock=vendor: the device runs vendor stock right now - put the user's own state back first, so the rebind
            // below (or no rebind at all, when they left the game) starts from it. A game that bound meanwhile already
            // owns the held snapshot (its bind kept it) and restores it at its own exit.
            transitionMutex.withLock {
                if (boundPackage == null) {
                    abLog("put the user's state back (the run ended in a vendor-stock block)")
                    restoreSnapshot(pkg = run.pkg, notify = false)
                }
            }
        }
        abRebindPkg = run.pkg // honored on the next awake tick, only if the game is still in front and unbound
    }

    /** The run is over: the stored snapshot is the user's own again and binds may capture as usual. */
    private fun abReleaseHeldSnapshot() {
        if (abHeldSnapshot == null) return
        abHeldSnapshot = null
        abLog("released the held pre-game snapshot")
    }

    /**
     * `stock=vendor` STOCK block, right after the unbind restored (and deleted) the stored snapshot: hand the CPU/GPU
     * to the vendor - every clock uncapped through the Stock profile (not recorded as the user's apply) and the
     * vendor governor on every CPU policy ([com.kei.pulse.model.VendorStock]) - and store the held user snapshot again
     * so the next bind keeps it. The fps cap and the fan are left exactly as the AUTO arm has them. Returns a readback
     * for the A/B log. Caller holds [transitionMutex].
     */
    private suspend fun abApplyVendorStock(): String {
        abHeldSnapshot?.let { container.perAppConfigStorage.persistRestoreState(it) }
        val clocks = container.repository.applyStockTransient().isSuccess
        val policies = ensurePolicies()
        val cpu = policies.filterNot { it.isGpu }
        val gov = cpu.firstOrNull()?.let { com.kei.pulse.model.VendorStock.governor(governorController.availableGovernors(it)) }
        gov?.let { governorController.setGovernorRaw(policies, it) }
        val live = container.repository.readCurrentValues()
        return "clocks=${if (clocks) "stock" else "FAILED"} gov=${gov ?: "unchanged"} " +
            "live=" + cpu.joinToString(",") { "${it.id}:${live[it.id] ?: "?"}/${governorController.readGovernor(it) ?: "?"}" }
    }

    /**
     * Dev A/B only: `files/pulse_ab/rails` (`rails=RAISE_WRITTEN_ONLY,LATE_FRAME`, or `rails=none`) overrides the
     * device profile's controller rails for every session while it exists, so one install can A/B each rail by
     * itself. Written with `adb shell run-as` — unreachable for a user. Logged in the AUTOTDP-SESSION header.
     */
    private fun abRailsOverride(): Set<com.kei.pulse.model.ControllerRail>? {
        val f = java.io.File(abDir, "rails")
        if (!f.exists()) return null
        val text = runCatching { f.readText() }.getOrNull() ?: return null
        return com.kei.pulse.model.ControllerRail.parseList(text.substringAfter("rails=")).also {
            com.kei.pulse.data.PulseLog.w("PulseAB", "rails override from files/pulse_ab/rails: ${com.kei.pulse.model.ControllerRail.label(it)}")
        }
    }

    /** A fresh process: a run the previous one left active is over; a stale trigger file is not a request. */
    private fun abOnServiceStart() {
        val active = java.io.File(abDir, "active")
        if (active.exists()) {
            abLog("abort reason=service-restart (${runCatching { active.readText().trim() }.getOrDefault("?")})")
            active.delete()
        }
        val start = java.io.File(abDir, "start")
        if (start.exists() && System.currentTimeMillis() - start.lastModified() > AB_TRIGGER_MAX_AGE_MS) {
            abLog("ignoring a stale trigger file (${(System.currentTimeMillis() - start.lastModified()) / 60_000} min old)")
            start.delete()
        }
    }

    /** One poll's reading into the block summary (both arms; the same sample object is counted once). */
    private fun abSample(fps: FpsReader.FpsSample?, telemetry: TelemetrySnapshot) {
        val run = abRun ?: return
        if (fps != null && fps === abLastSample) return
        abLastSample = fps
        run.sample(
            System.currentTimeMillis(),
            com.kei.pulse.model.AbRun.Sample(
                fps = fps?.fps,
                late = fps?.lateFrames,
                held = fps?.isHeld == true,
                drawW = telemetry.batteryDrawW?.takeIf { telemetry.isDischarging },
                tempC = listOfNotNull(telemetry.cpuTempC, telemetry.gpuTempC).maxOrNull(),
            ),
        )
    }

    private fun emitSessionOutcome(acc: com.kei.pulse.model.SessionOutcome.Accumulator) {
        val outcome = acc.build() ?: return
        // An A/B block (B2) is a 90 s slice, not a session: its record goes to the A/B log, never to the outcome
        // ledger or the efficiency baseline (a block must not fold into, or be judged against, real play).
        if (outcomeAccIsAb) {
            abLog("block=$abOutcomeBlock outcome ${outcome.serialize()}")
            return
        }
        com.kei.pulse.data.PulseLog.i(com.kei.pulse.model.SessionOutcome.TAG, outcome.serialize())
        val base = sessionBaseline ?: return
        val key = com.kei.pulse.model.EfficiencyBaseline.key(acc.pkg, acc.bias, acc.targetFps)
        val obs = base.observe(outcome)
        when {
            obs.regressed -> {
                efficiencyRegLive = true
                efficiencyRegEvidenceLive = obs.evidence ?: ""
                efficiencyRegKey = key
                com.kei.pulse.data.PulseLog.w(
                    com.kei.pulse.model.SessionOutcome.TAG,
                    "REGRESSED vs baseline ${obs.evidence} key=$key streak=${obs.baseline.regressedStreak}",
                )
            }
            obs.rebaselined -> {
                if (efficiencyRegKey == key) {
                    efficiencyRegLive = false
                    efficiencyRegEvidenceLive = ""
                    efficiencyRegKey = null
                }
                com.kei.pulse.data.PulseLog.i(
                    com.kei.pulse.model.SessionOutcome.TAG,
                    "rebaselined key=$key (sustained shift folded as the new normal; was ${obs.evidence})",
                )
            }
            else -> if (efficiencyRegKey == key) {
                efficiencyRegLive = false
                efficiencyRegEvidenceLive = ""
                efficiencyRegKey = null
            }
        }
        sessionBaseline = obs.baseline
        serviceScope.launch { container.settingsStorage.persistEfficiencyBaseline(key, obs.baseline) }
    }

    override fun onCreate() {
        super.onCreate()
        live = java.lang.ref.WeakReference(this)
        createNotificationChannel()
        runCatching {
            getSystemService<android.os.PowerManager>()?.let { pm ->
                thermalStatus = pm.currentThermalStatus
                pm.addThermalStatusListener(mainExecutor, thermalStatusListener)
            }
        }
        ServiceCompat.startForeground(
            this,
            NOTIFICATION_ID,
            buildNotification(),
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            } else {
                0
            },
        )
        ensureDetailedLoggingFeed()
        // The Quick Settings tile says what is set: a mode picked in Quick Access changes it too.
        serviceScope.launch { QuickSettingsTileRefresher.followSettings(this@ForegroundAppMonitorService, container) }
        // Root I/O — off the main thread. Deliberately NOT gated on detailedLoggingEnabled (default OFF):
        // this is a correctness recovery, not diagnostics.
        serviceScope.launch { runCatching { sweepOrphanedCaps() } }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // First, for EVERY start: Android only stops the service for the newest id it handed out.
        latestStartId = startId
        if (intent?.action == ACTION_TOGGLE_OVERLAY_LOCK) {
            serviceScope.launch { setOverlayLocked(!overlayLocked, "notification") }
            return START_STICKY
        }
        if (pollJob?.isActive != true) {
            pollJob = serviceScope.launch { supervisedPollLoop() }
        }
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        if (live?.get() === this) live = null
        runCatching { switchBanner.dismiss() }
        overlayUnlockedState.value = false
        overlay.hide()
        quickAccess.hide()
        comboJob?.cancel()
        // Disable TimeStats off the main thread (it goes through the blocking root shell) so the
        // compositor isn't left recording if the service is torn down while a game is showing.
        Thread { runCatching { fpsReader.stop() } }.start()
        // The teardown hand-back, off-main (it goes through the blocking root shell), in this order:
        //  1. re-online a parked prime so a teardown can't strand the cores offline;
        //  2. hand a Custom fan (or an unconfirmed hand-back) to vendor Smart — never manual passthrough with no
        //     vendor thermal regulation;
        //  3. clear PULSE's fps caps (C3 — they used to outlive the service until its NEXT start's sweep, which
        //     never comes if the user turned off what needed the watcher);
        //  4. AYANEO: its own mode's governor in place of PULSE's walt;
        //  5. only THEN stand the deadman down, and only if the fan and governor hand-backs were confirmed. If they
        //     weren't — or the process dies before this thread finishes — the watchdog stays armed and finishes the job.
        val parkedCores = if (autoTune.isPrimeParked) primeCoresOf(overlayPolicies) else emptyList()
        val fanToRelease = customFanRunning || fanReleasePending
        val cappedPackages = CapLedger.recorded(this)
        val governorToRelease = waltBetweenGames && waltLive
        Thread {
            if (parkedCores.isNotEmpty()) runCatching { AutoTuneController.setCoresOnlineToDevice(parkedCores, true) }
            // The fan agent stops before the Smart hand-back, so it can never re-pin the duty after it (1.4).
            if (fanToRelease) runCatching { fanAgent.stop("service stopped") }
            val fanHandedBack = !fanToRelease || runCatching { fanController.setMode(FanController.SMART) }.getOrDefault(false)
            cappedPackages.forEach { pkg -> runCatching { clearCapFor(pkg) } }
            val governorHandedBack = !governorToRelease || runCatching {
                kotlinx.coroutines.runBlocking { container.repository.applyStockGovernor() }
                com.kei.pulse.model.GovernorHold.handedBack(liveGovernors(overlayPolicies.filterNot { it.isGpu }).values)
            }.getOrDefault(false)
            if (fanHandedBack && governorHandedBack) {
                runCatching { deadman.disarm("service stopped") }
            } else {
                com.kei.pulse.data.PulseLog.w(
                    "PulseDeadman",
                    "service stopped with a hand-back unconfirmed (fan=$fanHandedBack governor=$governorHandedBack) — watchdog left armed",
                )
            }
        }.start()
        runCatching { getSystemService<android.os.PowerManager>()?.removeThermalStatusListener(thermalStatusListener) }
        // Flush + stop the detailed logger off-main (stop() drains + joins the writer thread, bounded).
        com.kei.pulse.data.PulseLog.writer?.let { w ->
            com.kei.pulse.data.PulseLog.writer = null
            Thread { runCatching { w.stop() } }.start()
        }
        serviceScope.cancel()
        super.onDestroy()
    }

    /** The per-game switch as the last tick saw it (null = no tick yet). */
    private var lastPerAppEnabled: Boolean? = null

    /** Process-local latch for [maybeMigrateDualRefreshGlobals] — steady-state cost = one boolean per tick. */
    private var dualRefreshMigrationChecked = false

    /**
     * ONE-TIME dual-display refresh migration (the Thor Screen-2 fix): delete the global
     * peak/min_refresh_rate residue that pre-1.19.7 builds wrote per-target — a stale
     * `min_refresh_rate=120` OUTVOTES the per-display preference and pins the panel at 120 forever.
     * Runs on the first screen-ON tick, exactly once per install (persisted flag): every LATER global
     * change would re-roll the Screen-2 policy-recompute dice (the freeze/wedge class) and stomp a
     * vendor-tile choice, so after this the globals are never touched again (see [RefreshRatePlan]).
     * No-op on single-panel devices.
     */
    private suspend fun maybeMigrateDualRefreshGlobals(settings: AppSettings) {
        if (dualRefreshMigrationChecked) return
        if (settings.dualRefreshGlobalsMigrated || !refreshRateController.isDualInternal) {
            dualRefreshMigrationChecked = true
            return
        }
        refreshRateController.migrateLegacyGlobals()
        container.settingsStorage.persistDualRefreshGlobalsMigrated()
        dualRefreshMigrationChecked = true
        com.kei.pulse.data.PulseLog.i("PulseRefresh", "dual-display legacy refresh globals migrated (one-time)")
    }

    /**
     * Run [pollLoop], restarting it if it ever throws. Each tick's work is already guarded, but the loop's
     * startup (the master-switch check, crash-recovery re-bind or restore) and the gate reads around the
     * tick are not — and before this, a throw there ended the watcher for good: fan, RGB, AutoTDP and the
     * OSD all stopped while the service (and its notification) stayed up, until something re-started it.
     * A normal return (master switch off, or nothing left to do) stops the service, UNLESS a start came in meanwhile:
     * turning PULSE off and on again within a few seconds landed the start in the middle of the hand-back, where it was
     * ignored, and PULSE then read "on" with nothing running until the next start (2026-12-21 review).
     * Backs off so a deterministic failure can't spin.
     */
    private suspend fun supervisedPollLoop() {
        var failures = 0
        var restarted = false
        while (serviceScope.isActive) {
            val startedAt = android.os.SystemClock.elapsedRealtime()
            try {
                val seen = pollLoop(isRestart = restarted)
                if (stopSelfResult(seen)) return
                com.kei.pulse.data.PulseLog.i("PulseWatcher", "started again while stopping — staying up")
                restarted = true
                lastForeground = null // the game in front, if any, binds again
                foregroundAtStart = null
                foregroundLooks = ForegroundLooks() // it may have been in front since before the hand-back
                reapplyModeAfterHandBack()
                delay(POLL_INTERVAL_MS) // never a tight loop, whatever refuses the stop
            } catch (c: kotlinx.coroutines.CancellationException) {
                throw c
            } catch (t: Throwable) {
                restarted = true
                // A loop that ran healthily for a while starts its backoff over — otherwise a rare throw an
                // hour apart would keep climbing toward the cap for the life of the process.
                if (android.os.SystemClock.elapsedRealtime() - startedAt >= POLL_HEALTHY_RUN_MS) failures = 0
                failures++
                com.kei.pulse.data.PulseLog.e("PulseWatcher", "poll loop died (restart #$failures)", t)
                delay(POLL_RESTART_BACKOFF_MS * failures.coerceAtMost(POLL_RESTART_MAX_STEPS))
            }
        }
    }

    /**
     * [isRestart] = re-entered by [supervisedPollLoop] after a throw, in the SAME process: the in-memory bind
     * state (boundPackage / the running session) is still valid, so the crash-recovery below — written for a
     * FRESH process — must not run. It would treat a game bound by the global AutoTDP default (no per-app
     * config) as stale and restore the pre-game snapshot mid-game, and the loop would never re-bind it
     * (lastForeground is unchanged), so leaving the game would no longer restore anything.
     *
     * Returns the newest start request it had seen when it decided to stop.
     */
    private suspend fun pollLoop(isRestart: Boolean = false): Int {
        var seen = latestStartId // before the settings are read: a later start must not be lost
        // Master switch OFF: hand every control back to manufacturer stock — ONCE per OFF period — and don't
        // run at all. A start while PULSE is already off (opening the app, a reboot, an update, an RGB pick)
        // must leave the device alone: re-reverting forced the fan to Smart over the user's own vendor-tile
        // choice every time (2026-11-14, RP6).
        if (!container.settingsStorage.settings.first().pulseEnabled) {
            if (!container.settingsStorage.stockHandBackDone()) {
                transitionMutex.withLock { revertToStock() }
                container.settingsStorage.persistStockHandBackDone()
            } else {
                com.kei.pulse.data.PulseLog.d("PulseXition", "master off — already handed back; leaving the device alone")
            }
            return seen
        }
        // Anti-stranding net: a hard process death can't run onDestroy, so a game parked at kill time
        // would leave the prime cores offline until reboot. On every fresh service start, hand the managed
        // prime cluster back online (idempotent; the kernel re-idles them if they're truly idle). Any
        // session resumed below re-decides parking from scratch via startAutoTdp → release().
        // FIRST from the kernel's own lists, BEFORE the cluster list is loaded and cached: a cluster whose cores are
        // all offline can't have its cpufreq policy read, so a list loaded now would be missing the parked prime —
        // and the old net, which found "the prime" from that list, re-onlined the wrong cores (2026-11-15, Portal:
        // cores 6-7 stayed offline and AutoTDP then parked 1-5). See CpuHotplug.
        runCatching {
            val offline = com.kei.pulse.model.CpuHotplug.offlineCoresFromRead(
                com.kei.pulse.root.RootSupport.runRootCommand(com.kei.pulse.model.CpuHotplug.READ_CMD),
            )
            if (offline.isNotEmpty()) {
                AutoTuneController.setCoresOnlineToDevice(offline, true)
                com.kei.pulse.data.PulseLog.w("PulseWatcher", "re-onlined offline cores $offline at service start (a previous process left them parked)")
            }
        }
        runCatching {
            val primeCores = primeCoresOf(ensurePolicies())
            if (primeCores.isNotEmpty()) AutoTuneController.setCoresOnlineToDevice(primeCores, true)
        }
        // A restore snapshot surviving from before a service restart means a bound app was
        // active. If it's still foreground, resume tracking it; otherwise revert right away.
        if (!isRestart) {
            // A fresh process: an arm file from the previous one is stale (that process is gone). Clear it,
            // then report if its watchdog had to hand the device back.
            deadman.disarm("service start")
            abOnServiceStart()
            deadman.consumeFiredReport()?.let { report ->
                com.kei.pulse.data.PulseLog.w(
                    "PulseDiag",
                    "deadman-fired $report — PULSE died or froze while holding the fan/cores/fps caps; " +
                        "the watchdog handed them back",
                )
            }
        }
        // Before anything binds: rewrite saved fps/refresh values this panel can never honor (C6).
        if (!isRestart) {
            runCatching { migrateUnreachableSavedValues() }
                .onFailure { com.kei.pulse.data.PulseLog.e("PulseStore", "saved-value migration failed", it) }
        }
        if (!isRestart && container.perAppConfigStorage.restoreState.first() != null) {
            // The previous process died with a game bound (on the RP6 a heavy Winlator game LMK-kills PULSE —
            // the common case). C2, 2026-11-14 audit: the 10 s the poll loop usually looks back reads NULL during
            // steady play, so recovery took a game still in front for "left", restored the pre-game state
            // MID-GAME and never re-bound it; and only AutoTDP bindings were resumed at all. Look back far
            // enough to see the app actually in front, and resume every binding kind the bind path would.
            val foreground = currentForegroundPackage(ForegroundLooks.LONGEST_MS)?.takeUnless { isNeutralForeground(it) }
            val cfg = foreground?.let { fg ->
                container.perAppConfigStorage.activeConfigs.first().firstOrNull { it.packageName == fg }
            }
            transitionMutex.withLock {
                if (foreground != null && bindEngages(foreground, cfg)) {
                    resumeBinding(foreground, cfg)
                } else {
                    restoreSnapshot()
                }
            }
        }
        while (serviceScope.isActive) {
            seen = latestStartId
            val perAppEnabled = container.perAppConfigStorage.enabled.first()
            // A saved per-app binding keeps the watcher alive so it engages and overrides the global mode, unless the
            // user turned "Use per-game profiles" off: then none of them applies (activeConfigs).
            val hasPerAppConfigs = container.perAppConfigStorage.activeConfigs.first().isNotEmpty()
            val settings = container.settingsStorage.settings.first()
            if (!settings.pulseEnabled) {
                // Master flipped OFF mid-run — revert to stock and stop the service.
                abAbort("master-off")
                transitionMutex.withLock { revertToStock() }
                container.settingsStorage.persistStockHandBackDone()
                return seen
            }
            // Keep the watcher alive only while it has work it can actually do. Global Fan/RGB need no
            // permission (they never read the foreground); per-app/AutoTDP/OSD need Usage Access. Gating the
            // whole loop on Usage Access used to silently kill the global Fan/RGB on a fresh install — see
            // [WatcherActivation], which the boot restart shares so the two can't drift.
            if (!WatcherActivation.shouldRun(perAppEnabled, hasPerAppConfigs, settings, hasUsageAccess(this))) {
                // Hand a bound session back FIRST (C3, 2026-11-14 audit): turning off the last feature that
                // needed the watcher mid-game used to stop the service with AutoTDP's caps, the fps cap and the
                // pre-game snapshot all still in force — onDestroy only re-onlines cores and frees the fan.
                abAbort("watcher-stopping")
                transitionMutex.withLock { if (boundPackage != null) unbindBoundApp() }
                // RGB Off can be what just stopped the watcher (it was its only job): hand the lights back here,
                // since this tick never reaches updateRgb — colour, brightness and the on/off switch.
                if (rgbOn) {
                    runCatching { rgbController.off() }
                    rgbOn = false
                }
                return seen
            }
            // TOTAL sleep (the 1.19.6 battery fix): while the screen is off this loop does ABSOLUTELY nothing
            // per tick — no UsageStats query, no fan math, no temp reads, no RGB writes, no cap re-asserts.
            // The bare 1 s delay holds no wakelock (a suspended SoC sleeps through it), so wake latency is
            // ≤1 tick with zero receivers. The WENT_OFF one-shots hand the fan to the vendor's own regulation
            // (never fan_mode=6 unattended), darken the info-LED, un-park the prime, and kill the combo
            // producer; the vendor fan service + kernel thermal own any emergency thermals while asleep.
            val screenOn = getSystemService<android.os.PowerManager>()?.isInteractive != false
            when (SleepGate.transition(screenWasOn, screenOn)) {
                SleepGate.Transition.WENT_OFF -> {
                    try {
                        onScreenOff(settings)
                    } catch (c: kotlinx.coroutines.CancellationException) {
                        throw c
                    } catch (t: Throwable) {
                        com.kei.pulse.data.PulseLog.e("PulseSleep", "screen-off hand-off failed", t)
                    }
                }
                SleepGate.Transition.WENT_ON -> {
                    com.kei.pulse.data.PulseLog.i("PulseSleep", "screen on → resuming full cadence")
                    // The diag engine cannot see the wake from snapshots (diag ticks stop while off, so
                    // every snapshot says screenOn=true) — tell it, or pre-off raise/trim flips frozen in
                    // its window straddle into a wake oscillation FP (live 2026-07-16 19:28:32).
                    selfDiagnostics?.noteWake()
                }
                SleepGate.Transition.NONE -> Unit
            }
            screenWasOn = screenOn
            if (SleepGate.tickWork(screenOn) == SleepGate.TickWork.SKIP) {
                foregroundLooks.screenOff(System.currentTimeMillis())
                delay(POLL_INTERVAL_MS)
                continue
            }
            maybeMigrateDualRefreshGlobals(settings)
            // "Use per-game profiles" flipped with a game still bound (the Thor, PULSE on the second screen): bind it
            // again if that changes whether it has a profile. Otherwise nothing is bound while Settings is open.
            if (perAppEnabled != lastPerAppEnabled) {
                val known = lastPerAppEnabled != null
                lastPerAppEnabled = perAppEnabled
                val pkg = boundPackage
                if (known && pkg != null) {
                    val hasProfile = container.perAppConfigStorage.activeConfigs.first().any { it.packageName == pkg }
                    if (hasProfile != (boundConfig != null)) handleForegroundChange(pkg, force = true)
                }
            }
            val foreground = currentForegroundPackage(foregroundLooks.windowMs(System.currentTimeMillis()))
            overlayForeground = foreground
            if (foreground != null && foreground != lastForeground) {
                // Debounce: a game's foreground package can flap with overlays/splash activities,
                // and acting on a single sample causes apply->restore thrash. Require the new
                // package to persist across two consecutive polls (~1.5s extra latency) before
                // switching bound state.
                if (foreground == candidatePackage) {
                    candidateConfirmCount++
                } else {
                    candidatePackage = foreground
                    candidateConfirmCount = 1
                }
                if (candidateConfirmCount >= 2) {
                    lastForeground = foreground
                    candidatePackage = null
                    candidateConfirmCount = 0
                    handleForegroundChange(foreground)
                }
            } else if (foreground == lastForeground) {
                // Settled back on the current foreground — drop any pending candidate.
                candidatePackage = null
                candidateConfirmCount = 0
            }
            try {
                tick() // reads telemetry once (when active) and caches it for the draw-tracker + RGB below
                abTick() // B2 A/B driver: idle cost = one File.exists while an AutoTDP session runs
                sweepTick() // dev dose-response sweep: the same one File.exists
                whenNoTransition { govTick() } // dev governor A/B: the same one File.exists; writes, so never mid-transition
                // These write device state (or the bound config) that a Quick Access transition — running on its
                // own coroutine — may be changing right now; skip them for the tick instead of interleaving.
                whenNoTransition { trackDrawForBoundApp() }
                whenNoTransition { reassertManagedFan(settings) }
                whenNoTransition { reassertBoundCaps() } // Bug 9: hold a Custom/tier binding's caps against the vendor game-boost daemon
                retryPendingRestore() // a game-exit restore that hit a broken root channel (C1)
                updateRgb(settings)
                whenNoTransition { keepWaltBetweenGames() } // AYANEO only
                updateDeadman()
                whenNoTransition { clearStuckVendorFloor() } // AYANEO only: the display service's stuck CPU floor
            } catch (c: kotlinx.coroutines.CancellationException) {
                throw c // never swallow cancellation — serviceScope.cancel() must still stop the loop
            } catch (t: Throwable) {
                // One tick's device I/O throwing must NOT silently kill the whole watcher (fan/RGB/AutoTDP/OSD).
                com.kei.pulse.data.PulseLog.e("PulseWatcher", "poll tick work failed", t)
            }
            // Outside the try: a tick that THREW still means PULSE is alive. But alive is not enough — the
            // heartbeat also says "I can still hand things back", so it is WITHHELD while the root channel is
            // hung or failing every call (BoundedCall keeps the loop ticking through a hang, which used to keep
            // the watchdog asleep exactly when it was needed). See Deadman.heartbeatAllowed.
            emitHeartbeat()
            // Mirror the detailed log to Main Storage → /PULSE ~every 30s. Awake path only (the sleep gate
            // above `continue`s before here), one short PServer copy per ~30 ticks — negligible contention.
            if (settings.detailedLoggingEnabled && logMirrorTick++ % 30 == 0) mirrorDetailedLogs()
            delay(POLL_INTERVAL_MS)
        }
        return seen
    }

    /**
     * PULSE was switched on again while the hand-back to stock was still running: the app applies the picked mode on that
     * switch, and the hand-back may have written over it. Apply it again, and switch the joystick lights back on.
     */
    private suspend fun reapplyModeAfterHandBack() {
        if (!handedBackToStock) return
        val settings = container.settingsStorage.settings.first()
        if (!settings.pulseEnabled) return
        handedBackToStock = false
        val tier = PowerTier.entries.firstOrNull { it.label == settings.activeTierLabel }
        if (!settings.autoTdpDefaultEnabled && tier != null) transitionMutex.withLock { applyAmbientTier(tier) }
        if (settings.rgbMode != RgbMode.OFF) runCatching { rgbController.switchLightsOnForPick() }
    }

    /**
     * One poll step for the overlay + AutoTDP. Reads telemetry/FPS once and feeds both consumers,
     * so an active overlay and an AutoTDP session never double up the (serialized) PServer work.
     * Wrapped so an overlay/FPS/tuning error can never take down the poll loop (which also drives
     * profile-switching and draw-tracking).
     */
    private suspend fun tick() {
        try {
            tickTelemetry = null // repopulated below only if we actually read telemetry this tick
            val settings = container.settingsStorage.settings.first()
            // Never draw the OSD over PULSE itself, the home screen, or Android UI, even if a just-left game's
            // boundPackage hasn't cleared yet (the foreground-change debounce lags by a poll or two). NB this
            // uses boundPackage (not overlayForeground) for the show, since overlayForeground briefly goes null
            // during steady play (no new ACTIVITY_RESUMED events) — the OSD must NOT flicker off then.
            // The OSD's target app: the tuning-bound package if PULSE is tuning one, else the confirmed
            // foreground app. Using `lastForeground` (debounced, stable during play) lets the OSD work as a
            // STANDALONE overlay — just the toggle on, no per-app/AutoTDP binding. It was gated on boundPackage
            // before, so the OSD silently never showed over a game/benchmark PULSE wasn't also tuning.
            val osdTarget = boundPackage ?: lastForeground
            val neutralForeground = isNeutralForeground(overlayForeground)
            // The decision is the pure OsdGate resolver (behavior-identical to the old && chain) so the
            // show/suppress DECISION + its first-failing reason can be edge-logged — "the OSD didn't show"
            // is otherwise undiagnosable from a pulled log.
            val osdDecision = com.kei.pulse.overlay.OsdGate.decide(
                targetPkg = osdTarget,
                targetNeutral = osdTarget != null && isNeutralForeground(osdTarget),
                enabled = settings.overlayEnabled,
                hasPermission = PerformanceOverlay.hasPermission(this),
                foregroundNeutral = neutralForeground,
                // Scope (GitHub #14/#20): the config list is read only when the user turned the limit on.
                unprofiledUnderProfiledOnly = settings.overlayEnabled && settings.overlayProfiledAppsOnly &&
                    osdTarget != null &&
                    container.perAppConfigStorage.configs.first().none { it.packageName == osdTarget },
                perAppOverride = if (settings.overlayEnabled && osdTarget != null) {
                    container.perAppConfigStorage.overlayOverrides.first()[osdTarget]
                } else {
                    null
                },
            )
            logOsdEdge(osdDecision, osdTarget)
            val overlayShouldShow = osdDecision.show
            // A move ends when the overlay starts showing over a different app (the move bar would keep its controller).
            if (overlayLocked) {
                overlayMovePkg = null
            } else if (overlayShouldShow) {
                if (OverlayUnlock.moveTargetChanged(overlayMovePkg, osdTarget)) {
                    com.kei.pulse.data.PulseLog.i("PulseOverlay", "move: ended (app changed: $overlayMovePkg -> $osdTarget)")
                    overlayMovePkg = null
                    overlay.endMoving()
                } else if (overlayMovePkg == null) {
                    overlayMovePkg = osdTarget
                }
            }
            val autoActive = autoTdpPackage != null
            // Quick Access Bar (experimental): same foreground/permission gating as the OSD, its own toggle.
            val qaForegroundNeutral = osdTarget == null || isNeutralForeground(osdTarget) || neutralForeground
            val quickAccessShouldShow = com.kei.pulse.overlay.QuickAccess.shouldShowHandle(
                enabled = settings.quickAccessEnabled,
                hasOverlayPermission = QuickAccessOverlay.hasPermission(this),
                foregroundNeutral = qaForegroundNeutral,
            )
            // Combo watcher: armed on enabled+permission alone (NOT on the foreground) so a Settings/home/
            // screen-off blip doesn't kill it and cost a ~1 s re-arm; the ACTION gate keeps it in-game-only.
            // Must run BEFORE the idle early-return or a neutral start (boot to home) never arms it.
            qaComboActionAllowed = quickAccessShouldShow
            // Screen off ⇒ disarm (kills the producer too): no input can happen, so don't pay any idle cost.
            val screenOn = getSystemService<android.os.PowerManager>()?.isInteractive != false
            ensureComboWatcher(
                settings,
                active = settings.quickAccessEnabled && QuickAccessOverlay.hasPermission(this) && screenOn,
            )
            if (!overlayShouldShow && !autoActive && !quickAccessShouldShow && abRun == null) {
                if (overlay.isShowing) hideOverlay()
                if (quickAccess.isShowing) quickAccess.hide()
                ensureQuickAccessSettingsFeed(false)
                fpsReader.stop() // nothing needs FPS — ensure TimeStats isn't left recording
                // The self-diagnostics black box must STILL record when nothing is being tuned/shown — a plain
                // tier preset, global-fan/RGB-only, or the home screen between games — otherwise the engine
                // never ticks for that (common) config: no PulseSnap/PulseDiag, no PRIOR-EXIT, and a fault that
                // clears by leaving the game never emits its RESOLVED edge. Gated on the opt-in Detailed Logging,
                // so a non-logging user pays nothing (the fast path below the gate is unchanged).
                if (settings.detailedLoggingEnabled) {
                    val idlePolicies = ensurePolicies()
                    val idleTelemetry = telemetryReader.read(idlePolicies)
                    tickTelemetry = idleTelemetry
                    maybeEmitDiagnosticsSnapshot(settings, idleTelemetry, null, autoActive = false, idlePolicies, osdTarget, screenOn)
                }
                return
            }
            val policies = ensurePolicies()
            val telemetry = telemetryReader.read(policies)
            tickTelemetry = telemetry // share this one read with trackDrawForBoundApp() + updateRgb()
            // Drives the per-app draw gate: only count draw toward peak/avg while the device is actually
            // working, so idle/menu/paused time can't poison the battery-life estimate.
            lastActiveLoadPercent = maxOf(telemetry.cpuLoadPercent ?: 0, telemetry.gpuLoadPercent ?: 0)
            // At a low AutoTDP target the game's own on-target frametime (33 ms at 30 fps) must NOT read as
            // jank, or the recovery rail latches into a perpetual clock RAISE (heat/watts up, no fps gain). Scale
            // the hitch threshold to the active target; off the AutoTDP path keep the legacy 33 ms (unchanged).
            // An A/B STOCK block measures against the run's target exactly as the AUTO block does.
            val sensorTarget = if (autoActive) autoTune.targetFps else abRun?.targetFps ?: 0
            val jankMs = if (sensorTarget > 0) FpsReader.jankThresholdMs(sensorTarget) else FpsReader.DEFAULT_JANK_MS
            // The late-frame count is relative to the AutoTDP target; off the AutoTDP path it reads -1 (unknown).
            // FPS for the OSD target (works for standalone-overlay apps too). Read every poll all the same (each read
            // clears the counters), but not believed while the tile's panel is open over the game: see PanelPause.
            val fps = fpsReader.read(osdTarget, jankMs, sensorTarget)
                .takeUnless { tilePanel.active(android.os.SystemClock.elapsedRealtime()) }
            abSample(fps, telemetry)
            // Display only (AutoTDP never reads it): the fps the game runs at while it does not hold the picked target.
            val holdApplies = autoActive && osdTarget != null && com.kei.pulse.model.FpsHoldWatch.speaksFor(
                osdTarget,
                isHome = osdTarget in homePackages(),
                gameId = sessionGameId,
                isGame = isGameCategory(osdTarget),
                hasProfile = boundConfig?.packageName == osdTarget,
            )
            val runsAt = fpsHold.sample(
                if (holdApplies) autoTune.targetFps else 0,
                fps?.takeUnless { it.isHeld }?.fps,
                game = osdTarget,
                barOpen = quickAccess.isOpen,
            )
            if ((runsAt != null) != fpsHoldLogged) {
                fpsHoldLogged = runsAt != null
                if (runsAt != null) {
                    com.kei.pulse.data.PulseLog.w("PulseFrameCap", "target ${autoTune.targetFps} not holding: $osdTarget runs at $runsAt")
                }
            }
            val auto = if (autoActive) buildAutoReadout(policies, telemetry, runsAt) else null
            // Keep the HUD/QA profile banner live: the bound mode can change mid-session (a Quick Access preset
            // switch, an AutoTDP stop) WITHOUT re-showing the overlay, so recompute the label every tick instead
            // of only in showOverlay — otherwise the HUD shows a stale profile (Bug 3). Cheap for AutoTDP/tier
            // bindings (resolveProfileLabel returns before any repository read).
            if (overlayShouldShow || quickAccessShouldShow) {
                overlayProfileLabel = resolveProfileLabel(settings)
            }
            // Build the overlay stats once (it advances the battery-minutes EMA), then feed both overlays.
            val stats = if (overlayShouldShow || quickAccessShouldShow) {
                buildOverlayStats(settings, telemetry, fps, auto, includeSystemLevels = quickAccessShouldShow, policies = policies)
            } else {
                null
            }
            when {
                overlayShouldShow && !overlay.isShowing -> { showOverlay(settings); stats?.let { overlay.update(it) } }
                overlayShouldShow -> {
                    // A layout / opacity / item change made while the overlay is up (Settings or the Quick
                    // Access bar) — push it now, not at the next hide+show.
                    com.kei.pulse.overlay.OverlayConfigSync.toPush(lastOverlayConfig, OverlayConfig.fromSettings(settings, overlayLocked))
                        ?.let { cfg -> lastOverlayConfig = cfg; overlay.setConfig(cfg) }
                    stats?.let { overlay.update(it) }
                }
                overlay.isShowing -> hideOverlay()
            }
            // Show the handle unless the user hid it AND has a combo to open it with (else they'd be locked out).
            val showHandle = settings.quickAccessShowHandle || settings.quickAccessCombo.isNullOrBlank()
            when {
                quickAccessShouldShow && !quickAccess.isShowing -> {
                    val switchedOff = container.perAppConfigStorage.switchedOff.first()
                    quickAccess.show(QuickAccessScope.shown(settings, switchedOff), quickAccessActions)
                    quickAccess.updateShowHandle(showHandle)
                    quickAccess.updatePerApp(boundConfig)
                    stats?.let { quickAccess.update(it) }
                    refreshQaFpsOptions()
                }
                quickAccessShouldShow -> {
                    quickAccess.updateShowHandle(showHandle)
                    quickAccess.updatePerApp(boundConfig)
                    stats?.let { quickAccess.update(it) }
                    refreshQaFpsOptions()
                }
                quickAccess.isShowing -> quickAccess.hide()
            }
            // Settings are fed REACTIVELY (below), not via a per-tick snapshot — the snapshot raced the optimistic
            // update and shoved a stale value back for a beat (the fan-mode "jumps back for a second" flicker).
            ensureQuickAccessSettingsFeed(quickAccessShouldShow)
            // Under the transition lock, re-checking the session inside: a Quick Access mode switch stops AutoTDP
            // (release() re-onlines the prime) on another coroutine, and a step landing after it could park the
            // prime again with no session left to un-park it — the stranded-cores class (2026-11-14 audit).
            if (autoActive) {
                whenNoTransition {
                    if (autoTdpPackage != null) {
                        stepAutoTdp(policies, telemetry, fps)
                        holdSessionGovernor(policies)
                        checkGameChange()
                    }
                }
            }
            maybeEmitDiagnosticsSnapshot(settings, telemetry, fps, autoActive, policies, osdTarget, screenOn)
        } catch (t: Throwable) {
            com.kei.pulse.data.PulseLog.e("PulseOverlay", "overlay/auto tick failed", t)
        }
    }

    /**
     * Vendor QS-tile coexistence. While PULSE is actively managing the fan for the foreground app
     * (`boundConfig.fanMode` set), the system Fan tile can change `fan_mode` out from under us. If it drifted,
     * re-apply PULSE's value and pop a one-time-per-session notice. Only runs while managing — when PULSE is
     * idle/off, `boundConfig` is null so the tile behaves normally. Performance/RGB are intentionally left alone:
     * AutoTDP's per-tick cap re-assert already overrides the vendor `cpu_init`, and RGB has its own re-assert.
     */
    /** DIAG (fan investigation): log a fan-decision line only when it changes, so a steady state logs once. */
    private fun fanLog(msg: String) {
        if (msg != lastFanDecisionLog) {
            lastFanDecisionLog = msg
            com.kei.pulse.data.PulseLog.d("PulseFan", msg)
        }
    }

    /**
     * Drive the Custom fan (closed-loop PI when "Hold Target Temp" is on, else the manual spline) for this
     * tick. Returns true if it ran (device exposes the gpio5_pwm2 node). Used as the normal global Custom mode
     * AND during AutoTDP when the user's fan mode is Custom: AutoTDP's thermal ceiling cools via CLOCKS, so the
     * fan PI (targeting a temp ≥ the ceiling) sees the chip below its target and idles ⇒ quiet, vs. the vendor
     * Smart curve that ramps hard at the same temp.
     */
    private suspend fun runCustomFan(settings: AppSettings): Boolean {
        if (!isCustomFanSupported()) return false
        val t = tickTelemetry ?: telemetryReader.read(ensurePolicies())
        // NO temperature at all this tick (both reads failed — a broken root channel, typically). The old code
        // read that as 0 °C, which the idle gate takes for a cold chip: it handed the fan to Smart on a write
        // just as likely to fail, and the hold (and the deadman) went with it. Hold the running fan where it is
        // for a few ticks; if the readings stay gone, fall back to vendor Smart — it regulates on its own
        // sensors — through the confirmed hand-back.
        if (t.cpuTempC == null && t.gpuTempC == null && customFanRunning) {
            if (++fanTempMissingTicks < FAN_TEMP_MISSING_LIMIT) return true
            com.kei.pulse.data.PulseLog.w("PulseFan", "no temperature for $fanTempMissingTicks ticks — handing the fan to vendor Smart")
            fanTempMissingTicks = 0
            stopCustomFan(restoreVendor = true)
            return true
        }
        fanTempMissingTicks = 0
        fanCurveController.slewPerSecond = settings.fanResponseStep
        // Smooth the SoC temp (EMA) before targeting so ±1–2°C sensor noise doesn't wiggle the duty.
        val rawTemp = maxOf(t.cpuTempC ?: 0, t.gpuTempC ?: 0)
        val sm = smoothedFanTempC?.let { it * 0.6f + rawTemp * 0.4f } ?: rawTemp.toFloat()
        smoothedFanTempC = sm

        // The fan's wanted duty % for this temp (PI when "Hold Target Temp", else the spline curve). During
        // AutoTDP, cascade the fan BELOW the clock-trim ceiling so it spins up first (buys GPU clocks on a hot
        // AAA game) instead of the clocks throttling while the fan idles. Otherwise the user's target.
        val effectiveCurve = settings.fanCurve.shiftedBy(settings.fanBias)
        val wishedPercent: Int = if (settings.fanSmartEnabled) {
            val targetC = if (autoTdpPackage != null)
                AutoTuneController.autoTdpFanTargetC(settings.fanTargetTempC, autoTune.thermalCeilingC())
            else settings.fanTargetTempC
            fanTempController.update(sm.roundToInt(), targetC, POLL_INTERVAL_MS / 1000.0)
        } else if (sm.roundToInt() >= FanCurve.THERMAL_OVERRIDE_C) {
            // The curve controller forces full fan at the thermal override; say so here too, so the thermal
            // floor below can only ever RAISE the fan, never swap that forced 100 % for a lower floor.
            100
        } else {
            effectiveCurve.percentFor(sm.roundToInt())
        }
        // GitHub #27: when ANDROID says the device is hot, the fan may not sit below a floor — however cool the
        // CPU/GPU sensors this loop regulates on read. Raising the wish also engages Custom past the idle gate.
        val thermalFloor = com.kei.pulse.model.ThermalFanFloor.floorFor(thermalStatus)
        if (thermalFloor != lastThermalFloor) {
            lastThermalFloor = thermalFloor
            com.kei.pulse.data.PulseLog.i("PulseFan", "thermal-floor status=$thermalStatus floor=$thermalFloor% wish=$wishedPercent%")
        }
        val targetPercent = com.kei.pulse.model.ThermalFanFloor.apply(wishedPercent, thermalStatus)

        // IDLE-ON-SMART (global Custom fan only — NOT during AutoTDP, where the chip is under game load and the
        // fan↔clock cascade wants the fan ready). In manual passthrough (fan_mode=6) the vendor stops
        // regulating, so a dead PULSE strands the duty at the vendor's ~50% reset (loud). At idle the loop only
        // wants the floor, where vendor Smart is just as quiet AND death-safe — so hand it to Smart; engage
        // Custom the instant active cooling is needed (target above the floor). See [CustomFanGate].
        if (autoTdpPackage == null) {
            customFanGate = CustomFanGate.next(customFanGate, sm.roundToInt(), targetPercent, FanCurve.MIN_PERCENT)
            if (!customFanGate.active) {
                if (customFanRunning) {
                    // Durable gate-edge breadcrumb (transition only): without it a cool-chip hand-off reads
                    // as a silent 20s+ "fanCustom=false" gap in a pulled log — indistinguishable from a strand.
                    com.kei.pulse.data.PulseLog.d(
                        "PulseFan",
                        "gate idle→Smart temp=${sm.roundToInt()} target=$targetPercent floor=${FanCurve.MIN_PERCENT}",
                    )
                    stopCustomFan(restoreVendor = true) // stop driving + hand the fan back to vendor Smart
                } else if (fanController.readMode() != FanController.SMART) {
                    // Fresh/idle and the fan is NOT on Smart (e.g. a stranded fan_mode=6 from a prior kill) —
                    // restore Smart so the fan is quiet and vendor-regulated.
                    serviceScope.launch(Dispatchers.IO) { fanController.setMode(FanController.SMART) }
                }
                // Per-tick steady-state → logcat only (the durable file gets fan STATE via PulseSnap and fan
                // DECISIONS via the deduped arbiter line below; this would otherwise flood the black box).
                android.util.Log.d("PulseFan", "CUSTOM idle → vendor Smart (target=$targetPercent floor=${FanCurve.MIN_PERCENT} temp=${sm.roundToInt()} idle=${customFanGate.idleTicks})")
                return true
            }
        }

        // Active cooling: drive the Custom fan. Writing fan_mode=6 RESETS the Odin's duty to a ~50% mode-init
        // default, so pin our current intended duty in the SAME command (read-first → only on drift).
        val intendedDuty = FanCurve.percentToDuty(fanCurveController.appliedPercent, fanCurveController.period)
        fanController.ensureManualMode(intendedDuty)
        if (settings.fanSmartEnabled || targetPercent > wishedPercent) {
            // Hold-Target mode, or the thermal floor is above what the curve wants: drive the duty directly.
            fanCurveController.setTargetPercent(targetPercent)
        } else {
            fanCurveController.curve = effectiveCurve
            fanCurveController.setTarget(sm.roundToInt())
        }
        if (!customFanRunning) {
            // Durable engage breadcrumb (transition only) — pairs with the gate idle→Smart line above so a
            // pulled log carries the loop's full start/stop story.
            com.kei.pulse.data.PulseLog.d(
                "PulseFan",
                "gate engage Custom temp=${sm.roundToInt()} target=$targetPercent auto=${autoTdpPackage != null}",
            )
        }
        customFanRunning = true
        ensureFanReassertLoop()
        android.util.Log.d("PulseFan", "CUSTOM fan running (autoTdp=${autoTdpPackage != null} smart=${settings.fanSmartEnabled} temp=${sm.roundToInt()} applied=${fanCurveController.appliedPercent}% target=$targetPercent)")
        return true
    }

    private suspend fun reassertManagedFan(settings: AppSettings) {
        // Autocalibrate is sweeping the duty node directly — stand down so we don't fight its writes.
        if (FanCurveController.externalControlActive) return
        val autoActive = autoTdpPackage != null
        // A fan without vendor modes (AYANEO) runs only "the vendor's fan" or Custom: a saved Silent/Sport pick (from
        // settings restored off an AYN device, say) means the vendor's fan there, never a mode that cannot be set.
        val fanHw = FanController.hardware
        val boundFan = boundConfig?.fanMode?.let { fanHw.normalizeMode(it) }
        val managedFan = settings.managedFanMode?.let { fanHw.normalizeMode(it) }
        // ONLY the GLOBAL Fan card arms the release edge. A bound per-app fan must NOT (P5): its hand-back is
        // owned by the game-exit restoreSnapshot, which restores the user's PRE-GAME mode — an armed edge would
        // then "normalize" that restored mode to Smart one tick later, stomping the restore (e.g. an ambient
        // vendor-tile Sport). AutoTDP likewise restores via snapshot. The edge stays as the safety net for a
        // future global-fan "release" option (no UI path writes managedFanMode=null today).
        if (settings.managedFanMode != null) fanReleasedToVendor = false
        // The DECISION lives in the pure, truth-table-tested FanArbiter (the imperative version's release path
        // silently assumed the fan was already at the vendor default — turning the Fan card OFF after managing
        // a vendor mode left that mode stuck forever). This is the thin executor.
        val action = FanArbiter.decide(
            autoTdpActive = autoActive,
            boundFanMode = boundFan,
            managedFanMode = managedFan,
            customFanSupported = isCustomFanSupported(),
            releaseLatched = fanReleasedToVendor,
            releaseMode = DeviceProfiles.forSoc(container.repository.socModel()).fanReleaseMode,
            readLiveMode = { fanController.readMode() },
        )
        val fanChangedElsewhere = fanReapplyNotice.onTick(
            want = if (autoActive) managedFan else boundFan ?: managedFan,
            reapplied = action is FanAction.SetVendorMode,
        )
        fanLog("arbiter=$action auto=$autoActive bound=$boundFan managed=${settings.managedFanMode} latched=$fanReleasedToVendor")
        when (action) {
            is FanAction.RunCustomLoop -> {
                // Custom fan (all 3 devices expose gpio5_pwm2): manual passthrough + PULSE drives the duty.
                // If the node vanished at runtime, never sit on a phantom Custom mode — fall back to Smart.
                if (!runCustomFan(settings)) {
                    stopCustomFan()
                    fanController.setMode(FanController.SMART)
                }
            }
            is FanAction.SetVendorMode -> {
                stopCustomFan()
                com.kei.pulse.data.PulseLog.d("PulseFan", "fan_mode drifted, want=${action.mode} — re-applying")
                fanController.setMode(action.mode)
                if (fanChangedElsewhere && container.perAppConfigStorage.switchNotices.first()) {
                    announce(com.kei.pulse.model.SwitchBanner.fanReapplied(FanController.labelFor(action.mode)))
                }
            }
            is FanAction.ReleaseToVendor -> {
                // Managed→unmanaged edge with the fan left on a PULSE-managed mode (or Custom's manual
                // passthrough): hand it to the device's release mode ONCE, then stay hands-off (latch).
                stopCustomFan()
                fanReleasedToVendor = true
                com.kei.pulse.data.PulseLog.d("PulseFan", "release edge — normalizing fan to ${FanController.labelFor(action.mode)}")
                fanController.setMode(action.mode)
            }
            FanAction.None -> {
                // Held / AutoTDP-owns / latched / unreadable: make sure no stale Custom loop keeps driving the
                // duty, and latch a completed release. On the unmanaged path, restoreVendor keeps the old safety
                // net: even if the mode read failed, a running Custom loop still hands the fan back to Smart
                // (never stranded in manual passthrough with no vendor thermal regulation).
                if (!autoActive && boundFan == null && settings.managedFanMode == null) {
                    stopCustomFan(restoreVendor = true)
                    fanReleasedToVendor = true
                } else {
                    // A Custom loop that is no longer wanted must never leave the fan in manual passthrough with
                    // nothing driving it: hand it to Smart (a no-op unless the loop was running). A wanted vendor
                    // mode is then applied by the next tick's arbiter, as on any drift.
                    stopCustomFan(restoreVendor = true)
                }
            }
        }
    }

    /**
     * Stop driving the custom fan curve (if running). Pass [restoreVendor] = true when NO other fan mode is
     * about to take over (PULSE going idle / shutting down) so we hand the fan back to the vendor's Smart auto
     * curve — otherwise it'd be stranded in manual passthrough with no thermal regulation. When switching to
     * another vendor mode the caller sets that mode itself, so the restore is skipped.
     */
    /**
     * The TOTAL-sleep WENT_OFF one-shots — hand every actively-driven control back to the device before the
     * loop goes silent. Everything here reuses an existing, verified path; nothing new is invented:
     *  1. FAN: if PULSE is driving the Custom loop (fan_mode=6), exit to vendor Smart via the hardware-verified
     *     stop path (also stops the 120 ms duty loop ⇒ zero fan I/O asleep). A managed VENDOR mode gets NO
     *     write — it's already vendor-regulated at zero PULSE cost, and the wake tick's drift re-assert
     *     restores management (skipping the write avoids a mode bounce at every screen-off).
     *  2. RGB: a lit info-LED burns ~50-100 mW all night — write black through the normal pipeline. The color
     *     CHANGE also makes the wake repaint immediate (writeColorPair's change detection), so no timer reset
     *     is needed; Battery/Heat recompute on the first awake tick, Manual re-writes its color likewise.
     *  3. AutoTDP: stepping pauses entirely while asleep — run the rendering-stopped safety ONCE (re-online a
     *     parked prime, re-arm the settle gate) so cores are never left offline unattended and wake re-decides
     *     parking from scratch. Session identity/bound snapshot/learned model untouched.
     *  4. COMBO: tick() (which normally arms/disarms the watcher) won't run while asleep — disarm now so the
     *     detached getevent producer is killed instead of capturing (and costing polls) all night.
     */
    private suspend fun onScreenOff(settings: AppSettings) {
        // Each hand-off is INDEPENDENTLY guarded so a failure in one never skips the others — most importantly
        // the combo disarm, which won't refire (the WENT_OFF edge is consumed once). The realistic throw
        // surface is ~nil today (runRootCommand is Result.getOrNull, the fan write is on its own scope), so
        // this is belt-and-suspenders; CancellationException still propagates so serviceScope.cancel() stops
        // the loop. Fan is first (a stranded fan_mode=6 is the only dangerous strand), combo disarm last.
        val fanReleased = customFanRunning
        // Keeps the SoC up through the fan hand-back and the sleep check below — bounded, and only taken when
        // PULSE was driving the fan (otherwise PULSE writes nothing to the fan at screen-off).
        val sleepFanWake = if (fanReleased) acquireSleepFanWakeLock() else null
        try {
            var handedBackAtMs = -1L
            guardedOneShot("fan release") {
                if (customFanRunning) {
                    // Synchronous and confirmed: the deadman is disarmed below only if the fan really left manual
                    // passthrough. A hand-back that failed leaves it ARMED — the poll loop stops ticking while the
                    // screen is off, the heartbeat ages out, and the watchdog finishes the hand-back itself.
                    stopCustomFan(restoreVendor = false)
                    fanReleasePending = true
                    if (fanController.setMode(FanController.SMART)) {
                        fanReleasePending = false
                        handedBackAtMs = android.os.SystemClock.elapsedRealtime()
                    }
                }
            }
            guardedOneShot("rgb dark") { if (settings.rgbMode != RgbMode.OFF) rgbController.setColor(0, 0, 0) } // self-gated
            val autoPaused = autoTdpPackage != null
            guardedOneShot("autotdp pause") { if (autoPaused) autoTune.pauseForScreenOff(ensurePolicies()) }
            // Moving ends with the screen: its bar would still hold the game's controller after the wake.
            guardedOneShot("overlay move end") { overlay.endMoving() }
            guardedOneShot("combo disarm") { ensureComboWatcher(settings, active = false) }
            guardedOneShot("a/b abort") { abAbort("screen-off") }
            // The hand-back above is a fan_mode write, and the vendor powers the fan on for ANY mode write — if
            // it landed after the vendor's own screen-off switch-off, the fan would run the whole sleep.
            guardedOneShot("fan sleep") {
                // AYN/Retroid only: there the fan has a power switch the vendor turns off at screen-off. AYANEO's fan has
                // none, and its hand-back writes nothing (AYANEO's own app re-takes the fan), so there is nothing to settle.
                if (handedBackAtMs >= 0 && FanController.hardware.statePath != null) settleFanForSleep(handedBackAtMs)
            }
            finishScreenOff(settings, fanReleased, autoPaused)
        } finally {
            sleepFanWake?.let { runCatching { if (it.isHeld) it.release() } }
        }
    }

    /**
     * After the screen-off fan hand-back: wait out the vendor's own switch-off, then, if the fan is still powered
     * with the screen off, give it the vendor's sleep values ([SleepFan]). The mode stays Smart; the vendor
     * powers the fan back on at wake.
     */
    private suspend fun settleFanForSleep(handedBackAtMs: Long) {
        val waitMs = com.kei.pulse.model.SleepFan.SETTLE_MS - (android.os.SystemClock.elapsedRealtime() - handedBackAtMs)
        if (waitMs > 0) delay(waitMs)
        val power = getSystemService<android.os.PowerManager>()
        val state = fanController.readPowerState()
        when (com.kei.pulse.model.SleepFan.decide(screenOn = power?.isInteractive != false, powerState = state)) {
            com.kei.pulse.model.SleepFan.Action.SKIP_AWAKE ->
                com.kei.pulse.data.PulseLog.d("PulseSleep", "fan sleep check skipped: the screen is back on")
            com.kei.pulse.model.SleepFan.Action.SKIP_ALREADY_OFF ->
                com.kei.pulse.data.PulseLog.d("PulseSleep", "fan off: the vendor switched it off after the hand-back")
            com.kei.pulse.model.SleepFan.Action.SKIP_UNREADABLE ->
                com.kei.pulse.data.PulseLog.w("PulseSleep", "fan power switch unreadable ('$state'); left as is")
            com.kei.pulse.model.SleepFan.Action.SWITCH_OFF -> {
                val after = fanController.switchOffForSleep()
                if (power?.isInteractive == true) {
                    fanController.powerOn()
                    com.kei.pulse.data.PulseLog.i("PulseSleep", "screen came on during the fan sleep write; fan powered back on")
                } else if (after == "0") {
                    com.kei.pulse.data.PulseLog.i(
                        "PulseSleep",
                        "fan was running with the screen off (the hand-back landed after the vendor's switch-off); switched off like stock",
                    )
                } else {
                    com.kei.pulse.data.PulseLog.w("PulseSleep", "fan sleep write did not land (switch reads '$after')")
                }
            }
        }
    }

    /** A short, timed wake lock for the screen-off fan hand-back (released in [onScreenOff]'s finally). */
    private fun acquireSleepFanWakeLock(): android.os.PowerManager.WakeLock? = runCatching {
        getSystemService<android.os.PowerManager>()
            ?.newWakeLock(android.os.PowerManager.PARTIAL_WAKE_LOCK, "PULSE:sleepFan")
            ?.apply {
                setReferenceCounted(false)
                acquire(com.kei.pulse.model.SleepFan.WAKE_LOCK_MS)
            }
    }.getOrNull()

    /** The tail of [onScreenOff]: stand the deadman down and log the edge. */
    private fun finishScreenOff(settings: AppSettings, fanReleased: Boolean, autoPaused: Boolean) {
        // The poll loop does nothing while the screen is off, so the heartbeat stops by design — stand the
        // deadman down (the fan and parked cores were just handed back above). The next awake tick re-arms
        // it if anything is still held.
        guardedOneShot("deadman disarm") {
            if (fanReleasePending) {
                com.kei.pulse.data.PulseLog.w(
                    "PulseDeadman",
                    "screen off with the fan hand-back unconfirmed — leaving the watchdog armed to finish it",
                )
            } else {
                deadman.disarm("screen off")
            }
        }
        com.kei.pulse.data.PulseLog.i(
            "PulseSleep",
            "screen off → total sleep (fanReleased=$fanReleased rgbDark=${settings.rgbMode != RgbMode.OFF} autoTdpPaused=$autoPaused)",
        )
    }

    /**
     * Run a per-tick writer only while no transition holds [transitionMutex]; otherwise skip it this tick
     * (never wait — the poll loop must keep its cadence). Quick Access actions run on their own coroutines,
     * so without this a tick could interleave its writes with a mode switch's. [block] must NOT take the
     * mutex itself (kotlinx Mutex is not reentrant).
     */
    private inline fun whenNoTransition(block: () -> Unit) {
        if (!transitionMutex.tryLock()) return
        try {
            block()
        } finally {
            transitionMutex.unlock()
        }
    }

    /** Run one screen-off hand-off step, isolating a failure to that step (never swallow cancellation). */
    private inline fun guardedOneShot(label: String, block: () -> Unit) {
        try {
            block()
        } catch (c: kotlinx.coroutines.CancellationException) {
            throw c
        } catch (t: Throwable) {
            com.kei.pulse.data.PulseLog.e("PulseSleep", "screen-off one-shot '$label' failed", t)
        }
    }

    private fun stopCustomFan(restoreVendor: Boolean = false) {
        customFanGate = CustomFanState() // re-arm the idle-on-Smart gate for the next Custom session
        if (customFanRunning) {
            customFanRunning = false
            // The agent must be gone BEFORE any vendor mode is written (every caller writes one right after this
            // returns, or restoreVendor does below): stop() disarms, tells it to stop, waits a few loops, kills it.
            runCatching { fanAgent.stop(if (restoreVendor) "fan handed back" else "Custom stopped") }
            fanLoopJob?.cancel()
            fanLoopJob = null
            fanCurveController.reset()
            fanTempController.reset() // clear the PI integral so a new session starts clean
            smoothedFanTempC = null // re-seed the temp EMA on the next Custom session
            if (restoreVendor) {
                // Held until a readback confirms it (see fanReleasePending / confirmFanRelease).
                fanReleasePending = true
                serviceScope.launch(Dispatchers.IO) {
                    if (fanController.setMode(FanController.SMART)) fanReleasePending = false
                }
            }
        }
    }

    /**
     * Start (once) the fast (~300ms) loop that SLEWS the fan duty toward the target the telemetry tick set,
     * in small steps so the fan ramps smoothly and quietly. Each pass also RECONCILES against the live duty
     * node: the Odin vendor re-pins the duty (to ~50%) the instant you leave a game to the home screen even in
     * manual passthrough, and catching it here — not at the ~1s poll — shrinks the audible rev window to one
     * [FAN_SLEW_MS] pass. The reconcile is a no-op where nothing re-pins (RP6/Thor), so it never adds writes
     * there. The loop self-exits when [customFanRunning] clears; [serviceScope] cancellation tears it down too.
     */
    private fun ensureFanReassertLoop() {
        if (fanLoopJob?.isActive == true) return
        fanAgent.arm() // this Custom session may run the agent; stopCustomFan disarms it
        fanLoopJob = serviceScope.launch {
            var sinceSlewMs = 0L
            while (customFanRunning) {
                // While a live fan agent owns the 120 ms duty check (master plan 1.4) this loop only slews and reads
                // the agent's report, at the slew cadence; otherwise it does the check itself, exactly as before.
                var stepMs = FAN_RECHECK_MS
                try {
                    val now = android.os.SystemClock.elapsedRealtime()
                    // Pause everything while autocalibrate drives the duty directly (avoids a write race).
                    if (!FanCurveController.externalControlActive) {
                        fanAgent.ensureStarted(now, intendedFanDuty())
                        fanAgent.resume(intendedFanDuty(), now)
                        fanAgent.poll(now)?.let { slams ->
                            if (now - lastDriftLogMs > 800) {
                                lastDriftLogMs = now
                                com.kei.pulse.data.PulseLog.d("PulseFan", "fast-loop drift: node=${slams.lastValue} fan_mode=${fanController.readMode()} re-pinned=${fanCurveController.appliedPercent}% (agent, +${slams.count})")
                            }
                        }
                        if (fanAgent.owns) {
                            stepMs = FAN_SLEW_MS
                        } else {
                            // Re-check the live duty every FAN_RECHECK_MS. The Odin vendor slams the duty to ~50% on
                            // game foreground-transitions even in manual passthrough (firmware game-detection we
                            // can't disable); catch it and re-pin OUR value immediately so the rev is inaudible.
                            val live = FanCurveController.readDutyFromDevice()
                            if (fanCurveController.reconcileActualDuty(live)) {
                                fanCurveController.reassertCurrentDuty()
                                if (now - lastDriftLogMs > 800) {
                                    lastDriftLogMs = now
                                    com.kei.pulse.data.PulseLog.d("PulseFan", "fast-loop drift: node=$live fan_mode=${fanController.readMode()} re-pinned=${fanCurveController.appliedPercent}%")
                                }
                            }
                        }
                        // Advance the smooth ramp on its own slower cadence so the fan-response-step tuning is
                        // unchanged by the faster duty re-check above.
                        sinceSlewMs += stepMs
                        if (sinceSlewMs >= FAN_SLEW_MS) {
                            fanCurveController.slew(sinceSlewMs)
                            sinceSlewMs = 0L
                        }
                        fanAgent.heartbeat(now)
                    } else {
                        fanAgent.pause(now)
                        fanAgent.heartbeat(now) // a long calibration sweep must not read as a frozen PULSE
                    }
                } catch (c: kotlinx.coroutines.CancellationException) {
                    throw c // never swallow cancellation — the loop must stop when the scope is cancelled
                } catch (t: Throwable) {
                    com.kei.pulse.data.PulseLog.e("PulseFan", "fan reassert loop iteration failed", t)
                }
                delay(stepMs)
            }
        }
    }

    /** Lazily probe once whether this device exposes the writable custom-fan PWM node; cache the period. */
    private suspend fun isCustomFanSupported(): Boolean {
        customFanSupportedCache?.let { return it }
        val ok = FanController.customFanAvailable()
        if (ok) {
            fanCurveController.period =
                FanCurveController.readPeriodFromDevice() ?: FanCurveController.DEFAULT_PERIOD
        }
        customFanSupportedCache = ok
        return ok
    }

    private suspend fun holdCapsOf(config: PerAppConfig) {
        // Stock holds nothing: a limit read there is the maker's own (AYANEO's Eco), and its button must stay able to change it.
        if (!com.kei.pulse.model.StockBinding.isStock(config.profileBinding)) captureBoundReassertCaps()
    }

    /**
     * Bug 9: a per-app Custom-profile or power-tier binding applies its CPU/GPU caps once on entry, but the
     * vendor game-boost daemon re-pins `scaling_max`/`max_pwrlevel` as root mid-game — so the cap silently stops
     * biting (AutoTDP already counters this with a per-tick re-assert; Custom/tier didn't). Capture the caps
     * that actually got written so [reassertBoundCaps] can hold them.
     */
    private suspend fun captureBoundReassertCaps() {
        val policies = ensurePolicies()
        // a hot chip reads its thermal limit here: hold the cap the apply wrote, never the throttle (SnapshotCaps)
        val applied = container.repository.readAppliedValues().also { logThrottleRaise("hold capture: a limit read below PULSE's (heat, or the maker's mode), holding PULSE's", it) }.values
        // Hold only the clocks the binding actually capped (below their top OPP); skip anything left at max so we
        // never needlessly lock/lower an uncapped cluster (esp. the prime, whose min we only touch when capped).
        boundReassertFreqs = applied.filter { (id, freq) ->
            val p = policies.firstOrNull { it.id == id } ?: return@filter false
            freq in 1 until p.selectableMaxFreq
        }
        boundReassertTick = 0
        // Every caller captures right after a repository apply, so the pin that apply wrote IS the floor this
        // binding owns. Without it the re-assert below widened min_pwrlevel two seconds into every Custom
        // session with a capped GPU — GitHub #24's "the floor is 13 after launch".
        boundReassertGpuPin = container.repository.lastGpuPin
        boundCpuFloorRaised = boundCpuFloorRaised || container.repository.lastCpuFloorRaised // a live edit doesn't raise it again
        if (boundReassertFreqs.isNotEmpty()) {
            com.kei.pulse.data.PulseLog.d(
                "PulseReassert",
                "holding ${boundReassertFreqs.size} capped clock(s) vs vendor daemon: $boundReassertFreqs gpuPin=$boundReassertGpuPin",
            )
        }
    }

    /** Re-assert the held Custom/tier caps ~every other tick (≈2s), the same locked path AutoTDP re-asserts on. */
    private suspend fun reassertBoundCaps() {
        val freqs = boundReassertFreqs
        if (freqs.isEmpty()) return
        if (boundReassertTick++ % 2 != 0) return
        AutoTuneController.applyFreqsToDevice(ensurePolicies(), freqs, boundReassertGpuPin)
    }

    /** Stop holding a binding's caps and hand its locks (incl. the prime `scaling_min`) back to stock (`644`). */
    private suspend fun clearBoundReassert() {
        // A binding with only a GPU lock or a floor holds no capped clock, and those used to stay behind.
        val owed = com.kei.pulse.model.FloorPlan.releaseOwed(boundReassertFreqs, boundReassertGpuPin, boundCpuFloorRaised)
        boundReassertGpuPin = com.kei.pulse.model.FloorPlan.GpuPin.None
        boundCpuFloorRaised = false
        if (!owed) return
        boundReassertFreqs = emptyMap()
        AutoTuneController.releaseCapsToDevice(ensurePolicies())
    }

    /**
     * RP6 RGB joystick LED (Phase 1). Each poll it drives the SN3112 LED from the selected mode: BATTERY
     * (green→red as it drains, Game-Boy-Color style), HEAT (blue→orange→dark-red as it warms), or MANUAL
     * (a fixed color). Self-gated by [RgbController.available] — completely inert on the Odin, which has no
     * such LED, so it never touches that device. Reads telemetry only when a live (battery/heat) mode needs it.
     */
    private suspend fun updateRgb(settings: AppSettings) {
        try {
            if (settings.rgbMode == RgbMode.OFF || !rgbController.available()) {
                if (rgbOn) { rgbController.off(); rgbOn = false }
                return
            }
            when (settings.rgbMode) {
                RgbMode.MANUAL -> rgbController.setManual(
                    settings.rgbManualLeftColor, settings.rgbManualLeftBrightness,
                    settings.rgbManualRightColor, settings.rgbManualRightBrightness,
                )
                RgbMode.BATTERY -> {
                    // Reuse tick()'s snapshot when it read this tick; else a direct read (RGB-only, no overlay/AutoTDP).
                    val pct = (tickTelemetry ?: telemetryReader.read(ensurePolicies())).batteryPercent ?: 100
                    val c = RgbController.batteryColor(pct)
                    rgbController.setColor(c.first, c.second, c.third)
                }
                RgbMode.HEAT -> {
                    val t = tickTelemetry ?: telemetryReader.read(ensurePolicies())
                    val c = RgbController.heatColor(maxOf(t.cpuTempC ?: 0, t.gpuTempC ?: 0))
                    rgbController.setColor(c.first, c.second, c.third)
                }
                RgbMode.OFF -> return
            }
            rgbOn = true
        } catch (t: Throwable) {
            com.kei.pulse.data.PulseLog.e("PulseRgb", "rgb update failed", t)
        }
    }

    /** CPU+GPU policies, loaded once and reused for telemetry, the overlay, and AutoTDP. */
    private suspend fun ensurePolicies(): List<CpuPolicyInfo> {
        if (overlayPolicies.isEmpty()) {
            // Cache only a NON-empty read: a transient empty result (e.g. PServer cold on boot) must not
            // latch an empty list for the service's whole life, which would run telemetry/overlay/AutoTDP
            // blind. Returning empty here is safe — every consumer null-checks; the next call retries.
            val loaded = container.repository.currentPolicies()
            if (loaded.isEmpty()) return loaded
            overlayPolicies = loaded
        }
        return overlayPolicies
    }

    /**
     * The prime cluster's offlinable cpu ids (highest-max-freq CPU policy, never cpu0) — mirrors
     * [AutoTuneController]'s own `primeCores` so the service can re-online them as a stranding safety net
     * (onDestroy + service-start), independent of the controller's internal `primeParked` state.
     */
    /**
     * Keep the deadman in step with what PULSE holds this tick. File I/O only when that changes; a root call
     * only on an arm edge or the ~30 s liveness check.
     */
    private suspend fun updateDeadman() {
        if (fanReleasePending && !customFanRunning) confirmFanRelease()
        val held = com.kei.pulse.model.Deadman.Held(
            // An unconfirmed hand-back still counts: the fan may be sitting in manual passthrough.
            customFanRunning = customFanRunning || fanReleasePending,
            parkedCores = if (autoTune.isPrimeParked) primeCoresOf(ensurePolicies()) else emptyList(),
            cappedPackages = CapLedger.recorded(this),
            vendorGovernor = governorOnClose(),
        )
        val releaseMode = DeviceProfiles.forSoc(container.repository.socModel()).fanReleaseMode
        val fired = deadman.update(held) {
            com.kei.pulse.model.Deadman.restoreCommands(
                // The fan line restores a vendor fan MODE: a fan without one (AYANEO) is re-taken by the vendor's own
                // app within 5 s once PULSE's agent stops, so it needs nothing here.
                held.copy(customFanRunning = held.customFanRunning && FanController.hardware.hasVendorModes),
                releaseFanMode = releaseMode,
                bounceFanMode = FanController.bounceModeFor(releaseMode),
            ) { pkg -> FrameLimiter.clearCommands(capMechanism, pkg, capShellOverride) }
        }
        if (fired != null) deadmanReapplyPending = true
        // Re-apply only over a working root channel — over a broken one every write would fail again.
        if (deadmanReapplyPending && rootChannelHealthy()) {
            deadmanReapplyPending = false
            reapplyAfterDeadmanFire()
        }
    }

    private var deadmanReapplyPending = false

    private fun rootChannelHealthy(): Boolean = com.kei.pulse.model.Deadman.heartbeatAllowed(
        com.kei.pulse.root.RootSupport.hungForMs(),
        com.kei.pulse.data.PulseRootHealth.consecutiveFailures,
    )

    /** Touch the deadman heartbeat — only while the root channel can still hand things back. */
    private fun emitHeartbeat() {
        val healthy = rootChannelHealthy()
        if (healthy) deadman.heartbeat()
        // Edge-logged, and only while something is actually held (an unsupported device with no PServer fails
        // every root call but never arms — it must not log a scary line).
        val withheldNow = !healthy && deadman.isArmed
        if (withheldNow != heartbeatWithheld) {
            heartbeatWithheld = withheldNow
            if (heartbeatWithheld) {
                com.kei.pulse.data.PulseLog.w(
                    "PulseDeadman",
                    "heartbeat withheld — root channel hung ${com.kei.pulse.root.RootSupport.hungForMs()}ms / " +
                        "failing x${com.kei.pulse.data.PulseRootHealth.consecutiveFailures}; the watchdog hands " +
                        "the device back if this lasts ${com.kei.pulse.model.Deadman.STALE_SEC}s",
                )
            } else {
                com.kei.pulse.data.PulseLog.i(
                    "PulseDeadman",
                    if (healthy) "heartbeat resumed — root channel healthy" else "heartbeat gate cleared — nothing held any more",
                )
            }
        }
    }

    /**
     * The watchdog fired while PULSE was alive: the fan went to Smart, parked cores came online and PULSE's
     * fps caps were cleared. Put back what PULSE still means to hold — the next tick's arbiter re-engages a
     * Custom fan from scratch (mode write + duty pin), the controller learns its prime is online, and a running
     * AutoTDP session re-enforces its frame cap and panel rate.
     */
    private suspend fun reapplyAfterDeadmanFire() {
        val fanWasCustom = customFanRunning
        if (fanWasCustom) stopCustomFan(restoreVendor = false)
        if (autoTune.isPrimeParked) autoTune.pauseForScreenOff(ensurePolicies()) // cores are online already
        val session = transitionMutex.withLock {
            val pkg = autoTdpPackage ?: return@withLock null
            appliedRefreshHz = null // force the panel-rate write, not the session's "unchanged" skip
            appliedCapFps = null // the watchdog cleared the cap — send it again
            applyAutoTdpRegulation(pkg, boundConfig)
            pkg
        }
        com.kei.pulse.data.PulseLog.i("PulseDeadman", "re-applied after a fire while alive (fan=$fanWasCustom autoTdp=${session ?: "-"})")
    }

    /**
     * A vendor-Smart hand-back is pending confirmation: read the fan mode back. Anything but manual
     * passthrough clears it (Smart, or a mode the user picked on the vendor tile since); still in passthrough
     * retries the hand-back every few ticks. A broken channel reads null and simply waits — the deadman stays
     * armed meanwhile, and the withheld heartbeat lets it do the hand-back itself.
     */
    private fun confirmFanRelease() {
        val mode = fanController.readMode() ?: return
        if (mode != FanController.CUSTOM) {
            fanReleasePending = false
            fanReleaseRetryTicks = 0
            return
        }
        if (++fanReleaseRetryTicks % FAN_RELEASE_RETRY_TICKS == 0) {
            com.kei.pulse.data.PulseLog.w("PulseFan", "vendor hand-back not confirmed (fan_mode still 6) — retrying Smart")
            if (fanController.setMode(FanController.SMART)) {
                fanReleasePending = false
                fanReleaseRetryTicks = 0
            }
        }
    }

    private fun primeCoresOf(policies: List<CpuPolicyInfo>): List<Int> {
        val cpu = policies.filterNot { it.isGpu }
        if (cpu.size < 2) return emptyList() // no distinct prime known — see AutoTuneController.primeCores
        return cpu.maxByOrNull { it.selectableMaxFreq }?.cpuIds?.filter { it != 0 }.orEmpty()
    }

    /**
     * Lock or unlock (move) the overlay from outside it: the notification, Settings or Quick Access. A showing overlay
     * changes at once; a hidden one is unlocked when it next shows (Move overlay pressed in PULSE's own Settings).
     */
    private suspend fun setOverlayLocked(locked: Boolean, why: String, forNextShow: Boolean = false) {
        overlayLocked = locked
        overlayUnlockedState.value = !locked
        overlayUnlockWaitingSinceMs =
            OverlayUnlock.waitingSince(locked, forNextShow, overlay.isShowing, android.os.SystemClock.elapsedRealtime())
        val settings = container.settingsStorage.settings.first()
        val cfg = OverlayConfig.fromSettings(settings, locked)
        lastOverlayConfig = cfg
        overlay.setConfig(cfg)
        com.kei.pulse.data.PulseLog.i("PulseOverlay", "move: ${if (locked) "lock" else "unlock"} from $why")
        updateNotification(overlayLockText(locked))
    }

    private fun overlayLockText(locked: Boolean) =
        if (locked) "Overlay locked" else "Moving the overlay: drag it or use the D-pad, then Done"

    private suspend fun showOverlay(settings: AppSettings) {
        if (!overlayLocked && OverlayUnlock.expired(overlayUnlockWaitingSinceMs, android.os.SystemClock.elapsedRealtime())) {
            overlayLocked = true
            overlayUnlockedState.value = false
            com.kei.pulse.data.PulseLog.i("PulseOverlay", "move: unlock dropped (waited over ${OverlayUnlock.WAIT_MS / 60_000} min for a game)")
            updateNotification(overlayLockText(true))
        }
        overlayUnlockWaitingSinceMs = 0L
        ensurePolicies()
        if (overlaySoc == null) overlaySoc = SocDetector.displayName(container.repository.socModel())
        overlayProfileLabel = resolveProfileLabel(settings)
        val config = OverlayConfig.fromSettings(settings, overlayLocked)
        lastOverlayConfig = config
        overlay.show(
            settings = settings,
            config = config,
            // Called on the main thread. A drag reports every frame: save where it stops (a picked spot at once).
            onPlaced = { group, spot ->
                overlayPlaceJob?.cancel()
                overlayPlaceJob = serviceScope.launch {
                    if (spot.anchor == com.kei.pulse.model.OverlayAnchor.CUSTOM) kotlinx.coroutines.delay(OVERLAY_PLACE_SAVE_MS)
                    container.settingsStorage.persistOverlaySpot(group, spot)
                }
            },
            // Keep the service's lock state synced with the in-overlay 🔒 button so a later config push
            // doesn't revert it (lock is intentionally not persisted — it resets to locked each start).
            onLockToggled = { locked ->
                overlayLocked = locked
                overlayUnlockedState.value = !locked
                overlayUnlockWaitingSinceMs = 0L // used (or ended) in the game
                serviceScope.launch { updateNotification(overlayLockText(locked)) }
            },
        )
    }

    /** The bound app's profile/tier, for the overlay banner (e.g. "Balanced", "Custom", a saved name). */
    private suspend fun resolveProfileLabel(settings: AppSettings): String {
        // The decision is the pure, tested ProfileLabel.resolve (it had no Stock case — field bug 2026-11-12).
        // The saved-profile lookup reads the repository state, so it is only done when a profile id needs a name.
        val binding = boundConfig?.profileBinding
        val needsName = autoTdpPackage == null && binding != null && !com.kei.pulse.model.StockBinding.isStock(binding) &&
            PerAppConfig.tierFromBinding(binding) == null
        val profiles = if (needsName) container.repository.observeState().first().displayProfiles else emptyList()
        return com.kei.pulse.overlay.ProfileLabel.resolve(
            autoTdpRunning = autoTdpPackage != null,
            binding = binding,
            globalTierLabel = settings.activeTierLabel,
        ) { id -> profiles.firstOrNull { it.id == id }?.name }
    }

    private fun buildOverlayStats(
        settings: AppSettings,
        telemetry: TelemetrySnapshot,
        fps: FpsReader.FpsSample?,
        auto: AutoTdpReadout?,
        includeSystemLevels: Boolean = false,
        policies: List<CpuPolicyInfo> = emptyList(),
    ): OverlayStats {
        val (powerW, isCharging) = overlayPower(telemetry)
        // Battery readout: on battery = time-LEFT from the smoothed draw; plugged in = time-to-FULL from the
        // smoothed charge rate (= powerW while charging). Capacity is read once. Unknown/tiny cases → null → "—".
        if (overlayCapacityWh == null) overlayCapacityWh = com.kei.pulse.data.BatteryReader.capacityWh()
        val nowMs = android.os.SystemClock.elapsedRealtime()
        val dtSec = if (overlayTimeLeftAtMs == 0L) 1f else ((nowMs - overlayTimeLeftAtMs) / 1000f).coerceIn(0.2f, 10f)
        overlayTimeLeftAtMs = nowMs
        // On battery: the same steady time-left as the app's side rail (TimeLeftTracker: a minute's average of
        // the draw, 10-minute steps that hold). Plugged in: time-to-full from the smoothed charge rate, its
        // minutes EMA'd and quantized. Re-seed across a plug/unplug (different magnitudes).
        if (telemetry.isDischarging != overlayMinutesDischarging) overlayMinutesEma = null
        overlayMinutesDischarging = telemetry.isDischarging
        val minutesLeft = if (telemetry.isDischarging) {
            overlayTimeLeft.update(telemetry.batteryDrawW, true, dtSec, overlayCapacityWh, telemetry.batteryPercent)
        } else {
            overlayTimeLeft.reset()
            val toFull = batteryMinutesToFull(overlayCapacityWh, telemetry.batteryPercent, chargeWatts = powerW)
            overlayMinutesEma = smoothMinutes(overlayMinutesEma, toFull, MINUTES_SMOOTH_ALPHA)
            displayMinutes(overlayMinutesEma)
        }
        return OverlayStats(
            telemetry = telemetry,
            fps = fps,
            sessionElapsedMs = sessionElapsedMs(),
            socModel = overlaySoc,
            profileLabel = overlayProfileLabel,
            powerDrawW = powerW,
            powerIsCharging = isCharging,
            minutesLeft = minutesLeft,
            autoTdp = auto,
            // Only the Quick Access System sliders consume these — don't pay the reads on OSD-only sessions.
            brightnessPercent = if (includeSystemLevels) readBrightnessPercent() else null,
            volumePercent = if (includeSystemLevels) readVolumePercent() else null,
            liveFanMode = if (includeSystemLevels && settings.managedFanMode == null) fanController.readMode() else null,
            // GPU cap for the bar's Custom stepper: the LIVE `max_pwrlevel` this tick's telemetry already read
            // (it used to be read a second time per tick — master plan 1.2), mapped exactly as
            // GpuFreqDetector.readCurrentMaxKHz does, so the stepper never shows a cap the device isn't holding.
            gpuLevels = if (includeSystemLevels) policies.firstOrNull { it.isGpu }?.supportedFrequencies else null,
            gpuCapKhz = if (includeSystemLevels) {
                val freqs = policies.firstOrNull { it.isGpu }?.supportedFrequencies
                val level = telemetry.gpuMaxLevel
                if (freqs != null && level != null) com.kei.pulse.data.GpuFreqDetector.freqForLevel(freqs, level) else null
            } else {
                null
            },
        )
    }

    /** Notices a game running well above the picked fps, for the overlay's and Quick Access's note. */
    private val fpsHold = com.kei.pulse.model.FpsHoldWatch()
    private var fpsHoldLogged = false

    /** Snapshot of what AutoTDP is doing now (per-cluster caps + clocks, GPU, learning) for the overlay. */
    private fun buildAutoReadout(
        policies: List<CpuPolicyInfo>,
        telemetry: TelemetrySnapshot,
        runsAtFps: Int? = null,
    ): AutoTdpReadout {
        val caps = autoTune.caps
        val cpuClusters = com.kei.pulse.overlay.cappedClusters(policies, caps, autoTdpMaxWrites(policies), telemetry.cpuClocksMhz)
        val gpu = policies.firstOrNull { it.isGpu }
        return AutoTdpReadout(
            cpuClusters = cpuClusters,
            gpuCapPercent = gpu?.let { caps[it.id] ?: 100 },
            gpuMhz = telemetry.gpuMhz,
            targetFps = autoTune.targetFps,
            primeParked = autoTune.isPrimeParked,
            learningPercent = autoTune.learnedPercent(),
            learned = autoTune.powerModel.hasSplit(),
            biasLabel = autoTune.bias.label,
            runsAtFps = runsAtFps,
            note = com.kei.pulse.model.AutoTdpNote.text(
                thermalProtecting = autoTune.isThermalProtecting,
                overPowerLimit = autoTune.isOverPowerLimit,
                drawW = autoTune.smoothedDrawW,
                limitW = autoTune.modeLimitW,
                targetFps = autoTune.targetFps,
                budgetCapping = autoTune.isBudgetCapping,
                budgetW = autoTune.powerLimitW,
                runsAtFps = runsAtFps,
            ),
        )
    }

    // ── AutoTDP session ─────────────────────────────────────────────────────────────────────────

    /**
     * Every home/launcher package — the home screen is the "neutral" state (along with PULSE itself) the
     * global AutoTDP default does NOT tune and the OSD never draws over. A device can expose several home
     * activities, or none set as default (then `resolveActivity` returns the system *resolver*, not a
     * launcher). Resolved lazily but **never cached empty**: the old `by lazy { resolveActivity… }` cached a
     * transient/early null for the service's whole life, which leaked the OSD onto the home screen and made
     * the global default bind to the launcher. Re-resolving while empty fixes that.
     */
    private var cachedHomePackages: Set<String> = emptySet()
    private fun homePackages(): Set<String> {
        if (cachedHomePackages.isNotEmpty()) return cachedHomePackages
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        val resolved = runCatching {
            val all = packageManager.queryIntentActivities(intent, 0)
                .mapNotNull { it.activityInfo?.packageName }
            val default = packageManager
                .resolveActivity(intent, android.content.pm.PackageManager.MATCH_DEFAULT_ONLY)
                ?.activityInfo?.packageName
            (all + listOfNotNull(default)).toSet()
        }.getOrNull().orEmpty()
        if (resolved.isNotEmpty()) cachedHomePackages = resolved
        return resolved
    }

    /**
     * Android's own shell surfaces — the notification shade / quick settings / recents (systemui) and the
     * Settings app. The global default never tunes these and the OSD never draws over them: they're "Android
     * UI", not a game or app. This is why the OSD leaked only with the global default on — per-app binds to a
     * named app, but the global default treated every non-home package (Settings included) as a target.
     */
    private val systemUiPackages = setOf("com.android.systemui", "com.android.settings")

    /**
     * On-screen keyboards (IMEs). When a text field is focused — e.g. in Android Settings — the IME becomes the
     * latest foreground app, and it isn't one of the shell packages above, so the OSD used to pop up over the
     * keyboard. Treat every enabled keyboard as neutral so the OSD stays hidden whenever one is up. Cached;
     * re-resolved while empty (same pattern as [homePackages]).
     */
    private var cachedImePackages: Set<String> = emptySet()
    private fun imePackages(): Set<String> {
        if (cachedImePackages.isNotEmpty()) return cachedImePackages
        val resolved = runCatching {
            getSystemService<InputMethodManager>()?.enabledInputMethodList
                ?.mapNotNull { it.packageName }?.toSet()
        }.getOrNull().orEmpty()
        if (resolved.isNotEmpty()) cachedImePackages = resolved
        return resolved
    }

    /**
     * The foreground is "neutral" — PULSE itself, the home screen, or an Android shell surface — so the global
     * default never tunes it and the OSD stays hidden. (Per-app bindings are unaffected: they only ever engage
     * on their named app.)
     */
    private fun isNeutralForeground(pkg: String?): Boolean {
        if (uiInForeground) return true // PULSE's own UI is on screen (even if a keyboard/dialog is the latest resumed pkg)
        if (pkg == null) return false
        val homes = homePackages()
        return ForegroundClassifier.isNeutralPackage(
            pkg, packageName, systemUiPackages, homes, imePackages(), hasLauncherEntry(pkg),
            // Looked up only for a HOME package — every other foreground pays nothing for it.
            homeIsGameEnvironment = pkg in homes && isGameCategory(pkg),
        )
    }

    /**
     * Whether Android classes [pkg] as a GAME — the same test the platform's GameManager uses (`category ==
     * CATEGORY_GAME` or the legacy `FLAG_IS_GAME`). It matters for the HOME app: DroidDeck runs Steam + Proton
     * inside its own package and is often the HOME app, and a game environment must not be treated as a
     * launcher (see [ForegroundClassifier.isNeutralPackage]). Cached per package (stable for an install); a
     * lookup that THROWS answers false, which is the old "every home is neutral" behavior.
     */
    private val gameCategoryCache = java.util.concurrent.ConcurrentHashMap<String, Boolean>()
    private fun isGameCategory(pkg: String): Boolean {
        gameCategoryCache[pkg]?.let { return it }
        val isGame = runCatching {
            val info = packageManager.getApplicationInfo(pkg, 0)
            @Suppress("DEPRECATION")
            info.category == android.content.pm.ApplicationInfo.CATEGORY_GAME ||
                (info.flags and android.content.pm.ApplicationInfo.FLAG_IS_GAME) != 0
        }.getOrDefault(false)
        if (gameCategoryCache.size > 256) gameCategoryCache.clear() // bounded; refills on demand
        if (gameCategoryCache.put(pkg, isGame) == null && isGame && pkg in homePackages()) {
            com.kei.pulse.data.PulseLog.i("PulseWatcher", "home app is a game environment: $pkg")
        }
        return isGame
    }

    /**
     * Whether [pkg] can be launched from a launcher (phone or TV-style) — the principled neutral rule's
     * input. Cached per package: this sits on the per-tick foreground path, and a package's launcher entry
     * does not change while it is installed. A lookup that THROWS answers true (tunable, the old behavior)
     * so a PackageManager hiccup can never make every app look like a system surface.
     */
    private val launcherEntryCache = java.util.concurrent.ConcurrentHashMap<String, Pair<Boolean, Long>>()
    private fun hasLauncherEntry(pkg: String): Boolean {
        val now = android.os.SystemClock.elapsedRealtime()
        launcherEntryCache[pkg]?.let { (has, at) ->
            // A "has a launcher" answer is stable for the package's life. A "no launcher" answer is only
            // trusted for a minute: a package seen mid-install (or one that enables its launcher activity on
            // first run) must not be treated as a system surface — and left untuned — until PULSE restarts.
            if (has || now - at < LAUNCHER_NEGATIVE_TTL_MS) return has
        }
        val has = runCatching {
            packageManager.getLaunchIntentForPackage(pkg) != null ||
                packageManager.getLeanbackLaunchIntentForPackage(pkg) != null
        }.getOrDefault(true)
        if (launcherEntryCache.size > 256) launcherEntryCache.clear() // bounded; refills on demand
        val previous = launcherEntryCache.put(pkg, has to now)
        if (!has && previous == null) com.kei.pulse.data.PulseLog.i("PulseWatcher", "neutral (no launcher entry): $pkg")
        return has
    }

    /** The second panel's home activity classes (dual-panel devices) — see [ForegroundClassifier]. */
    private var cachedSecondaryHomeClasses: Set<String>? = null
    private fun secondaryHomeClasses(): Set<String> {
        cachedSecondaryHomeClasses?.let { return it }
        val resolved = runCatching {
            packageManager.queryIntentActivities(
                Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_SECONDARY_HOME), 0,
            ).mapNotNull { it.activityInfo?.name }.toSet()
        }.getOrNull().orEmpty()
        cachedSecondaryHomeClasses = resolved
        return resolved
    }

    /** Global AutoTDP tunes any foreground app except PULSE/home/Settings — and known BENCHMARKS (the pure,
     *  tested [AutoTdpEngagement] policy: tuning mid-benchmark tanks the score; the device is being measured). */
    private fun isGlobalAutoTdpTarget(pkg: String): Boolean =
        AutoTdpEngagement.shouldEngage(pkg, neutralForeground = isNeutralForeground(pkg))

    /** May AutoTDP switch idle cores off: the profile's or global setting, and on the AYANEO only once a PC game runs. */
    private fun setParking(pkg: String, config: PerAppConfig?, settings: AppSettings) {
        autoTune.aggressivePark = com.kei.pulse.model.GameIdentity.mayPark(
            setting = config?.aggressivePark ?: settings.autoTdpAggressivePark,
            onlyWithPcGame = DeviceProfiles.forSoc(container.repository.socModel()).parksOnlyWithPcGame,
            pkg = pkg,
            gameId = sessionGameId,
        )
    }

    /**
     * Set the live AutoTDP regulation knobs — target FPS / aggressive-park / efficiency-smoothness bias /
     * Odin-only watt cap — and enforce the frame cap, all from [config] (per-app override, else the global
     * default). Shared by [startAutoTdp] and the live Quick Access edit path so a per-app change to the
     * already-running game takes effect without an alt-tab.
     */
    private suspend fun applyAutoTdpRegulation(pkg: String, config: PerAppConfig?) {
        val settings = container.settingsStorage.settings.first()
        val soc = container.repository.socModel()
        // Snap to this device's valid options so a legacy 45/0, an Odin value carried onto an 8 Gen 2, or
        // a saved 90/120 on the Thor (dual-internal ⇒ AutoTDP is 60-only) can't slip through.
        val panelRates = refreshRateController.effectivePanelRates()
        val grid = PerAppConfig.fpsTargetsFor(soc, panelRates)
        // The bar offers exactly what the session will honor (never construct it here just for this).
        if (quickAccessLazy.isInitialized()) quickAccess.updateFpsOptions(grid)
        val target = PerAppConfig.snapFpsTarget(config?.fpsTarget ?: settings.autoTdpFpsTarget, grid)
        // One durable line per process: the whole derivation, auditable from a pulled log. "Which frame
        // targets does this device offer, and why?" is the first question any field report raises, and the
        // answer is otherwise invisible — the grid lives only in UI state, and PULSE cannot be screenshotted.
        if (!fpsGridLogged) {
            fpsGridLogged = true
            com.kei.pulse.data.PulseLog.i(
                "PulseFrameCap",
                "grid reachable=$panelRates mech=$capMechanism dual=${refreshRateController.isDualInternal} " +
                    "tile=${if (refreshRateController.isDualInternal) refreshRateController.readTileCeilingHz() else null} " +
                    "=> targets=$grid",
            )
        }
        autoTune.targetFps = target
        // Per-app parking / bias override the global default (per-app-first).
        setParking(pkg, config, settings)
        autoTune.bias = AutoTdpBias.resolve(config?.bias, settings.autoTdpBias)
        // Odin-only watt cap + prime-walled settle. The SD 8 Gen 2 (Thor/RP6) has a scaling prime + different
        // chassis, so it just chases the target there (the thermal ceiling stays as the universal backstop).
        autoTune.wattCapAndSettleEnabled = AutoTuneController.appliesOdinPowerTuning(soc)
        // Live mid-session bias/target edit (the QA-bar flow mutates the RUNNING session): close the current
        // outcome segment under its old key (emit if it was long enough to be a sample) and restart
        // accumulation under the new key — records must never mix two regulation keys (baseline purity).
        // No-op at session start (startAutoTdp arms the accumulator AFTER this) and when the key is unchanged.
        outcomeAcc?.let { acc ->
            if (autoTdpPackage != null && !acc.matches(autoTune.bias, autoTune.targetFps)) {
                swapKnees(acc)
                emitSessionOutcome(acc)
                outcomeAcc = com.kei.pulse.model.SessionOutcome.Accumulator(pkg, autoTune.bias, autoTune.targetFps)
                sessionBaseline = container.settingsStorage.loadEfficiencyBaseline(
                    com.kei.pulse.model.EfficiencyBaseline.key(pkg, autoTune.bias, autoTune.targetFps),
                )
            }
        }
        // Enforce the target through THE DIVISOR LAW ([FpsEnforcementPlan]): a per-app cap is vsync
        // division, so it paces only when it divides the panel rate. Where a cap applies, the panel is
        // pinned at its MAX mode (lowest scanout latency) and the cap does the pacing — uniform on every
        // device now that both firmware generations' cap syntax is known. Hardware with no cap mechanism
        // falls back to pinning a real panel mode, and an unreadable panel enforces nothing rather than
        // writing a rate we can't prove exists. The clock loop holds [target] in every case.
        val plan = FpsEnforcementPlan.resolve(DeviceProfiles.forSoc(soc), target, panelRates)
        plan.refreshHz?.let { hz ->
            // Only write on a CHANGE within this session. A bias-only edit falls through applyLiveEdit's
            // catch-all `running ->` arm and re-runs this whole function, which used to re-issue a
            // redundant root setRate — harmless on the RP6, but on the Thor it needlessly re-runs the
            // Screen-2-adjacent preferred-mode write. Session-scoped on purpose: [appliedRefreshHz] is
            // cleared when the session ends, so every session start writes for real (a cross-session
            // cache would silently skip a needed write after the vendor QS tile moved the panel).
            if (hz != appliedRefreshHz) {
                refreshRateController.setRate(hz)
                appliedRefreshHz = hz
            }
        }
        // Send the cap only when it CHANGES within this session (see FrameLimiter.needsSend) — re-sending the
        // same one on every live edit re-set the game-mode intervention and made games re-pace for seconds.
        val capFps = plan.capFps.takeUnless { devNoCap }
        val wantedCap = capFps ?: FrameLimiter.CLEARED
        if (!FrameLimiter.needsSend(appliedCapFps, wantedCap)) return
        if (capFps != null) {
            noteCapApplied(pkg) // remember it so a crash/rollback can't orphan a persistent cap
            val applied = FrameLimiter.setCap(capMechanism, pkg, capFps, capShellOverride)
            // A refused cap is not "sent" — the next edit retries it, as before.
            if (!FrameLimiter.isRejection(applied)) appliedCapFps = wantedCap
            if (AUTO_DEBUG) {
                com.kei.pulse.data.PulseLog.d(
                    "PulseAutoTdp",
                    "FRAME-CAP requested=$target applied=[${applied?.trim()}] mech=$capMechanism panel=${plan.refreshHz}",
                )
            }
        } else {
            clearCapFor(pkg)
            appliedCapFps = wantedCap
        }
    }

    /**
     * B5: knees saved by THIS process, merged exactly as the store merges them (review fix). The store write is async
     * (stopAutoTdp launches it), and a same-package rebind — every A/B AUTO block, a scope commit — starts the next
     * session right away; reading the store then returned the knee from BEFORE the session that just ended.
     */
    private val kneeCache = java.util.concurrent.ConcurrentHashMap<String, com.kei.pulse.model.KneeMemory>()

    private fun rememberKnee(key: String, memory: com.kei.pulse.model.KneeMemory) {
        kneeCache[key] = com.kei.pulse.model.KneeMemory.put(kneeCache, key, memory).getValue(key)
    }

    private suspend fun loadKnee(key: String): com.kei.pulse.model.KneeMemory? =
        kneeCache[key] ?: container.settingsStorage.loadKneeMemory(key)?.also { kneeCache[key] = it }

    /** B5: the knee-memory key for [pkg] under the session's CURRENT bias + target on this SoC. */
    private fun kneeKey(pkg: String): String = com.kei.pulse.model.KneeMemory.key(
        com.kei.pulse.model.GameIdentity.scoped(pkg, sessionGameId),
        autoTune.bias,
        autoTune.targetFps,
        container.repository.socModel(),
    ) + (devMaxWriteIds?.let { "|w" + it.sorted().joinToString(".") } ?: "") // a dev write set never shares the user's knee

    /** The game the container app is running now (one ~40 ms root read), or null. Only under KNEE_MEMORY (the Odin row). */
    private fun readGameId(): String? =
        if (com.kei.pulse.model.ControllerRail.KNEE_MEMORY !in autoTune.rails) {
            null
        } else {
            com.kei.pulse.model.GameIdentity.parse(
                com.kei.pulse.root.RootSupport.runRootCommand(com.kei.pulse.model.GameIdentity.COMMAND),
            )
        }

    /**
     * A different game started (or the player went back to the container's menus) inside the SAME app: restart the
     * AutoTDP session so the new game gets its own knee memory and a fresh warm start, instead of inheriting the
     * clocks the last game's controller had settled on. Stop + start inside the binding — the pre-game snapshot is
     * untouched (startAutoTdp only snapshots on a first bind), exactly as a Quick Access AutoTDP toggle does. A running
     * A/B ends: its blocks would compare two different games. Caller holds [transitionMutex].
     */
    private suspend fun checkGameChange() {
        val pkg = autoTdpPackage ?: return
        if (autoTdpSteps % GAME_CHECK_STEPS != 0 || autoTdpSteps == 0 || autoTdpSteps == gameCheckedStep) return
        gameCheckedStep = autoTdpSteps
        val now = readGameId()
        if (now == sessionGameId) return
        com.kei.pulse.data.PulseLog.d("PulseAutoTdp", "GAME change ${sessionGameId ?: "-"} -> ${now ?: "-"} (session restarted)")
        if (abRun != null) abAbortRequest = "game-change"
        stopAutoTdp()
        startAutoTdp(pkg, boundConfig, gameId = now)
    }

    /**
     * B5, a live bias/target edit mid-session: the floors learned so far belong to the OLD key — save them there, then
     * take the new key's (or none). Without this a 60 fps knee would hold clocks up at a 30 target, or vice versa.
     */
    private suspend fun swapKnees(old: com.kei.pulse.model.SessionOutcome.Accumulator) {
        if (com.kei.pulse.model.ControllerRail.KNEE_MEMORY !in autoTune.rails) return
        val soc = container.repository.socModel()
        autoTune.kneeState()?.let {
            val key = com.kei.pulse.model.KneeMemory.key(
                com.kei.pulse.model.GameIdentity.scoped(old.pkg, sessionGameId), old.bias, old.targetFps, soc,
            )
            val memory = com.kei.pulse.model.KneeMemory.of(it.floors, it.goodCaps, System.currentTimeMillis())
            rememberKnee(key, memory)
            container.settingsStorage.persistKneeMemory(key, memory)
        }
        val next = loadKnee(kneeKey(old.pkg))
        autoTune.reseedKnees(ensurePolicies(), next?.floorsById().orEmpty())
        com.kei.pulse.data.PulseLog.d("PulseAutoTdp", "KNEE swap key=${kneeKey(old.pkg)} floors=${next?.floorsById().orEmpty()}")
    }

    /**
     * This device's per-app fps-cap syntax, resolved once from the SoC. `by lazy` (not an initializer) so
     * it can't participate in the documented construction-order hazard.
     */
    private val capMechanism: CapMechanism by lazy {
        DeviceProfiles.forSoc(container.repository.socModel()).capMechanism
    }

    /** The panel rate PULSE applied in the CURRENT AutoTDP session; null between sessions. */
    private var appliedRefreshHz: Int? = null

    /** The fps cap sent in the CURRENT AutoTDP session (FrameLimiter.CLEARED = cleared); null between sessions. */
    private var appliedCapFps: Int? = null

    /** One-shot guard for the fps-grid audit line (per process — the grid can't change without a restart). */
    private var fpsGridLogged = false

    /** Record the cap in [CapLedger] BEFORE writing it, so a crash mid-apply still leaves a recovery trace. */
    private fun noteCapApplied(pkg: String) = CapLedger.note(this, pkg)

    /** Clear [pkg]'s cap and forget it — but only forget it if the firmware actually accepted the clear. */
    private fun clearCapFor(pkg: String) {
        if (FrameLimiter.clear(capMechanism, pkg, capShellOverride)) CapLedger.forget(this, pkg)
    }

    /**
     * Clear any frame cap PULSE left behind — the CROSS-VERSION guard (see [CapLedger]). Runs once at
     * service start, when nothing is bound yet, so every recorded package is by definition stranded. If the
     * restart happened mid-game the watcher re-binds within a poll tick and re-applies the cap, so the
     * worst case is one tick uncapped; the case it prevents is a cap that outlives the build that wrote it.
     */
    private fun sweepOrphanedCaps() {
        val orphans = CapLedger.orphans(CapLedger.recorded(this), boundPackage)
        if (orphans.isEmpty()) return
        com.kei.pulse.data.PulseLog.w(
            "PulseFrameCap",
            "orphan sweep — clearing ${orphans.size} stranded cap(s): ${orphans.joinToString(",")}",
        )
        orphans.forEach { clearCapFor(it) }
    }

    /**
     * Begin an AutoTDP session for [pkg]: snapshot the pre-game state (caps + fan + governor) when
     * entering from unbound, reopen the clocks to full as the loop's starting point, and lock the
     * managed controls — **Smart fan** + the **Balanced governor** (which scales freq to load under
     * AutoTDP's caps, the SoC-appropriate scaler being auto-picked). The app's per-app refresh rate
     * is kept (the only control left adjustable). [config] is null for global-default games. Caller
     * must hold [transitionMutex] and have released any prior session first.
     */
    private suspend fun startAutoTdp(pkg: String, config: PerAppConfig?, gameId: String? = null) {
        val policies = ensurePolicies()
        val settings = container.settingsStorage.settings.first()
        if (boundPackage == null && !keepUnrestoredSnapshot()) {
            val priorGovernor = policies.firstOrNull { !it.isGpu }?.let { governorController.readGovernor(it) }
            val priorPeak = refreshRateController.readPeak()
            container.perAppConfigStorage.persistRestoreState(
                PerAppRestoreState(
                    values = snapshotClockValues(settings, pkg),
                    appliedDisplayProfileId = ProfileStateResolver.MANUAL_PROFILE_ID,
                    activeTierLabel = settings.activeTierLabel,
                    fanMode = fanController.readMode(),
                    // AutoTDP always forces max refresh, so always capture the prior rate to restore — or
                    // that there was none, so the exit deletes PULSE's write instead of leaving it (C4).
                    refreshRateHz = priorPeak,
                    refreshWasUnset = priorPeak == null && refreshRateController.peakSettingUnset(),
                    governor = priorGovernor,
                ),
            )
        }
        autoTune.release(policies) // reset state + reopen clocks to full — AutoTDP's starting point
        // The plan's controller rails this device runs (DeviceProfile.controllerRails), or — dev A/B only — the
        // private override file, so one install can A/B each rail on its own. Set before the warm start (it pins).
        autoTune.rails = abRailsOverride()
            ?: (DeviceProfiles.forSoc(container.repository.socModel()).controllerRails + DeviceProfiles.modelRails(android.os.Build.MODEL))
        // The user's own limit on the prime cores (a tier, Custom): PULSE's goes over it and must come back to it, not above. The
        // last one PULSE applied counts where the file shows less: that is heat, or what an earlier PULSE left behind.
        primeUserKhz = primeOf(policies)?.let { container.repository.readAppliedValues().values[it.id] } ?: Int.MAX_VALUE
        freePrime(policies, last = true) // an earlier PULSE, killed in this game, may have left its limit
        primeLimiter = primeOf(policies)?.takeIf { com.kei.pulse.model.ControllerRail.PRIME_LIMIT in autoTune.rails }?.let {
            com.kei.pulse.model.PrimeLimiter(
                it.supportedFrequencies,
                com.kei.pulse.model.PrimeLimiter.START_PERCENT,
                com.kei.pulse.model.PrimeLimiter.FLOOR_PERCENT,
            )
        }
        // after release(): it wrote the PREVIOUS session's set (an override's cluster gets its max back first)
        devMaxWriteIds = abMaxWriteOverride()
        devNoCap = abNoCapOverride()
        autoTune.unwrittenCpuIds = autoTdpMaxWrites(policies)?.let { writes ->
            policies.filterNot { it.isGpu }.map { it.id }.toSet() - writes
        } ?: emptySet()
        autoTune.powerModel = container.settingsStorage.loadPowerModel(container.repository.socModel() ?: "")
        // Regulate to this app's FPS target / bias / parking + enforce the frame cap (shared with the live QA
        // edit path so a per-app change to the running game takes effect immediately). BEFORE the warm start (B5):
        // the knee is keyed by bias + target, and the B3 pin needs the target to apply from the first step.
        applyAutoTdpRegulation(pkg, config)
        // DEV-ONLY: an A/B run's `bias=` override for its AUTO blocks (the run's end restarts on the user's own bias)
        abRun?.takeIf { it.pkg == pkg }?.config?.bias?.let { b ->
            autoTune.bias = b
            abLog("bias override $b")
        }
        // DEV-ONLY: `files/pulse_ab/bias` sets this session's bias (never the saved profile); abTick() restarts the
        // session when the file changes, so a host script can rotate the biases live
        devBiasFileSeen = abBiasFileText()
        com.kei.pulse.model.AbRun.parseBiasFile(devBiasFileSeen)?.let { b ->
            autoTune.bias = b
            abLog("bias override $b (files/pulse_ab/bias)")
        }
        // Warm-start from this app's last converged caps so the loop fine-tunes instead of
        // re-discovering from full clocks every launch (gets quicker the more it's played). With KNEE_MEMORY (B5) the
        // remembered knee seeds the floors and its last smooth caps are the start point (never a thermal end state).
        sessionGameId = gameId ?: readGameId()
        setParking(pkg, config, settings) // again: the regulation above went by the last session's game
        val legacyCaps = container.settingsStorage.loadAutoTdpCaps(pkg)
        // DEV-ONLY: `files/pulse_ab/forget` drops this game's remembered knees (every bias/target) before the load —
        // for a test whose earlier, buggier build saved a bad memory. Unreachable for a user.
        val forget = java.io.File(abDir, "forget")
        if (forget.exists()) {
            forget.delete()
            val prefix = com.kei.pulse.model.GameIdentity.scoped(pkg, sessionGameId) + "|"
            kneeCache.keys.removeAll { it.startsWith(prefix) }
            val n = container.settingsStorage.forgetKneeMemory(prefix)
            com.kei.pulse.data.PulseLog.d("PulseAutoTdp", "KNEE forget prefix=$prefix dropped=$n")
        }
        val knee = if (com.kei.pulse.model.ControllerRail.KNEE_MEMORY in autoTune.rails) {
            loadKnee(kneeKey(pkg))
        } else {
            null
        }
        // With a remembered knee, start from its good caps only — never the legacy END caps, which may be a thermal or
        // stutter-recovery state (review fix). No knee yet (the first session under the rail): the legacy caps, as 1.20
        // — except for a game inside a container app: its package-keyed caps were left by whichever game ran last.
        val good = knee?.goodCapsById().orEmpty()
        val start = when {
            // one bias margin above the remembered point, so the session's lateness reference is taken at a safe one
            good.isNotEmpty() -> good.mapValues { (id, pct) ->
                val p = policies.firstOrNull { it.id == id }
                if (p == null) pct else (pct + autoTune.warmStartMargin(p)).coerceAtMost(100)
            }
            // a game inside a container app with nothing smooth remembered yet (no memory, or one saved empty): not the
            // last game's caps, and not "open" either — uncapped, the Odin's main cluster ran Queen's Domain at 14-16 W /
            // 93 C within 30 s (Field 2). Start where the user's own Custom tier ran it smoothly; the harvest goes from there.
            sessionGameId != null -> (autoTdpMaxWrites(policies) ?: AutoTuneController.autoTdpMaxWriteIds(policies))
                .associateWith { COLD_START_MAIN_PCT }
            knee != null -> emptyMap() // a remembered knee without good caps: never the legacy END caps (review fix)
            else -> legacyCaps.orEmpty()
        }
        autoTune.warmStart(policies, start, floors = knee?.floorsById().orEmpty())
        if (knee != null) {
            com.kei.pulse.data.PulseLog.d(
                "PulseAutoTdp",
                "KNEE seed key=${kneeKey(pkg)} floors=${knee.floorsById()} good=${knee.goodCapsById()}",
            )
        }
        if (sessionGameId != null) com.kei.pulse.data.PulseLog.d("PulseAutoTdp", "GAME id=$sessionGameId pkg=$pkg")
        autoTdpPackage = pkg
        autoTdpTick = 0
        autoTdpSteps = 0
        lateWindow.reset()
        // Arm the session-outcome accumulator under the RESOLVED regulation key (bias/target after per-app
        // override + snapping) — every emitted record is a pure sample of exactly one (pkg, bias, target) —
        // and preload the key's baseline so the session-end compare is synchronous.
        outcomeAcc = com.kei.pulse.model.SessionOutcome.Accumulator(pkg, autoTune.bias, autoTune.targetFps)
        outcomeAccIsAb = abRun != null
        abOutcomeBlock = abRun?.block ?: -1
        sessionBaseline = container.settingsStorage.loadEfficiencyBaseline(
            com.kei.pulse.model.EfficiencyBaseline.key(pkg, autoTune.bias, autoTune.targetFps),
        )
        // Fan: force vendor Smart UNLESS the user runs the Custom fan — then reassertManagedFan keeps driving
        // their (quieter) closed-loop Custom fan during AutoTDP instead.
        if (autoTdpForcesSmartFan(settings)) fanController.setMode(FanController.SMART)
        val chosenGovernor = GovernorController.OPTIONS.firstOrNull { it.label == "Balanced" }
            ?.let { governorController.setGovernor(policies, it) }
        // A vendor mode button that switches governors (AYANEO) gets it put back every poll ([holdSessionGovernor]).
        sessionGovernor = chosenGovernor.takeIf { holdsSessionGovernor }
        governorHolds = 0
        overlayProfileLabel = "AutoTDP"
        // Only announce explicit per-app AutoTDP bindings — the global default would spam on every
        // app switch.
        if (config != null && abRun == null && container.perAppConfigStorage.switchNotices.first()) {
            val appName = config.appLabel.takeIf { it.isNotBlank() } ?: installedAppName(pkg)
            announce(com.kei.pulse.model.SwitchBanner.autoTdpEntry(appName, autoTune.bias, autoTune.targetFps))
            updateNotification("$appName: AutoTDP")
        }
    }

    /** End the AutoTDP session, reopening the clocks. The fan/governor/caps are reverted by restoreSnapshot. */
    private fun stopAutoTdp() {
        val pkg = autoTdpPackage ?: return
        clearCapFor(pkg) // drop the per-app fps cap (persistent system state — see [CapLedger])
        appliedRefreshHz = null // next session re-writes the panel rate for real
        appliedCapFps = null // ...and re-sends its cap for real
        // Emit the session's outcome record FIRST (accumulator state is independent of the controller, but
        // this is the one funnel every LIVE AutoTDP exit passes through — onDestroy/process death emit
        // nothing by design; PRIOR-EXIT explains those).
        outcomeAcc?.let { emitSessionOutcome(it) }
        outcomeAcc = null
        sessionBaseline = null
        val converged = autoTune.caps // snapshot before release() resets the caps
        val kneeToSave = if (com.kei.pulse.model.ControllerRail.KNEE_MEMORY in autoTune.rails) {
            autoTune.kneeState()?.let { kneeKey(pkg) to com.kei.pulse.model.KneeMemory.of(it.floors, it.goodCaps, System.currentTimeMillis()) }
        } else {
            null
        }
        kneeToSave?.let { (key, memory) -> rememberKnee(key, memory) } // in memory NOW: a rebind may start next
        if (overlayPolicies.isNotEmpty()) autoTune.release(overlayPolicies)
        primeLimiter = null
        freePrime(overlayPolicies, last = true) // after release(): it has switched parked cores on again
        val learned = autoTune.powerModel
        serviceScope.launch {
            container.settingsStorage.persistPowerModel(learned) // keep what it learned
            kneeToSave?.let { (key, memory) -> container.settingsStorage.persistKneeMemory(key, memory) }
            // Remember this app's operating point for a faster warm-start next time (skip no-op all-100).
            if (converged.values.any { it < 100 }) {
                container.settingsStorage.persistAutoTdpCaps(pkg, converged)
            }
        }
        autoTdpPackage = null
        sessionGovernor = null // the game-exit restore puts back the pre-game governor
        autoTdpTick = 0
        autoTdpSteps = 0
        lateWindow.reset()
        // Re-arm the one-shot replay session header (AUTOTDP-SESSION) so the next session re-emits it.
        autoTdpLogTick = 0
        // Clear the cap-stomp caches so the next session can't inherit this one's stale readback (the
        // cap-not-biting diagnostics rule is gated on autoActive, but this keeps capRead honest too).
        capStompLive = false
        capStompEvidenceLive = ""
        capStompReadbackConfirm = 0
        capReadCache = "-"
        // Also clear the AutoTDP action/draw caches so a PulseSnap emitted while an overlay lingers after the
        // session ends doesn't carry the prior session's last act/draw.
        lastAutoAction = "-"
        lastDrawW = -1f
    }

    // ── The AYANEO's prime limit ([com.kei.pulse.model.PrimeLimiter]), beside the controller ──
    private var primeLimiter: com.kei.pulse.model.PrimeLimiter? = null

    /** PULSE's limit in the prime cluster's clock file. Saved, so that a PULSE that was killed in a game finds it again. */
    private val primeFile by lazy {
        val prefs = getSharedPreferences(PRIME_PREFS, MODE_PRIVATE)
        com.kei.pulse.model.PrimeLimitFile(
            remembered = prefs.getStringSet(PRIME_KEY, null).orEmpty().mapNotNull { it.toIntOrNull() }.toSet(),
            remember = { clocks -> prefs.edit().putStringSet(PRIME_KEY, clocks.map { "$it" }.toSet()).commit() },
            run = { script -> com.kei.pulse.root.RootSupport.runScriptFileResult(rootScriptsDir, PRIME_SCRIPT, script).getOrNull() },
        )
    }

    /** What the user's own limit and AYANEO's current mode allow the prime cores: PULSE never sets more. */
    private var primeOpenKhz = Int.MAX_VALUE
    private var primeUserKhz = Int.MAX_VALUE
    private var primeQuietCaps = emptyMap<Int, Int>()
    private var primeQuietSteps = 0

    private fun primeOf(policies: List<CpuPolicyInfo>) = policies.filterNot { it.isGpu }.takeIf { it.size > 1 }?.maxByOrNull { it.selectableMaxFreq }

    /** One step of the prime limit, after the controller's own. The line that holds it goes into the step's script; null = none. */
    private fun limitPrime(policies: List<CpuPolicyInfo>, telemetry: TelemetrySnapshot, fps: FpsReader.FpsSample?, late: Int?, primeBusy: Int?): String? {
        val limiter = primeLimiter ?: return null
        val prime = primeOf(policies) ?: return null
        if (sweepRun != null) { // the dev sweep holds every clock itself
            freePrime(policies)
            return null
        }
        primeQuietSteps = if (autoTune.caps == primeQuietCaps) primeQuietSteps + 1 else 0
        primeQuietCaps = autoTune.caps
        val before = limiter.limitKhz
        limiter.step(
            com.kei.pulse.model.PrimeLimiter.Input(
                fps = fps?.fps,
                fpsIsHeld = fps?.isHeld == true,
                targetFps = autoTune.targetFps,
                late = late,
                primeBusy = primeBusy,
                primeClockKhz = telemetry.cpuClocksMhz[prime.id]?.let { it * 1000 },
                gpuBusy = telemetry.gpuBusyPercent,
                hot = thermalStatus >= android.os.PowerManager.THERMAL_STATUS_CRITICAL || autoTune.isThermalProtecting,
                quiet = primeQuietSteps >= PRIME_QUIET_STEPS,
                parked = autoTune.isPrimeParked,
            ),
        )
        val limit = limiter.limitKhz
        if (limit != before) {
            fun mhz(khz: Int?) = khz?.let { "${it / 1000}" } ?: "none"
            com.kei.pulse.data.PulseLog.i(
                "PulsePrime",
                "limit ${mhz(before)} -> ${mhz(limit)} why=${limiter.why} fps=${fps?.fps?.toInt() ?: "-"} late=${late ?: -1} busy=${primeBusy ?: -1}",
            )
        }
        if (limit == null) {
            freePrime(policies)
            return null
        }
        // The mode button works in a game too, so what the mode allows is read again every half minute.
        if (limit != before || autoTdpSteps % PRIME_MODE_STEPS == 0) primeOpenKhz = readPrimeOpen(policies, prime)
        return primeFile.hold(prime.scalingMaxPath, minOf(limit, primeOpenKhz))
    }

    private fun readPrimeOpen(policies: List<CpuPolicyInfo>, prime: CpuPolicyInfo): Int {
        val mode = com.kei.pulse.model.AyaneoModes.parse(com.kei.pulse.root.RootSupport.runRootCommand(com.kei.pulse.model.AyaneoModes.READ_COMMAND))
        return mode?.let { com.kei.pulse.model.AyaneoModes.cpuCaps(it, policies) }?.get(prime.id).let { minOf(it ?: prime.selectableMaxFreq, primeUserKhz) }
    }

    /** Takes the prime limit off the device: to what the user and AYANEO's current mode allow, never more. Nothing was set = nothing to do. */
    private fun freePrime(policies: List<CpuPolicyInfo>, last: Boolean = false) {
        if (primeFile.mine.isEmpty()) return
        val prime = primeOf(policies) ?: return
        primeFile.free(prime.scalingMaxPath, readPrimeOpen(policies, prime), last)
    }

    /**
     * Advance the AutoTDP loop ~every other poll (≈2s). Passes the live battery draw so the controller
     * can learn the SoC's CPU/GPU power split; the learned model is persisted periodically.
     */
    private fun stepAutoTdp(policies: List<CpuPolicyInfo>, telemetry: TelemetrySnapshot, fps: FpsReader.FpsSample?) {
        // Every poll's late frames count, including the polls the controller skips (B1): TimeStats is cleared on
        // every read, so a skipped poll's frames would otherwise never be seen.
        val nowMs = System.currentTimeMillis()
        lateWindow.offer(fps, nowMs)
        if (autoTdpTick++ % 2 != 0) return
        autoTdpSteps++
        val lateFrames = lateWindow.drain(nowMs)
        val drawW = telemetry.batteryDrawW?.takeIf { telemetry.isDischarging }
        // Peak load among the PRIME cluster's own cores (highest-max-freq CPU policy) — the park guard, so a
        // busy perf core running the game thread can't block parking an idle prime.
        val primePeak = policies.filterNot { it.isGpu }.maxByOrNull { it.selectableMaxFreq }
            ?.cpuIds?.mapNotNull { telemetry.cpuCoreLoadsPercent.getOrNull(it) }?.maxOrNull()
        autoTune.androidThermalStatus = thermalStatus // ANDROID_THERMAL: Android's own verdict (read under the rail only)
        if (com.kei.pulse.model.ControllerRail.THERMAL_BUDGET in autoTune.rails && nowMs - headroomReadAtMs >= HEADROOM_PERIOD_MS) {
            headroomReadAtMs = nowMs
            thermalHeadroom = runCatching {
                getSystemService<android.os.PowerManager>()?.getThermalHeadroom(HEADROOM_FORECAST_SEC)
            }.getOrNull()?.takeUnless { it.isNaN() }
        }
        autoTune.thermalHeadroom = thermalHeadroom
        val decision = autoTune.step(
            policies = policies,
            fps = fps?.fps,
            jankFrames = fps?.jankFrames,
            drawW = drawW,
            cpuTempC = telemetry.cpuTempC,
            gpuTempC = telemetry.gpuTempC,
            // Bottleneck (Bug 6): AGGREGATE cpu load — a single pegged render thread must NOT shield the
            // whole CPU from trimming (that froze it at 3.28 GHz). For the GPU, feed the **raw kgsl busy%**
            // (`gpuBusyPercent`) = saturation at the *current* clock — the correct control signal: a GPU
            // pegged at a PULSE-capped 525 MHz reads ~99 % and is rightly flagged as the limiter so it gets
            // raised. (Clock-weighting it read ~46 %, which HID a maxed-but-capped GPU and let the loop harvest
            // it to a 525 MHz floor while the CPU climbed — the CPU-over-GPU bias seen in the field. The
            // weighted `gpuLoadPercent` stays the overlay/display metric only.) Prime peak is the park guard.
            cpuBusyPercent = telemetry.cpuLoadPercent,
            gpuBusyPercent = telemetry.gpuBusyPercent,
            cpuPeakPercent = primePeak,
            // Busiest single core across ALL clusters — lets the bottleneck detector see a hot game/emulator
            // thread that the 8-core aggregate hides, so it feeds the CPU instead of over-raising the GPU.
            cpuCorePeakPercent = telemetry.cpuCoreLoadsPercent.maxOrNull(),
            // Worst present-to-present interval (the frametime tail) — the margin gate pre-empts a scene-
            // transition stutter while the average rate still reads on-target.
            worstFrameMs = fps?.worstFrameTimeMs,
            fpsIsHeld = fps?.isHeld == true, // a held (stale) reading never keeps or earns a park
            lateFrames = lateFrames,
            // each CPU cluster's own busiest core — the late rail's headroom line judges a domain by its own load
            clusterPeaks = policies.filterNot { it.isGpu }.mapNotNull { p ->
                p.cpuIds.mapNotNull { telemetry.cpuCoreLoadsPercent.getOrNull(it) }.maxOrNull()?.let { p.id to it }
            }.toMap(),
            // each domain's actual clock vs its cap: a busy % is saturation only AT the cap (the GPU governor idles low)
            clockFrac = clockFractions(policies, telemetry),
        )
        // Cache the freshest AutoTDP action/draw for the diagnostics snapshot + the oscillation rule —
        // UNCONDITIONALLY, not inside the AUTO_DEBUG-gated logger, so those rules can't be silently blinded by
        // flipping the log flag off. (cap-not-biting's readback still lives in logAutoTdp; see AUTO_DEBUG.)
        lastAutoAction = decision.action.toString()
        lastDrawW = drawW ?: -1f
        // Session-outcome accumulation (the black box's memory half): one cheap in-memory fold per controller
        // tick; the record emits at session end in stopAutoTdp (see [com.kei.pulse.model.SessionOutcome]).
        outcomeAcc?.tick(
            fps = fps?.fps,
            jank = fps?.jankFrames,
            drawW = drawW,
            cpuTempC = telemetry.cpuTempC,
            gpuTempC = telemetry.gpuTempC,
            action = lastAutoAction,
            caps = autoTune.caps,
            parked = autoTune.isPrimeParked,
            settleLatched = autoTune.isPrimeWalled,
            contentCapped = autoTune.stalledDomainCount > 0,
            late = lateFrames,
        )
        val primeHold = limitPrime(policies, telemetry, fps, lateFrames, primePeak)
        if (AUTO_DEBUG) logAutoTdp(policies, telemetry, fps, drawW, decision, primePeak, lateFrames)
        // Counter the vendor game-boost perflock that re-pins the prime: re-assert its cap EVERY tick (we
        // otherwise only write on TRIM/RAISE, so perfd wins every HOLD stretch). If racing it still loses,
        // the log's mn/mx[prime] stays 3283/4320 and parking is the answer.
        // AutoTDP writes a CPU max only to the first cluster (AutoTuneController.autoTdpMaxWriteIds) — on the
        // prime this re-assert therefore lowers + locks its scaling_min only, exactly what landed through 1.19.6.
        val maxWrites = autoTdpMaxWrites(policies)
        // ONE script per step (master plan 1.3) carrying, in order, exactly what three separate inline writes sent:
        // (1) the prime's min lower + lock, skipped while PARKED or uncapped; (2) the perf/non-prime CPU caps EVERY
        // tick — including while the prime is parked, or the vendor stomps perf's scaling_max back to full and the
        // CPU runs free (the 72-76°C heat → loud fan); only the non-prime maps, never their scaling_min, so it can't
        // wake the HAL into stomping the perf cap; (3) the GPU ceiling — the SAME daemon reverts max_pwrlevel to 0
        // (proven during media by gcap=1100[0/13] while we cap to 40%); verify via gcap=<ceil>[<max>/..].
        // The file is rewritten only when the caps change; the statements are pinned by ReassertStatementsTest.
        val reassert = AutoTuneController.reassertStatements(policies, autoTune.caps, maxWrites, autoTune.isPrimeParked) + listOfNotNull(primeHold)
        if (reassert.isNotEmpty()) {
            com.kei.pulse.root.RootSupport.runScriptFileResult(rootScriptsDir, REASSERT_SCRIPT, reassert.joinToString("\n", postfix = "\n"))
        }
        // Persist the learned power model every 40 EXECUTED steps (~80 s). The old `autoTdpTick % 40` check ran after
        // the every-other-poll gate, where autoTdpTick is always odd, so it never fired (saved only at session end).
        if (autoTdpSteps % 40 == 0) {
            val learned = autoTune.powerModel
            serviceScope.launch { container.settingsStorage.persistPowerModel(learned) }
        }
    }

    /**
     * Build a whole-device [com.kei.pulse.model.DiagnosticsSnapshot] and write it as a `PulseSnap` line when
     * the emit policy says it's material — the cross-subsystem record the debug loop needs so it can SEE fan
     * / refresh / rgb / combo, not just AutoTDP. Gated on Detailed Logging: when OFF nothing is built or
     * written (a single boolean tax). Screen-off ticks never reach here (the SleepGate skips the poll body).
     * Populated entirely from state already read this tick — no new root reads. (M1: fanMode / refresh /
     * cap-readback carry sentinels until the M3 live rules add their targeted readbacks.)
     */
    private fun maybeEmitDiagnosticsSnapshot(
        settings: com.kei.pulse.model.AppSettings,
        telemetry: TelemetrySnapshot,
        fps: FpsReader.FpsSample?,
        autoActive: Boolean,
        policies: List<CpuPolicyInfo>,
        osdTarget: String?,
        screenOn: Boolean,
    ) {
        if (!settings.detailedLoggingEnabled) return
        // One-shot device/identity/lever header — the FIRST line of the log, so a pulled file self-describes
        // its device/firmware/version and whether PULSE could even tune (see [SessionHeader]).
        // Normally already done when the writer started (see [emitLogOneShots]); this is the backstop.
        emitLogOneShots(settings)
        // 2s cadence gate (see [diagPollParity]): run the snapshot + engine every OTHER poll so the tuned
        // sustain/window/periodic constants mean what their KDocs say. Tick 0 proceeds (first snapshot lands).
        if (diagPollParity++ % 2 != 0L) return
        val snap = com.kei.pulse.model.DiagnosticsSnapshot(
            pkg = osdTarget ?: "-",
            neutral = isNeutralForeground(osdTarget),
            // activeTierLabel can contain spaces ("AAA / Max", "Power Saving"); the snapshot serializes to a
            // space-delimited key=value line, so collapse spaces to keep `mode` one clean token (invariant).
            mode = if (autoActive) "AutoTDP" else settings.activeTierLabel.ifBlank { "-" }.replace(' ', '_'),
            autoOn = autoActive,
            tgt = if (autoActive) autoTune.targetFps else 0,
            fps = fps?.fps ?: -1f,
            jank = fps?.jankFrames ?: -1,
            act = lastAutoAction,
            bn = if (autoActive) autoTune.bottleneckLabel else "-",
            parked = autoTune.isPrimeParked,
            walled = autoTune.isPrimeWalled,
            stalled = if (autoActive) autoTune.stalledDomainCount else -1,
            caps = if (autoActive) policies.joinToString(",") { "${it.id}:${autoTune.caps[it.id] ?: 100}" } else "-",
            capRead = if (autoActive) capReadCache else "-",
            cT = telemetry.cpuTempC ?: -1,
            gT = telemetry.gpuTempC ?: -1,
            drawW = lastDrawW,
            cpuB = telemetry.cpuLoadPercent ?: -1,
            cpuPk = telemetry.cpuCoreLoadsPercent.maxOrNull() ?: -1,
            gpuB = telemetry.gpuBusyPercent ?: -1,
            gpuMhz = telemetry.gpuMhz ?: -1,
            gcap = telemetry.gpuCeilingMhz ?: -1,
            fanMode = settings.managedFanMode ?: boundConfig?.fanMode ?: -1,
            fanManaged = settings.managedFanMode != null || boundConfig?.fanMode != null,
            fanCustom = customFanRunning,
            fanDuty = if (customFanRunning) fanCurveController.appliedPercent else -1,
            rrReq = -1,
            // rrApplied: the LIVE main-panel rate. Free on dual-internal (Display API, no shell); left -1 on
            // single-panel to avoid a per-tick `settings get` root read (its refresh path is lower-risk anyway).
            rrApplied = if (refreshRateController.isDualInternal) refreshRateController.readPeak() ?: -1 else -1,
            dualPanel = com.kei.pulse.model.DeviceProfiles.hasDualInternalDisplays(android.os.Build.MODEL),
            combo = comboJob?.isActive == true,
            rgb = settings.rgbMode.name,
            screenOn = screenOn,
            storeOk = !com.kei.pulse.data.PulseStoreHealth.corrupted,
        )
        if (diagnosticsEmitPolicy.shouldEmit(snap)) {
            com.kei.pulse.data.PulseLog.d("PulseSnap", snap.serialize())
        }
        // Run the anomaly engine EVERY tick (built once with a device-static context) — its debouncers and
        // sliding windows need every tick to count correctly, and anomalies are edge-only (one ANOMALY +
        // one RESOLVED per episode) so they're already sparse; no emit-policy gate. dualPanel/customFanCapable
        // are truly static. KNOWN MINOR LIMITATION: comboEnabled is frozen at first tick, so turning Quick
        // Access ON mid-session won't arm the combo-wedge rule until the next process start (combo is
        // default-OFF, so this is niche; the live comboWedge signal below still never fires while it's off).
        val diag = selfDiagnostics ?: com.kei.pulse.model.SelfDiagnostics(
            com.kei.pulse.model.DiagDeviceContext(
                dualPanel = snap.dualPanel,
                comboEnabled = settings.quickAccessEnabled,
                customFanCapable = com.kei.pulse.data.FanController.customFanAvailable(),
            ),
        ).also { selfDiagnostics = it }
        // M3 live signals — the intent-vs-hardware comparisons the pure engine can't derive, computed here
        // where the policy/fan/combo context lives. Cheap: cap-stomp reuses logAutoTdp's readback, readPeak()
        // is free on dual-internal, the actual fan mode is read at most every ~10 ticks (and only when idle).
        val rootFails = com.kei.pulse.data.PulseRootHealth.consecutiveFailures
        val fanStrand = if (!customFanRunning) {
            // Read every ~10 ticks while healthy — but RE-READ every tick while the cached value looks like a
            // strand, so a stale sample can't keep the alarm up. (2026-11-14: a read in the 0.6 s between an
            // install-restart's restore and the hand-back to Smart cached `6`, and the rule fired for ~18 s
            // while the fan was already on Smart.)
            if (diagTick % 10 == 0L || lastReadFanMode == com.kei.pulse.data.FanController.CUSTOM) {
                lastReadFanMode = fanController.readMode() ?: -1
            }
            lastReadFanMode == com.kei.pulse.data.FanController.CUSTOM
        } else {
            lastReadFanMode = -1 // custom loop is driving the duty — no strand possible
            false
        }
        val live = com.kei.pulse.model.DiagLive(
            capStomp = autoActive && capStompLive,
            capStompEvidence = capStompEvidenceLive,
            fanStrand = fanStrand,
            fanStrandEvidence = "mode=$lastReadFanMode,custom=$customFanRunning",
            rootFail = rootFails >= com.kei.pulse.data.PulseRootHealth.FAILURE_THRESHOLD,
            rootFailCount = rootFails,
            // Only a WEDGE if the producer SHOULD be armed but its job is dead — mirror ensureComboWatcher's
            // arm condition (enabled + a combo string set + overlay permission). Without this, the supported
            // edge-handle-only user (no hotkey) and the permission-denied case would false-fire every tick.
            comboWedge = settings.quickAccessEnabled &&
                !settings.quickAccessCombo.isNullOrBlank() &&
                QuickAccessOverlay.hasPermission(this) &&
                !snap.neutral && screenOn && comboJob?.isActive != true,
            restoreMiss = restoreMissLive,
            restoreMissEvidence = restoreMissEvidenceLive,
            efficiencyReg = efficiencyRegLive,
            efficiencyRegEvidence = efficiencyRegEvidenceLive,
        )
        for (e in diag.tick(snap, live, diagTick++)) {
            com.kei.pulse.data.PulseLog.w("PulseDiag", e.line())
            // Mirror the edge to Settings so the finding reaches the user, not just the log file.
            com.kei.pulse.data.LatestAnomalyStore.record(this, e)
        }
    }

    /**
     * Emit the one-shot [com.kei.pulse.model.SessionHeader] — the device/firmware/version/lever record at the
     * top of the durable log so a pulled file self-describes what produced it. Values are cheap and gathered
     * once at session start: version from [PackageManager], SoC from [com.kei.pulse.data.SocDetector], and a
     * single `echo` PServer probe (the truthful "could PULSE tune at all?" signal). Never throws.
     */
    /**
     * The log's one-shot preamble: the device/identity header + the boot breadcrumb (once per session file)
     * and the prior-process exit verdict (once per process). Safe to call from the poll loop and from the
     * logging-feed collector — each one-shot is an atomic test-and-set.
     */
    private fun emitLogOneShots(settings: com.kei.pulse.model.AppSettings) {
        if (!settings.detailedLoggingEnabled) return
        if (sessionHeaderEmitted.compareAndSet(false, true)) {
            emitSessionHeader(settings)
            emitBootBreadcrumb()
        }
        // Why did the PRIOR process die? Answers the "PULSE disappeared" reports at ~zero cost — the OS
        // recorded it.
        if (exitForensicsReported.compareAndSet(false, true)) reportPriorExit()
    }

    private fun emitSessionHeader(settings: com.kei.pulse.model.AppSettings) {
        try {
            val pkgInfo = runCatching { packageManager.getPackageInfo(packageName, 0) }.getOrNull()
            val header = com.kei.pulse.model.SessionHeader(
                versionName = pkgInfo?.versionName ?: "-",
                versionCode = pkgInfo?.longVersionCode?.toInt() ?: -1,
                model = android.os.Build.MODEL ?: "-",
                soc = com.kei.pulse.data.SocDetector.displayName(com.kei.pulse.data.SocDetector().detectSocModel()) ?: "-",
                sdk = android.os.Build.VERSION.SDK_INT,
                // A single round-trip that actually exercises PServer — the honest "root channel answered" signal.
                pserver = com.kei.pulse.root.RootSupport.runRootCommand("echo psok")?.trim() == "psok",
                dualPanel = com.kei.pulse.model.DeviceProfiles.hasDualInternalDisplays(android.os.Build.MODEL),
                customFan = com.kei.pulse.data.FanController.customFanAvailable(),
                comboEnabled = settings.quickAccessEnabled,
            )
            com.kei.pulse.data.PulseLog.i(com.kei.pulse.model.SessionHeader.TAG, header.serialize())
        } catch (t: Throwable) {
            com.kei.pulse.data.PulseLog.e("PulseWatcher", "session header emit failed", t)
        }
    }

    /**
     * Emit + clear the one-shot boot/replace breadcrumb [BootCompletedReceiver] left in SharedPreferences — the
     * only durable trace of a restart whose watcher-restart may have failed (the receiver has no writer). Absent
     * on a normal in-app start (nothing was written), so this is silent then. Never throws.
     */
    private fun emitBootBreadcrumb() {
        runCatching {
            val prefs = getSharedPreferences(com.kei.pulse.boot.BootCompletedReceiver.BOOT_PREFS, MODE_PRIVATE)
            val reason = prefs.getString("reason", null) ?: return
            val shouldStart = prefs.getBoolean("shouldStart", false)
            val threw = prefs.getString("threw", "").orEmpty()
            com.kei.pulse.data.PulseLog.i(
                "PulseBoot",
                "reason=$reason shouldStart=$shouldStart" +
                    if (threw.isNotBlank()) " threw=${threw.replace(' ', '_')}" else "",
            )
            prefs.edit().clear().apply()
        }
    }

    /**
     * Report WHY the prior PULSE process died, from Android's [android.app.ApplicationExitInfo] — the
     * native flight recorder. Turns "PULSE just disappeared" into a concrete verdict (a low-memory kill,
     * a native crash, an ANR, or a force-stop) at ~zero runtime cost: the OS already recorded it and it
     * survives restarts, so no heartbeat writer is needed. Never throws (forensics must not break the watcher).
     */
    private fun reportPriorExit() {
        try {
            val am = getSystemService(android.app.ActivityManager::class.java) ?: return
            val last = am.getHistoricalProcessExitReasons(packageName, 0, 5).firstOrNull() ?: return
            val verdict = com.kei.pulse.model.ExitForensics.classify(last.reason)
            if (!verdict.report) return
            com.kei.pulse.data.PulseLog.w(
                "PulseDiag",
                "PRIOR-EXIT class=${verdict.label} sev=${verdict.severity} ts=${last.timestamp} " +
                    "pss=${last.pss} status=${last.status}",
            )
            emitPriorExitTrace(last)
        } catch (t: Throwable) {
            com.kei.pulse.data.PulseLog.e("PulseWatcher", "exit forensics read failed", t)
        }
    }

    /**
     * Fold Android's OWN retained trace for the prior exit into the durable log — the Java stack trace for a
     * crash, the ANR trace, or the native tombstone. The framework already collected and persisted this; PULSE
     * simply never read it, so a `PRIOR-EXIT class=crash` line said THAT the last process died and never WHERE.
     *
     * Bounded twice over: the stream is consumed lazily and cut off well before a full tombstone is in memory,
     * then [ExitForensics.traceHead] clamps lines and line length and discloses the drop. Best-effort — a
     * missing or unreadable trace must never cost us the verdict line above.
     */
    private fun emitPriorExitTrace(info: android.app.ApplicationExitInfo) {
        if (!com.kei.pulse.model.ExitForensics.hasTrace(info.reason)) return
        runCatching {
            val raw = info.traceInputStream?.use { stream ->
                stream.bufferedReader().useLines { seq ->
                    seq.take(com.kei.pulse.model.ExitForensics.TRACE_MAX_LINES * 4).toList()
                }
            }.orEmpty()
            for (line in com.kei.pulse.model.ExitForensics.traceHead(raw)) {
                com.kei.pulse.data.PulseLog.w("PulseDiag", line)
            }
        }
    }

    /**
     * One diagnostic line per AutoTDP step: what it decided, the caps it's holding, the live clocks, and
     * — every ~20 steps — a read-back of the actual `scaling_max_freq` so we can confirm the caps are
     * really biting (vs. the loop thinking it trimmed while the hardware ignored the write). `adb logcat
     * -s PulseAutoTdp`.
     */
    /**
     * Each domain's actual clock as a fraction of the cap the controller holds it to (field 1). CPU: the cluster's current
     * clock vs `selectableMaxFreq x cap%`; GPU: the live kgsl clock vs the live ceiling. A domain without a readable
     * clock is left out (the controller then assumes it runs at its cap, as before).
     */
    private fun clockFractions(policies: List<CpuPolicyInfo>, telemetry: TelemetrySnapshot): Map<Int, Float> = buildMap {
        for (p in policies) {
            if (p.isGpu) {
                val cur = telemetry.gpuMhz ?: continue
                val ceil = telemetry.gpuCeilingMhz ?: continue
                if (cur > 0 && ceil > 0) put(p.id, cur.toFloat() / ceil)
            } else {
                val curMhz = telemetry.cpuClocksMhz[p.id] ?: continue
                val capMhz = p.selectableMaxFreq / 1000f * autoTune.capFor(p.id) / 100f
                if (curMhz > 0 && capMhz > 0f) put(p.id, curMhz / capMhz)
            }
        }
    }

    private fun logAutoTdp(
        policies: List<CpuPolicyInfo>,
        telemetry: TelemetrySnapshot,
        fps: FpsReader.FpsSample?,
        drawW: Float?,
        decision: AutoTuneController.Decision,
        primePeak: Int?,
        lateFrames: Int?,
    ) {
        // (lastAutoAction/lastDrawW are cached in stepAutoTdp, NOT here — they must update regardless of the
        //  AUTO_DEBUG log gate so the diagnostics oscillation rule + PulseSnap never go blind if it's flipped off.)
        // Session header for the replay harness: the controller config + cluster layout the per-tick line
        // can't carry (bias / Odin watt-cap gate are session-scoped; policies are static). Lets a saved
        // capture be re-run through the real controller off-device. Emitted at tick 0 (re-armed each session
        // in stopAutoTdp) AND every 15 ticks, so a capture started mid-session — or one whose opening ticks
        // were trimmed from the logcat ring buffer — still contains a header.
        if (autoTdpLogTick % 15 == 0) {
            val polStr = policies.joinToString(";") { p ->
                "${p.id}:${p.selectableMaxFreq}:${p.cpuIds.joinToString(",")}"
            }
            com.kei.pulse.data.PulseLog.d(
                "PulseAutoTdp",
                "AUTOTDP-SESSION tgt=${autoTune.targetFps} bias=${autoTune.bias} " +
                    "wattCap=${if (autoTune.wattCapAndSettleEnabled) 1 else 0} " +
                    "maxw=${autoTdpMaxWrites(policies)?.let { w -> if (w.isEmpty()) "none" else w.joinToString(",") } ?: "all"} " +
                    "rails=${com.kei.pulse.model.ControllerRail.label(autoTune.rails)} game=${sessionGameId ?: "-"} " +
                    "policies=$polStr",
            )
        }
        val caps = autoTune.caps
        val capsStr = policies.joinToString(",") { "${it.id}:${caps[it.id] ?: 100}" }
        val curStr = policies.filterNot { it.isGpu }
            .joinToString(",") { "${it.id}:${telemetry.cpuClocksMhz[it.id] ?: -1}" }
        // Every ~10 logged steps, read the real min+max ceilings back. min[] is the key prime diagnostic:
        // if the prime's scaling_min stays high (~3.28 GHz) the vendor re-floored it and the cap can't bite;
        // if it's low, our selective min-lower held and the prime should follow its cap down.
        val mmStr = if (autoTdpLogTick++ % 10 == 0) {
            fun readKhz(path: String) = com.kei.pulse.root.RootSupport
                .runRootCommand("cat $path")?.trim()?.toIntOrNull() ?: -1
            fun mhz(khz: Int) = if (khz > 0) khz / 1000 else -1
            val nonGpu = policies.filterNot { it.isGpu }
            val maxKhz = nonGpu.associate { it.id to readKhz(it.scalingMaxPath) }
            val minKhz = nonGpu.associate { it.id to readKhz("${it.policyPath}/scaling_min_freq") }
            // cap-not-biting: compare PULSE's per-cluster intent to the actual scaling_max readback — for the
            // clusters AutoTDP actually writes (the first one; the others' caps% are intent by design).
            // Reuses the reads above — no extra PServer traffic.
            val maxWrites = autoTdpMaxWrites(policies) ?: nonGpu.map { it.id }.toSet()
            val bite = com.kei.pulse.model.CapBiteCheck.evaluate(
                nonGpu.map { p ->
                    com.kei.pulse.model.PolicyCap(
                        id = p.id,
                        intentPercent = autoTune.caps[p.id] ?: 100,
                        actualMaxKhz = maxKhz[p.id] ?: -1,
                        selectableMaxKhz = p.selectableMaxFreq,
                        exempt = p.id !in maxWrites,
                    )
                },
            )
            // 2-readback confirm: on the exact tick a cap first drops, this readback still reflects the
            // PRE-write (full) value → a false stomp. Require two consecutive stomping readbacks (~20 s apart,
            // so any in-flight re-assert has landed) before latching; a real vendor stomp persists, a
            // transient clears at the next readback.
            capStompReadbackConfirm = if (bite.stomp) capStompReadbackConfirm + 1 else 0
            capStompLive = capStompReadbackConfirm >= 2
            capStompEvidenceLive = bite.evidence
            capReadCache = bite.readbackPercent
            " mn/mx[" + nonGpu.joinToString(",") { p ->
                "${p.id}:${mhz(minKhz[p.id] ?: -1)}/${mhz(maxKhz[p.id] ?: -1)}"
            } + "]"
        } else {
            ""
        }
        com.kei.pulse.data.PulseLog.d(
            "PulseAutoTdp",
            "tgt=${autoTune.targetFps} fps=${fps?.fps?.let { String.format(java.util.Locale.US, "%.1f", it) } ?: "-"} " +
                "jank=${fps?.jankFrames ?: 0} late=${lateFrames ?: -1} lateE=${String.format(java.util.Locale.US, "%.1f", autoTune.lateEmaValue)} tail=${fps?.worstFrameTimeMs?.let { String.format(java.util.Locale.US, "%.0f", it) } ?: "-"}ms " +
                "act=${decision.action} why=${autoTune.lastWhy} bn=${autoTune.bottleneckLabel} " +
                "cpuB=${telemetry.cpuLoadPercent ?: -1} cpuPk=${telemetry.cpuCoreLoadsPercent.maxOrNull() ?: -1} " +
                // primePk = the PRIME-cluster peak (step()'s cpuPeakPercent / park guard); cpuPk above is the
                // ALL-core peak (cpuCorePeakPercent). Both are distinct step() inputs — replay needs each.
                "primePk=${primePeak ?: -1} " +
                "clPk=${policies.filterNot { it.isGpu }.joinToString(",") { p -> "${p.id}:${p.cpuIds.mapNotNull { telemetry.cpuCoreLoadsPercent.getOrNull(it) }.maxOrNull() ?: -1}" }} " +
                "io=${telemetry.cpuIowaitPercent ?: -1} " +
                "gpuB=${telemetry.gpuBusyPercent ?: -1} gpuL=${telemetry.gpuLoadPercent ?: -1} " +
                "capped=${autoTune.stalledDomainCount} " +
                "prk=${if (autoTune.isPrimeParked) 1 else 0} stl=${if (autoTune.isPrimeWalled) 1 else 0} " +
                "draw=${drawW?.let { String.format(java.util.Locale.US, "%.2f", it) } ?: "-"}W " +
                "cT=${telemetry.cpuTempC} gT=${telemetry.gpuTempC} " +
                "caps%[$capsStr] curMHz[$curStr]$mmStr gpu=${telemetry.gpuMhz} " +
                "gcap=${telemetry.gpuCeilingMhz ?: -1}[${telemetry.gpuMaxLevel ?: -1}/${telemetry.gpuMinLevel ?: -1}] " +
                "lrn=${autoTune.learnedPercent()} ths=$thermalStatus${if (autoTune.isOverPowerLimit) " ovl=1" else ""}" +
                budgetLogStr() + (primeLimiter?.let { " plim=${(it.limitKhz ?: 0) / 1000}" } ?: ""),
        )
    }

    /** THERMAL_BUDGET's tick-log fields: the limit now, the slow average, the (heat-cut) budget and the forecast; "" when off. */
    private fun budgetLogStr(): String {
        if (com.kei.pulse.model.ControllerRail.THERMAL_BUDGET !in autoTune.rails) return ""
        fun f(v: Float) = if (v < 0f) "-" else String.format(java.util.Locale.US, "%.2f", v)
        return " budL=${f(autoTune.budgetLimitW)} budS=${f(autoTune.budgetSlowW)} budW=${f(autoTune.powerLimitW)}" +
            (if (autoTune.isBudgetExhausted) " budX=1" else "") +
            " hr=${thermalHeadroom?.let { String.format(java.util.Locale.US, "%.2f", it) } ?: "-"}"
    }

    // ── Overlay session timer (accumulates foreground play time; resumes on return) ──
    private fun startOrResumeSession(pkg: String) {
        if (sessionPackage != pkg) {
            sessionPackage = pkg
            sessionAccumulatedMs = 0L
        }
        sessionResumeAt = System.currentTimeMillis()
    }

    private fun pauseSession() {
        if (sessionResumeAt > 0L) {
            sessionAccumulatedMs += System.currentTimeMillis() - sessionResumeAt
            sessionResumeAt = 0L
        }
    }

    private fun sessionElapsedMs(): Long =
        sessionAccumulatedMs + if (sessionResumeAt > 0L) System.currentTimeMillis() - sessionResumeAt else 0L

    /**
     * Overlay power readout: on battery, an EMA-smoothed measured system draw (kills the per-sample
     * 0.1 W flicker); while charging current_now is charger current, not draw, so fall back to a
     * load-scaled estimate at the current ceilings (flagged so the overlay shows ⚡).
     */
    private fun overlayPower(t: TelemetrySnapshot): Pair<Float?, Boolean> {
        if (t.isDischarging) {
            overlayChargeEma = null
            val w = t.batteryDrawW ?: return overlayDrawEma to false
            val ema = overlayDrawEma?.let { it * 0.7f + w * 0.3f } ?: w
            overlayDrawEma = ema
            return ema to false // false = on battery (system draw)
        }
        // Plugged in: batteryDrawW is now |current_now| × voltage_now = the charge rate INTO the battery
        // (the kernel reports the charge current while charging). Show that, smoothed; true ⇒ overlay shows ⚡.
        overlayDrawEma = null
        val w = t.batteryDrawW ?: return overlayChargeEma to true
        val ema = overlayChargeEma?.let { it * 0.7f + w * 0.3f } ?: w
        overlayChargeEma = ema
        return ema to true
    }

    private fun hideOverlay() {
        // Moving never outlives the overlay: it locks again when it hides (the game ended, PULSE in front, screen
        // off), so the next game starts with a locked, tap-through overlay and its controller. An unlock asked for in
        // PULSE's Settings is kept for the next game (it expires on its own: OverlayUnlock).
        if (OverlayUnlock.relockOnHide(overlayLocked, overlayUnlockWaitingSinceMs)) {
            overlayLocked = true
            overlayUnlockedState.value = false
            com.kei.pulse.data.PulseLog.i("PulseOverlay", "move: locked (overlay hidden)")
            serviceScope.launch { updateNotification(overlayLockText(true)) }
        }
        overlay.hide()
        overlayDrawEma = null
        overlayChargeEma = null
        overlayMinutesEma = null
        overlayMinutesDischarging = null
        overlayTimeLeft.reset()
        overlayTimeLeftAtMs = 0L
        overlayProfileLabel = ""
        // Policies are kept (stable, and AutoTDP may still need them); FPS is stopped by the caller
        // when the game is truly gone. The session timer is NOT reset here — it pauses on leaving
        // the game and resumes when the same game returns (see startOrResumeSession / pauseSession).
    }

    /** One durable `PulseOsd` line per show/suppress DECISION change (see [com.kei.pulse.overlay.OsdGate]). */
    private fun logOsdEdge(decision: com.kei.pulse.overlay.OsdGate.Decision, targetPkg: String?) {
        val key = Triple(decision.show, decision.reason, if (decision.show) targetPkg else null)
        if (key == lastOsdLogKey) return
        lastOsdLogKey = key
        if (decision.show) {
            com.kei.pulse.data.PulseLog.i("PulseOsd", "show pkg=$targetPkg")
        } else {
            com.kei.pulse.data.PulseLog.i("PulseOsd", "suppress reason=${decision.reason} pkg=${targetPkg ?: "-"}")
        }
    }

    /**
     * While a bound app plays on battery, track its real draw: the highest sample (PK display)
     * and a smoothed average (EMA, ~30s time constant) that the battery-life estimate is based
     * on. The average persists across sessions, so it keeps refining the more the app is played.
     * Persisted on meaningful peak jumps or every ~30s; a final write happens on leaving the app.
     */
    private suspend fun trackDrawForBoundApp() {
        val config = boundConfig ?: return
        // Reuse the telemetry tick() already read this tick; only hit the battery nodes directly when tick()
        // didn't read (overlay + AutoTDP both off) — identical values either way (same draw formula).
        val cached = tickTelemetry
        val watts: Float?
        val discharging: Boolean
        if (cached != null) {
            watts = cached.batteryDrawW
            discharging = cached.isDischarging
        } else {
            val snap = com.kei.pulse.data.BatteryReader.drawSnapshot()
            watts = snap.first
            discharging = snap.second
        }
        if (!discharging || watts == null) return
        // Only fold the sample in while the app is doing real work — idle/menu/paused draw is frozen out so
        // the average (and the battery-life estimate built on it) reflects actual play. Peak is rise-limited
        // inside the helper so a spiky current_now reading can't bake in a false max.
        val active = lastActiveLoadPercent >= MIN_ACTIVE_LOAD_PERCENT
        val updated = config.foldMeasuredDraw(watts, active)
        if (updated == config) return // idle (or no change) — nothing to record this tick
        boundConfig = updated
        ticksSincePersist++
        if (updated.measuredPeakW > config.measuredPeakW + 0.2f || ticksSincePersist >= 20) {
            persistMeasuredDraw()
        }
    }

    private suspend fun persistMeasuredDraw() {
        val config = boundConfig ?: return
        if (config.measuredPeakW <= 0f) return
        ticksSincePersist = 0
        container.perAppConfigStorage.updateMeasuredDraw(
            packageName = config.packageName,
            peakW = config.measuredPeakW,
            avgW = config.measuredAvgW,
        )
    }

    /**
     * C6: a 90 fps target / 90 Hz refresh saved by 1.19.6 showed no chip selected while the engine ran 60/120.
     * Rewrite such values to what the engine already runs — measured against the panel's FULL mode list
     * (never the Thor's tile-bounded one, so a tile-hidden 120 survives). Writes only what changed.
     */
    private suspend fun migrateUnreachableSavedValues() {
        val panel = refreshRateController.panelRatesLive().takeIf { it.isNotEmpty() } ?: return
        val grid = PerAppConfig.fpsTargetsFor(container.repository.socModel(), panel)
        val result = com.kei.pulse.model.SavedValueMigration.migrateConfigs(
            container.perAppConfigStorage.configs.first(), grid, panel,
        )
        result.changed.forEach { container.perAppConfigStorage.saveConfig(it) }
        val notes = result.notes.toMutableList()
        val globalFps = container.settingsStorage.settings.first().autoTdpFpsTarget
        com.kei.pulse.model.SavedValueMigration.migrateFps(globalFps, grid)?.let { snapped ->
            container.settingsStorage.persistAutoTdpFpsTarget(snapped)
            notes += "global fps $globalFps→$snapped"
        }
        if (notes.isNotEmpty()) {
            com.kei.pulse.data.PulseLog.i("PulseStore", "saved values this panel can't honor, rewritten: ${notes.joinToString("; ")}")
        }
    }

    /**
     * Resume a binding after a process restart, WITHOUT re-snapshotting: [boundPackage] is set first, so the
     * pre-crash restore snapshot stands. A tier/Custom binding re-applies its caps (idempotent — the device
     * still holds them) and re-arms the per-tick hold, which lives only in memory. Caller holds the mutex.
     */
    private suspend fun resumeBinding(foreground: String, cfg: PerAppConfig?) {
        boundPackage = foreground
        boundConfig = cfg
        lastForeground = foreground
        startOrResumeSession(foreground)
        if (cfg == null || PerAppConfig.isAuto(cfg.profileBinding)) {
            startAutoTdp(foreground, cfg) // the global default (cfg == null) or a per-app AutoTDP binding
        } else {
            applyConfig(cfg)
            holdCapsOf(cfg)
        }
        com.kei.pulse.data.PulseLog.i("PulseXition", "resume pkg=$foreground bind=${enterBindLabel(cfg)} (process restarted mid-game)")
    }

    /**
     * Would the bind path engage [foreground] with [config]? The single decision behind the foreground bind
     * and the restart recovery, so the two can't drift.
     */
    private suspend fun bindEngages(foreground: String, config: PerAppConfig?): Boolean {
        // Global default: AutoTDP also engages for any foreground app (except PULSE + the home
        // screen) when the user turned it on — games, emulators, and media alike.
        // A game with a profile always does, Stock included: see [com.kei.pulse.model.StockBinding].
        return config != null ||
            (container.settingsStorage.settings.first().autoTdpDefaultEnabled && isGlobalAutoTdpTarget(foreground))
    }

    /** Does the out-of-game state (a global capping tier, no AutoTDP default) cap the clocks? */
    private fun ambientCapsClocks(settings: AppSettings): Boolean =
        com.kei.pulse.model.StockBinding.ambientCaps(settings.autoTdpDefaultEnabled, settings.activeTierLabel)

    private fun currentForegroundPackage(windowMs: Long): String? {
        val usageStats = getSystemService<UsageStatsManager>() ?: return null
        val now = System.currentTimeMillis()
        val events = usageStats.queryEvents(now - windowMs, now)
        var latest: String? = null
        var latestTs = -1L
        val event = UsageEvents.Event()
        // Devices with a second screen (Thor, Duo Lite Plus): the second screen's home activity resuming is NOT a
        // main-screen foreground change — skipping it stops a wake from silently unbinding the game (the Duo dropped
        // its main-screen game on both wakes in Codex's C1 run, Settings resuming on the lower screen).
        val skipSecondaryHome = refreshRateController.hasSecondScreen
        while (events.hasNextEvent()) {
            events.getNextEvent(event)
            if (event.eventType == UsageEvents.Event.ACTIVITY_RESUMED) {
                if (skipSecondaryHome &&
                    ForegroundClassifier.isSecondaryHomeActivity(event.className, secondaryHomeClasses())
                ) {
                    continue
                }
                // The tile's panel sits over the game like the pull-down it came from: the session goes on under it.
                if (ForegroundClassifier.isTilePanelActivity(event.className)) continue
                latest = event.packageName
                latestTs = event.timeStamp
            }
        }
        if (!skipSecondaryHome || latest == null) return latest
        return mainDisplayForeground(latest, latestTs)
    }

    // Dual-panel only: the newest resume event already checked against the main display, and the answer.
    @Volatile private var mainDisplayCheckedTs = -1L
    @Volatile private var mainDisplayAnswer: String? = null

    /**
     * Dual-panel devices (Thor) only: which app is really on the MAIN display. UsageEvents carry no display, so
     * an app resumed on Screen-2 — PULSE itself, a guide, a chat app — read as the new foreground and ended the
     * main-screen game's session 5 s later (2026-11-15, Subnautica). Checked once per NEW resume event (one
     * ~40 ms root `dumpsys`, never per tick); an unreadable answer keeps the usage-event package (old behavior).
     */
    private fun mainDisplayForeground(latest: String, latestTs: Long): String? {
        if (latestTs == mainDisplayCheckedTs) return mainDisplayAnswer
        val top = ForegroundClassifier.parseTopResumedPackage(
            com.kei.pulse.root.RootSupport.runRootCommand(ForegroundClassifier.MAIN_DISPLAY_TOP_CMD),
        )
        if (top != null && top != latest) {
            com.kei.pulse.data.PulseLog.i("PulseWatcher", "second-screen resume ignored: $latest (main display shows $top)")
        }
        mainDisplayAnswer = top ?: latest
        mainDisplayCheckedTs = latestTs
        return mainDisplayAnswer
    }

    /**
     * [force] (scope-commit path only): re-run the bind decision even though [foreground] is ALREADY the
     * bound package — a mid-game profile delete/create must take effect now, not on the next alt-tab. The
     * bind branch's stopAutoTdp/clearBoundReassert sequencing already makes a same-package rebind safe, and
     * firstEntry stays false so the original pre-game snapshot is preserved.
     */
    private suspend fun handleForegroundChange(foreground: String, force: Boolean = false) {
        transitionMutex.withLock {
            val config = container.perAppConfigStorage.activeConfigs.first()
                .firstOrNull { it.packageName == foreground }
            val engages = bindEngages(foreground, config)
            when {
                engages && (boundPackage != foreground || force) -> {
                    // Release any prior AutoTDP session first (e.g. switching directly between apps).
                    stopAutoTdp()
                    clearBoundReassert() // drop any prior Custom/tier cap-hold + its locks before re-binding
                    val firstEntry = boundPackage == null
                    // A direct game → game switch is ONE reversible chain: capture what the incoming binding
                    // is about to change (if the chain has not captured it yet) and hand back what it does not
                    // own, BEFORE it applies anything. See ChainTransition.
                    if (!firstEntry) {
                        reconcileChain(config, isAutoTdp = config == null || PerAppConfig.isAuto(config.profileBinding))
                    }
                    when {
                        config != null && PerAppConfig.isAuto(config.profileBinding) ->
                            startAutoTdp(foreground, config)
                        config != null -> {
                            // Snapshot only when entering from unbound; switching between two bound
                            // apps keeps the original pre-launch snapshot.
                            if (firstEntry) snapshotCurrentState(config)
                            applyConfig(config)
                            // GOVERNOR LEAK fix: AutoTDP forces Balanced and tiers/Custom set their own, but a
                            // DISPLAY-PROFILE or extras-only binding applies clocks only —
                            // so on a DIRECT game→game switch it silently inherited the previous session's
                            // governor (a benchmark bound to "Stock" ran on AutoTDP's leftover Balanced; the
                            // field-reported ~8% score hit). Restore the captured pre-game governor for those.
                            // (A Stock binding put the system's own governor back in applyConfig.)
                            if (!firstEntry && PerAppConfig.tierFromBinding(config.profileBinding) == null &&
                                !com.kei.pulse.model.StockBinding.isStock(config.profileBinding)
                            ) {
                                container.perAppConfigStorage.restoreState.first()?.governor?.let {
                                    governorController.setGovernorRaw(ensurePolicies(), it)
                                }
                            }
                            holdCapsOf(config) // Bug 9: remember the caps so we can hold them each tick
                        }
                        else -> startAutoTdp(foreground, null) // global default
                    }
                    boundPackage = foreground
                    boundConfig = config
                    startOrResumeSession(foreground)
                    // Durable transition record — the enter half of the state-restoration audit (the exit half
                    // is in restoreSnapshot). Makes "what did PULSE apply to this game, and when?" visible in a
                    // pulled log, so a later restore-miss can be read against what was actually applied.
                    com.kei.pulse.data.PulseLog.i(
                        "PulseXition",
                        "enter pkg=$foreground bind=${enterBindLabel(config)}" +
                            (config?.fanMode?.let { " fan=$it" } ?: "") +
                            (config?.refreshRateHz?.let { " rr=$it" } ?: "") +
                            " firstEntry=$firstEntry",
                    )
                }
                !engages && boundPackage != null -> unbindBoundApp()
            }
        }
    }

    /**
     * Leave the bound app (for a neutral one — PULSE itself or the home screen — or because the watcher is
     * stopping), so the device and the tuner go back to the general OS state, never a game's. Caller holds
     * [transitionMutex].
     */
    private suspend fun unbindBoundApp(notify: Boolean = true) {
        val wasExplicit = boundConfig != null && notify
        persistMeasuredDraw() // final draw stats write for the session
        pauseSession() // accrue play time; resumes if the user returns to this game
        stopAutoTdp() // reopen clocks before restoring the pre-game snapshot
        clearBoundReassert() // Bug 9: stop holding caps + hand their locks back to stock before restore
        restoreSnapshot(pkg = boundPackage, notify = wasExplicit) // stay quiet for global-default switches
        fpsReader.stop()
        boundPackage = null
        boundConfig = null
        hideOverlay()
    }

    /**
     * Execute [com.kei.pulse.model.ChainTransition] for a direct switch into [config] (null = the global
     * AutoTDP default). Runs under [transitionMutex] from the bind branch, before the incoming binding
     * applies. A no-op plan — two plain bindings with nothing captured, the common case — touches nothing.
     * Writes are skipped when the device already reads the pre-game value, so a fan mode is never bounced
     * for nothing (re-applying a vendor mode audibly dips the fan).
     */
    private suspend fun reconcileChain(config: PerAppConfig?, isAutoTdp: Boolean) {
        val snapshot = container.perAppConfigStorage.restoreState.first() ?: return
        val settings = container.settingsStorage.settings.first()
        val forcesSmartFan = isAutoTdp && autoTdpForcesSmartFan(settings)
        val plan = com.kei.pulse.model.ChainTransition.onSwitch(
            snapshotFan = snapshot.fanMode,
            snapshotRefresh = snapshot.capturedRefreshOrUnset,
            incoming = com.kei.pulse.model.ChainTransition.incoming(config, isAutoTdp, forcesSmartFan),
            globalFanManaged = settings.managedFanMode != null,
        )
        if (plan.isNoOp) return
        var updated = snapshot
        if (plan.captureFan) fanController.readMode()?.let { updated = updated.copy(fanMode = it) }
        if (plan.captureRefresh) {
            val peak = refreshRateController.readPeak()
            if (peak != null) {
                updated = updated.copy(refreshRateHz = peak)
            } else if (refreshRateController.peakSettingUnset()) {
                updated = updated.copy(refreshWasUnset = true)
            }
        }
        if (updated != snapshot) container.perAppConfigStorage.persistRestoreState(updated)
        // Never hand-write the Custom passthrough mode here: the global Custom-fan loop owns fan_mode=6 (it
        // pins the duty in the same command) and re-engages by itself on the next arbiter tick.
        plan.restoreFan?.takeIf { it != FanController.CUSTOM }?.let { want ->
            if (fanController.readMode() != want) fanController.setMode(want)
        }
        plan.restoreRefresh?.let { hz ->
            if (refreshRateController.isDualInternal) {
                refreshRateController.releaseSessionRefresh() // the vendor tile owns the panel between bindings
            } else if (hz == com.kei.pulse.model.RefreshRatePlan.UNSET_HZ || refreshRateController.readPeak() != hz) {
                refreshRateController.restoreCaptured(hz)
            }
        }
        com.kei.pulse.data.PulseLog.i(
            "PulseXition",
            "chain pkg=${config?.packageName ?: "global"}" +
                (if (plan.captureFan) " capFan=${updated.fanMode ?: "?"}" else "") +
                (if (plan.captureRefresh) " capRr=${updated.refreshRateHz ?: "?"}" else "") +
                (plan.restoreFan?.let { " fan→$it" } ?: "") +
                (plan.restoreRefresh?.let { " rr→$it" } ?: ""),
        )
    }

    /**
     * Whether an AutoTDP session start forces the vendor Smart fan: always, UNLESS the user's global Custom
     * fan keeps running through it — which needs the PWM node to exist. (A Custom setting on hardware
     * without the node used to skip the Smart fallback and leave a stale fan mode — community PR #8.)
     */
    private suspend fun autoTdpForcesSmartFan(settings: AppSettings): Boolean =
        // A vendor pick (Silent/Smart/Sport) is applied by the arbiter during AutoTDP, so forcing Smart first would
        // only bounce the fan through Smart and back. Smart is forced only for an unmanaged fan, or a Custom
        // setting on hardware without the PWM node.
        settings.managedFanMode == null ||
            (settings.managedFanMode == FanController.CUSTOM && !isCustomFanSupported())

    /**
     * The pre-game snapshot's clock caps: the live readings with a heat-throttle reading corrected to the cap PULSE
     * set ([com.kei.pulse.model.SnapshotCaps]) — a session that began on a hot chip recorded its thermal limit as the
     * user's cap, and every exit wrote it back as a hard one (Portal, 2026-11-23).
     */
    private suspend fun snapshotClockValues(settings: AppSettings, pkg: String): Map<Int, Int> {
        val tier = com.kei.pulse.model.SnapshotCaps.ambientTier(settings.autoTdpDefaultEnabled, settings.activeTierLabel)
        return container.repository.readSnapshotValues(tier).also { logThrottleRaise("snapshot pkg=$pkg: a limit read below PULSE's (heat, or the maker's mode), recorded PULSE's", it) }.values
    }

    /** One durable line naming each reading [r] corrected (policy:read->used); silent when nothing was. */
    private fun logThrottleRaise(what: String, r: com.kei.pulse.model.SnapshotCaps.Result) {
        if (r.raised.isEmpty()) return
        com.kei.pulse.data.PulseLog.i(
            "PulseXition",
            "$what " + r.raised.entries.joinToString(" ") { (id, p) -> "$id:${p.first}->${p.second}" },
        )
    }

    private suspend fun snapshotCurrentState(config: PerAppConfig) {
        if (keepUnrestoredSnapshot()) return
        val settings = container.settingsStorage.settings.first()
        val priorPeak = if (config.refreshRateHz != null) refreshRateController.readPeak() else null
        container.perAppConfigStorage.persistRestoreState(
            PerAppRestoreState(
                values = snapshotClockValues(settings, config.packageName),
                appliedDisplayProfileId = ProfileStateResolver.MANUAL_PROFILE_ID,
                activeTierLabel = settings.activeTierLabel,
                fanMode = if (config.fanMode != null) fanController.readMode() else null,
                refreshRateHz = priorPeak,
                refreshWasUnset = config.refreshRateHz != null && priorPeak == null && refreshRateController.peakSettingUnset(),
                // Tiers/Custom re-assert a governor on apply, so capture it to restore on exit.
                governor = ensurePolicies().firstOrNull { !it.isGpu }?.let { governorController.readGovernor(it) },
            ),
        )
    }

    /**
     * The device's own settings for a Stock game: its clocks where PULSE holds them, and always its own CPU governor — Power
     * Saving's `powersave` keeps the CPU at its slowest, and the Games page's Stock used to leave that on (2026-12-26).
     */
    private suspend fun applyStock(binding: String?) {
        val held = ambientCapsClocks(container.settingsStorage.settings.first())
        val locks = DeviceProfiles.forSoc(container.repository.socModel()).fullSpeedLocksCpu || container.repository.holdsCpuLock()
        if (com.kei.pulse.model.StockBinding.appliesStockClocks(binding, ambientCaps = held, pulseLocksLimits = locks)) {
            container.repository.applyDisplayProfileById(ProfileStateResolver.STOCK_PROFILE_ID)
        }
        container.repository.applyStockGovernor(container.perAppConfigStorage.restoreState.first()?.governor)
    }

    private suspend fun applyConfig(config: PerAppConfig) {
        val parts = mutableListOf<String>()
        val tier = PerAppConfig.tierFromBinding(config.profileBinding)
        when {
            tier == PowerTier.CUSTOM -> {
                // Custom = the user's saved Custom setup, same as the Custom tier in-app.
                container.repository.restoreCustomValues().onSuccess {
                    container.settingsStorage.persistActiveTierLabel(tier.label)
                    // Match in-app Custom: re-assert the governor the user saved for Custom.
                    container.settingsStorage.customTuning.first().governorLabel?.let { label ->
                        GovernorController.OPTIONS.firstOrNull { it.label == label }?.let { option ->
                            val policies = container.repository.observeState().first().policies
                            governorController.setGovernor(policies, option)
                        }
                    }
                    parts += tier.label
                }
            }
            tier != null -> {
                container.repository.applyTier(tier).onSuccess {
                    container.settingsStorage.persistActiveTierLabel(tier.label)
                    parts += tier.label
                }
            }
            // Before the saved setups: Quick Access's Stock is not a saved-profile id.
            com.kei.pulse.model.StockBinding.isStock(config.profileBinding) -> {
                applyStock(config.profileBinding)
                parts += com.kei.pulse.overlay.ProfileLabel.STOCK
            }
            // Other non-null bindings are display-profile ids.
            config.profileBinding != null -> {
                container.repository.applyDisplayProfileById(config.profileBinding).onSuccess {
                    parts += container.repository.observeState().first().displayProfiles
                        .firstOrNull { it.id == config.profileBinding }?.name ?: "Saved profile"
                }
            }
        }
        config.fanMode?.let { mode ->
            fanController.setMode(mode)
            parts += "Fan ${FanController.labelFor(mode)}"
        }
        config.refreshRateHz?.let { saved ->
            // A profile saved by an older build may hold 90 Hz, which no supported panel has: apply the real
            // mode it maps to, never a rate outside the panel's mode list.
            val hz = com.kei.pulse.model.RefreshRatePlan.snapSaved(saved, refreshRateController.effectivePanelRates()) ?: saved
            refreshRateController.setRate(hz)
            parts += "${hz}Hz"
        }
        if (parts.isNotEmpty() && container.perAppConfigStorage.switchNotices.first()) {
            val appName = config.appLabel.ifBlank { installedAppName(config.packageName) }
            val summary = "$appName: ${parts.joinToString(" · ")}"
            announce(com.kei.pulse.model.SwitchBanner.profileEntry(appName, parts))
            updateNotification(summary)
        }
    }

    /**
     * Master OFF / clean-uninstall: hand every managed control back to manufacturer stock so the device runs
     * exactly as the system would — uncapped clocks, Smart fan (the confirmed Odin factory default), and the
     * captured pre-PULSE governor/refresh restored. Drops AutoTDP/per-app and the overlay. Idempotent, so a
     * service that gets started while the master is off can safely run it again before stopping.
     */
    private suspend fun revertToStock() {
        handedBackToStock = true
        fanReapplyNotice = com.kei.pulse.model.FanReapplyNotice() // the fan going back to the system is not "another app"
        deadman.disarm("master off") // this IS the full hand-back; the service stops right after
        // The joystick lights too: PULSE's colour and brightness, and the light switch if PULSE turned it on
        // (picking an RGB mode switches the lights on; master off must not leave them lit).
        runCatching { rgbController.off() }
        rgbOn = false
        if (autoTdpPackage != null) stopAutoTdp() // drop the Game-Mode fps cap + reopen the clocks
        clearBoundReassert() // Bug 9: release any held Custom/tier cap locks (incl. the prime scaling_min) to stock
        // Uncap the CPU/GPU clocks to the stock profile (full freq + stock writability handed back to the HAL). AYANEO:
        // to its own CURRENT mode's caps instead, writable — PULSE off means the device is exactly what that mode makes it.
        val vendorMode = container.repository.readVendorMode()
        val vendorCaps = vendorMode?.let { com.kei.pulse.model.AyaneoModes.cpuCaps(it, ensurePolicies()) }
        if (vendorCaps != null) {
            container.repository.applyHandBack(
                container.repository.openClocks() + vendorCaps,
                com.kei.pulse.model.FloorPlan.Apply.Release,
                ProfileStateResolver.STOCK_PROFILE_ID,
            )
        } else {
            container.repository.applyDisplayProfileById(ProfileStateResolver.STOCK_PROFILE_ID)
        }
        // Stop driving the Custom fan (its loop + the 1.4 fan agent) BEFORE Smart is written, or either could re-pin
        // the duty against the vendor curve until the service stops — the screen-off hand-back's order. An
        // unconfirmed Smart stays pending, so the teardown retries it.
        if (customFanRunning) stopCustomFan(restoreVendor = false)
        fanReleasePending = true
        if (fanController.setMode(FanController.SMART)) fanReleasePending = false // Smart = the factory default
        container.settingsStorage.releaseFanForMasterOff() // the system Fan tile owns it again; the pick returns with PULSE
        // Restore the durable settings that survive a reboot (fan handled above) to the user's pre-PULSE values.
        val restore = container.perAppConfigStorage.restoreState.first()
        // A game's own mode is saved as the mode while it runs; switched off in that game, it stayed as the mode for everything.
        restore?.activeTierLabel?.let { container.settingsStorage.persistActiveTierLabel(it) }
        // Dual-internal devices CLEAR the display-0 preference (true stock); others restore the capture.
        restore?.let { refreshRateController.restoreStock(it.capturedRefreshOrUnset) }
        // The governor: the vendor's own scaler — on AYANEO the one its current mode sets. With no game bound nothing was
        // captured, and AAA / Max's `performance` or Power Saving's `powersave` stayed on after PULSE was off.
        container.repository.applyStockGovernor(restore?.governor)
        // Read back, so a write that failed leaves it to onDestroy's own confirmed hand-back.
        waltLive = waltBetweenGames &&
            !com.kei.pulse.model.GovernorHold.handedBack(liveGovernors(ensurePolicies().filterNot { it.isGpu }).values)
        container.perAppConfigStorage.persistRestoreState(null)
        // A pending pre-sleep snapshot is obsolete once the device is back at stock (MasterGate: master off = hands off).
        runCatching { container.repository.clearSleepRestoreState() }
        // Master-off is a full hand-back to stock — record it and clear any latched restore-miss (clean slate).
        com.kei.pulse.data.PulseLog.i("PulseXition", "revert-to-stock (master off) pkg=${boundPackage ?: "-"}")
        restoreMissLive = false
        restoreMissEvidenceLive = ""
        boundPackage = null
        boundConfig = null
        autoTdpPackage = null
        sessionGovernor = null
        overlay.hide()
        quickAccess.hide()
        comboJob?.cancel()
    }

    /**
     * Package whose game-exit restore could not be verified (root channel down) — its pre-game snapshot is
     * KEPT and the restore retried by the poll loop once the channel is healthy. Null = nothing pending.
     */
    @Volatile private var restoreRetryPkg: String? = null
    private var restoreRetries = 0

    /**
     * True while an earlier exit's restore is still pending: the stored snapshot is then the TRUE pre-game
     * state (the device never got back to it), so a new entry must not overwrite it with the current one.
     */
    private fun keepUnrestoredSnapshot(): Boolean {
        if (abHeldSnapshot != null) {
            com.kei.pulse.data.PulseLog.i("PulseXition", "entry keeps the user's pre-game snapshot (a stock=vendor A/B run holds it)")
            return true
        }
        val pending = restoreRetryPkg ?: return false
        com.kei.pulse.data.PulseLog.i("PulseXition", "entry keeps the unrestored pre-game snapshot (pending restore of $pending)")
        return true
    }

    /** Retry a pending restore — poll loop, nothing bound, root channel healthy again. */
    private suspend fun retryPendingRestore() {
        val pending = restoreRetryPkg ?: return
        if (boundPackage != null || !rootChannelHealthy()) return
        transitionMutex.withLock {
            if (boundPackage != null || restoreRetryPkg == null) return@withLock
            com.kei.pulse.data.PulseLog.i("PulseXition", "retrying the pending restore of $pending")
            restoreSnapshot(pkg = pending, notify = false)
        }
    }

    private suspend fun restoreSnapshot(pkg: String? = null, notify: Boolean = true) {
        val restore = container.perAppConfigStorage.restoreState.first()
        // THE FLOOR CONTRACT at game exit (GitHub #24): every apply during the session widened the GPU floor
        // (and a Max/Stock binding handed back the CPU mins), so the hand-back must re-pin whatever the
        // user's ambient side controls say is set — otherwise the chip reads 50 % over a node at its slowest
        // level. Resolved once from the persisted flags; a no-op when no lock/floor is set. The CPU floor counts as lost
        // (afterReboot): ending an AutoTDP session or a capped binding lowers every min, and the chip still showed it.
        val ambient = container.repository.ambientFloors(afterReboot = true)
        if (restore == null) {
            // No captured snapshot — NORMAL for an AutoTDP / global-default session (those don't snapshot;
            // stopAutoTdp already reopened the clocks). Record the exit so it's visible, but it is NOT a miss.
            container.repository.reassertFloors(ambient)
            com.kei.pulse.data.PulseLog.d("PulseXition", "exit pkg=${pkg ?: "-"} restored=none")
            return
        }
        val exitTier = restore.reapplyTierOrNull
        // AYANEO: between games the device belongs to its own CURRENT mode — hand back that mode's CPU caps and governor,
        // left writable so its mode button works (null: another device, a PULSE-held tier, or an unreadable mode file).
        val handBack = if (exitTier == null) vendorHandBack(restore) else null
        val reapplied = when {
            // The user picked a global tier mid-game: land on it, applied as a tier (caps, reset semantics,
            // governor) — not on the pre-game capture.
            exitTier != null -> applyAmbientTier(exitTier)
            handBack != null -> container.repository.applyHandBack(handBack.second.values, floors = ambient).isSuccess
            restore.values.isNotEmpty() -> {
                // heal a snapshot an older build took on a hot chip: it carries the thermal limit as a cap
                val healed = container.repository.healSnapshotValues(
                    restore.values,
                    com.kei.pulse.model.SnapshotCaps.ambientTier(
                        container.settingsStorage.settings.first().autoTdpDefaultEnabled,
                        restore.activeTierLabel,
                    ),
                )
                logThrottleRaise("exit pkg=${pkg ?: "-"}: the stored snapshot carried a limit below PULSE's (heat, or the maker's mode), restoring the tier's", healed)
                container.repository.applyRawValues(healed.values, restore.appliedDisplayProfileId, floors = ambient).isSuccess
            }
            else -> false
        }
        if (!reapplied) container.repository.reassertFloors(ambient)
        restore.activeTierLabel?.let { container.settingsStorage.persistActiveTierLabel(it) }
        // Never write PULSE's own manual passthrough (6) back from the snapshot — see SnapshotFanRestore.
        val fanToWrite = snapshotFanToWrite(restore)
        fanToWrite?.let { fanController.setMode(it) }
        // Refresh hand-back. On a DUAL-INTERNAL device (Thor) the vendor QS tile owns the panel between
        // games and PULSE's footprint is strictly session-scoped, so the correct exit is to CLEAR the
        // per-display preference rather than re-pin the captured rate — re-pinning would leave a permanent
        // PULSE-owned mode on a device whose globals we deliberately never write. Single-panel devices
        // restore the captured rate exactly as before (PULSE owns their globals, so there is nothing to
        // hand back to).
        // A rate picked in PULSE while the game was running or being left is not the captured one: it is set there too.
        val pickedRate = restore.refreshRateHz?.takeIf { restore.refreshPicked }
        if (refreshRateController.isDualInternal) {
            if (pickedRate == null || !refreshRateController.setRate(pickedRate)) refreshRateController.releaseSessionRefresh()
        } else {
            restore.capturedRefreshOrUnset?.let { refreshRateController.restoreCaptured(it) }
        }
        // Restore the CPU governor AutoTDP replaced with Balanced (captured pre-game; the vendor mode's on a hand-back).
        val handedBack = handBack?.second ?: restore
        handedBack.governor?.let { governorController.setGovernorRaw(ensurePolicies(), it) }
        // RESTORE-VERIFY (the automated preflight): read the stable, non-vendor-stomped controls back and confirm
        // the device actually returned to its captured pre-game state. A mismatch is a state-restoration MISS —
        // the #1 bug class — now SELF-REPORTED as a restore-miss anomaly instead of a silent device-vs-UI
        // divergence. One-shot per game-exit ⇒ it can never lag the poll loop.
        val verify = verifyRestore(handedBack)
        val miss = verify.miss
        // A restore over a BROKEN root channel proves nothing: every write failed and every readback was
        // null, which the verify used to skip — logging ok=true and then deleting the only record of the
        // pre-game state (2026-11-14 audit). Keep the snapshot and retry once the channel is healthy.
        val channelDown = !rootChannelHealthy() ||
            (verify.readbacks == 0 && com.kei.pulse.data.PulseRootHealth.consecutiveFailures > 0)
        if (channelDown && restoreRetries < RESTORE_RETRY_LIMIT) {
            restoreRetries++
            restoreRetryPkg = pkg ?: "-"
            com.kei.pulse.data.PulseLog.w(
                "PulseXition",
                "exit pkg=${pkg ?: "-"} restored=${restoreSummary(restore)} ok=unverified — root channel down; " +
                    "pre-game snapshot kept, retry $restoreRetries/$RESTORE_RETRY_LIMIT when it recovers",
            )
            return
        }
        if (channelDown) {
            com.kei.pulse.data.PulseLog.e("PulseXition", "exit pkg=${pkg ?: "-"} restore still unverified after $RESTORE_RETRY_LIMIT tries — giving up")
        }
        restoreRetryPkg = null
        restoreRetries = 0
        restoreMissLive = miss != null
        restoreMissEvidenceLive = miss ?: ""
        com.kei.pulse.data.PulseLog.i(
            "PulseXition",
            "exit pkg=${pkg ?: "-"} restored=${restoreSummary(handedBack)} ok=${miss == null}" +
                (handBack?.let { " handback=AYANEO-${it.first}" } ?: "") +
                (miss?.let { " MISS=$it" } ?: ""),
        )
        container.perAppConfigStorage.persistRestoreState(null)
        if (notify && container.perAppConfigStorage.switchNotices.first()) {
            announce(
                com.kei.pulse.model.SwitchBanner.exit(
                    globalAutoTdp = container.settingsStorage.settings.first().autoTdpDefaultEnabled,
                    tierLabel = restore.reapplyTierOrNull?.label ?: restore.activeTierLabel,
                ),
            )
            updateNotification("Previous settings restored")
        }
    }

    /**
     * The game-exit [restore] handed back to the vendor's CURRENT mode ([com.kei.pulse.model.AyaneoModes.handBack]), with
     * that mode's name — or null to restore the capture as before: not a vendor-modes device, PULSE holds the ambient
     * clocks itself (a tier rather than the AutoTDP default), or the mode file can't be read.
     */
    private suspend fun vendorHandBack(restore: PerAppRestoreState): Pair<String, PerAppRestoreState>? {
        if (!container.settingsStorage.settings.first().autoTdpDefaultEnabled) return null
        val mode = container.repository.readVendorMode() ?: return null
        val policies = ensurePolicies()
        val available = policies.firstOrNull { !it.isGpu }?.let { governorController.availableGovernors(it) }.orEmpty()
        val back = com.kei.pulse.model.AyaneoModes.handBack(restore, mode, policies, available) ?: return null
        if (!waltBetweenGames) return mode.name to back
        // PULSE is still on: straight to the between-games governor, not schedutil for a second first.
        return mode.name to back.copy(governor = com.kei.pulse.model.GovernorHold.betweenGames(back.governor, available))
    }

    /**
     * Android's boot counter — keys the AYANEO stuck-floor restart count per boot ([clearStuckVendorFloor]). Null when it
     * can't be read.
     */
    private fun currentBootCount(): Int? = runCatching {
        android.provider.Settings.Global.getInt(contentResolver, android.provider.Settings.Global.BOOT_COUNT)
    }.getOrNull()

    /**
     * One-shot readback confirming a game-exit restore landed. Checks only the STABLE, non-vendor-stomped
     * controls — the CPU governor (the actual field-reported "governor leak" bug) and the vendor fan mode —
     * comparing each to the value just restored. Returns a compact miss description, or null if the device
     * matches the captured pre-game state.
     *
     * Deliberately EXCLUDED to avoid false positives: the CPU/GPU `scaling_max` clock caps (the vendor perflock
     * re-pins them within a tick, so a divergence there isn't a PULSE restore bug) and the refresh rate (its
     * dual-panel readback can lag a framework recompute — recorded in the XITION line for context but not a
     * hard trigger until on-device timing is calibrated). A null readback = "couldn't read" = skipped, never a
     * false miss.
     */
    /** The fan mode a restore writes for [restore] (null = none) — the pure SnapshotFanRestore rule. */
    private suspend fun snapshotFanToWrite(restore: PerAppRestoreState): Int? =
        com.kei.pulse.model.SnapshotFanRestore.modeToWrite(
            snapshotFan = restore.fanMode,
            managedFanMode = container.settingsStorage.settings.first().managedFanMode,
            releaseMode = DeviceProfiles.forSoc(container.repository.socModel()).fanReleaseMode,
        )

    /** [miss] = the compact mismatch description (null = matched); [readbacks] = how many reads came back at all. */
    private data class RestoreVerify(val miss: String?, val readbacks: Int)

    private suspend fun verifyRestore(restore: PerAppRestoreState): RestoreVerify {
        val misses = mutableListOf<String>()
        var readbacks = 0
        restore.governor?.let { want ->
            // EVERY CPU policy: a governor write that reached only policy 0 used to verify ok=true (2026-11-14).
            val got = ensurePolicies().filterNot { it.isGpu }.associate { it.id to governorController.readGovernor(it) }
            if (got.values.any { it != null }) readbacks++
            misses += com.kei.pulse.model.GovernorTruth.misses(want, got)
        }
        // Verify the fan only against what the restore actually wrote (a passthrough capture is left to the
        // arbiter, so comparing against the raw 6 would be a false miss).
        snapshotFanToWrite(restore)?.let { want ->
            val got = fanController.readMode()
            if (got != null) readbacks++
            if (got != null && got != want) misses += "fan:$got!=$want"
        }
        // The GPU floor is PULSE's own 444-locked node (the vendor cannot re-pin it), so it is as stable a
        // readback as the governor — and it is the control GitHub #24 found stranded after every exit.
        container.repository.gpuFloorMiss(container.repository.ambientFloors())?.let { misses += it }
        return RestoreVerify(misses.takeIf { it.isNotEmpty() }?.joinToString(","), readbacks)
    }

    /**
     * Compact "what was restored" summary for the XITION exit line (governor value elided — see verifyRestore).
     * The fan shows the mode the restore actually WROTE; "fan=kept" = captured but deliberately not written (PULSE's
     * own fan mode carries on). It used to print the captured value either way, so a line said "fan=4" for an exit
     * that wrote nothing (2026-11-26).
     */
    private suspend fun restoreSummary(r: PerAppRestoreState): String = buildList {
        r.reapplyTierOrNull?.let { add("tier-reapplied=${it.label.replace(' ', '_')}") }
            ?: run { if (r.values.isNotEmpty()) add("clocks") }
        r.activeTierLabel?.let { add("tier=${it.replace(' ', '_')}") }
        if (r.fanMode != null) add(snapshotFanToWrite(r)?.let { "fan=$it" } ?: "fan=kept")
        r.refreshRateHz?.let { add("rr=$it") }
        r.governor?.let { add("gov") }
    }.joinToString("+").ifEmpty { "nothing" }

    /** Human/host-readable label of what a foreground bind applied, for the XITION enter line. */
    private fun enterBindLabel(config: PerAppConfig?): String = when {
        config == null -> "global-AutoTDP"
        PerAppConfig.isAuto(config.profileBinding) -> "AutoTDP"
        com.kei.pulse.model.StockBinding.isStock(config.profileBinding) -> "stock(no-tune)"
        else -> PerAppConfig.tierFromBinding(config.profileBinding)?.label?.replace(' ', '_')
            ?: config.profileBinding?.let { "profile:$it" }
            ?: "extras-only"
    }

    /**
     * The name an app shows under its icon, for notices about a profile saved without one ("Loop Hero", not
     * "com.playdigious.loophero"); the package id when it can't be read.
     */
    private fun installedAppName(pkg: String): String = runCatching {
        packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString()
    }.getOrNull()?.takeIf { it.isNotBlank() } ?: pkg

    /**
     * Show a switch notice as the themed banner (top-centre, below the Compact overlay strip when it shows), or as
     * the plain toast when PULSE can't draw over other apps.
     */
    private suspend fun announce(banner: com.kei.pulse.model.SwitchBanner) {
        // Not over PULSE's own screen: opening PULSE from a game showed "Back to …" on top of the page that already
        // shows the state (Nova, 2026-11-26).
        if (uiInForeground) return
        val settings = container.settingsStorage.settings.first()
        val density = resources.displayMetrics.density
        // Keep clear of the on-screen display where it is OR is about to be: a game starting shows both at once,
        // before the overlay has been measured (the banner sat on the Compact strip, Odin 3, 2026-11-26).
        val spot = com.kei.pulse.model.BannerPlacement.place(
            screenW = overlay.screenWidthPx(),
            bannerW = (com.kei.pulse.overlay.SwitchBannerOverlay.MAX_WIDTH_DP * density).toInt(),
            bannerH = (com.kei.pulse.overlay.SwitchBannerOverlay.HEIGHT_DP * density).toInt(),
            gap = (BANNER_TOP_GAP_DP * density).toInt(),
            osd = runCatching { overlay.plannedBoxPx(settings) }.getOrNull(),
        )
        val shown = runCatching { switchBanner.show(banner, settings, spot) }.getOrDefault(false)
        if (!shown) showToast(banner.toastText())
    }

    private fun showToast(message: String) {
        Handler(Looper.getMainLooper()).post {
            Toast.makeText(applicationContext, message, Toast.LENGTH_SHORT).show()
        }
    }

    private fun updateNotification(text: String) {
        getSystemService<NotificationManager>()?.notify(NOTIFICATION_ID, buildNotification(text))
    }

    private fun createNotificationChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Per-game profiles",
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            setShowBadge(false)
            description = "Keeps PULSE ready to apply a game's profile when you open it."
        }
        getSystemService<NotificationManager>()?.createNotificationChannel(channel)
    }

    private fun buildNotification(
        contentText: String = "Ready to apply your games' profiles.",
    ) =
        NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_tile_pulse)
            .setContentTitle("PULSE")
            .setContentText(contentText)
            .setOngoing(true)
            .setShowWhen(false)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(
                PendingIntent.getActivity(
                    this,
                    0,
                    Intent(this, MainActivity::class.java),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                ),
            )
            // In-game entry point to (un)lock the overlay for repositioning — works from the
            // notification shade, which is reachable over full-screen games.
            .addAction(
                NotificationCompat.Action.Builder(
                    R.drawable.ic_tile_pulse,
                    "Move overlay",
                    PendingIntent.getService(
                        this,
                        1,
                        Intent(this, ForegroundAppMonitorService::class.java)
                            .setAction(ACTION_TOGGLE_OVERLAY_LOCK),
                        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                    ),
                ).build(),
            )
            .build()

    companion object {
        /** The switch banner's gap below the top of the screen (or below the Compact overlay strip). */
        private const val BANNER_TOP_GAP_DP = 14

        /** AutoTDP steps (~2 s each) between game-identity checks inside a container app (~10 s). */
        private const val GAME_CHECK_STEPS = 5

        /** A dev cap sweep ends at this CPU/GPU temperature (the held caps skip every thermal rule). */
        private const val SWEEP_ABORT_C = 86

        /** A new game's opening main-cluster cap inside a container app (no knee memory yet), % of max. */
        private const val COLD_START_MAIN_PCT = 70

        /** Thor only: re-derive the bar's frame-target chips every N poll ticks (~3 s) — see [refreshQaFpsOptions]. */
        private const val QA_FPS_REFRESH_TICKS = 3
        private const val CHANNEL_ID = "per_app_profile_monitoring"
        private const val NOTIFICATION_ID = 32
        // Diagnostic AutoTDP logging (adb logcat -s PulseAutoTdp) — on while verifying on-device.
        // NOTE: the diagnostics `cap-not-biting` rule also depends on this (its scaling_max readback lives in
        // logAutoTdp). If you ever set this false, that rule goes dormant — move the readback out first.
        private const val AUTO_DEBUG = true

        /** The per-step AutoTDP re-assert, run as one script file (master plan 1.3). */
        private const val REASSERT_SCRIPT = "autotdp-reassert.sh"
        private const val PRIME_SCRIPT = "prime-limit.sh"
        private const val PRIME_PREFS = "prime_limit"
        private const val PRIME_KEY = "khz"

        /** AutoTDP's own caps must have stood still this many steps (6 s) before the prime limit goes lower. */
        private const val PRIME_QUIET_STEPS = 3
        private const val PRIME_MODE_STEPS = 15

        /** An A/B trigger file older than this at service start is a leftover, not a request (B2). */
        private const val AB_TRIGGER_MAX_AGE_MS = 10 * 60_000L
        /** Backoff step between poll-loop restarts after a throw (×restart count, capped at 6×). */
        private const val POLL_RESTART_BACKOFF_MS = 5_000L
        /**
         * Longest restart backoff step. 3 × 5 s = 15 s stays UNDER the deadman's 20 s stale window, so a
         * restarting loop is never mistaken for a frozen one (a 30 s backoff made the watchdog fire on a
         * live process — 2026-11-14 audit).
         */
        private const val POLL_RESTART_MAX_STEPS = 3
        /** A loop that ran this long before throwing was healthy — its next failure starts the backoff over. */
        private const val POLL_HEALTHY_RUN_MS = 60_000L
        /** Ticks with no temperature reading before a running Custom fan falls back to vendor Smart. */
        private const val FAN_TEMP_MISSING_LIMIT = 5
        /** Unverifiable game-exit restores retried before giving up (each waits for a healthy channel). */
        private const val RESTORE_RETRY_LIMIT = 10
        /** Ticks between retries of an unconfirmed vendor-Smart hand-back. */
        private const val FAN_RELEASE_RETRY_TICKS = 5

        /** How long a "no launcher entry" answer is trusted before it is looked up again. */
        private const val LAUNCHER_NEGATIVE_TTL_MS = 60_000L

        /** AYANEO's stuck-floor restarts this boot ([clearStuckVendorFloor]): kept across process restarts. */
        private const val STUCK_FLOOR_PREFS = "pulse_stuck_floor"
        private const val KEY_FLOOR_BOOT = "boot"
        private const val KEY_FLOOR_RESTARTS = "restarts"
        private const val POLL_INTERVAL_MS = 1_000L
        private const val FAN_SLEW_MS = 300L // smooth-ramp cadence: small steps → smooth & quiet
        private const val FAN_RECHECK_MS = 120L // duty re-check cadence: catch the vendor's game-transition
        // 50% reset fast enough that the re-pin is inaudible (decoupled from the slower ramp above)
        /** THERMAL_BUDGET: how often Android's thermal headroom forecast is read (the API returns NaN when called more often). */
        private const val HEADROOM_PERIOD_MS = 10_000L

        /** …and how far ahead it forecasts (s). */
        private const val HEADROOM_FORECAST_SEC = 10

        // Per-app draw is only counted above this load — idle/menu (≈1-2%) is frozen out so it can't poison
        // the average; real play (CPU/GPU load ~15-50%) clears it easily.
        private const val MIN_ACTIVE_LOAD_PERCENT = 12
        const val ACTION_TOGGLE_OVERLAY_LOCK = "com.kei.pulse.action.TOGGLE_OVERLAY_LOCK"

        /** How long a drag must rest before its place is saved. */
        private const val OVERLAY_PLACE_SAVE_MS = 300L

        private val overlayUnlockedState = kotlinx.coroutines.flow.MutableStateFlow(false)

        /** True while the overlay is unlocked to be moved (Settings shows "Lock it now" then). */
        val overlayUnlocked: kotlinx.coroutines.flow.StateFlow<Boolean> = overlayUnlockedState

        /**
         * Unlock the overlay to move it ([move] = true) or lock it again; PULSE's own Settings calls this. Only a running
         * watcher is asked (a start command would create one without its poll loop); with none there is no overlay.
         */
        fun moveOverlay(move: Boolean) {
            val svc = running()
            if (svc == null) {
                com.kei.pulse.data.PulseLog.w("PulseOverlay", "move: no running watcher, nothing to ${if (move) "unlock" else "lock"}")
                return
            }
            svc.serviceScope.launch { svc.setOverlayLocked(!move, "settings", forNextShow = true) }
        }

        /**
         * True while PULSE's own UI is on screen (set by MainActivity onResume/onPause). The OSD must never draw
         * over PULSE itself — but the usage-events foreground probe reports the LATEST `ACTIVITY_RESUMED`, which
         * becomes the IME/keyboard package the moment a text field is focused in our settings, so PULSE no
         * longer reads as "foreground" and the OSD leaked over our own UI. This lifecycle flag is authoritative:
         * if our Activity is resumed, treat the foreground as neutral regardless of any transient on top of us.
         */
        @Volatile var uiInForeground = false

        /** The running watcher, if there is one (weak: the Quick Settings tile outlives it). */
        @Volatile private var live: java.lang.ref.WeakReference<ForegroundAppMonitorService>? = null

        private fun running(): ForegroundAppMonitorService? = live?.get()?.takeIf { it.pollJob?.isActive == true }

        /** A game is being tuned right now, or was left and isn't handed back yet. */
        fun gameBound(): Boolean = running()?.boundPackage != null

        /**
         * Set the GLOBAL mode from outside the app's own screens (the Quick Settings tile and its panel). Through the
         * running watcher when there is one — it owns the game's session and what leaving the game restores — else
         * straight to the device, as the main app does. PULSE off = nothing is written.
         */
        suspend fun setGlobalMode(context: Context, mode: TilePlan.Mode, from: String = "tile"): TilePlan.Outcome {
            val app = context.applicationContext
            val container = AppContainer(app)
            val before = container.settingsStorage.settings.first()
            if (!before.pulseEnabled) return TilePlan.Outcome.FAILED
            val watcher = running()
            val outcome = watcher?.applyTileMode(mode) ?: setModeWithoutWatcher(app, container, mode)
            // Nothing reached the device: the saved mode must not claim it did.
            if (outcome == TilePlan.Outcome.FAILED) {
                container.settingsStorage.persistGlobalMode(before.autoTdpDefaultEnabled, before.activeTierLabel)
            }
            val line = "$from ${mode.name} ${if (watcher != null) "via watcher" else "direct"} outcome=$outcome"
            if (outcome == TilePlan.Outcome.FAILED) {
                com.kei.pulse.data.PulseLog.e("PulseXition", line)
            } else {
                com.kei.pulse.data.PulseLog.i("PulseXition", line)
            }
            return outcome
        }

        private suspend fun setModeWithoutWatcher(context: Context, container: AppContainer, mode: TilePlan.Mode): TilePlan.Outcome {
            mode.tier?.let { tier ->
                container.settingsStorage.persistGlobalMode(autoTdp = false, tierLabel = tier.label)
                return settleTier(container, tier, container.repository.applyAmbientTier(tier).isSuccess)
            }
            container.settingsStorage.persistGlobalMode(autoTdp = true, tierLabel = null)
            val opened = container.repository.releaseForAutoTdp().isSuccess
            // Android may refuse a start from the background; opening PULSE then starts it.
            val started = runCatching { start(context) }
                .onFailure { com.kei.pulse.data.PulseLog.e("PulseXition", "tile: the watcher could not be started", it) }
                .isSuccess
            return if (opened && started) TilePlan.Outcome.APPLIED else TilePlan.Outcome.FAILED
        }

        /**
         * After a tier's apply: make the saved side-control flags say what the device now holds. Custom with nothing
         * saved yet has nothing to write: only the tier moves, as in the main app.
         */
        private suspend fun settleTier(container: AppContainer, tier: PowerTier, applied: Boolean): TilePlan.Outcome = when {
            applied -> {
                container.settingsStorage.persistAmbientTier(tier)
                TilePlan.Outcome.APPLIED
            }
            tier == PowerTier.CUSTOM && !container.repository.hasSavedCustom() -> {
                container.settingsStorage.persistActiveTierLabel(tier.label)
                TilePlan.Outcome.NOTHING_SAVED
            }
            else -> TilePlan.Outcome.FAILED
        }

        /** Whether the tile's panel is over the game; the frames counted then are its own, not the game's. */
        internal val tilePanel = com.kei.pulse.model.PanelPause()

        /**
         * The tile's panel is in front on [displayId] (null = unknown). Only on the main screen does it cover the game:
         * on the Thor's second screen the game runs on, so it is still counted and the overlay stays.
         */
        fun tilePanelShown(displayId: Int?) {
            if (!ForegroundClassifier.uiCoversForeground(displayId)) return
            tilePanel.opened()
            live?.get()?.overlay?.setCovered(true)
        }

        fun tilePanelGone() {
            tilePanel.closed(android.os.SystemClock.elapsedRealtime())
            live?.get()?.overlay?.setCovered(false)
        }

        /** The tile panel's frame target: the global one, pushed to a running session that follows it. True = there is a session. */
        suspend fun setGlobalFpsTarget(context: Context, fps: Int): Boolean {
            AppContainer(context.applicationContext).settingsStorage.persistAutoTdpFpsTarget(fps)
            return pushGlobal("target $fps", QuickAccessScope.GlobalPerfField.FPS)
        }

        /** The tile panel's bias: the global one, pushed the same way. */
        suspend fun setGlobalBias(context: Context, bias: AutoTdpBias): Boolean {
            AppContainer(context.applicationContext).settingsStorage.persistAutoTdpBias(bias)
            return pushGlobal("bias ${bias.name}", QuickAccessScope.GlobalPerfField.BIAS)
        }

        private suspend fun pushGlobal(what: String, field: QuickAccessScope.GlobalPerfField): Boolean {
            val watcher = running()
            watcher?.repushGlobalAutoTdp(field)
            val session = watcher?.autoTdpPackage
            com.kei.pulse.data.PulseLog.i("PulseXition", "tile $what (global) session=${session ?: "-"}")
            return session != null
        }

        fun hasUsageAccess(context: Context): Boolean {
            val appOps = context.getSystemService<AppOpsManager>() ?: return false
            val mode = appOps.unsafeCheckOpNoThrow(
                AppOpsManager.OPSTR_GET_USAGE_STATS,
                Process.myUid(),
                context.packageName,
            )
            return mode == AppOpsManager.MODE_ALLOWED
        }

        fun start(context: Context) {
            ContextCompat.startForegroundService(
                context,
                Intent(context, ForegroundAppMonitorService::class.java),
            )
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, ForegroundAppMonitorService::class.java))
        }
    }
}
