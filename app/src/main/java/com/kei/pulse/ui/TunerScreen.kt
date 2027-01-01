package com.kei.pulse.ui

import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme
import com.kei.pulse.ui.v2.PSlider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.surfaceColorAtElevation
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.repeatOnLifecycle
import com.kei.pulse.data.DisplayController
import com.kei.pulse.data.GovernorOption
import com.kei.pulse.data.TelemetrySnapshot
import com.kei.pulse.model.AutoTdpBias
import com.kei.pulse.model.CpuPolicyInfo
import com.kei.pulse.model.PerformanceProfile
import com.kei.pulse.model.PowerTier
import com.kei.pulse.model.ProfileSource
import com.kei.pulse.model.ProfileStateResolver
import com.kei.pulse.model.TunerState
import com.kei.pulse.ui.theme.HudBackground
import com.kei.pulse.ui.v2.CpuGpuCard
import com.kei.pulse.ui.v2.FanCard
import com.kei.pulse.ui.v2.LiveHeroCard
import com.kei.pulse.ui.v2.ModeTiles
import com.kei.pulse.ui.v2.NavDest
import com.kei.pulse.ui.v2.PCard
import com.kei.pulse.ui.v2.RgbCard
import com.kei.pulse.ui.v2.ScrollMoreHint
import com.kei.pulse.ui.v2.SectionTitle
import com.kei.pulse.ui.v2.TuneHeader
import com.kei.pulse.ui.v2.fadeBelow
import com.kei.pulse.ui.v2.hasMoreBelow
import com.kei.pulse.ui.v2.padScroll
import com.kei.pulse.ui.v2.pulseFocusRing
import kotlinx.coroutines.delay

private const val NEW_PROFILE_DIALOG_ID = "__new_profile__"

