package com.kei.pulse.ui.shots

import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import android.content.pm.ResolveInfo
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.kei.pulse.data.FpsReader
import com.kei.pulse.model.AppSettings
import com.kei.pulse.model.AutoTdpBias
import com.kei.pulse.model.OverlayElement
import com.kei.pulse.model.OverlayPreset
import com.kei.pulse.model.PerAppConfig
import com.kei.pulse.model.PowerTier
import com.kei.pulse.model.RgbMode
import com.kei.pulse.overlay.AutoTdpReadout
import com.kei.pulse.overlay.ClusterReadout
import com.kei.pulse.overlay.OverlayStats
import com.kei.pulse.overlay.QuickAccess
import com.kei.pulse.overlay.QuickAccessContent
import com.kei.pulse.overlay.QuickAccessNavIntent
import com.kei.pulse.overlay.QuickAccessOverlay
import com.kei.pulse.ui.MainTunerScreen
import com.kei.pulse.ui.PerAppScreen
import com.kei.pulse.ui.SettingsScreen
import com.kei.pulse.ui.theme.PulseTheme
import com.kei.pulse.ui.v2.AdaptiveUiScale
import com.kei.pulse.ui.v2.NavDest
import com.kei.pulse.ui.v2.PulseShell
import com.kei.pulse.ui.v2.SettingsCategory
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import org.robolectric.Shadows.shadowOf

/**
 * The screens the screenshot tests and [TextFitTest] draw, set up once so both see exactly the same UI.
 *
 * [DEVICE_QUALIFIERS] is the real handheld size: the Odin 3 and the Odin 3 Portal are 1920 × 1080 px at
 * 369 dpi = 832 × 468 dp (measured with `wm size` / `wm density`). The older shots at 1280 × 720 dp never
 * saw that size, which is how clipped labels reached the device.
 */
object ShotScreens {
    const val DEVICE_QUALIFIERS = "w832dp-h468dp-land-xhdpi"

    private const val ODIN_DENSITY = 369f / 160f

    /** The Quick Access panel width the overlay gives a 1920 px wide, 369 dpi screen (Odin 3 / Portal). */
    val odinPanelWidth: Dp
        get() {
            val px = QuickAccess.widthPx(
                1920,
                QuickAccessOverlay.PANEL_FRACTION,
                (QuickAccessOverlay.PANEL_MIN_DP * ODIN_DENSITY).toInt(),
                (QuickAccessOverlay.PANEL_MAX_DP * ODIN_DENSITY).toInt(),
            )
            return (px / ODIN_DENSITY).dp
        }

    /** The Quick Access panel width on a 1920 px wide screen at [dpi] (the Pocket FIT Elite: 374). */
    fun panelWidthAt(dpi: Float): Dp {
        val d = dpi / 160f
        val px = QuickAccess.widthPx(
            1920,
            QuickAccessOverlay.PANEL_FRACTION,
            (QuickAccessOverlay.PANEL_MIN_DP * d).toInt(),
            (QuickAccessOverlay.PANEL_MAX_DP * d).toInt(),
        )
        return (px / d).dp
    }

    /** The narrowest panel the overlay ever draws (its minimum width). */
    val minPanelWidth: Dp get() = QuickAccessOverlay.PANEL_MIN_DP.dp

    /** The widest panel the overlay ever draws. */
    val maxPanelWidth: Dp get() = QuickAccessOverlay.PANEL_MAX_DP.dp

    /** The Device page ("Under the Hood") with [fixed] as this device's own values. */
    @Composable
    fun DeviceInfo(settings: AppSettings, fixed: com.kei.pulse.model.DeviceSpecs.Fixed) = PulseTheme(settings = settings) {
        AdaptiveUiScale {
            Surface {
                com.kei.pulse.ui.v2.PulsePages(
                    selected = NavDest.DEVICE, onNavigate = {}, linked = true, tune = {}, games = {}, settings = {},
                    device = {
                        com.kei.pulse.ui.v2.DevicePage(
                            androidx.compose.runtime.remember { com.kei.pulse.ui.v2.DevicePageState() },
                            readFixed = { fixed },
                            readLive = { com.kei.pulse.model.DeviceSpecs.Live() },
                        )
                    },
                )
            }
        }
    }

