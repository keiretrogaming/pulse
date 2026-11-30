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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.kei.pulse.R
import com.kei.pulse.i18n.AppLanguage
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
import com.kei.pulse.ui.v2.pulseFocusRing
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
    onLanguageChange: (AppLanguage) -> Unit = {},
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
    /** The selected layout's size (Detailed / Full only — Compact has none). */
    overlayScalePercent: Int = com.kei.pulse.model.OverlayScale.DEFAULT,
    onOverlayScaleChange: (Int) -> Unit = {},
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

        if (category == com.kei.pulse.ui.v2.SettingsCategory.GENERAL) SettingsSection(title = stringResource(R.string.settings_section_pulse)) {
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
                        text = stringResource(if (settings.pulseEnabled) R.string.pulse_active else R.string.pulse_system_in_control),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = stringResource(R.string.pulse_master_desc),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                com.kei.pulse.ui.v2.PulseSwitch(
                    checked = settings.pulseEnabled,
                    onCheckedChange = onPulseEnabledChange,
                )
            }
        }

        if (category == com.kei.pulse.ui.v2.SettingsCategory.APPEARANCE) SettingsSection(title = stringResource(R.string.settings_section_theme)) {
            ThemeSelector(selected = settings.themeId, onSelect = onThemeChange)
        }

        if (category == com.kei.pulse.ui.v2.SettingsCategory.APPEARANCE) SettingsSection(title = stringResource(R.string.settings_section_language)) {
            LanguageSelector(selected = settings.appLanguage, onSelect = onLanguageChange)
        }

        if (category == com.kei.pulse.ui.v2.SettingsCategory.GENERAL) SettingsSection(title = stringResource(R.string.settings_section_startup)) {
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
                        text = stringResource(R.string.startup_apply_last_title),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = stringResource(R.string.startup_apply_last_desc),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                com.kei.pulse.ui.v2.PulseSwitch(
                    checked = settings.applyLastProfileOnBoot,
                    onCheckedChange = onApplyLastProfileOnBootChange,
                )
            }
        }

        if (category == com.kei.pulse.ui.v2.SettingsCategory.DIAGNOSTICS) SettingsSection(title = stringResource(R.string.settings_section_diagnostics)) {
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
                        text = stringResource(R.string.diag_logging_title),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = stringResource(R.string.diag_logging_desc),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                com.kei.pulse.ui.v2.PulseSwitch(
                    checked = settings.detailedLoggingEnabled,
                    onCheckedChange = onDetailedLoggingChange,
                )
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
                        text = stringResource(R.string.diag_share_title),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = stringResource(R.string.diag_share_desc),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                com.kei.pulse.ui.v2.PTextButton(onClick = onShareDiagnostics) {
                    Text(stringResource(R.string.diag_share_btn))
                }
            }

            if (latestAnomaly != null) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = stringResource(R.string.diag_self_check),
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

        if (category == com.kei.pulse.ui.v2.SettingsCategory.GENERAL) SettingsSection(title = stringResource(R.string.settings_section_sleep)) {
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
                        text = stringResource(R.string.sleep_apply_title),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = stringResource(R.string.sleep_apply_desc),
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
                    text = stringResource(R.string.sleep_no_setups),
                    style = MaterialTheme.typography.bodyMedium,
                )
            } else {
                SettingsControlGroup(label = stringResource(R.string.sleep_setup_label)) {
                    SleepProfileSelector(
                        profiles = sleepProfileOptions,
                        selectedProfileId = settings.sleepProfileId,
                        enabled = settings.sleepProfileEnabled,
                        onChange = onSleepProfileChange,
                    )
                }
            }
        }

        if (category == com.kei.pulse.ui.v2.SettingsCategory.GENERAL) SettingsSection(title = stringResource(R.string.settings_section_qs_tile)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.qs_add_to_tile),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
                com.kei.pulse.ui.v2.PTextButton(
                    onClick = onRequestAddQuickSettingsTile,
                    enabled = canRequestAddQuickSettingsTile && !isQuickSettingsTileAdded,
                ) {
                    Text(
                        when {
                            isQuickSettingsTileAdded -> stringResource(R.string.tile_already_added)
                            canRequestAddQuickSettingsTile -> stringResource(R.string.tile_add)
                            else -> stringResource(R.string.tile_state_unavailable)
                        },
                    )
                }
            }
            SettingsControlGroup(label = stringResource(R.string.qs_single_tap)) {
                TileBehaviorSelector(
                    selected = settings.tileTapBehavior,
                    onChange = onTileTapBehaviorChange,
                )
            }
        }

        if (category == com.kei.pulse.ui.v2.SettingsCategory.PROFILES) SettingsSection(title = stringResource(R.string.settings_section_per_game)) {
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
                        text = stringResource(R.string.per_game_use_title),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = stringResource(R.string.per_game_use_desc),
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
                        stringResource(R.string.per_game_count_one)
                    } else {
                        stringResource(R.string.per_game_count_many, perAppConfiguredCount)
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                com.kei.pulse.ui.v2.PTextButton(onClick = onOpenPerApps) {
                    Text(stringResource(R.string.profiles_setup_games))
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
                        text = stringResource(R.string.per_game_banner_title),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = stringResource(R.string.per_game_banner_desc),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                com.kei.pulse.ui.v2.PulseSwitch(
                    checked = perAppSwitchNotices,
                    onCheckedChange = onPerAppSwitchNoticesChange,
                )
            }
        }

        if (category == com.kei.pulse.ui.v2.SettingsCategory.OVERLAY) SettingsSection(title = stringResource(R.string.settings_section_overlay)) {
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
                        text = stringResource(R.string.overlay_show_title),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = stringResource(R.string.overlay_show_desc),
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
                            text = stringResource(R.string.overlay_profiled_only_title),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = stringResource(R.string.overlay_profiled_only_desc),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                    com.kei.pulse.ui.v2.PulseSwitch(
                        checked = settings.overlayProfiledAppsOnly,
                        onCheckedChange = onOverlayProfiledOnlyChange,
                    )
                }
            }
            SettingsControlGroup(label = stringResource(R.string.overlay_layout_label)) {
                com.kei.pulse.ui.v2.OverlayLayoutCards(selected = overlayPreset, onSelect = onOverlayPresetChange)
            }
            if (com.kei.pulse.model.OverlayScale.appliesTo(overlayPreset)) {
                val presetName = stringResource(
                    when (overlayPreset) {
                        OverlayPreset.COMPACT -> R.string.overlay_preset_compact
                        OverlayPreset.DETAILED -> R.string.overlay_preset_detailed
                        OverlayPreset.FULL -> R.string.overlay_preset_full
                    },
                )
                SettingsControlGroup(label = stringResource(R.string.overlay_size_label, presetName, overlayScalePercent)) {
                    PSlider(
                        modifier = Modifier.pulseFocusRing(RoundedCornerShape(50)),
                        value = overlayScalePercent.toFloat(),
                        onValueChange = { onOverlayScaleChange(it.roundToInt()) },
                        valueRange = com.kei.pulse.model.OverlayScale.MIN.toFloat()..com.kei.pulse.model.OverlayScale.MAX.toFloat(),
                        steps = (com.kei.pulse.model.OverlayScale.MAX - com.kei.pulse.model.OverlayScale.MIN) / com.kei.pulse.model.OverlayScale.STEP - 1,
                    )
                }
            }
            SettingsControlGroup(label = stringResource(R.string.overlay_opacity_label, overlayOpacity)) {
                PSlider(
                    modifier = Modifier.pulseFocusRing(RoundedCornerShape(50)),
                    value = overlayOpacity.toFloat(),
                    onValueChange = { onOverlayOpacityChange(it.roundToInt()) },
                    valueRange = 40f..100f,
                )
            }
            if (!showPreview) {
                com.kei.pulse.ui.v2.OverlayPreviewPane(
                    preset = overlayPreset,
                    elements = overlayElements,
                    opacityPercent = overlayOpacity,
                    scalePercent = overlayScalePercent,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            SettingsControlGroup(label = stringResource(R.string.overlay_shown_items_label)) {
                Text(
                    text = stringResource(R.string.overlay_shown_items_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OverlayItemGroups.forEach { group ->
                    OverlayItemGroup(
                        title = stringResource(group.titleRes),
                        items = group.items,
                        selected = overlayElements,
                        onToggle = onOverlayElementToggle,
                    )
                }
            }
        }

        if (category == com.kei.pulse.ui.v2.SettingsCategory.OVERLAY) SettingsSection(title = stringResource(R.string.settings_section_quick_access)) {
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
                        text = stringResource(R.string.qa_bar_title),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = stringResource(R.string.qa_bar_desc),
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
                            text = stringResource(R.string.qa_edge_handle_title),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        Text(
                            text = stringResource(R.string.qa_edge_handle_desc),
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
                        text = stringResource(R.string.qa_shortcut_prefix) + " " +
                            com.kei.pulse.data.InputComboParser.displayName(
                                com.kei.pulse.data.InputComboParser.decode(settings.quickAccessCombo),
                            ),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (capturingCombo) {
                            Text(
                                text = stringResource(R.string.qa_shortcut_hold),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.align(Alignment.CenterVertically),
                            )
                        } else {
                            com.kei.pulse.ui.v2.PTextButton(onClick = onSetQuickAccessCombo) { Text(stringResource(R.string.quick_access_set_shortcut)) }
                            com.kei.pulse.ui.v2.PTextButton(onClick = onClearQuickAccessCombo) { Text(stringResource(R.string.action_clear)) }
                        }
                    }
                }
            }
        }

        if (category == com.kei.pulse.ui.v2.SettingsCategory.APPEARANCE && com.kei.pulse.model.DeviceLights.supported) SettingsSection(title = stringResource(R.string.settings_section_rgb), modifier = Modifier.bringIntoViewRequester(rgbAnchor)) {
            Text(
                text = stringResource(if (com.kei.pulse.model.DeviceLights.ayaneo) R.string.rgb_desc_same else R.string.rgb_desc_per_stick),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                RgbMode.entries.forEach { mode ->
                    com.kei.pulse.ui.v2.PulseFilterChip(
                        selected = settings.rgbMode == mode,
                        onClick = { onRgbModeChange(mode) },
                        label = {
                            Text(
                                stringResource(
                                    when (mode) {
                                        RgbMode.OFF -> R.string.rgb_mode_off
                                        RgbMode.BATTERY -> R.string.rgb_mode_battery
                                        RgbMode.HEAT -> R.string.rgb_mode_heat
                                        RgbMode.MANUAL -> R.string.rgb_mode_manual
                                    },
                                ),
                            )
                        },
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

        if (category == com.kei.pulse.ui.v2.SettingsCategory.PROFILES) SettingsSection(title = stringResource(R.string.settings_section_saved_setups)) {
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
                        text = stringResource(R.string.saved_share_title),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = stringResource(R.string.saved_share_desc),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    com.kei.pulse.ui.v2.PTextButton(onClick = onImportProfiles) {
                        Text(stringResource(R.string.saved_import))
                    }
                    com.kei.pulse.ui.v2.PTextButton(onClick = onExportProfiles) {
                        Text(stringResource(R.string.saved_export))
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
                        text = stringResource(R.string.saved_delete_all_title),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = stringResource(R.string.saved_delete_all_desc),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                com.kei.pulse.ui.v2.PTextButton(onClick = { showResetConfirmation = true }) {
                    Text(stringResource(R.string.saved_delete_all_btn))
                }
            }
        }
        if (category == com.kei.pulse.ui.v2.SettingsCategory.DIAGNOSTICS) SettingsSection(title = stringResource(R.string.settings_section_about)) {
            Text(
                text = stringResource(R.string.app_full_name),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.primary,
            )
            Text(
                text = stringResource(R.string.app_backronym),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = stringResource(R.string.about_desc),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = stringResource(R.string.about_tested_on),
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
            Text(
                text = stringResource(
                    R.string.about_version_fmt,
                    com.kei.pulse.BuildConfig.VERSION_NAME,
                    com.kei.pulse.BuildConfig.VERSION_CODE,
                ),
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
            title = { Text(stringResource(R.string.settings_delete_all_title)) },
            text = {
                Text(stringResource(R.string.settings_delete_all_msg))
            },
            confirmButton = {
                com.kei.pulse.ui.v2.PTextButton(
                    onClick = {
                        showResetConfirmation = false
                        onResetProfiles()
                    },
                ) {
                    Text(stringResource(R.string.settings_delete_all_confirm))
                }
            },
            dismissButton = {
                com.kei.pulse.ui.v2.PTextButton(onClick = { showResetConfirmation = false }) {
                    Text(stringResource(R.string.action_cancel))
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
            value = selectedProfile?.name ?: stringResource(R.string.settings_select_setup),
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
            title = stringResource(R.string.settings_system_colors),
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
                text = stringResource(R.string.tier_custom),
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
            title = stringResource(R.string.tile_mode_panel),
            selected = selected == TileInteractionBehavior.SHOW_DIALOG,
            onClick = { onChange(TileInteractionBehavior.SHOW_DIALOG) },
            modifier = Modifier.weight(1f),
        )
        TileBehaviorOption(
            title = stringResource(R.string.tile_next_mode),
            selected = selected == TileInteractionBehavior.CYCLE_PROFILES,
            onClick = { onChange(TileInteractionBehavior.CYCLE_PROFILES) },
            modifier = Modifier.weight(1f),
        )
        TileBehaviorOption(
            title = stringResource(R.string.tile_open_app),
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
                text = if (perStick) stringResource(R.string.rgb_stick) else stringResource(R.string.rgb_both_sticks),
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
private class OverlayItemGroupDef(val titleRes: Int, val items: List<Pair<OverlayElement, Int>>)

private val OverlayItemGroups = listOf(
    OverlayItemGroupDef(
        R.string.overlay_group_frame_rate,
        listOf(
            OverlayElement.FPS to R.string.overlay_elem_fps,
            OverlayElement.FPS_TREND to R.string.overlay_elem_fps_trend,
        ),
    ),
    OverlayItemGroupDef(
        R.string.overlay_group_gpu,
        listOf(
            OverlayElement.GPU_LOAD to R.string.overlay_elem_gpu_load,
            OverlayElement.GPU_CLOCK to R.string.overlay_elem_gpu_clock,
            OverlayElement.GPU_TEMP to R.string.overlay_elem_gpu_temp,
        ),
    ),
    OverlayItemGroupDef(
        R.string.overlay_group_cpu,
        listOf(
            OverlayElement.CPU_LOAD to R.string.overlay_elem_cpu_load,
            OverlayElement.CPU_CLOCK to R.string.overlay_elem_cpu_clock,
            OverlayElement.CPU_TEMP to R.string.overlay_elem_cpu_temp,
            OverlayElement.CORE_BARS to R.string.overlay_elem_core_bars,
        ),
    ),
    OverlayItemGroupDef(
        R.string.overlay_group_system,
        listOf(
            OverlayElement.RAM to R.string.overlay_elem_ram,
            OverlayElement.POWER to R.string.overlay_elem_power,
            OverlayElement.BATTERY_LEFT to R.string.overlay_elem_battery_left,
        ),
    ),
    OverlayItemGroupDef(
        R.string.overlay_group_status,
        listOf(
            OverlayElement.AUTOTDP to R.string.overlay_elem_autotdp,
            OverlayElement.SESSION_TIMER to R.string.overlay_elem_session_timer,
            OverlayElement.SOC_NAME to R.string.overlay_elem_soc_name,
        ),
    ),
)

/** One domain row: a muted caption + a wrapping cluster of toggle chips (checked = shown on the overlay). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun OverlayItemGroup(
    title: String,
    items: List<Pair<OverlayElement, Int>>,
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
            items.forEach { (element, labelRes) ->
                val isOn = element in selected
                com.kei.pulse.ui.v2.PulseFilterChip(
                    selected = isOn,
                    onClick = { onToggle(element, !isOn) },
                    label = { Text(stringResource(labelRes)) },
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LanguageSelector(
    selected: AppLanguage,
    onSelect: (AppLanguage) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            AppLanguage.entries.forEach { lang ->
                val label = when (lang) {
                    AppLanguage.SYSTEM -> stringResource(R.string.language_system)
                    AppLanguage.ZH_TW -> stringResource(R.string.language_zh_tw)
                    AppLanguage.EN -> stringResource(R.string.language_en)
                }
                com.kei.pulse.ui.v2.PulseFilterChip(
                    selected = selected == lang,
                    onClick = { onSelect(lang) },
                    label = { Text(label) },
                )
            }
        }
        Text(
            text = stringResource(R.string.language_hint),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