@Composable
fun MainTunerScreen(
    state: TunerState,
    sleepProfileId: String?,
    onApplyProfile: (PerformanceProfile) -> Unit,
    onApplyCurrent: (TunerState) -> Unit,
    onCreateProfile: (String, TunerState) -> Unit,
    onUpdateProfile: (String, String, TunerState) -> Unit,
    onDeleteProfile: (String) -> Unit,
    onMoveProfile: (String, Int) -> Unit,
    onOpenSettings: () -> Unit,
    onRefreshLiveValues: () -> Unit,
    onStatusMessageShown: () -> Unit,
    onErrorMessageShown: () -> Unit,
    activeTier: PowerTier,
    tierNotApplied: Boolean = false,
    /** Something that needs Usage Access is on, and it isn't granted (see WatcherActivation.usageAccessMissing). */
    usageAccessMissing: Boolean = false,
    onGrantUsageAccess: () -> Unit = {},
    /** The overlay or Quick Access bar is on without "Display over other apps" (WatcherActivation.overlayPermissionMissing). */
    overlayPermissionMissing: Boolean = false,
    onGrantOverlayPermission: () -> Unit = {},
    /** PServer works but the SoC isn't one PULSE is tested on. */
    untestedDevice: Boolean = false,
    fanMode: Int?,
    fanCurveEditor: FanCurveEditorBindings?,
    nativeDisplay: DisplayController.DisplaySpec?,
    resolutionScale: Int,
    onSelectTier: (PowerTier) -> Unit,
    onSelectFanMode: (Int) -> Unit,
    onSelectResolution: (Int) -> Unit,
    onRefreshSystemControls: () -> Unit,
    onSetPolicyValue: (CpuPolicyInfo, Int) -> Unit,
    governor: String?,
    refreshRate: Int?,
    gpuFloorPercent: Int,
    onSelectGovernor: (GovernorOption) -> Unit,
    onSelectRefreshRate: (Int) -> Unit,
    refreshRateOptions: List<Int> = emptyList(),
    onSelectGpuFloor: (Int) -> Unit,
    cpuFloorPercent: Int,
    onSelectCpuFloor: (Int) -> Unit,
    readTelemetry: suspend () -> TelemetrySnapshot,
    estimatedPeakW: Float?,
    powerTargetEnabled: Boolean,
    powerTargetPercent: Int,
    powerTargetCpuOnly: Boolean,
    gpuLocked: Boolean,
    onPowerTargetEnabledChange: (Boolean) -> Unit,
    onPowerTargetPercentChange: (Int) -> Unit,
    onPowerTargetCpuOnlyChange: (Boolean) -> Unit,
    onToggleGpuLock: (Boolean) -> Unit,
    primeCoreBoostLimited: Boolean,
    onTogglePrimeCoreBoostLimit: (Boolean) -> Unit,
    autoTdpEnabled: Boolean,
    onAutoTdpEnabledChange: (Boolean) -> Unit,
    autoTdpFpsTarget: Int,
    autoTdpFpsOptions: List<Int>,
    autoTdpShowWattCaps: Boolean,
    onAutoTdpFpsTargetChange: (Int) -> Unit,
    autoTdpAggressivePark: Boolean,
    onAutoTdpAggressiveParkChange: (Boolean) -> Unit,
    autoTdpBias: AutoTdpBias,
    onAutoTdpBiasChange: (AutoTdpBias) -> Unit,
    // 2.0 shell + cards
    onNavigate: (NavDest) -> Unit = {},
    onLeaveAutoTdpForTier: (PowerTier) -> Unit = {},
    appSettings: com.kei.pulse.model.AppSettings = com.kei.pulse.model.AppSettings(),
    pulseEnabled: Boolean = true,
    onPulseEnabledChange: (Boolean) -> Unit = {},
    deviceLine: String? = null,
    perGameCount: Int = 0,
    batteryCapacityWh: Float = 0f,
    /**
     * The app frame's shared readings (MainActivity owns them so the rail battery shows on every page). Null =
     * this screen polls [readTelemetry] itself (previews and tests).
     */
    live: com.kei.pulse.ui.v2.LiveTelemetry? = null,
    readFanDutyPercent: suspend () -> Int? = { null },
    onEditRgb: () -> Unit = {},
) {
    var dialogProfileId by remember { mutableStateOf<String?>(null) }

    ScreenNotifications(
        state = state,
        onStatusMessageShown = onStatusMessageShown,
        onErrorMessageShown = onErrorMessageShown,
    )

    // Only while this screen is visible (STARTED): with PULSE in Recents during a game this kept reading every clock as
    // root once a second, about doubling PULSE's root calls (its own census: Odin 3 178 -> 345 a minute, 2026-12-21).
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle) {
        lifecycle.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.STARTED) {
            onRefreshSystemControls()
            while (true) {
                onRefreshLiveValues()
                delay(1_000)
            }
        }
    }

    // Live telemetry for the 2.0 hero, the CPU·GPU card and the RGB card, plus the two-minute power history for
    // the trace: the app frame's shared poll (see LiveTelemetry).
    val liveTelemetry = live ?: com.kei.pulse.ui.v2.rememberLiveTelemetry(readTelemetry, batteryCapacityWh)
    val snap = liveTelemetry.snap
    val drawHistory = liveTelemetry.drawHistory
    // The fan poll runs only while this screen is visible (STARTED): with PULSE in Recents during a game it must
    // not keep issuing root reads (a LaunchedEffect `delay` loop is not paused when the activity stops).
    // The Fan page (the Fan card's Edit) shows in place of this page; Back, B or Done returns to Edit.
    var fanPageOpen by rememberSaveable { mutableStateOf(false) }
    val fanEditFocus = remember { androidx.compose.ui.focus.FocusRequester() }
    var returnFocusToFan by remember { mutableStateOf(false) }
    val closeFanPage = {
        fanPageOpen = false
        returnFocusToFan = true
    }
    androidx.activity.compose.BackHandler(enabled = fanPageOpen, onBack = closeFanPage)
    var fanDuty by remember { mutableStateOf<Int?>(null) }
    val currentFanPageOpen by rememberUpdatedState(fanPageOpen)
    LaunchedEffect(lifecycle) {
        lifecycle.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.STARTED) {
            while (true) {
                fanDuty = readFanDutyPercent()
                // Faster while the Fan page is open: its curve's live marker shows this reading.
                delay(if (currentFanPageOpen) 1_500 else 3_000)
            }
        }
    }
    // Kept across the Fan page, so Tune comes back where it was.
    val tuneScroll = rememberScrollState()
    val modePicks = remember(tuneScroll) { com.kei.pulse.ui.v2.ModePickHold(tuneScroll) }

    // The page only: the rail and background around it are the app frame's (PulsePages).
    Box(Modifier.fillMaxSize().onGloballyPositioned(modePicks::pagePlaced)) {
        if (fanPageOpen && pulseEnabled) {
            com.kei.pulse.ui.v2.FanPage(
                mode = fanMode,
                onSelectMode = onSelectFanMode,
                editor = fanCurveEditor,
                liveTempC = listOfNotNull(snap.cpuTempC, snap.gpuTempC).maxOrNull()?.takeIf { it > 0 },
                liveDutyPercent = fanDuty,
                onClose = closeFanPage,
            )
        } else {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val wide = maxWidth >= 860.dp
            val tileColumns = if (maxWidth >= 600.dp) 5 else 3
            LaunchedEffect(returnFocusToFan) {
                if (returnFocusToFan) {
                    runCatching { fanEditFocus.requestFocus() }
                    returnFocusToFan = false
                }
            }
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .fadeBelow(tuneScroll.hasMoreBelow())
                    .padScroll(tuneScroll)
                    .verticalScroll(tuneScroll)
                    .padding(horizontal = if (wide) 24.dp else 14.dp, vertical = 18.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                TuneHeader(
                    deviceLine = deviceLine,
                    perGameCount = perGameCount,
                    onOpenGames = { onNavigate(NavDest.GAMES) },
                    pulseEnabled = pulseEnabled,
                    onPulseEnabledChange = onPulseEnabledChange,
                )

                if (usageAccessMissing && pulseEnabled) {
                    NoticeCard(
                        text = "PULSE needs Usage access to see which game is in front — per-game profiles, AutoTDP " +
                            "and the overlay are paused until it's granted. Tap here to grant it.",
                        onClick = onGrantUsageAccess,
                    )
                }
                if (overlayPermissionMissing && pulseEnabled) {
                    NoticeCard(
                        text = "PULSE needs \"Display over other apps\" to show the in-game overlay and the Quick Access " +
                            "bar — they can't appear until it's allowed. Tap here, pick PULSE in the list and allow it.",
                        onClick = onGrantOverlayPermission,
                    )
                }
                if (untestedDevice && !state.isLoading && state.isPServerAvailable) {
                    NoticeCard(
                        text = "PULSE hasn't been tested on this device. It's built for AYN, Retroid and AYANEO handhelds " +
                            "(see the tested list in Settings → Diagnostics & About). Clock controls should work; " +
                            "fan, lighting and frame-cap controls may not.",
                        onClick = null,
                    )
                }
                if (state.isLoading) {
                    LoadingClustersCard()
                } else if (!state.isPServerAvailable) {
                    Text(
                        text = "Your device is not compatible with this app",
                        style = MaterialTheme.typography.headlineSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        fontWeight = FontWeight.SemiBold,
                    )
                } else if (!pulseEnabled) {
                    // Nothing below is in force while PULSE is off, and its controls would still write to the device.
                    com.kei.pulse.ui.v2.PulseOffCard(onTurnOn = { onPulseEnabledChange(true) })
                } else {
                    val hero: @Composable () -> Unit = {
                        LiveHeroCard(
                            autoTdpOn = autoTdpEnabled,
                            fpsTarget = autoTdpFpsTarget,
                            fpsOptions = autoTdpFpsOptions,
                            onFpsTargetChange = onAutoTdpFpsTargetChange,
                            bias = autoTdpBias,
                            onBiasChange = onAutoTdpBiasChange,
                            showWattCaps = autoTdpShowWattCaps,
                            aggressivePark = autoTdpAggressivePark,
                            onAggressiveParkChange = onAutoTdpAggressiveParkChange,
                            activeTier = activeTier,
                            tierNotApplied = tierNotApplied,
                            onReapplyTier = { onSelectTier(activeTier) },
                            snap = snap,
                            drawHistory = drawHistory,
                            estimatedPeakW = estimatedPeakW,
                        )
                    }
                    val modes: @Composable () -> Unit = {
                        Box(Modifier.onGloballyPositioned(modePicks::rowPlaced)) {
                            ModeTiles(
                                autoTdpOn = autoTdpEnabled,
                                activeTier = activeTier,
                                onAutoTdp = { modePicks.picked(); onAutoTdpEnabledChange(true) },
                                onSelectTier = { modePicks.picked(); onSelectTier(it) },
                                onLeaveAutoTdpForTier = { modePicks.picked(); onLeaveAutoTdpForTier(it) },
                                columns = tileColumns,
                            )
                        }
                    }
                    val side: @Composable () -> Unit = {
                        CpuGpuCard(policies = state.policies, actualValues = state.actualValues, snap = snap)
                        FanCard(
                            mode = fanMode,
                            customHold = fanCurveEditor?.smartEnabled,
                            targetTempC = fanCurveEditor?.targetTempC ?: 0,
                            bias = fanCurveEditor?.bias ?: 0,
                            dutyPercent = fanDuty,
                            // AutoTDP manages the governor + clocks itself, but the fan stays user-configurable: a
                            // The fan mode set here applies during AutoTDP too (a Custom fan keeps running, cascaded).
                            onEdit = { fanPageOpen = true },
                            editFocus = fanEditFocus,
                        )
                        // Hidden where PULSE cannot drive the joystick lights (AYANEO — see DeviceLights).
                        if (com.kei.pulse.model.DeviceLights.supported) RgbCard(settings = appSettings, snap = snap, onEdit = onEditRgb)
                    }
                    val details: @Composable () -> Unit = {
                        if (activeTier == PowerTier.CUSTOM && !autoTdpEnabled) {
                            PCard {
                                PowerTargetModule(
                                    enabled = powerTargetEnabled,
                                    percent = powerTargetPercent,
                                    cpuOnly = powerTargetCpuOnly,
                                    onEnabledChange = onPowerTargetEnabledChange,
                                    onPercentChange = onPowerTargetPercentChange,
                                    onCpuOnlyChange = onPowerTargetCpuOnlyChange,
                                )
                            }
                        }
                        // AutoTDP owns the governor and the panel rate (it pins the panel to its maximum mode and
                        // enforces the frame target with a per-app fps cap — see FpsEnforcementPlan), so those
                        // controls hide while it is on rather than show a value the next game silently changes.
                        // It never touches the render scale, so that one stays.
                        // The governor is Custom's: each preset sets its own when picked, and one chosen under a preset was
                        // neither saved nor kept (the user, 2026-12-26).
                        PCard(spacing = 14.dp) {
                            if (!autoTdpEnabled) {
                                if (activeTier == PowerTier.CUSTOM) GovernorModule(current = governor, onSelect = onSelectGovernor)
                                RefreshRateModule(current = refreshRate, onSelect = onSelectRefreshRate, options = refreshRateOptions)
                            }
                            ResolutionModule(
                                native = nativeDisplay,
                                currentScale = resolutionScale,
                                onSelect = onSelectResolution,
                            )
                        }
                        if (activeTier == PowerTier.CUSTOM && !autoTdpEnabled) {
                            PCard(spacing = 12.dp) {
                                SectionTitle(
                                    when {
                                        powerTargetEnabled && !powerTargetCpuOnly -> "Manual control · locked by Power Target"
                                        powerTargetEnabled && powerTargetCpuOnly -> "Manual control · CPU locked · GPU free"
                                        else -> "Manual control · CPU + GPU"
                                    },
                                )
                                state.policies.forEach { policy ->
                                    val cardLocked = powerTargetEnabled && (!policy.isGpu || !powerTargetCpuOnly)
                                    val (clusterName, clusterCaption) = clusterRole(policy, state.policies)
                                    PolicyCard(
                                        policy = policy,
                                        clusterName = clusterName,
                                        clusterCaption = clusterCaption,
                                        selectedValue = state.currentValues[policy.id] ?: policy.currentMaxFreq,
                                        onValueChanged = { onSetPolicyValue(policy, it) },
                                        actualValue = state.actualValues[policy.id] ?: policy.currentMaxFreq,
                                        enabled = !cardLocked,
                                    )
                                    if (clusterName == "Prime" && !policy.isGpu) {
                                        PrimeBoostLimitRow(
                                            limited = primeCoreBoostLimited,
                                            onToggle = onTogglePrimeCoreBoostLimit,
                                        )
                                    }
                                }
                                Button(
                                    onClick = { onApplyCurrent(state) },
                                    enabled = !(powerTargetEnabled && !powerTargetCpuOnly),
                                    modifier = Modifier.fillMaxWidth().pulseFocusRing(ButtonDefaults.shape),
                                ) {
                                    Text("Apply manual limits")
                                }
                                GpuFloorModule(
                                    currentPercent = gpuFloorPercent,
                                    locked = gpuLocked,
                                    onSelect = onSelectGpuFloor,
                                    onToggleLock = onToggleGpuLock,
                                    gpu = state.policies.firstOrNull { it.isGpu },
                                )
                                CpuFloorModule(currentPercent = cpuFloorPercent, onSelect = onSelectCpuFloor)
                            }
                            PCard(spacing = 12.dp) {
                                SectionTitle("Saved setups")
                                ProfileListSection(
                                    state = state,
                                    sleepProfileId = sleepProfileId,
                                    onApplyProfile = onApplyProfile,
                                    onOpenCreateProfile = { dialogProfileId = NEW_PROFILE_DIALOG_ID },
                                    onEditProfile = { dialogProfileId = it },
                                    onMoveProfile = onMoveProfile,
                                    onApplySelectedProfile = { onApplyCurrent(state) },
                                )
                            }
                        }
                    }
                    if (wide) {
                        Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.Top) {
                            Column(Modifier.weight(1.62f), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                                hero()
                                modes()
                                details()
                            }
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                                side()
                            }
                        }
                    } else {
                        hero()
                        modes()
                        side()
                        details()
                    }
                }
                com.kei.pulse.ui.v2.ModePickRoom(modePicks)
            }
        
            // "More below" (the power trace and the fan/RGB cards can sit under the fold on a handheld).
            ScrollMoreHint(
                more = tuneScroll.hasMoreBelow(),
            )
            com.kei.pulse.ui.v2.ModePickShield(modePicks)
        }
        }
    }

    dialogProfileId?.let { profileId ->
        val manualProfile = remember(state.actualValues, state.policies) {
            if (state.policies.isEmpty()) {
                null
            } else {
                PerformanceProfile(
                    id = ProfileStateResolver.MANUAL_PROFILE_ID,
                    name = "Manual",
                    maxFrequencies = state.policies.associate { policy ->
                        policy.id to (state.actualValues[policy.id] ?: policy.currentMaxFreq)
                    },
                    source = ProfileSource.VIRTUAL,
                    isEditable = true,
                    isDeletable = false,
                )
            }
        }
        val profile = when (profileId) {
            ProfileStateResolver.MANUAL_PROFILE_ID -> manualProfile
            else -> state.displayProfiles.firstOrNull { it.id == profileId }
        }
        ProfileEditorDialog(
            baseState = state,
            profile = profile,
            creatingNewProfile = profileId == NEW_PROFILE_DIALOG_ID,
            manualMode = profileId == ProfileStateResolver.MANUAL_PROFILE_ID,
            onDismiss = { dialogProfileId = null },
            onSave = { name, values ->
                val editedState = state.copy(currentValues = values)
                when {
                    profileId == NEW_PROFILE_DIALOG_ID -> onCreateProfile(name, editedState)
                    profileId == ProfileStateResolver.MANUAL_PROFILE_ID -> onApplyCurrent(editedState)
                    profile != null -> onUpdateProfile(profile.id, name, editedState)
                }
                dialogProfileId = null
            },
            onDelete = {
                profile?.let { onDeleteProfile(it.id) }
                dialogProfileId = null
            },
        )
    }
}

