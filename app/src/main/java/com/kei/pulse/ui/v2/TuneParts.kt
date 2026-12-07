package com.kei.pulse.ui.v2

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BarChart
import androidx.compose.material.icons.rounded.BatterySaver
import androidx.compose.material.icons.rounded.KeyboardDoubleArrowUp
import androidx.compose.material.icons.rounded.ShowChart
import androidx.compose.material.icons.rounded.SportsEsports
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kei.pulse.R
import com.kei.pulse.data.AutoTuneController
import com.kei.pulse.data.FanController
import com.kei.pulse.data.TelemetrySnapshot
import com.kei.pulse.model.AppSettings
import com.kei.pulse.model.AutoTdpBias
import com.kei.pulse.model.CpuPolicyInfo
import com.kei.pulse.model.PerAppConfig
import com.kei.pulse.model.PowerTier
import com.kei.pulse.model.RgbMode
import com.kei.pulse.ui.theme.LocalPulseStyle
import com.kei.pulse.ui.v2.pulseFocusRing
import kotlin.math.roundToInt

// ── Header ─────────────────────────────────────────────────────────────────────────────────────────────────

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TuneHeader(
    deviceLine: String?,
    perGameCount: Int,
    onOpenGames: () -> Unit,
    pulseEnabled: Boolean,
    onPulseEnabledChange: (Boolean) -> Unit,
) {
    val s = LocalPulseStyle.current
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        ScreenTitle(stringResource(R.string.tune_title), deviceLine, Modifier.padding(end = 20.dp))
        HeaderChip(
            // Crimson's star stands just clear of this chip (its width follows the device's name).
            modifier = if (s.crimson) {
                Modifier.onGloballyPositioned { com.kei.pulse.ui.theme.CrimsonStarGap.chipRight = it.boundsInWindow().right }
            } else {
                Modifier
            },
            onClick = onOpenGames,
        ) {
            Icon(Icons.Rounded.SportsEsports, null, tint = s.accent, modifier = Modifier.size(18.dp))
            Text(stringResource(R.string.tune_global_profile), style = bodyStyle(14.sp, s.ink, FontWeight.SemiBold))
            Text(
                if (perGameCount > 0) stringResource(R.string.tune_per_game_fmt, perGameCount) else stringResource(R.string.tune_all_games),
                style = bodyStyle(12.sp, s.accent, FontWeight.SemiBold),
                modifier = Modifier
                    .clip(s.chipShape)
                    .background(s.accent.copy(alpha = 0.12f))
                    .padding(horizontal = 9.dp, vertical = 3.dp),
            )
        }
        Spacer(Modifier.weight(1f))
        // (The battery lives on the rail now, so the header fits one line in every theme.)
        MasterSwitchChip(pulseEnabled, onPulseEnabledChange)
    }
}

// ── Live hero card ─────────────────────────────────────────────────────────────────────────────────────────

/**
 * The 2.0 hero. With the AutoTDP default on it shows the frame target, the bias and its watt limit, and the
 * AutoTDP controls; otherwise the active mode. Both states show live draw, temperature, the power meter and a
 * two-minute power trace. PULSE's own screen is in front here, so a game's fps can't be measured: the big
 * number is the TARGET, never a made-up live fps.
 */