    @Composable
    fun Tune(
        settings: AppSettings,
        autoTdp: Boolean,
        tier: PowerTier = PowerTier.BALANCED,
        onRefreshLiveValues: () -> Unit = {},
        onPulseEnabledChange: (Boolean) -> Unit = {},
        statusMessage: String? = null,
        aggressivePark: Boolean = true,
        onAggressivePark: (Boolean) -> Unit = {},
        /** A tile was tapped: null = AutoTDP. */
        onMode: (PowerTier?) -> Unit = {},
        /** Any control under the mode buttons was changed. */
        onOther: () -> Unit = {},
    ) {
        var i = 0
        PulseTheme(settings = settings) {
            AdaptiveUiScale {
            Surface {
                val read: suspend () -> com.kei.pulse.data.TelemetrySnapshot = {
                    val w = ShotFixtures.drawHistory[i % ShotFixtures.drawHistory.size]
                    i++
                    ShotFixtures.snap.copy(batteryDrawW = w)
                }
                val live = com.kei.pulse.ui.v2.rememberLiveTelemetry(read, 31f)
                com.kei.pulse.ui.v2.PulsePages(
                    selected = NavDest.TUNE,
                    onNavigate = {},
                    linked = true,
                    railFooter = { com.kei.pulse.ui.v2.LiveRailBattery(live) },
                    games = {},
                    settings = {},
                    tune = {
                MainTunerScreen(
                    state = ShotFixtures.state.copy(statusMessage = statusMessage),
                    sleepProfileId = null,
                    onApplyProfile = {}, onApplyCurrent = {}, onCreateProfile = { _, _ -> },
                    onUpdateProfile = { _, _, _ -> }, onDeleteProfile = {}, onMoveProfile = { _, _ -> },
                    onOpenSettings = {}, onRefreshLiveValues = onRefreshLiveValues, onStatusMessageShown = {}, onErrorMessageShown = {},
                    pulseEnabled = settings.pulseEnabled, onPulseEnabledChange = onPulseEnabledChange,
                    activeTier = tier,
                    fanMode = 6, fanCurveEditor = fanEditor(settings), nativeDisplay = null, resolutionScale = 100,
                    onSelectTier = onMode, onLeaveAutoTdpForTier = onMode,
                    onSelectFanMode = {}, onSelectResolution = {}, onRefreshSystemControls = {},
                    onSetPolicyValue = { _, _ -> }, governor = "walt", refreshRate = 120, gpuFloorPercent = 0,
                    onSelectGovernor = { onOther() }, onSelectRefreshRate = { onOther() }, refreshRateOptions = listOf(60, 120),
                    onSelectGpuFloor = {}, cpuFloorPercent = 0, onSelectCpuFloor = {},
                    readTelemetry = read,
                    live = live,
                    estimatedPeakW = 16f,
                    powerTargetEnabled = false, powerTargetPercent = 70, powerTargetCpuOnly = false, gpuLocked = false,
                    onPowerTargetEnabledChange = { onOther() }, onPowerTargetPercentChange = { onOther() },
                    onPowerTargetCpuOnlyChange = { onOther() },
                    onToggleGpuLock = {}, primeCoreBoostLimited = false, onTogglePrimeCoreBoostLimit = {},
                    autoTdpEnabled = autoTdp, onAutoTdpEnabledChange = { onMode(null) }, autoTdpFpsTarget = 60,
                    autoTdpFpsOptions = listOf(30, 40, 60, 120), autoTdpShowWattCaps = true,
                    onAutoTdpFpsTargetChange = {}, autoTdpAggressivePark = aggressivePark, onAutoTdpAggressiveParkChange = onAggressivePark,
                    autoTdpBias = AutoTdpBias.EFFICIENT, onAutoTdpBiasChange = {},
                    appSettings = settings.copy(rgbMode = RgbMode.HEAT),
                    deviceLine = "Odin 3 · Dragonwing Q8",
                    batteryCapacityWh = 31f,
                    readFanDutyPercent = { 46 },
                )
                    },
                )
            }
            }
        }
    }

    /**
     * The Fan page inside the app frame, in fan [mode] ([hold]: Custom holding a temperature). [contentWidth] narrows
     * the page (the Thor's second screen leaves about 580 dp beside the rail).
     */
    @Composable
    fun FanPage(settings: AppSettings, mode: Int, hold: Boolean, contentWidth: Dp? = null) {
        PulseTheme(settings = settings) {
            AdaptiveUiScale {
                Surface {
                    com.kei.pulse.ui.v2.PulsePages(
                        selected = NavDest.TUNE,
                        onNavigate = {},
                        linked = true,
                        games = {},
                        settings = {},
                        tune = {
                            androidx.compose.foundation.layout.Box(
                                if (contentWidth != null) Modifier.width(contentWidth) else Modifier,
                            ) {
                                com.kei.pulse.ui.v2.FanPage(
                                    mode = mode,
                                    onSelectMode = {},
                                    editor = fanEditor(settings, hold),
                                    liveTempC = 47,
                                    liveDutyPercent = 46,
                                    onClose = {},
                                )
                            }
                        },
                    )
                }
            }
        }
    }

