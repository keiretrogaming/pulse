package com.kei.pulse.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kei.pulse.R
import com.kei.pulse.data.AutoTuneController
import com.kei.pulse.data.DisplayController
import com.kei.pulse.data.GovernorController
import com.kei.pulse.data.GovernorOption
import com.kei.pulse.data.TelemetrySnapshot
import com.kei.pulse.model.AutoTdpBias
import com.kei.pulse.model.FanCurve
import com.kei.pulse.model.PerAppConfig
import com.kei.pulse.model.PowerTier
import kotlinx.coroutines.delay

@Composable
fun PulseSectionLabel(text: String, modifier: Modifier = Modifier) {
    com.kei.pulse.ui.v2.SectionTitle(text = text, modifier = modifier.padding(bottom = 10.dp, top = 2.dp))
}

/** The four performance tiers as the primary control: a 2x2 grid of selectable cards. */
@Composable
fun TierSelector(
    active: PowerTier,
    onSelect: (PowerTier) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    /** The selected tier's caps are not on the device (e.g. after a restart) — say so, one tap re-applies. */
    notApplied: Boolean = false,
) {
    val tiers = PowerTier.entries
    Column(
        modifier = modifier
            .fillMaxWidth()
            .then(if (enabled) Modifier else Modifier.alpha(0.45f)),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        tiers.chunked(2).forEach { rowTiers ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                rowTiers.forEach { tier ->
                    TierCard(
                        tier = tier,
                        selected = tier == active,
                        onClick = { if (enabled) onSelect(tier) },
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
        // The cards are drawn from saved settings; clock caps do not survive a restart. Rather than imply a
        // state the device is not in (GitHub #25), say it and make the fix one tap.
        if (notApplied && enabled) {
            Surface(
                color = MaterialTheme.colorScheme.errorContainer,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onSelect(active) },
            ) {
                Text(
                    text = "${active.label} is saved but not applied — the device is running stock clocks. " +
                        "Tap here to apply it.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                )
            }
        }
    }
}

@Composable
private fun TierCard(
    tier: PowerTier,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val accent = if (tier == PowerTier.POWER_SAVING) {
        MaterialTheme.colorScheme.secondary
    } else {
        MaterialTheme.colorScheme.primary
    }
    val container = if (selected) accent.copy(alpha = 0.14f) else MaterialTheme.colorScheme.surfaceContainerHigh
    val borderColor = if (selected) accent else MaterialTheme.colorScheme.outline
    Surface(
        color = container,
        shape = RoundedCornerShape(14.dp),
        modifier = modifier
            .border(if (selected) 1.5.dp else 1.dp, borderColor, RoundedCornerShape(14.dp))
            .clickable(onClick = onClick),
    ) {
        Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
            Text(
                text = tier.label,
                style = MaterialTheme.typography.titleMedium,
                color = if (selected) accent else MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = tier.tagline,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * Bindings for the Custom fan editor on the Fan page ([com.kei.pulse.ui.v2.FanPage]). Non-null only where PULSE
 * can drive the fan's PWM itself; when present, the page offers Custom and its curve / held temperature.
 * [curve]/[responseStep] mirror the persisted settings (one source of truth — the same curve the running
 * controller drives); the callbacks persist edits. The live readings come from the Tune page's polls.
 */
data class FanCurveEditorBindings(
    val curve: FanCurve,            // the BASE curve the user edits/stores
    val responseStep: Int,          // slew rate (%/second) the fan ramps toward the target
    val bias: Int,                  // Cooler/Quieter live offset (±, % shifted on top of the base)
    val smartEnabled: Boolean,      // closed-loop temp-target mode (vs the manual curve)
    val targetTempC: Int,           // Smart-mode target SoC temperature
    val calibrating: Boolean,
    val onCurveChange: (FanCurve) -> Unit,
    val onResponseStepChange: (Int) -> Unit,
    val onBiasChange: (Int) -> Unit,
    val onSmartToggle: (Boolean) -> Unit,
    val onTargetTempChange: (Int) -> Unit,
    val onAutocalibrate: () -> Unit,
)

/** Render-scale selector. Lowering resolution frees up GPU headroom; fully reversible. */
@Composable
fun ResolutionModule(
    native: DisplayController.DisplaySpec?,
    currentScale: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.fillMaxWidth()) {
        val nativeLabel = native?.let { " · ${it.width}×${it.height}" } ?: ""
        PulseSectionLabel("${stringResource(R.string.ctrl_render_scale)}$nativeLabel")
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            DisplayController.SCALES.forEach { pct ->
                val sub = native?.let {
                    if (pct >= 100) stringResource(R.string.ctrl_native_lower) else "${it.width * pct / 100}×${it.height * pct / 100}"
                }
                PulseChip(
                    label = if (pct >= 100) stringResource(R.string.ctrl_native) else "$pct%",
                    sub = sub,
                    selected = currentScale == pct,
                    accent = MaterialTheme.colorScheme.primary,
                    onClick = { onSelect(pct) },
                )
            }
        }
    }
}

@Composable
private fun PulseChip(
    label: String,
    selected: Boolean,
    @Suppress("UNUSED_PARAMETER") accent: Color,
    onClick: () -> Unit,
    sub: String? = null,
) {
    // 2.0: every chip wears the theme's accent and control shape (the old per-module accent colours made the
    // tune screen read as four palettes).
    val st = com.kei.pulse.ui.theme.LocalPulseStyle.current
    val shape = st.controlShape
    Column(
        modifier = Modifier
            .clip(shape)
            .background(if (selected) st.accent.copy(alpha = 0.14f) else st.well.copy(alpha = 0.7f))
            .border(1.dp, if (selected) st.accent.copy(alpha = 0.8f) else st.hairline, shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = label,
            style = com.kei.pulse.ui.v2.bodyStyle(14.sp, if (selected) st.accentBright else st.ink, FontWeight.SemiBold),
            maxLines = 1,
        )
        if (sub != null) {
            Text(
                text = sub,
                style = com.kei.pulse.ui.v2.metaStyle(11.sp),
                maxLines = 1,
            )
        }
    }
}

/** Live telemetry HUD: polls clocks / load / battery / temps / draw every 1.5s. */
@Composable
fun TelemetryHud(
    readTelemetry: suspend () -> TelemetrySnapshot,
    estimatedPeakW: Float? = null,
    modifier: Modifier = Modifier,
) {
    var snap by remember { mutableStateOf(TelemetrySnapshot()) }
    LaunchedEffect(Unit) {
        while (true) {
            snap = readTelemetry()
            delay(1_500)
        }
    }
    val cpuMhz = snap.cpuClocksMhz.values.maxOrNull()
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shape = RoundedCornerShape(16.dp),
        modifier = modifier
            .fillMaxWidth()
            .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(16.dp)),
    ) {
        Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp)) {
            val muted = MaterialTheme.colorScheme.onSurfaceVariant
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                TelemetryMetric("CPU", cpuMhz?.toString(), "MHz", MaterialTheme.colorScheme.primary, Modifier.weight(1f))
                TelemetryMetric("GPU", snap.gpuMhz?.toString(), "MHz", MaterialTheme.colorScheme.tertiary, Modifier.weight(1f))
                TelemetryMetric("CPU LOAD", snap.cpuLoadPercent?.toString(), "%", loadColor(snap.cpuLoadPercent, muted), Modifier.weight(1f))
                TelemetryMetric("BATT", snap.batteryPercent?.toString(), "%", MaterialTheme.colorScheme.onSurface, Modifier.weight(1f))
            }
            HorizontalDivider(
                modifier = Modifier.padding(vertical = 12.dp),
                color = MaterialTheme.colorScheme.outline.copy(alpha = 0.6f),
            )
            val drawValue = snap.batteryDrawW?.let { String.format(java.util.Locale.US, "%.1f", it) } ?: snap.batteryDrawMa?.toString()
            val drawUnit = if (snap.batteryDrawW != null) "W" else "mA"
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                TelemetryMetric("CPU TEMP", snap.cpuTempC?.toString(), "°C", tempColor(snap.cpuTempC, muted), Modifier.weight(1f))
                TelemetryMetric("GPU TEMP", snap.gpuTempC?.toString(), "°C", tempColor(snap.gpuTempC, muted), Modifier.weight(1f))
                TelemetryMetric("DRAW", drawValue, drawUnit, drawColor(snap.batteryDrawW, snap.batteryDrawMa, estimatedPeakW, snap.isDischarging, muted), Modifier.weight(1f))
                TelemetryMetric("EST PK", estimatedPeakW?.let { String.format(java.util.Locale.US, "%.0f", it) }, "W", MaterialTheme.colorScheme.onSurface, Modifier.weight(1f))
            }
        }
    }
}