@Composable
fun LiveHeroCard(
    autoTdpOn: Boolean,
    fpsTarget: Int,
    fpsOptions: List<Int>,
    onFpsTargetChange: (Int) -> Unit,
    bias: AutoTdpBias,
    onBiasChange: (AutoTdpBias) -> Unit,
    showWattCaps: Boolean,
    aggressivePark: Boolean,
    onAggressiveParkChange: (Boolean) -> Unit,
    activeTier: PowerTier,
    tierNotApplied: Boolean,
    onReapplyTier: () -> Unit,
    snap: TelemetrySnapshot,
    drawHistory: List<Float>,
    estimatedPeakW: Float?,
    modifier: Modifier = Modifier,
) {
    val s = LocalPulseStyle.current
    val limitW = if (autoTdpOn && showWattCaps) AutoTuneController.powerCeilingW(bias).toFloat() else null
    val maxW = maxOf(16f, estimatedPeakW ?: 0f, (limitW ?: 0f) + 4f).let { kotlin.math.ceil(it / 2f) * 2f }
    val draw = snap.batteryDrawW?.takeIf { snap.isDischarging }
    PCard(modifier = modifier.fillMaxWidth(), hero = true, padding = androidx.compose.foundation.layout.PaddingValues(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 16.dp)) {
        // Title row (the bias / limit drops to its own line when the card is narrow).
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val roomy = maxWidth > 560.dp
            val title: @Composable () -> Unit = {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    PulseWaveGlyph(s.accent)
                    Text(
                        if (autoTdpOn) stringResource(R.string.tune_autotdp_title) else powerTierLabel(activeTier).uppercase(),
                        style = if (s.eclipse) labelStyle(16.sp, s.ink, 0.24f).copy(fontWeight = FontWeight.Normal) else labelStyle(15.sp, s.accent, 0.2f),
                        maxLines = 1,
                    )
                    when {
                        autoTdpOn -> StatusPill(stringResource(R.string.tune_on_every_game), s.good)
                        tierNotApplied -> StatusPill(stringResource(R.string.tune_saved_not_applied), s.warn, Modifier.pulseFocusRing().clickable(onClick = onReapplyTier))
                        else -> StatusPill(stringResource(R.string.tune_applied), s.good)
                    }
                }
            }
            val detail: @Composable () -> Unit = {
                if (autoTdpOn) {
                    Row {
                        Text(autoTdpBiasLabel(bias), style = bodyStyle(14.sp, s.inkDim), maxLines = 1)
                        if (limitW != null) Text(stringResource(R.string.tune_w_limit_fmt, fmt0(limitW)), style = bodyStyle(14.sp, s.warn, FontWeight.SemiBold), maxLines = 1)
                    }
                } else {
                    Text(powerTierTagline(activeTier), style = bodyStyle(14.sp, s.inkDim), maxLines = 1)
                }
            }
            if (roomy) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    title()
                    Spacer(Modifier.weight(1f))
                    detail()
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    title()
                    detail()
                }
            }
        }
        // Metrics + meter
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val wide = maxWidth > 600.dp
            val metrics: @Composable () -> Unit = {
                Row(horizontalArrangement = Arrangement.spacedBy(30.dp), verticalAlignment = Alignment.Bottom) {
                    if (autoTdpOn) {
                        BigMetric(PerAppConfig.fpsTargetLabel(fpsTarget).filter { it.isDigit() }.ifEmpty { stringResource(R.string.tune_fps_max) }, "", stringResource(R.string.tune_fps_target), big = true)
                    } else {
                        BigMetric(snap.cpuClocksMhz.values.maxOrNull()?.let { fmt1(it / 1000f) } ?: "—", "GHz", stringResource(R.string.tune_top_cpu_clock), big = true)
                    }
                    BigMetric(draw?.let(::fmt1) ?: "—", "W", if (snap.isDischarging) stringResource(R.string.tune_draw) else stringResource(R.string.tune_charging))
                    BigMetric(snap.cpuTempC?.toString() ?: "—", "°C", stringResource(R.string.tune_cpu_gpu_temp_fmt, snap.gpuTempC?.let { "$it °C" } ?: "—"))
                }
            }
            val meter: @Composable (Modifier) -> Unit = { m ->
                Column(m) {
                    PowerMeter(draw, limitW, maxW)
                    Spacer(Modifier.height(6.dp))
                    Text(
                        when {
                            !snap.isDischarging -> stringResource(R.string.tune_on_charger_msg)
                            limitW != null && draw != null -> stringResource(R.string.tune_drawing_limit_fmt, fmt1(draw), autoTdpBiasLabel(bias))
                            draw != null -> stringResource(R.string.tune_drawing_fmt, fmt1(draw))
                            else -> stringResource(R.string.tune_reading_draw)
                        },
                        style = metaStyle(11.5.sp),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (wide) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(28.dp), verticalAlignment = Alignment.CenterVertically) {
                    metrics()
                    meter(Modifier.weight(1f))
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    metrics()
                    meter(Modifier.fillMaxWidth())
                }
            }
        }
        // Trace
        TraceChart(
            values = drawHistory,
            ceiling = maxW,
            tag = draw?.let { "${fmt1(it)} W" },
            modifier = Modifier.fillMaxWidth().height(if (s.eclipse) 62.dp else 74.dp),
        )
        Row(Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.tune_power_2min), style = labelStyle(10.sp, s.inkFaint, 0.08f))
            Spacer(Modifier.weight(1f))
            Text(stringResource(R.string.tune_now), style = labelStyle(10.sp, s.inkFaint, 0.08f))
        }
        if (autoTdpOn) {
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                // Narrow cards stretch the segments across the width so every option stays visible.
                val narrow = maxWidth < 560.dp
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    ControlRow(stringResource(R.string.tune_target)) {
                        PSegmented(
                            options = fpsOptions.map { Seg(PerAppConfig.fpsTargetLabel(it).removeSuffix(" fps").let { l -> if (l == "Max") stringResource(R.string.tune_fps_max) else l }) },
                            selected = fpsOptions.indexOf(fpsTarget),
                            onSelect = { onFpsTargetChange(fpsOptions[it]) },
                            fill = narrow,
                        )
                    }
                    ControlRow(stringResource(R.string.tune_bias)) {
                        PSegmented(
                            options = AutoTdpBias.entries.map {
                                Seg(autoTdpBiasLabel(it), if (showWattCaps && !narrow) "${fmt0(AutoTuneController.powerCeilingW(it).toFloat())} W" else null)
                            },
                            selected = AutoTdpBias.entries.indexOf(bias),
                            onSelect = { onBiasChange(AutoTdpBias.entries[it]) },
                            filled = false,
                            fill = narrow,
                        )
                    }
                }
            }
            Text(biasNote(bias, showWattCaps), style = metaStyle(12.sp), modifier = Modifier.padding(start = 2.dp))
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(top = 2.dp)) {
                Column(Modifier.weight(1f).padding(end = 12.dp)) {
                    Text(stringResource(R.string.tune_aggressive_park), style = bodyStyle(14.sp, s.ink, FontWeight.SemiBold))
                    Text(
                        stringResource(R.string.tune_aggressive_park_desc),
                        style = metaStyle(12.sp),
                    )
                }
                PulseSwitch(aggressivePark, onAggressiveParkChange)
            }
        } else {
            Text(
                stringResource(R.string.tune_pick_autotdp_hint),
                style = metaStyle(12.sp),
            )
        }
    }
}