@Composable
private fun LoadingClustersCard() {
    SectionCard(
        title = null,
        containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.55f),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CircularProgressIndicator(
                modifier = Modifier.size(20.dp),
                strokeWidth = 2.5.dp,
            )
            Text(
                text = "Scanning CPU clusters...",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
}

@Composable
private fun ScreenNotifications(
    state: TunerState,
    onStatusMessageShown: () -> Unit,
    onErrorMessageShown: () -> Unit,
) {
    val context = LocalContext.current
    // One at a time: Android queues them, so after a few quick picks "Restored Custom" came up over a lit Power Saving.
    val current = remember { arrayOfNulls<Toast>(1) }
    fun show(text: String, length: Int) {
        current[0]?.cancel()
        current[0] = Toast.makeText(context, text, length).also { it.show() }
    }

    LaunchedEffect(state.statusMessage) {
        state.statusMessage?.let {
            show(it, Toast.LENGTH_SHORT)
            onStatusMessageShown()
        }
    }
    LaunchedEffect(state.errorMessage) {
        state.errorMessage?.let {
            show(it, Toast.LENGTH_LONG)
            onErrorMessageShown()
        }
    }
}

/** Read-only live readout of each cluster's active clock. The sliders below are what change them. */
@Composable
private fun CurrentFrequenciesCard(state: TunerState) {
    SectionCard(
        title = null,
        containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.55f),
    ) {
        if (state.policies.isEmpty()) {
            Text("No CPU clusters found.")
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Current values",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
                ValuePreviewChips(
                    values = state.policies.associate { policy ->
                        policy.id to (state.actualValues[policy.id] ?: policy.currentMaxFreq)
                    },
                    policies = state.policies,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun ProfileListSection(
    state: TunerState,
    sleepProfileId: String?,
    onApplyProfile: (PerformanceProfile) -> Unit,
    onOpenCreateProfile: () -> Unit,
    onEditProfile: (String) -> Unit,
    onMoveProfile: (String, Int) -> Unit,
    onApplySelectedProfile: () -> Unit,
) {
    SectionCard(
        title = null,
        containerColor = MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.72f),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "Saved setups",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )
            TextButton(onClick = onOpenCreateProfile, modifier = Modifier.pulseFocusRing(ButtonDefaults.shape)) {
                Icon(
                    Icons.Rounded.Add,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                )
                Spacer(Modifier.size(6.dp))
                Text(
                    text = "New",
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            state.displayProfiles.forEach { profile ->
                val movableIndex = state.displayProfiles.indexOfFirst { it.id == profile.id }
                val canMove = movableIndex >= 0
                ProfileListRow(
                    profile = profile,
                    isApplied = profile.id == state.activeDisplayProfileId,
                    isSelected = profile.id == state.selectedDisplayProfileId,
                    isSleepProfile = profile.id == sleepProfileId,
                    canMoveUp = canMove && movableIndex > 0,
                    canMoveDown = canMove && movableIndex < state.displayProfiles.lastIndex,
                    showReorder = false,
                    showEdit = profile.isEditable,
                    valuePreview = profile.maxFrequencies,
                    onClick = { onApplyProfile(profile) },
                    onEdit = {
                        if (profile.isEditable) {
                            onEditProfile(profile.id)
                        }
                    },
                    onMoveProfile = { offset -> onMoveProfile(profile.id, offset) },
                )
            }
        }

        val canApplySelectedProfile = state.selectedDisplayProfileId != null &&
            state.policies.isNotEmpty() &&
            state.isPServerAvailable
        Spacer(Modifier.size(4.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
        ) {
            Button(
                onClick = onApplySelectedProfile,
                enabled = canApplySelectedProfile,
                modifier = Modifier.pulseFocusRing(ButtonDefaults.shape),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            ) {
                Text(
                    text = state.selectedDisplayProfileName?.let { "Apply $it" }
                        ?: "Select a setup to apply",
                )
            }
        }
    }
}

@Composable
private fun ProfileListRow(
    profile: PerformanceProfile,
    isApplied: Boolean,
    isSelected: Boolean,
    isSleepProfile: Boolean,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    showReorder: Boolean,
    showEdit: Boolean,
    valuePreview: Map<Int, Int>,
    onClick: () -> Unit,
    onEdit: () -> Unit,
    onMoveProfile: (Int) -> Unit,
) {
    val colorScheme = MaterialTheme.colorScheme
    val rowShape = RoundedCornerShape(20.dp)
    val containerColor = when {
        isApplied && isSelected -> colorScheme.primaryContainer
        isApplied -> colorScheme.primaryContainer
        else -> colorScheme.surfaceContainerHigh
    }
    val contentColor = when {
        isApplied && isSelected -> colorScheme.onPrimaryContainer
        isApplied -> colorScheme.onPrimaryContainer
        else -> colorScheme.onSurface
    }
    val borderColor = when {
        isApplied -> colorScheme.primary
        isSelected -> colorScheme.primary
        else -> Color.Transparent
    }
    val chipContainerColor = when {
        isApplied -> colorScheme.secondaryContainer.copy(alpha = 0.92f)
        else -> colorScheme.primaryContainer.copy(alpha = 0.92f)
    }
    val chipContentColor = when {
        isApplied -> colorScheme.onSecondaryContainer
        else -> colorScheme.onPrimaryContainer
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .pulseFocusRing(rowShape)
            .background(containerColor, rowShape)
            .border(BorderStroke(2.dp, borderColor), rowShape)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (showReorder) {
            ReorderControl(
                enabled = true,
                canMoveUp = canMoveUp,
                canMoveDown = canMoveDown,
                onMoveProfile = onMoveProfile,
            )
        }
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = profile.name,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = contentColor,
                )
                if (isSleepProfile) {
                    Icon(
                        imageVector = Icons.Rounded.DarkMode,
                        contentDescription = "Setup while asleep",
                        modifier = Modifier.size(16.dp),
                        tint = contentColor.copy(alpha = 0.78f),
                    )
                }
            }
            if (valuePreview.isNotEmpty()) {
                ValuePreviewChips(
                    values = valuePreview,
                    chipContainerColor = chipContainerColor,
                    chipContentColor = chipContentColor,
                )
            }
        }
        if (showEdit) {
            IconButton(onClick = onEdit, modifier = Modifier.pulseFocusRing(CircleShape)) {
                Icon(
                    Icons.Rounded.Edit,
                    contentDescription = "Edit ${profile.name}",
                    tint = contentColor,
                )
            }
        } else {
            Spacer(Modifier.size(48.dp))
        }
    }
}

@Composable
private fun ReorderControl(
    enabled: Boolean,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    onMoveProfile: (Int) -> Unit,
) {
    val colorScheme = MaterialTheme.colorScheme
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(0.dp),
    ) {
        IconButton(
            onClick = { onMoveProfile(-1) },
            enabled = enabled && canMoveUp,
            modifier = Modifier.size(32.dp).pulseFocusRing(CircleShape),
        ) {
            Icon(
                Icons.Rounded.ExpandLess,
                contentDescription = "Move up",
                tint = if (canMoveUp) colorScheme.primary else colorScheme.outline,
            )
        }
        IconButton(
            onClick = { onMoveProfile(1) },
            enabled = enabled && canMoveDown,
            modifier = Modifier.size(32.dp).pulseFocusRing(CircleShape),
        ) {
            Icon(
                Icons.Rounded.ExpandMore,
                contentDescription = "Move down",
                tint = if (canMoveDown) colorScheme.primary else colorScheme.outline,
            )
        }
    }
}