// Semantic meter ramp: green/cool (low) → amber (mid) → red (high). Used for temps, GPU load,
// and power draw so the colour describes what the reading is doing, not the theme. CPU/GPU
// clocks keep their theme identity colours; this is the "Direction A" semantic-meter scheme.
private val MeterCool = Color(0xFF4FD89B)
private val MeterWarm = Color(0xFFFFB000)
private val MeterHot = Color(0xFFFF5D6C)

private fun meterRamp(fraction: Float): Color {
    val f = fraction.coerceIn(0f, 1f)
    return if (f < 0.5f) lerp(MeterCool, MeterWarm, f * 2f) else lerp(MeterWarm, MeterHot, (f - 0.5f) * 2f)
}

private fun tempColor(c: Int?, fallback: Color): Color =
    c?.let { meterRamp((it - 40f) / 50f) } ?: fallback // 40°C cool → 90°C hot

private fun loadColor(percent: Int?, fallback: Color): Color =
    percent?.let { meterRamp(it / 100f) } ?: fallback

private fun drawColor(watts: Float?, milliamps: Int?, ceilingW: Float?, isDischarging: Boolean, fallback: Color): Color = when {
    !isDischarging -> fallback // plugged in: the reading is charger current, not system draw
    watts != null -> meterRamp(watts / (ceilingW?.takeIf { it > 1f } ?: 18f))
    milliamps != null -> meterRamp(milliamps / 4000f)
    else -> fallback
}