@Composable
private fun biasNote(bias: AutoTdpBias, showWattCaps: Boolean): String =
    (if (showWattCaps) stringResource(R.string.tune_bias_hold_fmt, fmt0(AutoTuneController.powerCeilingW(bias).toFloat())) else "") +
        when (bias) {
            AutoTdpBias.EFFICIENT -> stringResource(R.string.tune_bias_efficient_desc)
            AutoTdpBias.BALANCED -> stringResource(R.string.tune_bias_balanced_desc)
            AutoTdpBias.SMOOTH -> stringResource(R.string.tune_bias_smooth_desc)
        }

@Composable
private fun ControlRow(label: String, content: @Composable () -> Unit) {
    val s = LocalPulseStyle.current
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        Text(label, style = bodyStyle(13.5.sp, s.inkDim), modifier = Modifier.widthIn(min = 44.dp))
        content()
    }
}

@Composable
private fun BigMetric(value: String, unit: String, caption: String, big: Boolean = false) {
    val s = LocalPulseStyle.current
    Column {
        Row(verticalAlignment = Alignment.Bottom) {
            val bigInk = when (s.cardForm) {
                com.kei.pulse.ui.theme.CardForm.SQUARE, com.kei.pulse.ui.theme.CardForm.GLASS, com.kei.pulse.ui.theme.CardForm.EMBER -> s.ink
                else -> lerp(s.accentBright, s.ink, 0.35f)
            }
            if (s.eclipse || s.crimson) {
                // One baseline for the big number, the small ones and their units; the big one's thin "6" starts well inside its box.
                Text(
                    value,
                    style = numStyle(if (big) 64.sp else 34.sp, if (big) bigInk else s.ink).copy(fontWeight = FontWeight(if (big) 200 else 300)),
                    maxLines = 1,
                    modifier = Modifier.alignByBaseline().then(if (big) Modifier.offset(x = (-3).dp) else Modifier.padding(bottom = 9.dp)).fitLine(s),
                )
                if (unit.isNotEmpty()) {
                    Spacer(Modifier.width(4.dp))
                    Text(unit, style = numStyle(15.sp, s.inkDim).copy(fontWeight = FontWeight.Medium), maxLines = 1, modifier = Modifier.alignByBaseline().fitLine(s))
                }
                return@Row
            }
            Text(value, style = numStyle(if (big) 60.sp else 34.sp, if (big) bigInk else s.ink), maxLines = 1)
            if (unit.isNotEmpty()) {
                Spacer(Modifier.width(4.dp))
                Text(unit, style = numStyle(15.sp, s.inkDim).copy(fontWeight = FontWeight.Medium), modifier = Modifier.padding(bottom = if (big) 12.dp else 6.dp))
            }
        }
        // Past 1.3 its text stops growing and shrinks to its column: "CPU · GPU 58 °C" lost its "°C" in Cyberpunk at 1.5.
        if (cappedTextScale() < 1f) {
            FitText(caption, metaStyle(12.5.sp).scaled(cappedTextScale()))
        } else {
            Text(caption, style = metaStyle(12.5.sp), maxLines = 1)
        }
    }
}