@Composable
private fun ValuePreviewChips(
    values: Map<Int, Int>,
    modifier: Modifier = Modifier,
    chipContainerColor: Color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.92f),
    chipContentColor: Color = MaterialTheme.colorScheme.onPrimaryContainer,
    policies: List<CpuPolicyInfo> = emptyList(),
) {
    val policiesById = policies.associateBy { it.id }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        values.toSortedMap().forEach { (policyId, value) ->
            Surface(
                color = chipContainerColor,
                shape = RoundedCornerShape(999.dp),
            ) {
                val policy = policiesById[policyId]
                Text(
                    text = "${if (policyId == com.kei.pulse.model.CpuPolicyInfo.GPU_POLICY_ID) "GPU" else "C$policyId"}: ${formatFrequency(value, boosted = policy?.isBoosted(value) == true)}",
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                    style = MaterialTheme.typography.labelMedium,
                    color = chipContentColor,
                )
            }
        }
    }
}

@Composable
private fun ProfileEditorDialog(
    baseState: TunerState,
    profile: PerformanceProfile?,
    creatingNewProfile: Boolean,
    manualMode: Boolean,
    onDismiss: () -> Unit,
    onSave: (String, Map<Int, Int>) -> Unit,
    onDelete: () -> Unit,
) {
    val initialValues = remember(profile?.id, creatingNewProfile, manualMode, baseState.actualValues) {
        baseState.policies.associate { policy ->
            val initialValue = when {
                creatingNewProfile || manualMode -> baseState.actualValues[policy.id]
                else -> profile?.maxFrequencies?.get(policy.id)
            } ?: policy.currentMaxFreq
            policy.id to policy.clampToWritableMax(initialValue)
        }
    }
    var profileName by remember(profile?.id, creatingNewProfile) { mutableStateOf(profile?.name.orEmpty()) }
    var editedValues by remember(profile?.id, initialValues) { mutableStateOf(initialValues) }
    var showDeleteConfirmation by remember(profile?.id) { mutableStateOf(false) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Card(
            modifier = Modifier
                .fillMaxWidth(0.8f)
                .widthIn(max = 900.dp),
            shape = RoundedCornerShape(28.dp),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.9f),
            ),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 18.dp, vertical = 18.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                if (!manualMode) {
                    com.kei.pulse.ui.v2.PadTextField(
                        value = profileName,
                        onValueChange = { profileName = it },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("Setup name") },
                    )
                }
                baseState.policies.forEach { policy ->
                    PolicyCard(
                        policy = policy,
                        selectedValue = editedValues[policy.id] ?: policy.currentMaxFreq,
                        actualValue = baseState.actualValues[policy.id] ?: policy.currentMaxFreq,
                        onValueChanged = { editedValue ->
                            editedValues = editedValues + (policy.id to editedValue)
                        },
                        compactMode = true,
                    )
                }
                if (manualMode) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.End),
                    ) {
                        TextButton(onClick = onDismiss) {
                            Text("Cancel")
                        }
                        Button(
                            onClick = { onSave(profile?.name.orEmpty(), editedValues) },
                            enabled = baseState.policies.isNotEmpty(),
                        ) {
                            Text("Apply custom values")
                        }
                    }
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (profile?.isDeletable == true) {
                            IconButton(
                                onClick = { showDeleteConfirmation = true },
                            ) {
                                Icon(
                                    Icons.Rounded.Delete,
                                    contentDescription = "Delete setup",
                                    tint = MaterialTheme.colorScheme.error,
                                )
                            }
                        } else {
                            Spacer(Modifier.size(48.dp))
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            TextButton(onClick = onDismiss) {
                                Text("Cancel")
                            }
                            Button(
                                onClick = { onSave(profileName, editedValues) },
                                enabled = profileName.isNotBlank() && baseState.policies.isNotEmpty(),
                            ) {
                                Text("Save")
                            }
                        }
                    }
                }
            }
        }
    }

    if (showDeleteConfirmation) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirmation = false },
            title = { Text("Delete setup?") },
            text = { Text("This setup is deleted for good.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        showDeleteConfirmation = false
                        onDelete()
                    },
                ) {
                    Text("Delete")
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteConfirmation = false }) {
                    Text("Cancel")
                }
            },
        )
    }
}