@Composable
private fun TelemetryMetric(
    label: String,
    value: String?,
    unit: String,
    accent: Color,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = value ?: "—",
            style = MaterialTheme.typography.titleLarge,
            color = if (value != null) accent else MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = unit,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** CPU governor selector (#4). */
@Composable
fun GovernorModule(current: String?, onSelect: (GovernorOption) -> Unit, modifier: Modifier = Modifier) {
    val activeOption = GovernorController.optionForGovernor(current)
    Column(modifier = modifier.fillMaxWidth()) {
        PulseSectionLabel("${stringResource(R.string.ctrl_cpu_governor)}${current?.let { " · ${it.uppercase()}" } ?: ""}")
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            GovernorController.OPTIONS.forEach { opt ->
                val govLabel = when (opt.label) {
                    "Performance" -> stringResource(R.string.gov_performance)
                    "Balanced" -> stringResource(R.string.gov_balanced)
                    "Power Save" -> stringResource(R.string.gov_power_save)
                    else -> opt.label
                }
                PulseChip(
                    label = govLabel,
                    selected = activeOption == opt,
                    accent = MaterialTheme.colorScheme.primary,
                    onClick = { onSelect(opt) },
                )
            }
        }
    }
}

/** Display refresh-rate selector (#8). */
@Composable
fun RefreshRateModule(
    current: Int?,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    /** The panel's real modes (`TunerViewModel.refreshRateOptions`). */
    options: List<Int> = emptyList(),
) {
    Column(modifier = modifier.fillMaxWidth()) {
        PulseSectionLabel("${stringResource(R.string.ctrl_refresh_rate)}${current?.let { " · ${it}HZ" } ?: ""}")
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            options.forEach { hz ->
                PulseChip(
                    label = "$hz Hz",
                    selected = current == hz,
                    accent = MaterialTheme.colorScheme.secondary,
                    onClick = { onSelect(hz) },
                )
            }
        }
    }
}