// ── Mode tiles ─────────────────────────────────────────────────────────────────────────────────────────────

/**
 * The 2.0 Mode row: AutoTDP and the four tiers as one radio. Picking a tier while the AutoTDP default is on
 * leaves AutoTDP for it in one step ([onLeaveAutoTdpForTier]); picking the active tier again re-applies it.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ModeTiles(
    autoTdpOn: Boolean,
    activeTier: PowerTier,
    onAutoTdp: () -> Unit,
    onSelectTier: (PowerTier) -> Unit,
    onLeaveAutoTdpForTier: (PowerTier) -> Unit,
    columns: Int,
    /** Set on the selected tile, for a screen that starts a controller there. */
    selectedFocus: FocusRequester? = null,
) {
    data class Tile(val title: String, val sub: String, val icon: androidx.compose.ui.graphics.vector.ImageVector, val tier: PowerTier?)
    val tiles = listOf(
        Tile("AutoTDP", stringResource(R.string.tune_autotdp_sub), Icons.Rounded.ShowChart, null),
        Tile(powerTierLabel(PowerTier.MAX), stringResource(R.string.tier_max_tagline), Icons.Rounded.KeyboardDoubleArrowUp, PowerTier.MAX),
        Tile(powerTierLabel(PowerTier.BALANCED), stringResource(R.string.tier_balanced_tagline), Icons.Rounded.BarChart, PowerTier.BALANCED),
        Tile(powerTierLabel(PowerTier.POWER_SAVING), stringResource(R.string.tier_power_saving_tagline), Icons.Rounded.BatterySaver, PowerTier.POWER_SAVING),
        Tile(powerTierLabel(PowerTier.CUSTOM), stringResource(R.string.tier_custom_tagline), Icons.Rounded.Tune, PowerTier.CUSTOM),
    )
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SectionTitle(stringResource(R.string.tune_mode_section))
        tiles.chunked(columns).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                row.forEach { t ->
                    val selected = if (t.tier == null) autoTdpOn else !autoTdpOn && activeTier == t.tier
                    ModeTile(
                        title = t.title,
                        subtitle = t.sub,
                        icon = t.icon,
                        selected = selected,
                        onClick = {
                            when {
                                t.tier == null -> if (!autoTdpOn) onAutoTdp()
                                autoTdpOn -> onLeaveAutoTdpForTier(t.tier)
                                else -> onSelectTier(t.tier)
                            }
                        },
                        modifier = Modifier.weight(1f).then(
                            if (selected && selectedFocus != null) Modifier.focusRequester(selectedFocus) else Modifier,
                        ),
                    )
                }
                repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

// ── CPU · GPU ──────────────────────────────────────────────────────────────────────────────────────────────

/** Live clock against cap for every CPU cluster and the GPU. */
@Composable
fun CpuGpuCard(policies: List<CpuPolicyInfo>, actualValues: Map<Int, Int>, snap: TelemetrySnapshot, modifier: Modifier = Modifier) {
    val s = LocalPulseStyle.current
    PCard(modifier.fillMaxWidth(), spacing = 12.dp) {
        SectionTitle(stringResource(R.string.tune_cpu_gpu_section)) {
            snap.cpuLoadPercent?.let {
                Text(stringResource(R.string.tune_cpu_load_fmt, it), style = metaStyle(12.sp), modifier = Modifier.padding(end = 10.dp))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                snap.cpuCoreLoadsPercent.take(10).forEach { load ->
                    val f = (load / 100f).coerceIn(0f, 1f)
                    androidx.compose.foundation.layout.Box(
                        Modifier
                            .size(9.dp)
                            .clip(s.chipShape.let { androidx.compose.foundation.shape.RoundedCornerShape(2.dp) })
                            .background(lerp(s.track, s.accentBright, 0.2f + f * 0.8f)),
                    )
                }
            }
        }
        val cpu = policies.filterNot { it.isGpu }.sortedBy { it.id }
        cpu.forEachIndexed { idx, p ->
            val name = when {
                cpu.size == 1 -> stringResource(R.string.tune_cores_cpu)
                cpu.size == 2 -> if (idx == 0) stringResource(R.string.tune_cores_main) else stringResource(R.string.tune_cores_prime)
                idx == 0 -> stringResource(R.string.tune_cores_efficiency)
                idx == cpu.size - 1 -> stringResource(R.string.tune_cores_prime)
                else -> stringResource(R.string.tune_cores_performance)
            }
            val curMhz = snap.cpuClocksMhz[p.id]
            val maxKhz = p.selectableMaxFreq.coerceAtLeast(1)
            val capKhz = actualValues[p.id] ?: p.currentMaxFreq
            val capFrac = capKhz.toFloat() / maxKhz
            val capped = capFrac < 0.985f
            ClusterRow(
                name = name,
                count = "×${p.cpuIds.size}",
                value = curMhz?.let { "${fmt2(it / 1000f)} GHz" } ?: "—",
                fraction = curMhz?.let { it * 1000f / maxKhz },
                marker = if (capped) capFrac else null,
                caption = if (capped) stringResource(R.string.tune_capped_fmt, (capFrac * 100).roundToInt()) else stringResource(R.string.tune_not_capped),
                secondHue = idx == cpu.size - 1 && cpu.size > 1,
            )
        }
        policies.firstOrNull { it.isGpu }?.let { g ->
            val capMhz = (actualValues[g.id] ?: g.currentMaxFreq) / 1000
            val maxMhz = (g.selectableMaxFreq / 1000).coerceAtLeast(1)
            ClusterRow(
                name = stringResource(R.string.tune_gpu),
                count = snap.gpuLoadPercent?.let { stringResource(R.string.tune_gpu_busy_fmt, it) } ?: "",
                value = snap.gpuMhz?.let { "$it MHz" } ?: "—",
                fraction = snap.gpuMhz?.let { it.toFloat() / maxMhz },
                marker = if (capMhz < maxMhz * 0.985f) capMhz.toFloat() / maxMhz else null,
                caption = stringResource(R.string.tune_cap_mhz_fmt, capMhz),
            )
        }
    }
}

@Composable
private fun ClusterRow(name: String, count: String, value: String, fraction: Float?, marker: Float?, caption: String, secondHue: Boolean = false) {
    val s = LocalPulseStyle.current
    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Row(verticalAlignment = Alignment.Bottom) {
            Text(name, style = bodyStyle(14.sp, s.ink, FontWeight.SemiBold))
            Spacer(Modifier.width(6.dp))
            Text(count, style = metaStyle(12.5.sp))
            Spacer(Modifier.weight(1f))
            Text(value, style = numStyle(15.sp).copy(fontWeight = FontWeight.SemiBold), modifier = Modifier.fitLine(s))
        }
        StatBar(fraction, marker = marker, secondHue = secondHue)
        Text(caption, style = metaStyle(11.5.sp))
    }
}