@Composable
private fun EmptyState(state: TunerState) {
    SectionCard(title = if (state.isLoading) "Scanning CPU Clusters" else "No CPU Clusters Found") {
        Text(
            text = if (state.isLoading) {
                "Scanning CPU clusters..."
            } else {
                "No compatible CPU frequency clusters were found."
            },
        )
    }
}

@Composable
private fun PrimeBoostLimitRow(limited: Boolean, onToggle: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(
                text = "Limit Prime core boost",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = "Caps the top frequency bin — trades peak spikes for cooler, sustained performance.",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        com.kei.pulse.ui.v2.PulseSwitch(checked = limited, onCheckedChange = onToggle)
    }
}

/** Friendly role + one-line caption for a CPU cluster (or the GPU), by order and core count. */
private fun clusterRole(policy: CpuPolicyInfo, policies: List<CpuPolicyInfo>): Pair<String, String?> {
    if (policy.isGpu) return "GPU" to null
    val cpu = policies.filterNot { it.isGpu }.sortedBy { it.id }
    val n = cpu.size
    val idx = cpu.indexOfFirst { it.id == policy.id }
    if (n <= 1 || idx < 0) return "CPU" to "Main processor cores"
    val name = when (idx) {
        0 -> "Efficiency"
        n - 1 -> "Prime"
        else -> "Performance"
    }
    val caption = when (name) {
        "Efficiency" -> "Light-load cores for battery life"
        "Prime" -> if (policy.cpuIds.size <= 1) "Single big core for peak speed" else "Big cores for peak speed"
        else -> "Mid cores for sustained load"
    }
    return name to caption
}