    /** A Custom fan on the curve ([hold] = holding a target temperature instead), with fixed live readings. */
    fun fanEditor(settings: AppSettings, hold: Boolean = false) = com.kei.pulse.ui.FanCurveEditorBindings(
        curve = settings.fanCurve,
        responseStep = settings.fanResponseStep,
        bias = -20,
        smartEnabled = hold,
        targetTempC = 70,
        calibrating = false,
        onCurveChange = {},
        onResponseStepChange = {},
        onBiasChange = {},
        onSmartToggle = {},
        onTargetTempChange = {},
        onAutocalibrate = {},
    )

    /** The expanded Quick Access bar docked right, [panelWidth] wide, over a dusk backdrop. */
    @Composable
    fun QuickAccessBar(settings: AppSettings, panelWidth: Dp, nav: SharedFlow<QuickAccessNavIntent>, autoTdp: com.kei.pulse.overlay.AutoTdpReadout? = null) {
        val stats = OverlayStats(
            telemetry = ShotFixtures.snap,
            fps = FpsReader.FpsSample(fps = 60f, frameTimeMs = 16.7f, onePercentLowFps = 57f, avgFps = 59.8f, recentFps = listOf(60f, 59f, 60f)),
            powerDrawW = 11.9f,
            brightnessPercent = 64,
            volumePercent = 40,
            liveFanMode = if (settings.managedFanMode == null) com.kei.pulse.data.FanController.SMART else null,
            autoTdp = autoTdp,
        )
        PulseTheme(settings = settings) {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Brush.verticalGradient(listOf(Color(0xFF1E2A44), Color(0xFF3C3346), Color(0xFF15121A)))),
            ) {
                Box(Modifier.align(Alignment.CenterEnd).width(panelWidth).fillMaxHeight()) {
                    QuickAccessContent(
                        statsFlow = MutableStateFlow(stats),
                        settingsFlow = MutableStateFlow(settings),
                        perAppFlow = MutableStateFlow<PerAppConfig?>(null),
                        expandedFlow = MutableStateFlow(true),
                        showHandleFlow = MutableStateFlow(true),
                        navIntents = nav,
                        fpsOptions = listOf(30, 40, 60, 120),
                        onExpand = {},
                        onClose = {},
                        onAction = {},
                    )
                }
            }
        }
    }

    /** Settings (rail + category list + detail) opened on [category]. */
    @Composable
    fun Settings(settings: AppSettings, category: SettingsCategory, sleepProfiles: List<com.kei.pulse.model.PerformanceProfile> = emptyList()) {
        PulseTheme(settings = settings) {
            AdaptiveUiScale {
            Surface {
                PulseShell(selected = NavDest.SETTINGS, onNavigate = {}, linked = true) {
                    SettingsScreen(
                        settings = settings,
                        onBack = {},
                        onColorSourceChange = {},
                        onThemeChange = {},
                        onAccentColorChange = {},
                        onTileTapBehaviorChange = {},
                        onApplyLastProfileOnBootChange = {},
                        sleepProfileOptions = sleepProfiles,
                        onSleepProfileEnabledChange = {},
                        onSleepProfileChange = {},
                        onResetProfiles = {},
                        onExportProfiles = {},
                        onImportProfiles = {},
                        onRequestAddQuickSettingsTile = {},
                        canRequestAddQuickSettingsTile = true,
                        isQuickSettingsTileAdded = false,
                        overlayEnabled = settings.overlayEnabled,
                        overlayPreset = settings.overlayPreset,
                        overlayElements = settings.overlayElements,
                        overlayOpacity = settings.overlayOpacity,
                        initialCategory = category,
                    )
                }
            }
            }
        }
    }

    /** Fake launcher apps for the Games screen (Robolectric's package manager starts empty). */
    fun installFakeGames(extra: Int = 0) {
        val pm = ApplicationProvider.getApplicationContext<android.content.Context>().packageManager
        (GAMES + List(extra) { "com.example.game$it" to "Zz game $it" }).forEach { (pkg, label) ->
            val ri = ResolveInfo().apply {
                activityInfo = ActivityInfo().apply {
                    packageName = pkg
                    name = "$pkg.Main"
                    nonLocalizedLabel = label
                    applicationInfo = ApplicationInfo().apply { packageName = pkg; nonLocalizedLabel = label }
                }
            }
            shadowOf(pm).addResolveInfoForIntent(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), ri)
        }
    }

    private val GAMES = listOf(
        "com.hypercube.queensdomain" to "Queen's Domain",
        "com.megabonk.game" to "Megabonk",
        "com.unknownworlds.subnautica" to "Subnautica",
        "com.thronefall.game" to "Thronefall",
        "app.gamenative" to "GameNative",
        "com.coffeetalk.tokyo" to "Coffee Talk Tokyo",
    )

    /** The Games (per-app profiles) screen with a few profiles set up. Call [installFakeGames] first. */
    @Composable
    fun Games(settings: AppSettings, extraConfigs: List<PerAppConfig> = emptyList()) {
        val configs = listOf(
            PerAppConfig(packageName = "com.hypercube.queensdomain", profileBinding = PerAppConfig.AUTO_BINDING, fpsTarget = 60, measuredAvgW = 9.7f),
            PerAppConfig(packageName = "com.megabonk.game", profileBinding = PerAppConfig.AUTO_BINDING, fpsTarget = 60, aggressivePark = true, measuredAvgW = 6.8f),
            PerAppConfig(packageName = "com.unknownworlds.subnautica", profileBinding = PerAppConfig.tierBinding(PowerTier.BALANCED), fanMode = 6),
        ) + extraConfigs
        PulseTheme(settings = settings) {
            AdaptiveUiScale {
                Surface {
                    PulseShell(selected = NavDest.GAMES, onNavigate = {}, linked = true) {
                        PerAppScreen(
                            configs = configs,
                            learnedPackages = setOf("com.hypercube.queensdomain"),
                            profiles = emptyList(),
                            batteryCapacityWh = 31f,
                            fpsOptions = listOf(30, 40, 60, 120),
                            defaultFpsTarget = 60,
                            defaultAggressivePark = true,
                            onSaveConfig = {},
                            onRemoveConfig = {},
                            onBack = {},
                        )
                    }
                }
            }
        }
    }

    /** The settings the Settings shots use: overlay on (Detailed), Quick Access on. */
    fun settingsFor(theme: com.kei.pulse.model.PulseThemeId): AppSettings = AppSettings(
        themeId = theme,
        overlayEnabled = true,
        overlayPreset = OverlayPreset.DETAILED,
        overlayElements = OverlayElement.entries.toSet() - OverlayElement.CORE_BARS - OverlayElement.SOC_NAME,
        overlayOpacity = 80,
        quickAccessEnabled = true,
    )

    private val osdTrend = List(40) { i -> if (i == 14) 52f else if (i == 33) 49f else 59f + (i % 3) * 0.6f }

    /** In-game overlay readings: a calm 60 fps scene, or a hot one over its watt limit. */
    fun osdStats(fps: Float, hot: Boolean, targetFps: Int = 60, runsAt: Int? = null) = OverlayStats(
        telemetry = ShotFixtures.snap.copy(
            gpuLoadPercent = if (hot) 96 else 75,
            gpuMhz = if (hot) 1050 else 734,
            gpuTempC = if (hot) 81 else 58,
            cpuTempC = if (hot) 79 else 66,
            cpuLoadPercent = if (hot) 41 else 33,
            cpuClocksMhz = if (hot) mapOf(0 to 2400, 6 to 4320) else mapOf(0 to 1940, 6 to 3100),
            ramUsedMb = if (hot) 6550 else 5220,
            ramUsedPercent = if (hot) 55 else 44,
        ),
        fps = FpsReader.FpsSample(fps = fps, frameTimeMs = 1000f / fps, onePercentLowFps = if (hot) 54f else 57f, avgFps = if (hot) 59.1f else 59.8f, recentFps = osdTrend),
        sessionElapsedMs = if (hot) 4_360_000L else 2_533_000L,
        socModel = "Dragonwing Q8",
        profileLabel = "AutoTDP",
        powerDrawW = if (hot) 13.2f else 11.9f,
        minutesLeft = if (hot) 108 else 122,
        autoTdp = AutoTdpReadout(
            cpuClusters = listOf(ClusterReadout(55, 1940)),
            gpuCapPercent = 100,
            gpuMhz = 734,
            targetFps = targetFps,
            runsAtFps = runsAt,
            primeParked = false,
            learningPercent = 100,
            learned = true,
            note = if (hot) "13 W · OVER 11 W · TRY 40 FPS" else runsAt?.let { "$targetFps FPS NOT HOLDING · RUNS AT $it" },
            biasLabel = "Efficient",
        ),
    )
}