private fun fmt2(v: Float): String = String.format(java.util.Locale.US, "%.2f", v)

// ── Fan + RGB ──────────────────────────────────────────────────────────────────────────────────────────────

@Composable
fun FanCard(
    mode: Int?,
    customHold: Boolean?,
    targetTempC: Int,
    bias: Int,
    dutyPercent: Int?,
    /** Opens the Fan page. */
    onEdit: () -> Unit,
    modifier: Modifier = Modifier,
    /** Lets the Fan page hand the controller focus back to Edit when it closes. */
    editFocus: androidx.compose.ui.focus.FocusRequester? = null,
) {
    val s = LocalPulseStyle.current
    PCard(modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            RingGauge(dutyPercent)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                SectionTitle(stringResource(R.string.fan_title))
                val title = when {
                    mode == FanController.CUSTOM && customHold == true -> stringResource(R.string.tune_fan_custom_hold_fmt, targetTempC)
                    mode == FanController.CUSTOM && customHold == false -> stringResource(R.string.tune_fan_custom_curve)
                    else -> fanModeLabelShared(mode)
                }
                // Past 1.3 its text stops growing: Ad Astra's "Custom · curve" ended in "…" at 1.5.
                FitText(title, style = bodyStyle(16.sp, s.ink, FontWeight.SemiBold).scaled(cappedTextScale()), minScale = FIT_MIN_SCALE / systemFontScale(), overflow = TextOverflow.Ellipsis)
                Text(
                    when {
                        mode == FanController.CUSTOM && customHold == false && bias < 0 -> stringResource(R.string.tune_fan_quieter_fmt, bias)
                        mode == FanController.CUSTOM && customHold == false && bias > 0 -> stringResource(R.string.tune_fan_cooler_fmt, bias)
                        else -> stringResource(R.string.tune_fan_live_speed)
                    },
                    style = metaStyle(12.5.sp),
                )
            }
            GhostButton(
                stringResource(R.string.tune_edit),
                onEdit,
                modifier = if (editFocus != null) Modifier.focusRequester(editFocus) else Modifier,
            )
        }
    }
}