/** GPU minimum-clock floor selector (#5). 0 = no floor. */
@Composable
fun GpuFloorModule(
    currentPercent: Int,
    locked: Boolean,
    onSelect: (Int) -> Unit,
    onToggleLock: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    /** The detected GPU — lets each chip show the clock it really pins (GitHub #33). Null = percent only. */
    gpu: com.kei.pulse.model.CpuPolicyInfo? = null,
) {
    val options = listOf(0, 25, 50, 75)
    Column(modifier = modifier.fillMaxWidth()) {
        PulseSectionLabel(stringResource(R.string.ctrl_gpu_floor))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(R.string.ctrl_lock_selected_clock),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            com.kei.pulse.ui.v2.PulseSwitch(checked = locked, onCheckedChange = onToggleLock)
        }
        if (locked) {
            Text(
                text = stringResource(R.string.ctrl_gpu_lock_desc),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 6.dp, start = 4.dp, end = 4.dp),
            )
        } else {
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(top = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                options.forEach { pct ->
                    val mhz = gpu?.let { com.kei.pulse.model.FloorPlan.gpuFloorKhz(it, pct) }?.div(1000)
                    PulseChip(
                        label = when {
                            pct == 0 -> stringResource(R.string.games_chip_off)
                            mhz != null -> "$pct% · $mhz MHz"
                            else -> "$pct%"
                        },
                        selected = currentPercent == pct,
                        accent = MaterialTheme.colorScheme.tertiary,
                        onClick = { onSelect(pct) },
                    )
                }
            }
            Text(
                text = stringResource(R.string.ctrl_gpu_floor_desc),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 8.dp, start = 4.dp, end = 4.dp),
            )
        }
    }
}

/**
 * Power Target (the "TDP-style" master control). Not real watts — Snapdragon has no
 * programmable wattage cap — but one slider scaling every CPU + GPU ceiling together.
 * While enabled it owns those limits, so the individual sliders are locked.
 */