@Composable
private fun PolicyCard(
    policy: CpuPolicyInfo,
    selectedValue: Int,
    onValueChanged: (Int) -> Unit,
    compactMode: Boolean = false,
    actualValue: Int = selectedValue,
    enabled: Boolean = true,
    clusterName: String = if (policy.isGpu) "GPU" else "Cluster ${policy.id}",
    clusterCaption: String? = null,
) {
    val supported = policy.supportedFrequencies
    val displaySelectedValue = policy.clampToWritableMax(selectedValue)
    val currentIndex = supported.indexOf(displaySelectedValue).takeIf { it >= 0 } ?: supported.lastIndex
    val actualSatisfiesSelected = ProfileStateResolver.isPolicyValueSatisfied(
        policy = policy,
        requestedValue = selectedValue,
        actualValue = actualValue,
    )

    SectionCard(title = null) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                // The name gives way, not the clock chip: at the largest text the chip broke "Current" mid-word.
                modifier = Modifier.weight(1f, fill = false),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column {
                    Text(
                        text = clusterName,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    if (clusterCaption != null) {
                        Text(
                            text = clusterCaption,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    // A large font needs this room for the clock beside it (it broke into one letter per line).
                    val icons = if (com.kei.pulse.ui.v2.systemFontScale() > 1.1f) emptyList() else policy.cpuIds
                    icons.forEach { cpuId ->
                        Icon(
                            Icons.Filled.Memory,
                            contentDescription = "CPU $cpuId",
                            modifier = Modifier.size(14.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                        )
                    }
                }
            }
            Surface(
                color = if (actualSatisfiesSelected) {
                    MaterialTheme.colorScheme.primaryContainer
                } else {
                    MaterialTheme.colorScheme.tertiaryContainer
                },
                shape = RoundedCornerShape(999.dp),
            ) {
                Text(
                    text = "Current ${formatFrequency(actualValue, boosted = policy.isBoosted(actualValue))}",
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                    maxLines = 1,
                    softWrap = false,
                    style = MaterialTheme.typography.labelMedium,
                    color = if (actualSatisfiesSelected) {
                        MaterialTheme.colorScheme.onPrimaryContainer
                    } else {
                        MaterialTheme.colorScheme.onTertiaryContainer
                    },
                    textAlign = TextAlign.End,
                )
            }
        }
        CompositionLocalProvider(
            LocalMinimumInteractiveComponentSize provides if (compactMode) Dp.Unspecified else 48.dp,
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                PSlider(
                    value = currentIndex.toFloat(),
                    onValueChange = { raw ->
                        val index = raw.toInt().coerceIn(0, supported.lastIndex)
                        onValueChanged(supported[index])
                    },
                    valueRange = 0f..supported.lastIndex.toFloat(),
                    steps = (supported.size - 2).coerceAtLeast(0),
                    enabled = enabled,
                    colors = SliderDefaults.colors(
                        thumbColor = if (policy.isGpu) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.primary,
                        activeTrackColor = if (policy.isGpu) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.primary,
                        inactiveTrackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                        activeTickColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.25f),
                        inactiveTickColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.15f),
                    ),
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = formatFrequency(selectedValue, boosted = policy.isBoosted(selectedValue)),
                    style = MaterialTheme.typography.titleMedium,
                    color = if (policy.isGpu) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.primary,
                    textAlign = TextAlign.End,
                )
            }
        }
    }
}