/** Joystick RGB summary: the LED mode, two stick swatches and its live scale; Edit opens Settings. */
@Composable
fun RgbCard(settings: AppSettings, snap: TelemetrySnapshot, onEdit: () -> Unit, modifier: Modifier = Modifier) {
    val s = LocalPulseStyle.current
    val heatFrac = snap.cpuTempC?.let { ((it - 40f) / 50f).coerceIn(0f, 1f) }
    val battFrac = snap.batteryPercent?.let { it / 100f }
    val ramp = listOf(s.good, s.warn, s.hot)
    fun rampAt(f: Float): Color = if (f < 0.5f) lerp(ramp[0], ramp[1], f * 2f) else lerp(ramp[1], ramp[2], (f - 0.5f) * 2f)
    val (left, right) = when (settings.rgbMode) {
        RgbMode.MANUAL -> com.kei.pulse.model.DeviceLights.shownColors(
            settings.rgbManualLeftColor, settings.rgbManualRightColor, com.kei.pulse.model.DeviceLights.perStickHere,
        ).let { (l, r) -> Color(l) to Color(r) }
        RgbMode.HEAT -> (heatFrac?.let(::rampAt) ?: s.accent).let { it to it }
        RgbMode.BATTERY -> (battFrac?.let { rampAt(1f - it) } ?: s.accent).let { it to it }
        RgbMode.OFF -> s.inkFaint.copy(alpha = 0.5f) to s.inkFaint.copy(alpha = 0.5f)
    }
    PCard(modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                StickDot(left)
                StickDot(right)
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                SectionTitle(stringResource(R.string.tune_joystick_rgb))
                Text(rgbModeLabelShared(settings.rgbMode), style = bodyStyle(16.sp, s.ink, FontWeight.SemiBold))
            }
            GhostButton(stringResource(R.string.tune_edit), onEdit)
        }
        val scale: Pair<Float?, List<Color>>? = when (settings.rgbMode) {
            RgbMode.HEAT -> heatFrac to ramp
            RgbMode.BATTERY -> battFrac to ramp.reversed()
            else -> null
        }
        scale?.let { (f, colors) ->
            androidx.compose.foundation.Canvas(Modifier.fillMaxWidth().height(8.dp)) {
                val r = androidx.compose.ui.geometry.CornerRadius(size.height / 2)
                drawRoundRect(Brush.horizontalGradient(colors), cornerRadius = r)
                f?.let {
                    val x = it * size.width
                    drawCircle(Color.White, radius = 6.dp.toPx(), center = androidx.compose.ui.geometry.Offset(x, size.height / 2))
                    drawCircle(s.screenBottom, radius = 3.5.dp.toPx(), center = androidx.compose.ui.geometry.Offset(x, size.height / 2))
                }
            }
        }
    }
}

@Composable
private fun StickDot(color: Color) {
    androidx.compose.foundation.layout.Box(
        Modifier
            .size(22.dp)
            .background(Brush.radialGradient(listOf(lerp(color, Color.White, 0.55f), color, lerp(color, Color.Black, 0.45f))), CircleShape)
            .border(1.dp, Color.White.copy(alpha = 0.15f), CircleShape),
    )
}
