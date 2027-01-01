package com.kei.pulse.ui

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuAnchorType
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import com.kei.pulse.ui.v2.PSlider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.kei.pulse.model.AppColorSource
import com.kei.pulse.model.AppSettings
import com.kei.pulse.model.OverlayElement
import com.kei.pulse.model.OverlayPreset
import com.kei.pulse.model.PerformanceProfile
import com.kei.pulse.model.PulseThemeId
import com.kei.pulse.model.RgbMode
import com.kei.pulse.model.RgbStick
import com.kei.pulse.model.TileInteractionBehavior
import com.kei.pulse.ui.v2.ScrollMoreHint
import com.kei.pulse.ui.v2.fadeBelow
import com.kei.pulse.ui.v2.hasMoreBelow
import com.kei.pulse.ui.v2.padScroll
import com.kei.pulse.ui.v2.padThrough
import kotlin.math.roundToInt

private val accentColorOptions = listOf(
    0xFF3F51B5.toInt(),
    0xFF006E1C.toInt(),
    0xFFB3261E.toInt(),
    0xFF8E24AA.toInt(),
    0xFF00639A.toInt(),
    0xFF9A4600.toInt(),
)

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
fun SettingsScreen(
    settings: AppSettings,
    onBack: () -> Unit,
    onPulseEnabledChange: (Boolean) -> Unit = {},
    onRgbModeChange: (RgbMode) -> Unit = {},
    onRgbManualTargetChange: (RgbStick) -> Unit = {},
    onRgbManualStickChange: (RgbStick, Int, Float) -> Unit = { _, _, _ -> },
    onColorSourceChange: (AppColorSource) -> Unit,
    onThemeChange: (PulseThemeId) -> Unit,
    onAccentColorChange: (Int) -> Unit,
    onTileTapBehaviorChange: (TileInteractionBehavior) -> Unit,
    onApplyLastProfileOnBootChange: (Boolean) -> Unit,
    onDetailedLoggingChange: (Boolean) -> Unit = {},
    onShareDiagnostics: () -> Unit = {},
    latestAnomaly: String? = null,
    sleepProfileOptions: List<PerformanceProfile>,
    onSleepProfileEnabledChange: (Boolean) -> Unit,
    onSleepProfileChange: (String?) -> Unit,
    onResetProfiles: () -> Unit,
    onExportProfiles: () -> Unit,
    onImportProfiles: () -> Unit,
    onRequestAddQuickSettingsTile: () -> Unit,
    canRequestAddQuickSettingsTile: Boolean,
    isQuickSettingsTileAdded: Boolean,
    perAppEnabled: Boolean = false,
    perAppConfiguredCount: Int = 0,
    onPerAppEnabledChange: (Boolean) -> Unit = {},
    onOpenPerApps: () -> Unit = {},
    perAppSwitchNotices: Boolean = true,
    onPerAppSwitchNoticesChange: (Boolean) -> Unit = {},
    overlayEnabled: Boolean = false,
    overlayPreset: OverlayPreset = OverlayPreset.COMPACT,
    overlayElements: Set<OverlayElement> = OverlayPreset.COMPACT.elements,
    overlayOpacity: Int = 90,
    /** The selected layout's size. */
    overlayScalePercent: Int = com.kei.pulse.model.OverlayScale.DEFAULT,
    onOverlayScaleChange: (Int) -> Unit = {},
    /** Where the selected layout sits (Compact and the panels each have their own place). */
    overlayAnchor: com.kei.pulse.model.OverlayAnchor = com.kei.pulse.model.OverlayAnchor.TOP,
    onOverlayAnchorChange: (com.kei.pulse.model.OverlayAnchor) -> Unit = {},
    onResetOverlayPosition: () -> Unit = {},
    /** True while the overlay is unlocked to be moved; [onMoveOverlay] unlocks (true) or locks (false) it. */
    overlayUnlocked: Boolean = false,
    onMoveOverlay: (Boolean) -> Unit = {},
    onOverlayEnabledChange: (Boolean) -> Unit = {},
    onOverlayProfiledOnlyChange: (Boolean) -> Unit = {},
    onOverlayPresetChange: (OverlayPreset) -> Unit = {},
    onOverlayElementToggle: (OverlayElement, Boolean) -> Unit = { _, _ -> },
    onOverlayOpacityChange: (Int) -> Unit = {},
    onQuickAccessChange: (Boolean) -> Unit = {},
    onQuickAccessShowHandleChange: (Boolean) -> Unit = {},
    onSetQuickAccessCombo: () -> Unit = {},
    onClearQuickAccessCombo: () -> Unit = {},
    capturingCombo: Boolean = false,
    /** Which category opens first (the Tune screen's RGB "Edit" opens Joystick RGB). */
    initialCategory: com.kei.pulse.ui.v2.SettingsCategory = com.kei.pulse.ui.v2.SettingsCategory.GENERAL,
    /** Scroll the Joystick RGB section into view on open (the Tune screen's RGB "Edit"). */
    scrollToRgb: Boolean = false,
) {
    var showResetConfirmation by remember { mutableStateOf(false) }
    val rgbAnchor = remember { androidx.compose.foundation.relocation.BringIntoViewRequester() }
    LaunchedEffect(scrollToRgb) { if (scrollToRgb) runCatching { rgbAnchor.bringIntoView() } }

    var category by androidx.compose.runtime.saveable.rememberSaveable(initialCategory) { mutableStateOf(initialCategory) }
    // Narrow screens show the list and the detail as two pages; wide ones side by side (the 2.0 board).
    var detailOpen by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(initialCategory != com.kei.pulse.ui.v2.SettingsCategory.GENERAL) }
    androidx.compose.foundation.layout.BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
    val wide = maxWidth >= 760.dp
    val showPreview = maxWidth >= 1100.dp && category == com.kei.pulse.ui.v2.SettingsCategory.OVERLAY
    androidx.activity.compose.BackHandler(enabled = !wide && detailOpen) { detailOpen = false }
    Row(modifier = Modifier.fillMaxSize()) {
    if (wide || !detailOpen) {
        com.kei.pulse.ui.v2.SettingsCategoryList(
            selected = category,
            onSelect = { category = it; detailOpen = true },
            modifier = if (wide) Modifier.width(272.dp) else Modifier.fillMaxWidth(),
            showSelection = wide,
        )
    }
    if (wide || detailOpen) {
    // One scroll position per category: a shared one opened the next category part-way down, its title out of
    // view (Odin 3, 2026-11-25).
    val detailScroll = remember(category) { androidx.compose.foundation.ScrollState(0) }
    Box(Modifier.weight(1f).fillMaxHeight()) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .fadeBelow(detailScroll.hasMoreBelow())
            .padScroll(detailScroll)
            .verticalScroll(detailScroll)
            .navigationBarsPadding()
            .padding(horizontal = 24.dp, vertical = 22.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        com.kei.pulse.ui.v2.SettingsDetailHeader(category, onBack = if (wide) null else ({ detailOpen = false }))

        if (category == com.kei.pulse.ui.v2.SettingsCategory.GENERAL) SettingsSection(title = "PULSE") {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(
                    modifier = Modifier.weight(1f).padding(end = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = if (settings.pulseEnabled) "PULSE is active" else "System in control",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = "Master switch. Off hands the clocks, fan and joystick lights back to your device and stops " +
                            "PULSE. Your settings are kept. Turn it off before uninstalling.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                com.kei.pulse.ui.v2.PulseSwitch(
                    checked = settings.pulseEnabled,
                    onCheckedChange = onPulseEnabledChange,
                )
            }
        }

        if (category == com.kei.pulse.ui.v2.SettingsCategory.APPEARANCE) SettingsSection(title = "Theme") {
            ThemeSelector(selected = settings.themeId, onSelect = onThemeChange)
        }

        if (category == com.kei.pulse.ui.v2.SettingsCategory.GENERAL) SettingsSection(title = "Startup") {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(
                    modifier = Modifier.weight(1f).padding(end = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = "Apply last profile on device boot",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = "When enabled, the app will attempt to restore the last applied profile after boot. Not used while AutoTDP is your mode: it sets the clocks in each game.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                com.kei.pulse.ui.v2.PulseSwitch(
                    checked = settings.applyLastProfileOnBoot,
                    onCheckedChange = onApplyLastProfileOnBootChange,
                )
            }
        }

        if (category == com.kei.pulse.ui.v2.SettingsCategory.DIAGNOSTICS) SettingsSection(title = "Diagnostics") {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(
                    modifier = Modifier.weight(1f).padding(end = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = "Detailed logging",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = "Record a durable performance log you can share for debugging. Off by " +
                            "default; uses a little storage and battery while on.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                com.kei.pulse.ui.v2.PulseSwitch(
                    checked = settings.detailedLoggingEnabled,
                    onCheckedChange = onDetailedLoggingChange,
                )
            }

            // The description above has always promised a log "you can share" — until now there was no way
            // to share it without a PC and adb. Crash reports are captured whether or not the switch is on,
            // so this has something to send even on a first, unreproduced bug.
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(
                    modifier = Modifier.weight(1f).padding(end = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = "Share diagnostics",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = "Send the latest log and any crash reports. Crash reports are always saved, " +
                            "even with detailed logging off.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                com.kei.pulse.ui.v2.PTextButton(onClick = onShareDiagnostics) {
                    Text("Share")
                }
            }

            // The self-diagnosis engine has always run on-device and reported only into a log file the user
            // could not read. Showing the latest finding means a report can be "it says restore-miss" with
            // no file transfer at all — the cheapest diagnostic channel that exists.
            if (latestAnomaly != null) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = "Latest self-check finding",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = latestAnomaly,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        if (category == com.kei.pulse.ui.v2.SettingsCategory.GENERAL) SettingsSection(title = "Sleep") {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top,
            ) {
                Column(
                    modifier = Modifier.weight(1f).padding(end = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = "Apply a setup while asleep",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = "When enabled, PULSE keeps a low-priority notification so it can apply this setup when the screen turns off and restore the previous limits when the device wakes.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                com.kei.pulse.ui.v2.PulseSwitch(
                    checked = settings.sleepProfileEnabled,
                    onCheckedChange = onSleepProfileEnabledChange,
                    enabled = sleepProfileOptions.isNotEmpty(),
                )
            }
            if (sleepProfileOptions.isEmpty()) {
                Text(
                    text = "No setups are available yet.",
                    style = MaterialTheme.typography.bodyMedium,
                )
            } else {
                SettingsControlGroup(label = "Setup while asleep") {
                    SleepProfileSelector(
                        profiles = sleepProfileOptions,
                        selectedProfileId = settings.sleepProfileId,
                        enabled = settings.sleepProfileEnabled,
                        onChange = onSleepProfileChange,
                    )
                }
            }
        }

        if (category == com.kei.pulse.ui.v2.SettingsCategory.GENERAL) SettingsSection(title = "Quick Settings tile") {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Add PULSE to Quick Settings",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
                com.kei.pulse.ui.v2.PTextButton(
                    onClick = onRequestAddQuickSettingsTile,
                    enabled = canRequestAddQuickSettingsTile && !isQuickSettingsTileAdded,
                ) {
                    Text(
                        when {
                            isQuickSettingsTileAdded -> "Tile already added"
                            canRequestAddQuickSettingsTile -> "Add tile"
                            else -> "Unavailable"
                        },
                    )
                }
            }
            SettingsControlGroup(label = "Single tap") {
                TileBehaviorSelector(
                    selected = settings.tileTapBehavior,
                    onChange = onTileTapBehaviorChange,
                )
            }
        }

        if (category == com.kei.pulse.ui.v2.SettingsCategory.PROFILES) SettingsSection(title = "Per-game profiles") {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top,
            ) {
                Column(
                    modifier = Modifier.weight(1f).padding(end = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = "Use per-game profiles",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = "Applies a game's own profile when you open it, and puts your settings back when you leave. Off keeps your profiles but uses none of them. Needs the Usage access permission.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                com.kei.pulse.ui.v2.PulseSwitch(
                    checked = perAppEnabled,
                    onCheckedChange = onPerAppEnabledChange,
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = if (perAppConfiguredCount == 1) {
                        "1 game set up"
                    } else {
                        "$perAppConfiguredCount games set up"
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                com.kei.pulse.ui.v2.PTextButton(onClick = onOpenPerApps) {
                    Text("Set up games")
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(
                    modifier = Modifier.weight(1f).padding(end = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = "Game banner",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = "Show a short banner when a game with its own profile starts, and when you leave it.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                com.kei.pulse.ui.v2.PulseSwitch(
                    checked = perAppSwitchNotices,
                    onCheckedChange = onPerAppSwitchNoticesChange,
                )
            }
        }

        if (category == com.kei.pulse.ui.v2.SettingsCategory.OVERLAY) SettingsSection(title = "On-screen overlay") {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top,
            ) {
                Column(
                    modifier = Modifier.weight(1f).padding(end = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = "Show in-game overlay",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = "Floats live FPS, clocks, temps, power and battery time left over your games and apps. Needs the \"Display over other apps\" permission. To place it, pick a position below, or use Move overlay here, in the Quick Access bar or in PULSE's notification.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                com.kei.pulse.ui.v2.PulseSwitch(
                    checked = overlayEnabled,
                    onCheckedChange = onOverlayEnabledChange,
                )
            }
            if (overlayEnabled) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.Top,
                ) {
                    Column(
                        modifier = Modifier.weight(1f).padding(end = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            text = "Only over apps with a profile",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = "Hide the overlay over apps that have no profile of their own, such as a browser. " +
                                "Off shows it over every app.",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                    com.kei.pulse.ui.v2.PulseSwitch(
                        checked = settings.overlayProfiledAppsOnly,
                        onCheckedChange = onOverlayProfiledOnlyChange,
                    )
                }
            }
            SettingsControlGroup(label = "Layout") {
                com.kei.pulse.ui.v2.OverlayLayoutCards(selected = overlayPreset, onSelect = onOverlayPresetChange)
            }
            // Every layout can be shrunk (each keeps its own size).
            SettingsControlGroup(label = "${overlayPreset.label} size · $overlayScalePercent%") {
                PSlider(
                    value = overlayScalePercent.toFloat(),
                    onValueChange = { onOverlayScaleChange(it.roundToInt()) },
                    valueRange = com.kei.pulse.model.OverlayScale.MIN.toFloat()..com.kei.pulse.model.OverlayScale.MAX.toFloat(),
                    steps = (com.kei.pulse.model.OverlayScale.MAX - com.kei.pulse.model.OverlayScale.MIN) / com.kei.pulse.model.OverlayScale.STEP - 1,
                )
            }
            // Compact and the panels each keep their own place: a picked spot, or where it was dragged.
            val positionLabel = if (overlayAnchor == com.kei.pulse.model.OverlayAnchor.CUSTOM) {
                "${overlayPreset.label} position · where you moved it"
            } else {
                "${overlayPreset.label} position"
            }
            SettingsControlGroup(label = positionLabel) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    val spots = com.kei.pulse.model.OverlayAnchor.SPOTS
                    spots.chunked(3).forEach { row ->
                        com.kei.pulse.ui.v2.PSegmented(
                            options = row.map { com.kei.pulse.ui.v2.Seg(it.label) },
                            selected = row.indexOf(overlayAnchor),
                            onSelect = { i -> onOverlayAnchorChange(row[i]) },
                            fill = true,
                        )
                    }
                    if (overlayEnabled) {
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                            com.kei.pulse.ui.v2.GhostButton(
                                if (overlayUnlocked) "Lock it now" else "Move overlay",
                                onClick = { onMoveOverlay(!overlayUnlocked) },
                            )
                            com.kei.pulse.ui.v2.GhostButton("Reset position", onClick = onResetOverlayPosition)
                        }
                    }
                    Text(
                        text = if (overlayUnlocked) {
                            "Ready to move: open your game, then drag the overlay or nudge it with the D-pad. " +
                                "Press Done (A or B) when it's where you want it."
                        } else {
                            "In your game, Move overlay lets you drag the overlay anywhere or nudge it with the D-pad. " +
                                "Press Done (A or B) to lock it in place. A locked overlay never blocks your taps or controller."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            SettingsControlGroup(label = "Opacity · $overlayOpacity%") {
                PSlider(
                    value = overlayOpacity.toFloat(),
                    onValueChange = { onOverlayOpacityChange(it.roundToInt()) },
                    valueRange = 40f..100f,
                )
            }
            // The preview sits beside the page on a wide screen; on a handheld it goes here, under the controls
            // it shows (at 1100 dp it never appeared on the Odin 3 or Portal).
            if (!showPreview) {
                com.kei.pulse.ui.v2.OverlayPreviewPane(
                    preset = overlayPreset,
                    elements = overlayElements,
                    opacityPercent = overlayOpacity,
                    scalePercent = overlayScalePercent,
                    anchor = overlayAnchor,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            SettingsControlGroup(label = "Shown items") {
                Text(
                    text = "Tap to add or remove. Grouped by what they measure. Compact shows FPS, load, temps, power and " +
                        "time left; core bars and the chip name need Full.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OverlayItemGroups.forEach { group ->
                    OverlayItemGroup(
                        title = group.title,
                        items = group.items,
                        selected = overlayElements,
                        onToggle = onOverlayElementToggle,
                    )
                }
            }
        }

        if (category == com.kei.pulse.ui.v2.SettingsCategory.OVERLAY) SettingsSection(title = "Quick Access bar") {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top,
            ) {
                Column(
                    modifier = Modifier.weight(1f).padding(end = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = "Quick Access bar",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = "Adjust performance, fan, and lighting without leaving your game. Open the panel " +
                            "with the edge handle or your controller shortcut — changes apply instantly.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                com.kei.pulse.ui.v2.PulseSwitch(
                    checked = settings.quickAccessEnabled,
                    onCheckedChange = onQuickAccessChange,
                )
            }
            if (settings.quickAccessEnabled) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.Top,
                ) {
                    Column(
                        modifier = Modifier.weight(1f).padding(end = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Text(
                            text = "Edge handle",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        Text(
                            text = "Show a small tab on the screen edge that opens the panel.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    com.kei.pulse.ui.v2.PulseSwitch(
                        checked = settings.quickAccessShowHandle,
                        onCheckedChange = onQuickAccessShowHandleChange,
                    )
                }
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = "Controller shortcut: " +
                            com.kei.pulse.data.InputComboParser.displayName(
                                com.kei.pulse.data.InputComboParser.decode(settings.quickAccessCombo),
                            ),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (capturingCombo) {
                            Text(
                                text = "Hold the buttons on your controller…",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.align(Alignment.CenterVertically),
                            )
                        } else {
                            com.kei.pulse.ui.v2.PTextButton(onClick = onSetQuickAccessCombo) { Text("Set shortcut") }
                            com.kei.pulse.ui.v2.PTextButton(onClick = onClearQuickAccessCombo) { Text("Clear") }
                        }
                    }
                }
            }
        }

        if (category == com.kei.pulse.ui.v2.SettingsCategory.APPEARANCE && com.kei.pulse.model.DeviceLights.supported) SettingsSection(title = "Joystick RGB", modifier = Modifier.bringIntoViewRequester(rgbAnchor)) {
            Text(
                text = "Color the controller's joystick LEDs. Battery and Heat glow with device status; " +
                    (if (com.kei.pulse.model.DeviceLights.ayaneo) {
                        "Manual sets one color for both sticks (AYANEO lights both sticks in the same color). "
                    } else {
                        "Manual sets your own color per stick. "
                    }) +
                    "Picking a mode turns the lights on; Off puts them back as they were.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                RgbMode.entries.forEach { mode ->
                    com.kei.pulse.ui.v2.PulseFilterChip(
                        selected = settings.rgbMode == mode,
                        onClick = { onRgbModeChange(mode) },
                        label = { Text(mode.label) },
                    )
                }
            }
            if (settings.rgbMode == RgbMode.MANUAL) {
                ManualRgbControls(
                    settings = settings,
                    onTargetChange = onRgbManualTargetChange,
                    onStickChange = onRgbManualStickChange,
                )
            }
        }

        if (category == com.kei.pulse.ui.v2.SettingsCategory.PROFILES) SettingsSection(title = "Saved setups") {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top,
            ) {
                Column(
                    modifier = Modifier.weight(1f).padding(end = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = "Share setups",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = "Export your saved setups to a file, or import a shared one.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    com.kei.pulse.ui.v2.PTextButton(onClick = onImportProfiles) {
                        Text("Import")
                    }
                    com.kei.pulse.ui.v2.PTextButton(onClick = onExportProfiles) {
                        Text("Export")
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top,
            ) {
                Column(
                    modifier = Modifier.weight(1f).padding(end = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = "Delete all saved setups",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = "Removes every setup you've saved. Stock stays.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                com.kei.pulse.ui.v2.PTextButton(onClick = { showResetConfirmation = true }) {
                    Text("Delete all")
                }
            }
        }
        if (category == com.kei.pulse.ui.v2.SettingsCategory.DIAGNOSTICS) SettingsSection(title = "About") {
            Text(
                text = "P.U.L.S.E.",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.primary,
            )
            Text(
                text = "Performance Utility for Load and System Efficiency",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = "No-root performance tuning for AYN, Retroid and AYANEO handhelds.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = "Tested on",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.padding(top = 6.dp),
            )
            com.kei.pulse.model.TestedDevices.byMaker.forEach { (maker, devices) ->
                Row {
                    Text(
                        text = maker,
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        // At least 72 dp, wider when the text is: "AYANEO" broke in two at the largest text.
                        modifier = Modifier.widthIn(min = 72.dp),
                        maxLines = 1,
                        softWrap = false,
                    )
                    Text(
                        text = devices.joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
            // Without this, neither the user nor a maintainer could tell which build a report came from.
            Text(
                text = "Version ${com.kei.pulse.BuildConfig.VERSION_NAME} " +
                    "(build ${com.kei.pulse.BuildConfig.VERSION_CODE})",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
    ScrollMoreHint(
        more = detailScroll.hasMoreBelow(),
    )
    }
    }
    if (showPreview) {
        com.kei.pulse.ui.v2.OverlayPreviewPane(
            preset = overlayPreset,
            elements = overlayElements,
            opacityPercent = overlayOpacity,
            scalePercent = overlayScalePercent,
            anchor = overlayAnchor,
            modifier = Modifier
                .width(340.dp)
                .padding(top = 22.dp, end = 20.dp),
        )
    }
    }
    }

    if (showResetConfirmation) {
        AlertDialog(
            onDismissRequest = { showResetConfirmation = false },
            title = { Text("Delete all saved setups?") },
            text = {
                Text("Every setup you've saved is deleted for good. Export them first if you want to keep them.")
            },
            confirmButton = {
                com.kei.pulse.ui.v2.PTextButton(
                    onClick = {
                        showResetConfirmation = false
                        onResetProfiles()
                    },
                ) {
                    Text("Delete all")
                }
            },
            dismissButton = {
                com.kei.pulse.ui.v2.PTextButton(onClick = { showResetConfirmation = false }) {
                    Text("Cancel")
                }
            },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SleepProfileSelector(
    profiles: List<PerformanceProfile>,
    selectedProfileId: String?,
    enabled: Boolean,
    onChange: (String?) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val selectedProfile = profiles.firstOrNull { profile -> profile.id == selectedProfileId }

    ExposedDropdownMenuBox(
        expanded = expanded,
        onExpandedChange = { if (enabled) expanded = !expanded },
    ) {
        OutlinedTextField(
            value = selectedProfile?.name ?: "Select a setup",
            onValueChange = {},
            readOnly = true,
            enabled = enabled,
            modifier = Modifier
                .menuAnchor(MenuAnchorType.PrimaryNotEditable, enabled = enabled)
                .padThrough { if (enabled) expanded = !expanded }
                .fillMaxWidth(),
            trailingIcon = {
                ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded)
            },
            colors = ExposedDropdownMenuDefaults.outlinedTextFieldColors(),
            singleLine = true,
        )
        ExposedDropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
        ) {
            profiles.forEach { profile ->
                DropdownMenuItem(
                    text = { Text(profile.name) },
                    onClick = {
                        onChange(profile.id)
                        expanded = false
                    },
                )
            }
        }
    }
}

@Composable
private fun ThemeModeSelector(
    selected: AppColorSource,
    onChange: (AppColorSource) -> Unit,
    selectedAccentColor: Int,
    onAccentColorChange: (Int) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        ThemeModeOption(
            title = "System colors",
            selected = selected == AppColorSource.SYSTEM,
            onClick = { onChange(AppColorSource.SYSTEM) },
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RadioButton(
                selected = selected == AppColorSource.CUSTOM_ACCENT,
                onClick = { onChange(AppColorSource.CUSTOM_ACCENT) },
            )
            Text(
                text = "Custom",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(start = 8.dp),
            )
            Row(
                modifier = Modifier.padding(start = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                accentColorOptions.forEach { accentColor ->
                    AccentSwatch(
                        color = Color(accentColor),
                        selected = selectedAccentColor == accentColor,
                        onClick = {
                            onChange(AppColorSource.CUSTOM_ACCENT)
                            onAccentColorChange(accentColor)
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun ThemeModeOption(
    title: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(
            selected = selected,
            onClick = onClick,
        )
        Column(
            modifier = Modifier
                .padding(start = 8.dp)
                .weight(1f),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
}

@Composable
private fun AccentSwatch(
    color: Color,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(28.dp)
            .background(color, CircleShape)
            .border(
                width = if (selected) 3.dp else 1.dp,
                color = if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.outline,
                shape = CircleShape,
            )
            .clickable(onClick = onClick),
    )
}

@Composable
private fun TileBehaviorSelector(
    selected: TileInteractionBehavior,
    onChange: (TileInteractionBehavior) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TileBehaviorOption(
            title = "Mode panel",
            selected = selected == TileInteractionBehavior.SHOW_DIALOG,
            onClick = { onChange(TileInteractionBehavior.SHOW_DIALOG) },
            modifier = Modifier.weight(1f),
        )
        TileBehaviorOption(
            title = "Next mode",
            selected = selected == TileInteractionBehavior.CYCLE_PROFILES,
            onClick = { onChange(TileInteractionBehavior.CYCLE_PROFILES) },
            modifier = Modifier.weight(1f),
        )
        TileBehaviorOption(
            title = "Open app",
            selected = selected == TileInteractionBehavior.OPEN_APP,
            onClick = { onChange(TileInteractionBehavior.OPEN_APP) },
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun TileBehaviorOption(
    title: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(
            selected = selected,
            onClick = onClick,
        )
        Column(
            modifier = Modifier
                .padding(start = 4.dp)
                .weight(1f),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
}

@Composable
private fun ManualRgbControls(
    settings: AppSettings,
    onTargetChange: (RgbStick) -> Unit,
    onStickChange: (RgbStick, Int, Float) -> Unit,
) {
    // One-color devices (AYANEO) edit both sticks at once: no stick choice there.
    val perStick = com.kei.pulse.model.DeviceLights.perStickHere
    val target = com.kei.pulse.model.DeviceLights.manualTarget(settings.rgbManualTarget, perStick)
    // The edited stick's stored color (at full value) + brightness. "Both" edits from the Left values.
    val storedColor = if (target == RgbStick.RIGHT) settings.rgbManualRightColor else settings.rgbManualLeftColor
    val storedBright = if (target == RgbStick.RIGHT) settings.rgbManualRightBrightness else settings.rgbManualLeftBrightness

    // Local pick state, re-seeded whenever the edited stick changes so each loads its own stored values.
    val seedHue = remember(target) { FloatArray(3).also { android.graphics.Color.colorToHSV(storedColor, it) }[0] }
    var hue by remember(target) { mutableStateOf(seedHue) }
    var bright by remember(target) { mutableStateOf(storedBright) }

    fun commit() = onStickChange(target, android.graphics.Color.HSVToColor(floatArrayOf(hue, 1f, 1f)), bright)

    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Left — stick target + L/R swatches
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(
                text = if (perStick) "Stick" else "Both sticks",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
            )
            if (perStick) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                RgbStick.entries.forEach { stick ->
                    com.kei.pulse.ui.v2.PulseFilterChip(
                        selected = target == stick,
                        onClick = { onTargetChange(stick) },
                        label = { Text(stick.label) },
                    )
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                val (shownLeft, shownRight) = com.kei.pulse.model.DeviceLights.shownColors(
                    settings.rgbManualLeftColor, settings.rgbManualRightColor, perStick,
                )
                val shownRightBright = if (perStick) settings.rgbManualRightBrightness else settings.rgbManualLeftBrightness
                ManualStickSwatch("L", shownLeft, settings.rgbManualLeftBrightness)
                ManualStickSwatch("R", shownRight, shownRightBright)
            }
        }
        // Right — the wordmark picker, fixed width, flush to the right edge
        Column(
            modifier = Modifier.width(380.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            PulseColorPicker(
                modifier = Modifier.fillMaxWidth(),
                hue = hue,
                brightness = bright,
                onHue = { hue = it },
                onBrightness = { bright = it },
                onCommit = { commit() },
            )
            Row(modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp)) {
                Text(
                    text = "color",
                    modifier = Modifier.weight(17f),
                    textAlign = TextAlign.Center,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = "brightness",
                    modifier = Modifier.weight(12f),
                    textAlign = TextAlign.Center,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun ManualStickSwatch(label: String, color: Int, brightness: Float) {
    val b = brightness.coerceIn(0f, 1f)
    val swatch = Color(
        red = (((color shr 16) and 0xFF) * b) / 255f,
        green = (((color shr 8) and 0xFF) * b) / 255f,
        blue = ((color and 0xFF) * b) / 255f,
    )
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(
            modifier = Modifier
                .size(24.dp)
                .background(swatch, CircleShape)
                .border(1.dp, MaterialTheme.colorScheme.outline, CircleShape),
        )
        Text(label, style = MaterialTheme.typography.labelMedium)
    }
}

private val PULSE_GLYPHS = listOf(
    listOf("11110", "10001", "10001", "11110", "10000", "10000", "10000"), // P
    listOf("10001", "10001", "10001", "10001", "10001", "10001", "01110"), // U
    listOf("10000", "10000", "10000", "10000", "10000", "10000", "11111"), // L
    listOf("01111", "10000", "10000", "01110", "00001", "00001", "11110"), // S
    listOf("11111", "10000", "10000", "11110", "10000", "10000", "11111"), // E
)

/**
 * The PULSE wordmark, made into the picker. P-U-L are a hue spectrum — drag across to choose colour. S-E are a
 * brightness ramp in the chosen hue — drag up/down to choose brightness. Equalizer bars above and below pulse.
 * Left ~3/5 (x < split) edits colour by x; right ~2/5 edits brightness by y. Commits on release.
 */
@Composable
private fun PulseColorPicker(
    hue: Float,
    brightness: Float,
    onHue: (Float) -> Unit,
    onBrightness: (Float) -> Unit,
    onCommit: () -> Unit,
    modifier: Modifier = Modifier,
) {
    // pointerInput(Unit) runs once and captures these — keep them fresh so switching sticks isn't ignored.
    val latestOnHue = rememberUpdatedState(onHue)
    val latestOnBrightness = rememberUpdatedState(onBrightness)
    val latestOnCommit = rememberUpdatedState(onCommit)
    val barAlpha by rememberInfiniteTransition(label = "bars").animateFloat(
        initialValue = 0.4f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(animation = tween(1300, easing = LinearEasing), repeatMode = RepeatMode.Reverse),
        label = "barAlpha",
    )
    Canvas(
        modifier = modifier
            .aspectRatio(2.4f)
            .pointerInput(Unit) {
                // One low-level gesture that CONSUMES from touch-down, so the parent vertical scroll can't steal
                // the drag (the old tap+drag detectors fought the scroll and froze). Handles tap and drag alike.
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    down.consume()
                    pickFromPosition(down.position, size.width.toFloat(), size.height.toFloat(), latestOnHue.value, latestOnBrightness.value)
                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        if (!change.pressed) break
                        change.consume()
                        pickFromPosition(change.position, size.width.toFloat(), size.height.toFloat(), latestOnHue.value, latestOnBrightness.value)
                    }
                    latestOnCommit.value()
                }
            },
    ) {
        val w = size.width
        val h = size.height
        val px = w * 0.04f
        val b = (w - px * 2f) / 29f
        val topOff = (h - 12.6f * b) / 2f
        val barH = 1.6f * b
        val letterY0 = topOff + 2.4f * b
        val letterH = 7f * b
        val barBotY = topOff + 10.2f * b
        val segGap = b * 0.3f

        fun bars(y: Float) {
            val cz = listOf(Color(0xFFE23B86), Color(0xFF2BD07A), Color(0xFF5B7CFF), Color(0xFFB56CFF))
            val czSeg = (17f * b - 3 * segGap) / 4f
            for (k in 0..3) drawRect(cz[k].copy(alpha = barAlpha), Offset(px + k * (czSeg + segGap), y), Size(czSeg, barH))
            val bzStart = px + 18f * b
            val bz = listOf(Color(0xFFCFD6E6), Color(0xFF9AA3B8), Color(0xFF5B6478))
            val bzSeg = (11f * b - 2 * segGap) / 3f
            for (k in 0..2) drawRect(bz[k].copy(alpha = barAlpha), Offset(bzStart + k * (bzSeg + segGap), y), Size(bzSeg, barH))
        }
        bars(topOff)
        bars(barBotY)

        val blk = b * 0.84f
        for (i in 0..4) {
            val glyph = PULSE_GLYPHS[i]
            val lx = px + i * 6f * b
            for (r in 0..6) for (c in 0..4) {
                if (glyph[r][c] != '1') continue
                val fill = if (i < 3) {
                    Color(android.graphics.Color.HSVToColor(floatArrayOf((i * 5 + c) / 14f * 360f, 0.85f, 1f)))
                } else {
                    Color(android.graphics.Color.HSVToColor(floatArrayOf(hue, 0.85f, (1f - r / 6f).coerceIn(0.08f, 1f))))
                }
                drawRect(fill, Offset(lx + c * b, letterY0 + r * b), Size(blk, blk))
            }
        }

        val cw = 3.dp.toPx()
        // Hue cursor — vertical line over the P-U-L spectrum.
        val hx = px + (hue / 360f).coerceIn(0f, 1f) * 17f * b
        drawRect(Color.Black.copy(alpha = 0.5f), Offset(hx - cw, letterY0 - b * 0.4f), Size(cw * 2.2f, letterH + b * 0.8f))
        drawRect(Color.White, Offset(hx - cw / 2f, letterY0 - b * 0.4f), Size(cw, letterH + b * 0.8f))
        // Brightness cursor — horizontal line over the S-E ramp.
        val seL = px + 18f * b
        val seR = px + 29f * b
        val by = letterY0 + (1f - brightness.coerceIn(0f, 1f)) * letterH
        drawRect(Color.Black.copy(alpha = 0.5f), Offset(seL, by - cw), Size(seR - seL, cw * 2.2f))
        drawRect(Color.White, Offset(seL, by - cw / 2f), Size(seR - seL, cw))
    }
}

/** Map a touch position to hue (left zone, by x) or brightness (right zone, by y), matching the draw geometry. */
private fun pickFromPosition(pos: Offset, w: Float, h: Float, onHue: (Float) -> Unit, onBrightness: (Float) -> Unit) {
    val px = w * 0.04f
    val b = (w - px * 2f) / 29f
    val splitX = px + 17.5f * b
    val letterY0 = (h - 12.6f * b) / 2f + 2.4f * b
    val letterH = 7f * b
    if (pos.x < splitX) {
        onHue(((pos.x - px) / (17f * b)).coerceIn(0f, 1f) * 360f)
    } else {
        onBrightness((1f - (pos.y - letterY0) / letterH).coerceIn(0f, 1f))
    }
}

@Composable
private fun SettingsControlGroup(
    label: String,
    content: @Composable () -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        com.kei.pulse.ui.v2.SectionTitle(label)
        content()
    }
}

/** A hardware-domain grouping of overlay items, so the picker reads like an Afterburner/Adrenalin OSD config. */
private class OverlayItemGroupDef(val title: String, val items: List<Pair<OverlayElement, String>>)

// Short, in-context labels (the group header carries the "GPU"/"CPU" prefix) covering all 15 OverlayElements.
private val OverlayItemGroups = listOf(
    OverlayItemGroupDef(
        "Frame rate",
        listOf(OverlayElement.FPS to "FPS", OverlayElement.FPS_TREND to "Avg · Low · Trend"),
    ),
    OverlayItemGroupDef(
        "GPU",
        listOf(
            OverlayElement.GPU_LOAD to "Load",
            OverlayElement.GPU_CLOCK to "Clock",
            OverlayElement.GPU_TEMP to "Temp",
        ),
    ),
    OverlayItemGroupDef(
        "CPU",
        listOf(
            OverlayElement.CPU_LOAD to "Load",
            OverlayElement.CPU_CLOCK to "Clock",
            OverlayElement.CPU_TEMP to "Temp",
            OverlayElement.CORE_BARS to "Core bars",
        ),
    ),
    OverlayItemGroupDef(
        "System",
        listOf(
            OverlayElement.RAM to "RAM",
            OverlayElement.POWER to "Power",
            OverlayElement.BATTERY_LEFT to "Time left",
        ),
    ),
    OverlayItemGroupDef(
        "Status",
        listOf(
            OverlayElement.AUTOTDP to "AutoTDP",
            OverlayElement.SESSION_TIMER to "Timer",
            OverlayElement.SOC_NAME to "Chip name",
        ),
    ),
)

/** One domain row: a muted caption + a wrapping cluster of toggle chips (checked = shown on the overlay). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun OverlayItemGroup(
    title: String,
    items: List<Pair<OverlayElement, String>>,
    selected: Set<OverlayElement>,
    onToggle: (OverlayElement, Boolean) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            text = title.uppercase(),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            items.forEach { (element, label) ->
                val isOn = element in selected
                com.kei.pulse.ui.v2.PulseFilterChip(
                    selected = isOn,
                    onClick = { onToggle(element, !isOn) },
                    label = { Text(label) },
                    leadingIcon = if (isOn) {
                        { Icon(Icons.Filled.Check, contentDescription = null, modifier = Modifier.size(16.dp)) }
                    } else {
                        null
                    },
                )
            }
        }
    }
}

@Composable
private fun SettingsSection(
    title: String,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    // Each page holds several sections, so each card names itself under the page header.
    com.kei.pulse.ui.v2.PCard(modifier = modifier, spacing = 14.dp) {
        com.kei.pulse.ui.v2.SectionTitle(title)
        content()
    }
}

@Composable
private fun ThemeSelector(
    selected: PulseThemeId,
    onSelect: (PulseThemeId) -> Unit,
) {
    com.kei.pulse.ui.v2.ThemeCards(selected = selected, onSelect = onSelect)
}