@Composable
fun PowerTargetModule(
    enabled: Boolean,
    percent: Int,
    cpuOnly: Boolean,
    onEnabledChange: (Boolean) -> Unit,
    onPercentChange: (Int) -> Unit,
    onCpuOnlyChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    var live by remember(percent) { mutableStateOf(percent.toFloat()) }
    Column(modifier = modifier.fillMaxWidth()) {
        Column {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column {
                    Text(
                        text = stringResource(R.string.ctrl_power_target),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = if (enabled) "${live.toInt()}%" else stringResource(R.string.games_chip_off),
                        style = MaterialTheme.typography.titleLarge,
                        color = if (enabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                    )
                }
                com.kei.pulse.ui.v2.PulseSwitch(checked = enabled, onCheckedChange = onEnabledChange)
            }
            if (enabled) {
                Slider(
                    value = live,
                    onValueChange = { live = it },
                    onValueChangeFinished = { onPercentChange(live.toInt()) },
                    valueRange = 40f..100f,
                    modifier = Modifier.padding(top = 6.dp),
                )
                Text(
                    text = if (cpuOnly) {
                        stringResource(R.string.ctrl_power_target_cpu_only_desc)
                    } else {
                        stringResource(R.string.ctrl_power_target_all_desc)
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(R.string.ctrl_cpu_only),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    com.kei.pulse.ui.v2.PulseSwitch(checked = cpuOnly, onCheckedChange = onCpuOnlyChange)
                }
            }
        }
    }
}

/** Format a watt ceiling for the UI: 11.0→"11", 12.5→"12.5". */
private fun wattLabel(w: Float): String = "%.1f".format(w).removeSuffix(".0")

/**
 * AutoTDP master toggle. When on, PULSE dynamically trims the CPU first, then GPU, to hold each
 * foreground game's frame target (uses the fan mode you pick). It becomes the default for
 * any game without its own per-app binding, so the manual tier/clock controls are locked — but the fan
 * stays adjustable.
 *
 * AutoTDP also OWNS the panel rate (it pins the panel to max and caps the app's fps instead), so
 * `TunerScreen` hides the refresh-rate control while this is on — the same treatment the governor gets.
 * The old KDoc here said "refresh rate untouched", which has not been true since AutoTDP shipped.
 */
@Composable
fun AutoTdpModule(
    enabled: Boolean,
    onEnabledChange: (Boolean) -> Unit,
    fpsTarget: Int,
    fpsOptions: List<Int>,
    onFpsTargetChange: (Int) -> Unit,
    aggressivePark: Boolean,
    onAggressiveParkChange: (Boolean) -> Unit,
    bias: AutoTdpBias,
    onBiasChange: (AutoTdpBias) -> Unit,
    showWattCaps: Boolean = true, // only the Odin enforces per-mode watt caps; hidden on the SD 8 Gen 2
    modifier: Modifier = Modifier,
) {
    Surface(
        color = if (enabled) MaterialTheme.colorScheme.primary.copy(alpha = 0.10f) else MaterialTheme.colorScheme.surfaceContainerHigh,
        shape = RoundedCornerShape(16.dp),
        modifier = modifier
            .fillMaxWidth()
            .border(
                1.dp,
                if (enabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                RoundedCornerShape(16.dp),
            ),
    ) {
        Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "AUTOTDP",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = if (enabled) "Auto-Tune games" else "Off",
                        style = MaterialTheme.typography.titleLarge,
                        color = if (enabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                    )
                }
                com.kei.pulse.ui.v2.PulseSwitch(checked = enabled, onCheckedChange = onEnabledChange)
            }
            Text(
                text = if (enabled) {
                    "Automatically tunes the CPU and GPU clocks on the fly, aiming to hold each app's " +
                        "frame rate at the lowest power. It uses the fan mode you pick (a Custom fan keeps " +
                        "running, cascaded). The tier and manual clock controls below " +
                        "are locked while AutoTDP is on, but the fan stays adjustable. Per-app bindings still " +
                        "take priority, and a hand-tuned manual profile may still perform better in some games."
                } else {
                    "Automatically tunes the CPU and GPU clocks on the fly to hold your FPS target at the " +
                        "lowest power — games, emulators and even media — with the fan mode you pick. " +
                        "It pins the panel to its highest refresh rate for the lowest input " +
                        "latency and limits each game to your frame target instead, so the refresh control is " +
                        "hidden while this is on. Runs on any app except PULSE and the home screen; per-app " +
                        "bindings take priority."
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 6.dp),
            )
            if (enabled) {
                Text(
                    text = "DEFAULT FPS TARGET",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 12.dp, bottom = 6.dp),
                )
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    fpsOptions.forEach { target ->
                        PulseChip(
                            label = PerAppConfig.fpsTargetLabel(target),
                            selected = fpsTarget == target,
                            accent = MaterialTheme.colorScheme.primary,
                            onClick = { onFpsTargetChange(target) },
                        )
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 14.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                        Text(
                            text = "Aggressive park",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            text = "Offlines the prime cores on heavy emulators when they aren't the " +
                                "limiter (where a clock cap can't lower them), and brings them back the " +
                                "instant the frame rate dips. Bigger savings; slightly more aggressive.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    com.kei.pulse.ui.v2.PulseSwitch(checked = aggressivePark, onCheckedChange = onAggressiveParkChange)
                }
                Text(
                    text = "EFFICIENCY",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 14.dp, bottom = 6.dp),
                )
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    AutoTdpBias.entries.forEach { b ->
                        PulseChip(
                            label = if (showWattCaps) "${b.label} · ${wattLabel(AutoTuneController.powerCeilingW(b))}W" else b.label,
                            selected = bias == b,
                            accent = MaterialTheme.colorScheme.primary,
                            onClick = { onBiasChange(b) },
                        )
                    }
                }
                Text(
                    text = (if (showWattCaps)
                        "Caps sustained power to ~${wattLabel(AutoTuneController.powerCeilingW(bias))} W — the " +
                            "chassis envelope; over it, heat outruns the fan. " else "") + when (bias) {
                        AutoTdpBias.EFFICIENT ->
                            "Harvests clocks hard while play is smooth; only steps in on a sustained stutter. " +
                                "Lowest power and quietest — may allow rare micro-hitches in the heaviest moments."
                        AutoTdpBias.BALANCED ->
                            "Middle ground — harvests in steady play but backs off a little earlier on roughness."
                        AutoTdpBias.SMOOTH ->
                            "Protects frames first, keeping clocks higher to avoid hitches. Highest power/heat."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 6.dp),
                )
            }
        }
    }
}

/** CPU minimum-clock floor selector. 0 = no floor. Mirrors the GPU floor. */
@Composable
fun CpuFloorModule(currentPercent: Int, onSelect: (Int) -> Unit, modifier: Modifier = Modifier) {
    val options = listOf(0, 25, 50, 75)
    Column(modifier = modifier.fillMaxWidth()) {
        PulseSectionLabel(stringResource(R.string.ctrl_cpu_floor))
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            options.forEach { pct ->
                PulseChip(
                    label = if (pct == 0) stringResource(R.string.games_chip_off) else "$pct%",
                    selected = currentPercent == pct,
                    accent = MaterialTheme.colorScheme.primary,
                    onClick = { onSelect(pct) },
                )
            }
        }
        Text(
            text = stringResource(R.string.ctrl_cpu_floor_desc),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 8.dp, start = 4.dp, end = 4.dp),
        )
    }
}
