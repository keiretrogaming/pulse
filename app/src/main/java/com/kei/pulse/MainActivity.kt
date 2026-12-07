package com.kei.pulse

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.hardware.display.DisplayManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Display
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import com.kei.pulse.appwatch.ForegroundAppMonitorService
import com.kei.pulse.overlay.PerformanceOverlay
import com.kei.pulse.sleep.SleepProfileMonitorService
import com.kei.pulse.tile.QuickSettingsTileAddResult
import com.kei.pulse.tile.QuickSettingsTilePrompt
import com.kei.pulse.tile.QuickSettingsTileRefresher
import com.kei.pulse.ui.FanCurveEditorBindings
import com.kei.pulse.ui.MainTunerScreen
import com.kei.pulse.ui.v2.NavDest
import com.kei.pulse.ui.PerAppScreen
import com.kei.pulse.ui.SettingsScreen
import com.kei.pulse.ui.TunerViewModel
import com.kei.pulse.ui.theme.LocalThermalHeat
import com.kei.pulse.ui.theme.PulseTheme
import com.kei.pulse.ui.theme.heatForTier
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    private val container by lazy { AppContainer(this) }
    private val viewModel by viewModels<TunerViewModel> {
        TunerViewModel.factory(
            repository = container.repository,
            settingsStorage = container.settingsStorage,
            perAppConfigStorage = container.perAppConfigStorage,
            refreshRateController = container.refreshRateController,
        )
    }
    private val exportProfilesLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        uri?.let(::exportProfilesToUri)
    }
    private val importProfilesLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        uri?.let(::importProfilesFromUri)
    }
    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) {
        lifecycleScope.launch {
            val settings = container.settingsStorage.settings.first()
            if (settings.sleepProfileEnabled) {
                SleepProfileMonitorService.start(this@MainActivity)
            }
        }
    }
    private val perAppNotificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) {
        // Enable regardless of the grant — the watcher works without notifications; the user
        // just won't see switch notices if they declined.
        viewModel.setPerAppEnabled(true) {
            ForegroundAppMonitorService.start(this)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        maybeRequestQuickSettingsTileOnFirstRun()
        maybePromptBatteryExemption()
        lifecycleScope.launch { QuickSettingsTileRefresher.followSettings(this@MainActivity, container) }

        setContent {
            val settings = viewModel.settings.collectAsStateWithLifecycle().value
            PulseTheme(settings = settings) {
                // Fit the 2.0 layout to this screen (the Odin 3 / Portal draw it at 0.87).
                com.kei.pulse.ui.v2.AdaptiveUiScale {
                Surface {
                    val state = viewModel.state.collectAsStateWithLifecycle().value
                    val activeTier = viewModel.activeTier.collectAsStateWithLifecycle().value
                    val fanMode = viewModel.fanMode.collectAsStateWithLifecycle().value
                    val customFanSupported = viewModel.customFanSupported.collectAsStateWithLifecycle().value
                    val fanCalibrating = viewModel.fanCalibrating.collectAsStateWithLifecycle().value
                    val nativeDisplay = viewModel.nativeDisplay.collectAsStateWithLifecycle().value
                    val resolutionScale = viewModel.resolutionScale.collectAsStateWithLifecycle().value
                    val governor = viewModel.governor.collectAsStateWithLifecycle().value
                    val refreshRate = viewModel.refreshRate.collectAsStateWithLifecycle().value
                    val gpuFloorPercent = viewModel.gpuFloorPercent.collectAsStateWithLifecycle().value
                    val cpuFloorPercent = viewModel.cpuFloorPercent.collectAsStateWithLifecycle().value
                    val powerTargetEnabled = viewModel.powerTargetEnabled.collectAsStateWithLifecycle().value
                    val powerTargetPercent = viewModel.powerTargetPercent.collectAsStateWithLifecycle().value
                    val powerTargetCpuOnly = viewModel.powerTargetCpuOnly.collectAsStateWithLifecycle().value
                    val gpuLocked = viewModel.gpuLocked.collectAsStateWithLifecycle().value
                    val primeCoreBoostLimited = viewModel.primeCoreBoostLimited.collectAsStateWithLifecycle().value
                    val autoTdpEnabled = viewModel.autoTdpDefault.collectAsStateWithLifecycle().value
                    val autoTdpFpsTarget = viewModel.autoTdpFpsTarget.collectAsStateWithLifecycle().value
                    val autoTdpAggressivePark = viewModel.autoTdpAggressivePark.collectAsStateWithLifecycle().value
                    val autoTdpBias = viewModel.autoTdpBias.collectAsStateWithLifecycle().value
                    val estimatedPeakW = viewModel.estimatedPeakW.collectAsStateWithLifecycle().value
                    var showSettings by rememberSaveable { mutableStateOf(false) }
                    var showPerApps by rememberSaveable { mutableStateOf(false) }
                    var showDevice by rememberSaveable { mutableStateOf(false) }
                    val devicePage = remember { com.kei.pulse.ui.v2.DevicePageState() }
                    var devicePageSeen by remember { mutableStateOf(com.kei.pulse.data.DevicePageSeen.read(this@MainActivity)) }
                    // The watcher writes the newest self-check finding from its own context, so re-read on
                    // every entry into Settings: a finding that arrived (or cleared) during a game must be
                    // current. Deliberately NOT rememberSaveable — a stale value surviving process death
                    // would advertise a fault that may already be resolved.
                    var latestAnomaly by remember { mutableStateOf<String?>(null) }
                    LaunchedEffect(showSettings) {
                        if (showSettings) {
                            latestAnomaly = com.kei.pulse.data.LatestAnomalyStore.read(this@MainActivity)
                        }
                    }
                    val perAppEnabled = viewModel.perAppEnabled.collectAsStateWithLifecycle().value
                    val perAppConfigs = viewModel.perAppConfigs.collectAsStateWithLifecycle().value
                    val perGameCount = com.kei.pulse.ui.rememberInstalledGames(perAppConfigs)
                    val perAppSwitchNotices = viewModel.perAppSwitchNotices.collectAsStateWithLifecycle().value

                    // Existing per-app bindings must engage on launch even if the master toggle was never
                    // flipped — the watcher self-stops if nothing needs it. (Per-app comes first.)
                    LaunchedEffect(perAppConfigs.isNotEmpty()) {
                        if (perAppConfigs.isNotEmpty() &&
                            ForegroundAppMonitorService.hasUsageAccess(this@MainActivity)
                        ) {
                            ForegroundAppMonitorService.start(this@MainActivity)
                        }
                    }

                    // System / controller back navigates out of sub-screens instead of exiting.
                    BackHandler(enabled = showPerApps || showSettings || showDevice) {
                        when {
                            showPerApps -> showPerApps = false
                            showSettings -> showSettings = false
                            else -> showDevice = false
                        }
                    }

                    // Which Settings category opens: the rail opens the top one; the Tune screen's RGB "Edit" opens
                    // Joystick RGB directly.
                    var settingsCategory by rememberSaveable { mutableStateOf(com.kei.pulse.ui.v2.SettingsCategory.GENERAL) }
                    var settingsScrollToRgb by rememberSaveable { mutableStateOf(false) }
                    val navigate: (NavDest) -> Unit = { dest ->
                        if (dest == NavDest.SETTINGS) {
                            settingsCategory = com.kei.pulse.ui.v2.SettingsCategory.GENERAL
                            settingsScrollToRgb = false
                        }
                        showPerApps = dest == NavDest.GAMES
                        showSettings = dest == NavDest.SETTINGS
                        showDevice = dest == NavDest.DEVICE
                        if (dest == NavDest.DEVICE) {
                            if (!devicePageSeen) {
                                devicePageSeen = true
                                com.kei.pulse.data.DevicePageSeen.markSeen(this@MainActivity)
                            }
                        } else {
                            devicePage.reset()
                        }
                    }
                    val linked = state.isPServerAvailable && state.policies.isNotEmpty()
                    // Controller: L1 / R1 step through the rail's pages (wrapping, like the Quick Access bar's tabs).
                    // D-pad focus, A and B are Android's own (A = select, B = back). On the Device page Y opens the
                    // spec sheet, and inside it L1 / R1 change section instead.
                    val currentDest = when {
                        showPerApps -> NavDest.GAMES
                        showSettings -> NavDest.SETTINGS
                        showDevice -> NavDest.DEVICE
                        else -> NavDest.TUNE
                    }
                    DisposableEffect(currentDest) {
                        onShoulderButton = { step ->
                            navigate(NavDest.entries[com.kei.pulse.overlay.QuickAccessNav.moveTab(currentDest.ordinal, step, NavDest.entries.size)])
                        }
                        onPageKey = if (currentDest == NavDest.DEVICE) devicePage::onKey else null
                        onDispose {
                            onShoulderButton = null
                            onPageKey = null
                        }
                    }
                    // One frame for the three pages (the rail keeps focus and its battery across page changes),
                    // and one telemetry poll for the rail battery and the Tune page.
                    val batteryWh = viewModel.perAppBatteryWh.collectAsStateWithLifecycle().value
                    val live = com.kei.pulse.ui.v2.rememberLiveTelemetry(viewModel::readTelemetry, batteryWh)
                    CompositionLocalProvider(LocalThermalHeat provides heatForTier(activeTier)) {
                    com.kei.pulse.ui.v2.PulsePages(
                        selected = currentDest,
                        onNavigate = navigate,
                        linked = linked,
                        railFooter = { com.kei.pulse.ui.v2.LiveRailBattery(live) },
                        badges = if (devicePageSeen) emptySet() else setOf(NavDest.DEVICE),
                        device = {
                            com.kei.pulse.ui.v2.DevicePage(
                                state = devicePage,
                                readFixed = {
                                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                        com.kei.pulse.data.DeviceInfoReader.readFixed(this@MainActivity)
                                    }
                                },
                                readLive = { displays ->
                                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                        com.kei.pulse.data.DeviceInfoReader.readLive(
                                            this@MainActivity, displays, live.snap.cpuTempC, live.snap.gpuTempC,
                                        )
                                    }
                                },
                            )
                        },
                        games = {
                        PerAppScreen(
                            configs = perAppConfigs,
                            learnedPackages = viewModel.autoTdpLearnedPackages.collectAsStateWithLifecycle().value,
                            profiles = state.displayProfiles,
                            batteryCapacityWh = batteryWh,
                            fpsOptions = viewModel.autoTdpFpsOptions.collectAsStateWithLifecycle().value,
                            refreshRateOptions = viewModel.refreshRateOptions.collectAsStateWithLifecycle().value,
                            refreshRateModes = viewModel.refreshRateModes,
                            defaultFpsTarget = autoTdpFpsTarget,
                            defaultAggressivePark = autoTdpAggressivePark,
                            onSaveConfig = ::onSavePerAppConfig,
                            onRemoveConfig = viewModel::removePerAppConfig,
                            overlayOverrides = viewModel.overlayOverrides.collectAsStateWithLifecycle().value,
                            onSetOverlayOverride = viewModel::setOverlayOverride,
                            onBack = { showPerApps = false },
                        )
                        },
                        settings = {
                        SettingsScreen(
                            settings = settings,
                            onBack = { showSettings = false },
                            onPulseEnabledChange = ::onPulseMasterToggle,
                            onRgbModeChange = ::onRgbModeSelected,
                            onRgbManualTargetChange = viewModel::setRgbManualTarget,
                            onRgbManualStickChange = ::onRgbManualStickChanged,
                            onColorSourceChange = viewModel::setColorSource,
                            onThemeChange = viewModel::setThemeId,
                            onAccentColorChange = viewModel::setAccentColor,
                            onTileTapBehaviorChange = { behavior ->
                                viewModel.setTileTapBehavior(behavior) {
                                    QuickSettingsTileRefresher.requestUpdate(this@MainActivity)
                                }
                            },
                            onApplyLastProfileOnBootChange = viewModel::setApplyLastProfileOnBoot,
                            onDetailedLoggingChange = viewModel::setDetailedLogging,
                            onShareDiagnostics = ::shareDiagnostics,
                            latestAnomaly = latestAnomaly,
                            sleepProfileOptions = state.displayProfiles,
                            onSleepProfileEnabledChange = { enabled ->
                                val profileId = settings.sleepProfileId
                                    ?: state.displayProfiles.firstOrNull()?.id
                                viewModel.configureSleepProfile(enabled, profileId) {
                                    if (enabled) {
                                        startSleepProfileMonitor()
                                    } else {
                                        SleepProfileMonitorService.stop(this@MainActivity)
                                    }
                                }
                            },
                            onSleepProfileChange = viewModel::setSleepProfile,
                            onResetProfiles = viewModel::resetProfilesToDefault,
                            onExportProfiles = {
                                exportProfilesLauncher.launch("pulse-profiles.json")
                            },
                            onImportProfiles = {
                                importProfilesLauncher.launch(arrayOf("application/json", "text/*"))
                            },
                            onRequestAddQuickSettingsTile = {
                                requestQuickSettingsTile(showResultToast = true)
                            },
                            canRequestAddQuickSettingsTile = QuickSettingsTilePrompt.isSupported,
                            isQuickSettingsTileAdded = settings.isQuickSettingsTileAdded,
                            perAppEnabled = perAppEnabled,
                            perAppConfiguredCount = perGameCount,
                            onPerAppEnabledChange = ::setPerAppProfilesEnabled,
                            // Back from there returns to Profiles, where the button is.
                            onOpenPerApps = {
                                settingsCategory = com.kei.pulse.ui.v2.SettingsCategory.PROFILES
                                settingsScrollToRgb = false
                                showPerApps = true
                            },
                            perAppSwitchNotices = perAppSwitchNotices,
                            onPerAppSwitchNoticesChange = viewModel::setPerAppSwitchNotices,
                            overlayEnabled = settings.overlayEnabled,
                            overlayPreset = settings.overlayPreset,
                            overlayElements = settings.overlayElements,
                            overlayOpacity = settings.overlayOpacity,
                            overlayScalePercent = com.kei.pulse.model.OverlayScale.of(settings, settings.overlayPreset),
                            onOverlayScaleChange = { percent -> viewModel.setOverlayScale(settings.overlayPreset, percent) },
                            onOverlayEnabledChange = ::setOverlayEnabled,
                            onOverlayProfiledOnlyChange = viewModel::setOverlayProfiledAppsOnly,
                            onOverlayPresetChange = viewModel::setOverlayPreset,
                            onOverlayElementToggle = viewModel::setOverlayElement,
                            onOverlayOpacityChange = viewModel::setOverlayOpacity,
                            onQuickAccessChange = ::setQuickAccessEnabled,
                            onQuickAccessShowHandleChange = viewModel::setQuickAccessShowHandle,
                            onSetQuickAccessCombo = viewModel::captureQuickAccessCombo,
                            onClearQuickAccessCombo = viewModel::clearQuickAccessCombo,
                            capturingCombo = viewModel.capturingCombo.collectAsStateWithLifecycle().value,
                            initialCategory = settingsCategory,
                            scrollToRgb = settingsScrollToRgb,
                        )
                        },
                        tune = {
                        MainTunerScreen(
                            state = state,
                            sleepProfileId = settings.sleepProfileId.takeIf { settings.sleepProfileEnabled },
                            onApplyProfile = viewModel::applyProfile,
                            onApplyCurrent = { tunerState ->
                                viewModel.applyCurrent(tunerState) {
                                    QuickSettingsTileRefresher.requestUpdate(this@MainActivity)
                                }
                            },
                            onCreateProfile = viewModel::createUserProfile,
                            onUpdateProfile = viewModel::updateProfile,
                            onDeleteProfile = viewModel::deleteProfile,
                            onMoveProfile = viewModel::moveProfile,
                            onOpenSettings = { showSettings = true },
                            onRefreshLiveValues = viewModel::refreshLiveState,
                            estimatedPeakW = estimatedPeakW,
                            onStatusMessageShown = viewModel::consumeStatusMessage,
                            onErrorMessageShown = viewModel::consumeErrorMessage,
                            activeTier = activeTier,
                            tierNotApplied = viewModel.tierNotApplied.collectAsStateWithLifecycle().value,
                            usageAccessMissing = com.kei.pulse.appwatch.WatcherActivation.usageAccessMissing(
                                perAppEnabled = perAppEnabled,
                                hasPerAppConfigs = perAppConfigs.isNotEmpty(),
                                settings = settings,
                                hasUsageAccess = usageAccessGranted.value,
                            ),
                            onGrantUsageAccess = {
                                startActivity(android.content.Intent(android.provider.Settings.ACTION_USAGE_ACCESS_SETTINGS))
                            },
                            overlayPermissionMissing = com.kei.pulse.appwatch.WatcherActivation.overlayPermissionMissing(
                                settings = settings,
                                canDrawOverlays = overlayPermissionGranted.value,
                            ),
                            onGrantOverlayPermission = {
                                runCatching {
                                    startActivity(
                                        android.content.Intent(
                                            android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                            android.net.Uri.parse("package:$packageName"),
                                        ),
                                    )
                                }
                            },
                            untestedDevice = viewModel.untestedDevice,
                            fanMode = fanMode,
                            fanCurveEditor = if (customFanSupported) {
                                FanCurveEditorBindings(
                                    curve = settings.fanCurve,
                                    responseStep = settings.fanResponseStep,
                                    bias = settings.fanBias,
                                    smartEnabled = settings.fanSmartEnabled,
                                    targetTempC = settings.fanTargetTempC,
                                    calibrating = fanCalibrating,
                                    onCurveChange = ::onFanCurveChanged,
                                    onResponseStepChange = ::onFanResponseStepChanged,
                                    onBiasChange = ::onFanBiasChanged,
                                    onSmartToggle = ::onFanSmartToggled,
                                    onTargetTempChange = ::onFanTargetTempChanged,
                                    onAutocalibrate = ::onAutocalibrateFan,
                                )
                            } else {
                                null
                            },
                            nativeDisplay = nativeDisplay,
                            resolutionScale = resolutionScale,
                            onSelectTier = { tier ->
                                viewModel.applyTier(tier) {
                                    QuickSettingsTileRefresher.requestUpdate(this@MainActivity)
                                }
                            },
                            onSelectFanMode = ::onFanModeSelected,
                            onSelectResolution = viewModel::setResolutionScale,
                            onRefreshSystemControls = viewModel::refreshSystemControls,
                            onSetPolicyValue = viewModel::setPolicyValue,
                            governor = governor,
                            refreshRate = refreshRate,
                            gpuFloorPercent = gpuFloorPercent,
                            onSelectGovernor = viewModel::setGovernor,
                            onSelectRefreshRate = viewModel::setRefreshRate,
                            refreshRateOptions = viewModel.refreshRateOptions.collectAsStateWithLifecycle().value,
                            onSelectGpuFloor = viewModel::setGpuFloorPercent,
                            cpuFloorPercent = cpuFloorPercent,
                            onSelectCpuFloor = viewModel::setCpuFloorPercent,
                            readTelemetry = viewModel::readTelemetry,
                            powerTargetEnabled = powerTargetEnabled,
                            powerTargetPercent = powerTargetPercent,
                            onPowerTargetEnabledChange = viewModel::setPowerTargetEnabled,
                            onPowerTargetPercentChange = viewModel::setPowerTargetPercent,
                            powerTargetCpuOnly = powerTargetCpuOnly,
                            gpuLocked = gpuLocked,
                            onPowerTargetCpuOnlyChange = viewModel::setPowerTargetCpuOnly,
                            onToggleGpuLock = viewModel::setGpuLocked,
                            primeCoreBoostLimited = primeCoreBoostLimited,
                            onTogglePrimeCoreBoostLimit = viewModel::setPrimeCoreBoostLimited,
                            autoTdpEnabled = autoTdpEnabled,
                            onAutoTdpEnabledChange = ::setAutoTdpDefaultEnabled,
                            autoTdpFpsTarget = autoTdpFpsTarget,
                            autoTdpFpsOptions = viewModel.autoTdpFpsOptions.collectAsStateWithLifecycle().value,
                            autoTdpShowWattCaps = viewModel.autoTdpShowWattCaps,
                            onAutoTdpFpsTargetChange = viewModel::setAutoTdpFpsTarget,
                            autoTdpAggressivePark = autoTdpAggressivePark,
                            onAutoTdpAggressiveParkChange = viewModel::setAutoTdpAggressivePark,
                            autoTdpBias = autoTdpBias,
                            onAutoTdpBiasChange = viewModel::setAutoTdpBias,
                            onNavigate = navigate,
                            onLeaveAutoTdpForTier = { tier ->
                                viewModel.leaveAutoTdpForTier(tier) {
                                    QuickSettingsTileRefresher.requestUpdate(this@MainActivity)
                                }
                            },
                            appSettings = settings,
                            pulseEnabled = settings.pulseEnabled,
                            onPulseEnabledChange = ::onPulseMasterToggle,
                            deviceLine = com.kei.pulse.model.DeviceLabel.line(
                                android.os.Build.MODEL,
                                android.os.Build.SOC_MODEL,
                            ),
                            perGameCount = perGameCount,
                            batteryCapacityWh = batteryWh,
                            live = live,
                            readFanDutyPercent = viewModel::readFanDutyPercent,
                            onEditRgb = {
                                navigate(NavDest.SETTINGS)
                                settingsCategory = com.kei.pulse.ui.v2.SettingsCategory.APPEARANCE
                                settingsScrollToRgb = true
                            },
                        )
                        },
                    )
                    }
                }
                }
            }
        }
    }

    /** L1 / R1 page switching, set by the composition while a page is shown. */
    private var onShoulderButton: ((Int) -> Unit)? = null

    /** The shown page's own controller keys (the Device page: Y, and L1 / R1 inside its spec sheet); true = used. */
    private var onPageKey: ((Int) -> Boolean)? = null

    /** Keys whose down the page took, so their up is swallowed too. */
    private val pageKeysDown = mutableSetOf<Int>()

    // L1 / R1 reach the activity because nothing on screen uses them (onKeyDown is the public route for keys the
    // views didn't handle). Returning true also stops Android's own fallback for the shoulder buttons.
    override fun onKeyDown(keyCode: Int, event: android.view.KeyEvent): Boolean {
        val page = onPageKey
        if (page != null && (event.repeatCount > 0 && keyCode in pageKeysDown || event.repeatCount == 0 && page(keyCode))) {
            pageKeysDown += keyCode
            return true
        }
        val step = shoulderStep(keyCode)
        val handler = onShoulderButton
        if (step != 0 && handler != null) {
            if (event.repeatCount == 0) handler(step)
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onKeyUp(keyCode: Int, event: android.view.KeyEvent): Boolean = when {
        pageKeysDown.remove(keyCode) -> true
        shoulderStep(keyCode) != 0 && onShoulderButton != null -> true
        else -> super.onKeyUp(keyCode, event)
    }

    private fun shoulderStep(keyCode: Int): Int = when (keyCode) {
        android.view.KeyEvent.KEYCODE_BUTTON_L1 -> -1
        android.view.KeyEvent.KEYCODE_BUTTON_R1 -> 1
        else -> 0
    }

    // Set when the user flips per-app profiles on without Usage access: we bounce them to the
    // system grant screen and finish enabling automatically when they come back with it granted.
    private var pendingPerAppEnable = false
    /** Re-read on every resume — the user grants (or revokes) Usage Access in system Settings, outside PULSE. */
    private val usageAccessGranted = androidx.compose.runtime.mutableStateOf(true)
    // Re-read in onResume, like usageAccessGranted — returning from the permission page refreshes the banner.
    private val overlayPermissionGranted = androidx.compose.runtime.mutableStateOf(true)

    // Set when the user flips the overlay on without the "display over other apps" permission:
    // we bounce them to the system grant screen and finish enabling when they return with it.
    private var pendingOverlayEnable = false
    private var pendingQuickAccessEnable = false

    // Set when AutoTDP (global default) is flipped on without Usage access — same bounce/return flow.
    private var pendingAutoTdpEnable = false

    /**
     * Hand the on-device evidence to a share sheet. Before this, every durable artifact PULSE writes needed a
     * PC and `adb run-as` to retrieve, so in practice bug reports arrived as prose with the evidence stranded
     * on the device.
     *
     * The empty case gets an explicit message rather than an empty chooser: with detailed logging off and no
     * crash yet there is genuinely nothing to send, and the user needs to be told which switch changes that.
     */
    private fun shareDiagnostics() {
        val intent = com.kei.pulse.data.DiagnosticsShare.buildIntent(this)
        if (intent == null) {
            Toast.makeText(
                applicationContext,
                "Nothing to share yet — turn on Detailed logging, reproduce the issue, then share.",
                Toast.LENGTH_LONG,
            ).show()
            return
        }
        runCatching { startActivity(intent) }.onFailure {
            com.kei.pulse.data.PulseLog.e("PulseWatcher", "diagnostics share failed to launch", it)
            Toast.makeText(applicationContext, "Could not open the share sheet", Toast.LENGTH_SHORT).show()
        }
    }

    private var refreshRateObserver: ContentObserver? = null
    private var displayListener: DisplayManager.DisplayListener? = null

    override fun onStart() {
        super.onStart()
        val mainHandler = Handler(Looper.getMainLooper())
        val obs = object : ContentObserver(mainHandler) {
            override fun onChange(selfChange: Boolean) {
                viewModel.refreshPanelOptions()
                viewModel.refreshSystemControls()
            }
        }
        runCatching {
            contentResolver.registerContentObserver(
                Settings.System.getUriFor("peak_refresh_rate"),
                false,
                obs,
            )
            refreshRateObserver = obs
        }
        val dm = getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager
        if (dm != null) {
            val listener = object : DisplayManager.DisplayListener {
                override fun onDisplayAdded(displayId: Int) = Unit
                override fun onDisplayRemoved(displayId: Int) = Unit
                override fun onDisplayChanged(displayId: Int) {
                    if (displayId == Display.DEFAULT_DISPLAY) {
                        viewModel.refreshPanelOptions()
                        viewModel.refreshSystemControls()
                    }
                }
            }
            dm.registerDisplayListener(listener, mainHandler)
            displayListener = listener
        }
    }

    override fun onStop() {
        refreshRateObserver?.let { runCatching { contentResolver.unregisterContentObserver(it) } }
        refreshRateObserver = null
        displayListener?.let { listener ->
            (getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager)?.unregisterDisplayListener(listener)
        }
        displayListener = null
        super.onStop()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            viewModel.refreshPanelOptions()
            viewModel.refreshSystemControls()
        }
    }

    override fun onResume() {
        super.onResume()
        // PULSE's UI is on screen — the OSD must never draw over it (a focused text field makes the foreground
        // probe report the keyboard's package, which used to leak the OSD over our own settings). Only on the
        // MAIN display: on the Thor, PULSE open on Screen-2 must not hide the game on the main panel. (Moving
        // between displays relaunches this activity — no configChanges — so onResume re-reads the display.)
        ForegroundAppMonitorService.uiInForeground = com.kei.pulse.appwatch.ForegroundClassifier.uiCoversForeground(
            runCatching { display?.displayId }.getOrNull(),
        )
        // The Thor's panel ceiling can move while PULSE is away (vendor tile / dual-screen assistant) — the fps and
        // refresh chips must match what the engine will honor (off-main; see TunerViewModel.refreshPanelOptions).
        viewModel.refreshPanelOptions()
        viewModel.refreshSystemControls()
        usageAccessGranted.value = ForegroundAppMonitorService.hasUsageAccess(this)
        overlayPermissionGranted.value = android.provider.Settings.canDrawOverlays(this)
        if (pendingPerAppEnable) {
            pendingPerAppEnable = false
            if (ForegroundAppMonitorService.hasUsageAccess(this)) {
                Toast.makeText(applicationContext, "Per-game profiles enabled", Toast.LENGTH_SHORT).show()
                enablePerAppProfiles()
            }
        }
        if (pendingOverlayEnable) {
            pendingOverlayEnable = false
            if (PerformanceOverlay.hasPermission(this)) {
                if (ForegroundAppMonitorService.hasUsageAccess(this)) {
                    enableOverlay()
                    Toast.makeText(applicationContext, "Overlay enabled", Toast.LENGTH_SHORT).show()
                } else {
                    // Overlay permission is in; the OSD also needs Usage access to know the foreground app.
                    pendingOverlayEnable = true
                    startActivity(android.content.Intent(android.provider.Settings.ACTION_USAGE_ACCESS_SETTINGS))
                    Toast.makeText(
                        applicationContext,
                        "The overlay needs Usage access to know which game is on screen. Allow it for PULSE, then come back.",
                        Toast.LENGTH_LONG,
                    ).show()
                }
            }
        }
        if (pendingQuickAccessEnable) {
            pendingQuickAccessEnable = false
            if (PerformanceOverlay.hasPermission(this)) {
                if (ForegroundAppMonitorService.hasUsageAccess(this)) {
                    enableQuickAccess()
                    Toast.makeText(applicationContext, "Quick Access bar enabled", Toast.LENGTH_SHORT).show()
                } else {
                    pendingQuickAccessEnable = true
                    startActivity(android.content.Intent(android.provider.Settings.ACTION_USAGE_ACCESS_SETTINGS))
                    Toast.makeText(
                        applicationContext,
                        "The Quick Access bar needs Usage access to know which game is on screen. Allow it for PULSE, then come back.",
                        Toast.LENGTH_LONG,
                    ).show()
                }
            }
        }
        if (pendingAutoTdpEnable) {
            pendingAutoTdpEnable = false
            if (ForegroundAppMonitorService.hasUsageAccess(this)) {
                Toast.makeText(applicationContext, "AutoTDP enabled", Toast.LENGTH_SHORT).show()
                enableAutoTdpDefault()
            }
        }
    }

    override fun onPause() {
        super.onPause()
        // PULSE left the screen — the OSD may resume over real games again.
        ForegroundAppMonitorService.uiInForeground = false
    }

    private fun setAutoTdpDefaultEnabled(enabled: Boolean) {
        if (!enabled) {
            // The watcher self-stops on its next poll if nothing else (per-app profiles) needs it.
            viewModel.setAutoTdpDefault(false)
            return
        }
        if (!ForegroundAppMonitorService.hasUsageAccess(this)) {
            pendingAutoTdpEnable = true
            startActivity(android.content.Intent(android.provider.Settings.ACTION_USAGE_ACCESS_SETTINGS))
            Toast.makeText(
                applicationContext,
                "AutoTDP needs Usage access to see which game is running. Allow it for PULSE, then come back.",
                Toast.LENGTH_LONG,
            ).show()
            return
        }
        enableAutoTdpDefault()
    }

    private fun enableAutoTdpDefault() {
        viewModel.setAutoTdpDefault(true) {
            ForegroundAppMonitorService.start(this)
        }
    }

    private fun setOverlayEnabled(enabled: Boolean) {
        if (!enabled) {
            viewModel.setOverlayEnabled(false)
            return
        }
        if (!PerformanceOverlay.hasPermission(this)) {
            // "Display over other apps" is a special permission granted only from system settings.
            pendingOverlayEnable = true
            startActivity(
                android.content.Intent(
                    android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:$packageName"),
                ),
            )
            Toast.makeText(
                applicationContext,
                "Allow \"Display over other apps\" for PULSE, then come back",
                Toast.LENGTH_LONG,
            ).show()
            return
        }
        if (!ForegroundAppMonitorService.hasUsageAccess(this)) {
            // The OSD watcher needs Usage access to know which app is in front (and to avoid the
            // launcher). Bounce to the grant screen and finish in onResume.
            pendingOverlayEnable = true
            startActivity(android.content.Intent(android.provider.Settings.ACTION_USAGE_ACCESS_SETTINGS))
            Toast.makeText(
                applicationContext,
                "The overlay needs Usage access to know which game is on screen. Allow it for PULSE, then come back.",
                Toast.LENGTH_LONG,
            ).show()
            return
        }
        enableOverlay()
    }

    /**
     * Master switch. ON resumes management; OFF makes the service hand everything back to manufacturer stock
     * and stop itself. Starting the service on OFF is intentional — it's how the revert gets a root context
     * (the service runs once, reverts, then stopSelf via the pulseEnabled guard in pollLoop).
     */
    private fun onPulseMasterToggle(enabled: Boolean) {
        viewModel.setPulseEnabled(enabled) {
            // Master off handed the joystick lights back (light switch included); turning PULSE on again with an
            // RGB mode picked switches them on again, as picking the mode does.
            if (enabled && viewModel.settings.value.rgbMode != com.kei.pulse.model.RgbMode.OFF) {
                lifecycleScope.launch(kotlinx.coroutines.Dispatchers.IO) {
                    runCatching { com.kei.pulse.data.RgbController(applicationContext).switchLightsOnForPick() }
                }
            }
            ForegroundAppMonitorService.start(this)
            if (enabled) maybePromptBatteryExemption()
        }
    }

    /** RGB joystick LED. Persist the mode and (re)start the watcher so the LED loop engages immediately. */
    private fun onRgbModeSelected(mode: com.kei.pulse.model.RgbMode) {
        viewModel.setRgbMode(mode) {
            // A lit mode switches the joystick lights on, once, now (it used to only recolour them, so with the
            // system switch off they stayed dark). Off is handled by the watcher, which puts the switch back. Not
            // while PULSE is off: nothing would colour them, and master on switches them on itself.
            if (mode != com.kei.pulse.model.RgbMode.OFF && viewModel.settings.value.pulseEnabled) {
                lifecycleScope.launch(kotlinx.coroutines.Dispatchers.IO) {
                    runCatching { com.kei.pulse.data.RgbController(applicationContext).switchLightsOnForPick() }
                }
            }
            ForegroundAppMonitorService.start(this)
        }
    }

    /** Fan card. Apply + remember the mode, then (re)start the watcher so it re-asserts vs the system Fan tile. */
    private fun onFanModeSelected(mode: Int) {
        viewModel.setFanMode(mode) {
            ForegroundAppMonitorService.start(this)
        }
    }

    /** Custom fan curve edited. Persist it and (re)start the watcher so the running controller picks it up now. */
    private fun onFanCurveChanged(curve: com.kei.pulse.model.FanCurve) {
        viewModel.setFanCurve(curve) {
            ForegroundAppMonitorService.start(this)
        }
    }

    /** Custom fan response (slew rate) changed. Persist + (re)start the watcher to engage it immediately. */
    private fun onFanResponseStepChanged(step: Int) {
        viewModel.setFanResponseStep(step) {
            ForegroundAppMonitorService.start(this)
        }
    }

    /** Cooler/Quieter bias changed. Persist + (re)start the watcher so the offset applies immediately. */
    private fun onFanBiasChanged(bias: Int) {
        viewModel.setFanBias(bias) {
            ForegroundAppMonitorService.start(this)
        }
    }

    /** Smart (closed-loop) fan toggled. Persist + (re)start the watcher to switch modes immediately. */
    private fun onFanSmartToggled(enabled: Boolean) {
        viewModel.setFanSmartEnabled(enabled) {
            ForegroundAppMonitorService.start(this)
        }
    }

    /** Smart-mode target temp changed. Persist + (re)start the watcher so the controller retargets now. */
    private fun onFanTargetTempChanged(tempC: Int) {
        viewModel.setFanTargetTemp(tempC) {
            ForegroundAppMonitorService.start(this)
        }
    }

    /** Autocalibrate the Custom fan: sweep + learn the curve, then (re)start the watcher so it retakes the fan. */
    private fun onAutocalibrateFan() {
        viewModel.autocalibrateFan {
            ForegroundAppMonitorService.start(this)
        }
    }

    /** Manual RGB: persist a stick's color + brightness and (re)start the watcher so it applies immediately. */
    private fun onRgbManualStickChanged(stick: com.kei.pulse.model.RgbStick, color: Int, brightness: Float) {
        viewModel.setRgbManualStick(stick, color, brightness) {
            ForegroundAppMonitorService.start(this)
        }
    }

    /** Persist the overlay flag and make sure the watcher service is running to drive it. */
    private fun enableOverlay() {
        viewModel.setOverlayEnabled(true)
        ForegroundAppMonitorService.start(this)
    }

    /**
     * Quick Access bar (experimental) — needs the same two permissions as the OSD (it draws an overlay and
     * reads the foreground app), and must START the watcher when enabled, mirroring [setOverlayEnabled].
     * Without this, flipping the toggle only persisted the flag and the bar never appeared.
     */
    private fun setQuickAccessEnabled(enabled: Boolean) {
        if (!enabled) {
            viewModel.setQuickAccess(false)
            return
        }
        if (!PerformanceOverlay.hasPermission(this)) {
            pendingQuickAccessEnable = true
            startActivity(
                android.content.Intent(
                    android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:$packageName"),
                ),
            )
            Toast.makeText(
                applicationContext,
                "Allow \"Display over other apps\" for PULSE, then come back",
                Toast.LENGTH_LONG,
            ).show()
            return
        }
        if (!ForegroundAppMonitorService.hasUsageAccess(this)) {
            pendingQuickAccessEnable = true
            startActivity(android.content.Intent(android.provider.Settings.ACTION_USAGE_ACCESS_SETTINGS))
            Toast.makeText(
                applicationContext,
                "The Quick Access bar needs Usage access to know which game is on screen. Allow it for PULSE, then come back.",
                Toast.LENGTH_LONG,
            ).show()
            return
        }
        enableQuickAccess()
    }

    private fun enableQuickAccess() {
        viewModel.setQuickAccess(true)
        ForegroundAppMonitorService.start(this)
    }

    private fun setPerAppProfilesEnabled(enabled: Boolean) {
        if (!enabled) {
            viewModel.setPerAppEnabled(false) {
                ForegroundAppMonitorService.stop(this)
            }
            return
        }
        if (!ForegroundAppMonitorService.hasUsageAccess(this)) {
            // The special permission can only be granted from system settings; send the user
            // there and finish enabling in onResume once it's granted.
            pendingPerAppEnable = true
            startActivity(android.content.Intent(android.provider.Settings.ACTION_USAGE_ACCESS_SETTINGS))
            Toast.makeText(
                applicationContext,
                "Per-game profiles need Usage access to know which game is on screen. Allow it for PULSE, then come back.",
                Toast.LENGTH_LONG,
            ).show()
            return
        }
        enablePerAppProfiles()
    }

    private fun enablePerAppProfiles() {
        // The watcher posts switch notices, so ask for the notification permission too (13+).
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            perAppNotificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            return
        }
        viewModel.setPerAppEnabled(true) {
            ForegroundAppMonitorService.start(this)
        }
    }

    /**
     * Persist a per-app binding AND make sure the watcher runs so it actually engages — a saved binding
     * must take priority over the global mode (fixes "Custom still wins" when a per-app AutoTDP binding
     * was set but the watcher wasn't running). Prompts for Usage access if it's missing.
     */
    private fun onSavePerAppConfig(config: com.kei.pulse.model.PerAppConfig) {
        viewModel.savePerAppConfig(config) {
            if (ForegroundAppMonitorService.hasUsageAccess(this)) {
                ForegroundAppMonitorService.start(this)
            } else {
                pendingPerAppEnable = true
                startActivity(android.content.Intent(android.provider.Settings.ACTION_USAGE_ACCESS_SETTINGS))
                Toast.makeText(
                    applicationContext,
                    "Per-game profiles need Usage access to know which game is on screen. Allow it for PULSE, then come back.",
                    Toast.LENGTH_LONG,
                ).show()
            }
        }
    }

    private fun startSleepProfileMonitor() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            return
        }
        SleepProfileMonitorService.start(this)
    }

    private fun maybeRequestQuickSettingsTileOnFirstRun() {
        lifecycleScope.launch {
            val settings = container.settingsStorage.settings.first()
            if (settings.hasPromptedQuickSettingsTile) return@launch

            container.settingsStorage.persistQuickSettingsTilePromptShown()
            if (QuickSettingsTilePrompt.isSupported) {
                requestQuickSettingsTile(showResultToast = false)
            }
        }
    }

    /**
     * One-time prompt: if PULSE is meant to run (master switch on) but isn't exempt from battery
     * optimization, show the system "allow background running" dialog so its persistent watcher (global
     * Fan/RGB, AutoTDP, OSD) isn't throttled in Doze or reclaimed in the background. Asked once (persisted)
     * so it never nags. NB: nothing can survive an explicit force-stop / recents-swipe — this only helps
     * against Doze + background memory reclaim.
     */
    @android.annotation.SuppressLint("BatteryLife") // deliberate: a user-driven persistent tuner watcher
    private fun maybePromptBatteryExemption() {
        lifecycleScope.launch {
            val settings = container.settingsStorage.settings.first()
            val power = getSystemService(android.os.PowerManager::class.java)
            val exempt = power?.isIgnoringBatteryOptimizations(packageName) ?: true
            if (!com.kei.pulse.appwatch.BatteryExemptionPrompt.shouldPrompt(
                    masterEnabled = settings.pulseEnabled,
                    isExempt = exempt,
                    alreadyAsked = settings.batteryOptPromptShown,
                )
            ) {
                return@launch
            }
            container.settingsStorage.persistBatteryOptPromptShown()
            runCatching {
                startActivity(
                    android.content.Intent(
                        android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                        android.net.Uri.parse("package:$packageName"),
                    ),
                )
            }
        }
    }

    private fun requestQuickSettingsTile(showResultToast: Boolean) {
        QuickSettingsTilePrompt.request(this) { result ->
            if (result == QuickSettingsTileAddResult.ADDED || result == QuickSettingsTileAddResult.ALREADY_ADDED) {
                lifecycleScope.launch {
                    container.settingsStorage.persistQuickSettingsTileAdded(true)
                }
            }
            if (!showResultToast) return@request
            Toast.makeText(
                applicationContext,
                result.toToastMessage(),
                Toast.LENGTH_SHORT,
            ).show()
        }
    }

    private fun exportProfilesToUri(uri: Uri) {
        lifecycleScope.launch {
            runCatching {
                val json = viewModel.exportProfilesJson()
                contentResolver.openOutputStream(uri)?.use { outputStream ->
                    outputStream.write(json.toByteArray())
                } ?: error("Unable to open export file")
            }.onSuccess {
                Toast.makeText(applicationContext, "Exported your setups", Toast.LENGTH_SHORT).show()
            }.onFailure { throwable ->
                Toast.makeText(
                    applicationContext,
                    throwable.message ?: "Failed to export your setups",
                    Toast.LENGTH_LONG,
                ).show()
            }
        }
    }

    private fun importProfilesFromUri(uri: Uri) {
        lifecycleScope.launch {
            runCatching {
                val json = contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
                    ?: error("Unable to open import file")
                viewModel.importProfilesJson(json)
            }.onSuccess { importedCount ->
                Toast.makeText(
                    applicationContext,
                    if (importedCount == 1) "Imported 1 setup" else "Imported $importedCount setups",
                    Toast.LENGTH_SHORT,
                ).show()
            }.onFailure { throwable ->
                Toast.makeText(
                    applicationContext,
                    throwable.message ?: "Failed to import setups",
                    Toast.LENGTH_LONG,
                ).show()
            }
        }
    }

    private fun QuickSettingsTileAddResult.toToastMessage(): String {
        return when (this) {
            QuickSettingsTileAddResult.ADDED -> "Quick Settings tile added"
            QuickSettingsTileAddResult.ALREADY_ADDED -> "Quick Settings tile is already added"
            QuickSettingsTileAddResult.NOT_ADDED -> "Quick Settings tile was not added"
            QuickSettingsTileAddResult.UNAVAILABLE -> "Quick Settings tile prompt is unavailable on this device"
            QuickSettingsTileAddResult.ERROR -> "Failed to request Quick Settings tile"
        }
    }
}