@Composable
private fun SectionCard(
    title: String?,
    @Suppress("UNUSED_PARAMETER") containerColor: Color = MaterialTheme.colorScheme.surfaceContainerHigh,
    content: @Composable () -> Unit,
) {
    // 2.0: an inset panel inside the theme's cards (well fill, hairline, the control shape).
    val st = com.kei.pulse.ui.theme.LocalPulseStyle.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(st.controlShape)
            .background(st.well.copy(alpha = 0.55f))
            .border(1.dp, st.hairline, st.controlShape)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        CompositionLocalProvider(androidx.compose.material3.LocalContentColor provides st.ink) {
            title?.let {
                Text(
                    text = it,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            content()
        }
    }
}

private fun CpuPolicyInfo.clampToWritableMax(valueKhz: Int): Int {
    return valueKhz.coerceAtMost(selectableMaxFreq)
}

private fun CpuPolicyInfo.isBoosted(valueKhz: Int): Boolean {
    return valueKhz > selectableMaxFreq
}

internal fun formatFrequency(valueKhz: Int, boosted: Boolean = false): String {
    val base = when {
        valueKhz >= 1_000_000 -> String.format(java.util.Locale.US, "%.2f GHz", valueKhz / 1_000_000f)
        valueKhz >= 1_000 -> String.format(java.util.Locale.US, "%.0f MHz", valueKhz / 1_000f)
        else -> "$valueKhz kHz"
    }
    return if (boosted) "$base+" else base
}

/** A full-width notice on the main screen; tappable when [onClick] is given. */
@Composable
private fun NoticeCard(text: String, onClick: (() -> Unit)?) {
    val st = com.kei.pulse.ui.theme.LocalPulseStyle.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (onClick != null) Modifier.pulseFocusRing(st.controlShape) else Modifier)
            .clip(st.controlShape)
            .background(st.warn.copy(alpha = 0.10f))
            .border(1.dp, st.warn.copy(alpha = 0.45f), st.controlShape)
            .then(if (onClick != null) Modifier.clickable { onClick() } else Modifier)
            .padding(horizontal = 14.dp, vertical = 11.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        androidx.compose.material3.Icon(
            androidx.compose.material.icons.Icons.Rounded.WarningAmber,
            contentDescription = null,
            tint = st.warn,
            modifier = Modifier.size(18.dp),
        )
        Text(
            text = text,
            style = com.kei.pulse.ui.v2.bodyStyle(13.sp, st.ink),
            modifier = Modifier.weight(1f),
        )
    }
}
