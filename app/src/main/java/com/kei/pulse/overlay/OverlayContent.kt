package com.kei.pulse.overlay

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.kei.pulse.R
import com.kei.pulse.data.TelemetrySnapshot
import com.kei.pulse.model.OverlayElement
import com.kei.pulse.model.OverlayPreset
import com.kei.pulse.ui.theme.CardForm
import com.kei.pulse.ui.theme.LabelMark
import com.kei.pulse.ui.theme.LocalPulseStyle
import com.kei.pulse.ui.theme.PulseStyle
import com.kei.pulse.ui.v2.FitText
import com.kei.pulse.ui.v2.Unlit
import com.kei.pulse.ui.v2.drawStarMark
import com.kei.pulse.ui.v2.emberRim
import com.kei.pulse.ui.v2.shrinkToFit
import com.kei.pulse.ui.v2.systemFontScale
import com.kei.pulse.ui.v2.fitLine
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.StateFlow

// The 2.0 in-game overlay. One data layout per preset (Compact bar, Detailed and Full panels) inside a
// frame each theme draws its own way: Signal/Crimson rim-lit, Cyberpunk chamfered with hazard stripes and
// segmented bars, Ronin a square table under a crimson bar, Ad Astra smoked glass with "+" crosshairs, Eclipse black
// with a star breaking over its corner (EclipseOverlay.kt).
// Every item toggle, the drag / layout / lock controls and the thermal pill behave as before.

@Composable
fun OverlayContent(
    statsFlow: StateFlow<OverlayStats>,
    configFlow: StateFlow<OverlayConfig>,
    onDrag: (dx: Float, dy: Float) -> Unit,
    onCyclePreset: () -> Unit,
    onToggleLock: () -> Unit,
) {
    val stats by statsFlow.collectAsState()
    val config by configFlow.collectAsState()
    OverlayBody(stats, config, onDrag, onCyclePreset, onToggleLock)
}

/** The overlay for one stats + config snapshot (separate from the flows so it can be previewed and tested). */
@Composable
fun OverlayBody(
    stats: OverlayStats,
    config: OverlayConfig,
    onDrag: (dx: Float, dy: Float) -> Unit = { _, _ -> },
    onCyclePreset: () -> Unit = {},
    onToggleLock: () -> Unit = {},
) {
    val opacity = (config.opacityPercent / 100f).coerceIn(0.4f, 1f)
    // Its text follows Android's size up to 1.3: past that its fixed slots overflowed ("°C" pushed out, "1100 MHz" cut;
    // 1.5 on the Odin 3). The overlay has its own Size setting for a bigger panel.
    com.kei.pulse.ui.v2.CappedTextScale {
        if (config.preset == OverlayPreset.COMPACT) {
            DockedBar(stats, config, opacity, onCyclePreset, onToggleLock)
        } else {
            FloatingPanel(stats, config, opacity, onDrag, onCyclePreset, onToggleLock)
        }
    }
}

// ── Frames ─────────────────────────────────────────────────────────────────────────────────────────────────

private fun PulseStyle.osdShape() = when (cardForm) {
    CardForm.ROUNDED -> RoundedCornerShape(16.dp)
    CardForm.CHAMFER -> androidx.compose.foundation.shape.CutCornerShape(topStart = 12.dp, bottomEnd = 12.dp)
    CardForm.SQUARE -> RoundedCornerShape(2.dp)
    CardForm.GLASS -> RoundedCornerShape(6.dp)
    CardForm.VOID -> RoundedCornerShape(OSD_ECLIPSE_CORNER)
    CardForm.EMBER -> RoundedCornerShape(OSD_EMBER_CORNER)
}

private val OSD_ECLIPSE_CORNER = 26.dp
private val OSD_EMBER_CORNER = 14.dp

/** The overlay's long one-liners (caps, footer, fps facts) at Android's largest font and their widest values. */
internal const val OSD_LINE_MIN_SCALE = 0.45f

private fun PulseStyle.osdFill(): Brush = if (crimson) {
    Brush.verticalGradient(listOf(CrimsonPanelTop, CrimsonPanelBottom))
} else if (eclipse) {
    Brush.linearGradient(listOf(Color.Black.copy(alpha = 0.955f), Color.Black.copy(alpha = 0.935f)))
} else {
    Brush.verticalGradient(
        listOf(lerp(cardTop, Color.Black, 0.15f).copy(alpha = 0.92f), lerp(cardBottom, Color.Black, 0.25f).copy(alpha = 0.94f)),
    )
}

private fun PulseStyle.osdBorder(): Brush = when (cardForm) {
    CardForm.ROUNDED -> Brush.linearGradient(listOf(accentBright.copy(alpha = 0.55f), accent.copy(alpha = 0.22f), hairline))
    CardForm.CHAMFER -> Brush.linearGradient(listOf(accent2.copy(alpha = 0.9f), accent.copy(alpha = 0.85f), accent.copy(alpha = 0.6f)))
    CardForm.SQUARE -> Brush.linearGradient(listOf(Color.White.copy(alpha = 0.10f), Color.White.copy(alpha = 0.10f)))
    CardForm.GLASS -> Brush.linearGradient(listOf(hairline, hairline))
    CardForm.EMBER -> Brush.linearGradient(listOf(Color.Transparent, Color.Transparent))
    CardForm.VOID -> Brush.linearGradient(listOf(Color.White.copy(alpha = 0.13f), Color.White.copy(alpha = 0.07f)))
}

/** Theme trim drawn on top of a panel: the accent edge (Signal/Crimson), the crimson bar (Ronin), the hazard
 *  stripes (Cyberpunk), the crosshairs (Ad Astra). */
private fun DrawScope.drawOsdTrim(s: PulseStyle) {
    when (s.cardForm) {
        CardForm.ROUNDED -> drawLine(
            Brush.horizontalGradient(listOf(Color.Transparent, s.accent.copy(alpha = 0.9f), Color.Transparent), startX = 20f, endX = size.width * 0.75f),
            Offset(20f, 0.8f), Offset(size.width * 0.75f, 0.8f), 1.6.dp.toPx(),
        )
        CardForm.SQUARE -> {
            val w = 54.dp.toPx()
            val h = 3.dp.toPx()
            val p = Path().apply { moveTo(0f, 0f); lineTo(w, 0f); lineTo(w - 4.dp.toPx(), h); lineTo(0f, h); close() }
            drawPath(p, s.accent)
        }
        CardForm.CHAMFER -> {
            val stripeW = 6.dp.toPx()
            val top = 5.dp.toPx()
            val h = 6.dp.toPx()
            val x0 = size.width - 54.dp.toPx()
            for (i in 0 until 4) {
                val x = x0 + i * (stripeW + 4.dp.toPx())
                val p = Path().apply { moveTo(x + h, top); lineTo(x + h + stripeW, top); lineTo(x + stripeW, top + h); lineTo(x, top + h); close() }
                drawPath(p, s.accent.copy(alpha = 0.85f))
            }
        }
        CardForm.GLASS -> {
            val arm = 4.dp.toPx()
            val c = s.accent.copy(alpha = 0.55f)
            fun plus(x: Float, y: Float) {
                drawLine(c, Offset(x - arm, y), Offset(x + arm, y), 1.dp.toPx())
                drawLine(c, Offset(x, y - arm), Offset(x, y + arm), 1.dp.toPx())
            }
            plus(0f, 0f)
            plus(size.width, size.height)
        }
        CardForm.EMBER, CardForm.VOID -> Unit // the lit edge is its own modifier (cached): see osdFrame
    }
}

@Composable
private fun Modifier.osdFrame(s: PulseStyle): Modifier {
    val shape = s.osdShape()
    return this
        .then(if (s.eclipse) Modifier.eclipseEdge(OSD_ECLIPSE_CORNER) else if (s.crimson) Modifier.emberRim(OSD_EMBER_CORNER) else Modifier)
        .drawWithContent {
            drawContent()
            drawOsdTrim(s)
        }
        .clip(shape)
        .background(s.osdFill())
        .border(1.dp, s.osdBorder(), shape)
}

/**
 * The panel's [room] inside its window and its opacity. An opacity under 100 % draws into a layer exactly as big as what
 * it wraps, so Eclipse's wraps the room too: its star shines into it and was cut off square. Other themes as before.
 */
private fun Modifier.fadedPanel(s: PulseStyle, opacity: Float, room: PaddingValues): Modifier =
    if (s.eclipse) alpha(opacity).padding(room) else padding(room).alpha(opacity)

/** Detailed / Full: a fixed-width panel (no jitter as numbers change), draggable while unlocked. */
@Composable
private fun FloatingPanel(
    stats: OverlayStats,
    config: OverlayConfig,
    opacity: Float,
    onDrag: (dx: Float, dy: Float) -> Unit,
    onCyclePreset: () -> Unit,
    onToggleLock: () -> Unit,
) {
    val s = LocalPulseStyle.current
    val full = config.preset == OverlayPreset.FULL
    // The user's size for this layout (Settings / Quick Access, 60–100 %): a scaled density shrinks every dp
    // and sp together, so the panel keeps its proportions.
    val base = LocalDensity.current
    val scale = config.scalePercent / 100f
    CompositionLocalProvider(LocalDensity provides Density(base.density * scale, base.fontScale)) {
        Box(
            modifier = Modifier
                .shrinkToFit()
                .fadedPanel(s, opacity, PaddingValues(6.dp))
                .then(
                    if (!config.locked) {
                        Modifier.pointerInput(config.locked) {
                            detectDragGestures { change, drag ->
                                change.consume()
                                onDrag(drag.x, drag.y)
                            }
                        }
                    } else {
                        Modifier
                    },
                ),
        ) {
            Column(
                modifier = Modifier
                    .width(if (full) 300.dp else 264.dp)
                    .osdFrame(s)
                    .then(if (s.crimson && crimsonPictureShown(config.elements)) Modifier.crimsonPicture() else Modifier)
                    .padding(horizontal = if (s.eclipse || s.crimson) 16.dp else 14.dp, vertical = if (s.eclipse) 14.dp else 12.dp),
                // Full is tighter: with every item on it has to fit a 468 dp tall handheld screen (Odin 3, Portal).
                verticalArrangement = Arrangement.spacedBy(if (full && !s.eclipse && !s.crimson) 6.dp else 8.dp),
            ) {
                if (!config.locked) UnlockedControls(onCyclePreset, onToggleLock)
                if (full) FullPanel(stats, config.elements) else DetailedPanel(stats, config.elements)
                // The thermal warning is always shown when tripped, regardless of which items are toggled.
                if (isThrottling(stats.telemetry)) NotePill(stringResource(R.string.osd_thermal_hot), s.hot)
            }
        }
    }
}

/**
 * Compact: a pill centred at the top of the screen (its window is full-width and not draggable). Every value
 * sits in a fixed-width slot, so the pill never resizes or shifts as the numbers change.
 */
@Composable
private fun DockedBar(
    stats: OverlayStats,
    config: OverlayConfig,
    opacity: Float,
    onCyclePreset: () -> Unit,
    onToggleLock: () -> Unit,
) {
    val s = LocalPulseStyle.current
    val t = stats.telemetry
    val els = config.elements
    // Eclipse's light needs the same room on every side; the pill stays where it was.
    val room = if (s.eclipse) PaddingValues(horizontal = 8.dp, vertical = 6.dp) else PaddingValues(top = 6.dp)
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
        Row(
            modifier = Modifier
                .shrinkToFit()
                .fadedPanel(s, opacity, room)
                .osdFrame(s)
                .padding(horizontal = if (s.eclipse) 16.dp else 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(if (s.eclipse) 8.dp else 10.dp),
        ) {
            var first = true
            @Composable
            fun sep() {
                if (!first) Separator()
                first = false
            }
            if (OverlayElement.FPS in els) {
                sep()
                if (s.eclipse) EclipseRing(stats.fps?.fps, stats.autoTdp?.targetFps, Modifier.size(22.dp), mini = true)
                if (s.crimson) Canvas(Modifier.size(16.dp)) { drawStarMark(center, 5.5f.dp.toPx(), true) }
                Row(
                    verticalAlignment = Alignment.Bottom,
                    modifier = if (s.cardForm == CardForm.ROUNDED) {
                        Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(s.accent.copy(alpha = 0.14f))
                            .border(1.dp, s.accent.copy(alpha = 0.45f), RoundedCornerShape(8.dp))
                            .padding(horizontal = 8.dp, vertical = 2.dp)
                    } else {
                        Modifier
                    },
                ) {
                    Num(fpsText(stats.fps?.fps), 19.sp, s.ink, Modifier.widthIn(min = 30.dp), TextAlign.End)
                    Spacer(Modifier.width(4.dp))
                    Text("FPS", style = osdLabel(9.sp, if (s.eclipse) s.inkDim else if (s.crimson) s.accent2 else s.accent), modifier = Modifier.padding(bottom = 3.dp).fitLine(s))
                }
            }
            if (els.any(OverlayElement.GPU_LOAD, OverlayElement.GPU_TEMP)) {
                sep()
                InlineGroup("GPU", if (OverlayElement.GPU_LOAD in els) "${pct(t.gpuLoadPercent)}%" else null, if (OverlayElement.GPU_TEMP in els) t.gpuTempC else null)
            }
            if (els.any(OverlayElement.CPU_LOAD, OverlayElement.CPU_TEMP)) {
                sep()
                InlineGroup("CPU", if (OverlayElement.CPU_LOAD in els) "${pct(t.cpuLoadPercent)}%" else null, if (OverlayElement.CPU_TEMP in els) t.cpuTempC else null)
            }
            if (OverlayElement.POWER in els) {
                sep()
                Num("${powerValue(stats)} W", 14.sp, powerColor(stats, s), Modifier.widthIn(min = 54.dp), TextAlign.Center)
            }
            if (OverlayElement.BATTERY_LEFT in els) {
                sep()
                Text(
                    (if (t.isDischarging) "" else "full ") + leftText(stats.minutesLeft),
                    style = osdMeta(13.sp, s.ink),
                    modifier = Modifier.widthIn(min = 58.dp),
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                )
            }
            if (isThrottling(t)) NotePill(stringResource(R.string.osd_thermal), s.hot)
            if (!config.locked) UnlockedControls(onCyclePreset, onToggleLock, includeDrag = false)
        }
    }
}

@Composable
private fun Separator() {
    val s = LocalPulseStyle.current
    when (s.cardForm) {
        CardForm.ROUNDED -> Box(Modifier.size(width = 1.dp, height = 16.dp).background(s.hairline.copy(alpha = 1f).let { lerp(it, s.inkFaint, 0.4f) }))
        CardForm.CHAMFER -> Text("//", style = osdMeta(13.sp, s.accent.copy(alpha = 0.7f)))
        CardForm.SQUARE -> Text("/", style = osdLabel(13.sp, s.accent).copy(fontWeight = FontWeight.Bold))
        CardForm.GLASS -> Text("+", style = osdMeta(13.sp, s.accent2.copy(alpha = 0.7f)))
        CardForm.EMBER -> Box(Modifier.size(width = 1.dp, height = 14.dp).background(Unlit.copy(alpha = 0.28f)))
        CardForm.VOID -> Box(Modifier.size(3.dp).background(Color.White.copy(alpha = 0.38f), CircleShape))
    }
}

@Composable
private fun InlineGroup(label: String, load: String?, temp: Int?) {
    val s = LocalPulseStyle.current
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        Text(label, style = osdLabel(10.sp, s.inkDim), modifier = Modifier.fitLine(s))
        load?.let { Num(it, 14.sp, s.ink, Modifier.widthIn(min = 34.dp), TextAlign.End) }
        temp?.let { TempValue(it, 14.sp, Modifier.widthIn(min = 28.dp), Alignment.CenterStart) }
    }
}

// ── Detailed ───────────────────────────────────────────────────────────────────────────────────────────────

private fun Set<OverlayElement>.any(vararg e: OverlayElement): Boolean = e.any { it in this }

@Composable
private fun DetailedPanel(stats: OverlayStats, els: Set<OverlayElement>) {
    val s = LocalPulseStyle.current
    if (s.crimson) {
        CrimsonHead(stats, els, full = false)
        MetricRows(stats, els, s)
        CrimsonFoot(stats, els, showTimer = OverlayElement.SESSION_TIMER in els, caps = false)
        return
    }
    if (s.eclipse) {
        EclipseHead(stats, els, full = false)
        MetricRows(stats, els, s)
        EclipseTitleCard(stats, els, showTimer = OverlayElement.SESSION_TIMER in els)
        return
    }
    if (s.cardForm == CardForm.CHAMFER) {
        Text("// PULSE_OSD", style = osdLabel(9.5.sp, s.accent))
    }
    if (els.any(OverlayElement.FPS, OverlayElement.FPS_TREND)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (OverlayElement.FPS in els) {
                BigFps(stats.fps?.fps, 44.sp / systemFontScale())
                Spacer(Modifier.width(10.dp))
            }
            Column(Modifier.weight(1f).testTag("osd-fps-stats")) {
                Text(fpsTag(s), style = osdLabel(10.sp, s.accent))
                if (OverlayElement.FPS_TREND in els) {
                    // Stacked, one stat per line, numbers right-aligned so they don't shift as they change. On one
                    // line it ran into the trace beside it (Thor, Cyberpunk, 2026-11-25); before that Cyberpunk's
                    // monospaced face broke it mid-pair ("avg 59.9 · low" / "58").
                    FpsStatLine("avg", fmt1(stats.fps?.avgFps), s)
                    FpsStatLine("low", fpsText(stats.fps?.onePercentLowFps), s)
                }
            }
            if (OverlayElement.FPS_TREND in els) {
                stats.fps?.recentFps?.let {
                    Spacer(Modifier.width(8.dp))
                    Sparkline(it, s, Modifier.size(width = 64.dp / systemFontScale(), height = 24.dp).testTag("osd-fps-trace"))
                }
            }
        }
        Divider(s)
    }
    MetricRows(stats, els, s)
    if (OverlayElement.AUTOTDP in els || OverlayElement.SESSION_TIMER in els) {
        FooterStrip(stats, els, s, showTimer = OverlayElement.SESSION_TIMER in els)
    }
}

/** One Detailed-panel fps stat: a dim label, then its value right-aligned in a fixed slot. */
@Composable
private fun FpsStatLine(label: String, value: String, s: PulseStyle) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = osdMeta(11.sp, s.inkDim), maxLines = 1, softWrap = false)
        Spacer(Modifier.width(6.dp))
        Text(
            value,
            style = osdMeta(11.sp, s.ink),
            maxLines = 1,
            softWrap = false,
            textAlign = TextAlign.End,
            modifier = Modifier.widthIn(min = 30.dp),
        )
    }
}

// ── Full ───────────────────────────────────────────────────────────────────────────────────────────────────

@Composable
private fun FullPanel(stats: OverlayStats, els: Set<OverlayElement>) {
    val s = LocalPulseStyle.current
    val t = stats.telemetry
    if (s.crimson) {
        CrimsonHead(stats, els, full = true)
        MetricRows(stats, els, s)
        if (OverlayElement.CORE_BARS in els && t.cpuCoreLoadsPercent.isNotEmpty()) CrimsonCores(t.cpuCoreLoadsPercent)
        if (OverlayElement.AUTOTDP in els) stats.autoTdp?.note?.let { NotePill(it, if (it.startsWith("COOLING")) s.hot else s.warn) }
        CrimsonFoot(stats, els, showTimer = OverlayElement.SESSION_TIMER in els, caps = true)
        return
    }
    if (s.eclipse) {
        EclipseHead(stats, els, full = true)
        MetricRows(stats, els, s)
        if (OverlayElement.CORE_BARS in els && t.cpuCoreLoadsPercent.isNotEmpty()) EclipseCores(t.cpuCoreLoadsPercent)
        if (OverlayElement.AUTOTDP in els) {
            stats.autoTdp?.note?.let { NotePill(it, if (it.startsWith("COOLING")) s.hot else s.warn) }
        }
        EclipseTitleCard(stats, els, showTimer = OverlayElement.SESSION_TIMER in els, caps = true)
        return
    }
    if (els.any(OverlayElement.SOC_NAME, OverlayElement.SESSION_TIMER)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (OverlayElement.SOC_NAME in els) {
                when (s.cardForm) {
                    CardForm.ROUNDED -> Box(Modifier.size(width = 3.dp, height = 12.dp).background(s.accent, RoundedCornerShape(2.dp)))
                    CardForm.CHAMFER -> Text("//", style = osdLabel(10.sp, s.accent))
                    else -> Unit
                }
                Spacer(Modifier.width(7.dp))
                Text(
                    (stats.socModel ?: "PULSE").uppercase(),
                    style = osdLabel(10.5.sp, if (s.cardForm == CardForm.CHAMFER) s.accent else s.inkDim),
                    maxLines = 1,
                    modifier = Modifier.weight(1f),
                )
            } else {
                Spacer(Modifier.weight(1f))
            }
            if (OverlayElement.SESSION_TIMER in els) {
                Text(formatTimer(stats.sessionElapsedMs), style = osdMeta(11.5.sp, s.inkDim))
            }
        }
    }
    if (els.any(OverlayElement.FPS, OverlayElement.FPS_TREND)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (OverlayElement.FPS in els) {
                BigFps(stats.fps?.fps, 48.sp)
                Spacer(Modifier.width(10.dp))
            }
            Column {
                Text(fpsTag(s), style = osdLabel(10.5.sp, s.accent))
                if (OverlayElement.FPS_TREND in els) {
                    FitText(
                        "avg ${fmt1(stats.fps?.avgFps)} · low ${fpsText(stats.fps?.onePercentLowFps)} · ${fmt1(stats.fps?.frameTimeMs)} ms",
                        style = osdMeta(11.sp, s.inkDim),
                        minScale = OSD_LINE_MIN_SCALE,
                    )
                }
            }
        }
        if (OverlayElement.FPS_TREND in els) {
            stats.fps?.recentFps?.let { Sparkline(it, s, Modifier.fillMaxWidth().height(30.dp), grid = true) }
        }
        Divider(s)
    }
    MetricRows(stats, els, s)
    if (OverlayElement.CORE_BARS in els && t.cpuCoreLoadsPercent.isNotEmpty()) {
        Text(
            if (s.cardForm == CardForm.CHAMFER) "CORES [${t.cpuCoreLoadsPercent.size}]" else "CORES",
            style = osdLabel(9.5.sp, s.inkDim),
        )
        CoreBars(t.cpuCoreLoadsPercent, s, Modifier.fillMaxWidth().height(30.dp))
    }
    if (OverlayElement.AUTOTDP in els) {
        stats.autoTdp?.let { a ->
            a.note?.let { NotePill(it, if (it.startsWith("COOLING")) s.hot else s.warn) }
            CapsLine(a, s)
        }
        FooterStrip(stats, els, s, showTimer = false)
    }
}

// ── Shared rows ────────────────────────────────────────────────────────────────────────────────────────────

/** GPU / CPU / RAM / PWR rows: label, load (+ bar), clock, temperature — each cell only if its item is on. */
@Composable
private fun MetricRows(stats: OverlayStats, els: Set<OverlayElement>, s: PulseStyle) {
    val t = stats.telemetry
    val ruled = s.cardForm == CardForm.SQUARE || s.cardForm == CardForm.GLASS
    Column(verticalArrangement = Arrangement.spacedBy(if (ruled) 0.dp else 5.dp)) {
        if (els.any(OverlayElement.GPU_LOAD, OverlayElement.GPU_CLOCK, OverlayElement.GPU_TEMP)) {
            MetricRow(
                "GPU", s, ruled,
                load = if (OverlayElement.GPU_LOAD in els) t.gpuLoadPercent else null,
                showLoad = OverlayElement.GPU_LOAD in els,
                clock = if (OverlayElement.GPU_CLOCK in els) "${num(t.gpuMhz)} MHz" else null,
                temp = if (OverlayElement.GPU_TEMP in els) t.gpuTempC else null,
                showTemp = OverlayElement.GPU_TEMP in els,
            )
        }
        if (els.any(OverlayElement.CPU_LOAD, OverlayElement.CPU_CLOCK, OverlayElement.CPU_TEMP)) {
            MetricRow(
                "CPU", s, ruled,
                load = if (OverlayElement.CPU_LOAD in els) t.cpuLoadPercent else null,
                showLoad = OverlayElement.CPU_LOAD in els,
                clock = if (OverlayElement.CPU_CLOCK in els) "${ghz(t.cpuClocksMhz.values.maxOrNull())} GHz" else null,
                temp = if (OverlayElement.CPU_TEMP in els) t.cpuTempC else null,
                showTemp = OverlayElement.CPU_TEMP in els,
            )
        }
        if (OverlayElement.RAM in els) {
            RowFrame("RAM", s, ruled) {
                val gb = t.ramUsedMb?.let { String.format(java.util.Locale.US, "%.1f", it / 1024f) } ?: "—"
                Num(gb, 13.5.sp, s.ink)
                Spacer(Modifier.width(4.dp))
                Text("GB", style = osdMeta(10.5.sp, s.inkDim))
                Spacer(Modifier.weight(1f))
                t.ramUsedPercent?.let { Text("$it %", style = osdMeta(11.sp, s.inkDim)) }
            }
        }
        if (els.any(OverlayElement.POWER, OverlayElement.BATTERY_LEFT)) {
            RowFrame("PWR", s, ruled) {
                if (OverlayElement.POWER in els) {
                    Num("${powerValue(stats)} W", 13.5.sp, powerColor(stats, s))
                }
                Spacer(Modifier.weight(1f))
                if (OverlayElement.BATTERY_LEFT in els) {
                    Text(
                        (if (t.isDischarging) "" else "full in ") + leftText(stats.minutesLeft) +
                            if (s.cardForm == CardForm.CHAMFER && t.isDischarging) " LEFT" else "",
                        style = osdMeta(12.sp, s.ink),
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

@Composable
private fun MetricRow(
    label: String,
    s: PulseStyle,
    ruled: Boolean,
    load: Int?,
    showLoad: Boolean,
    clock: String?,
    temp: Int?,
    showTemp: Boolean,
) {
    val fs = systemFontScale()
    RowFrame(label, s, ruled) {
        if (showLoad) {
            Num("${pct(load)}%", 13.5.sp, s.ink, if (s.eclipse || s.crimson) Modifier.width(40.dp * fs) else Modifier.widthIn(min = 40.dp * fs))
            if (s.crimson) {
                CrimsonTicks(load, Modifier.weight(1f).padding(start = 2.dp, end = 10.dp).height(7.dp))
            } else if (s.eclipse) {
                EclipseBar(load, Modifier.weight(1f).height(12.dp).padding(start = 4.dp, end = 6.dp))
            } else if (!ruled) {
                val barWidth = if (s.cardForm == CardForm.CHAMFER) 54.dp else 40.dp
                // A large font needs the room: the bar takes what is left (up to its usual width), or goes.
                LoadBar(load, s, (if (fs > 1.02f) Modifier.weight(1f).widthIn(max = barWidth) else Modifier.width(barWidth)).height(if (s.cardForm == CardForm.CHAMFER) 8.dp else 4.dp))
            }
        }
        // Eclipse's line fills the row, so its clock and temperature sit in fixed slots: the line must not change length.
        val slots = (s.eclipse || s.crimson) && showLoad
        val barFills = showLoad && !ruled && fs > 1.02f
        if (!slots && !barFills) Spacer(Modifier.weight(1f))
        clock?.let {
            Text(
                it,
                style = osdMeta(if (s.eclipse || s.crimson) 11.sp else 12.sp, s.inkDim),
                maxLines = 1,
                textAlign = if (slots) TextAlign.End else null,
                modifier = if (slots) Modifier.width(57.dp * (1f + (fs - 1f) * 0.55f)) else Modifier,
            )
        }
        if (showTemp) {
            Spacer(Modifier.width(if (slots) 5.dp else 8.dp))
            val slot = if (slots) Modifier.width(40.dp * fs) else Modifier.widthIn(min = 30.dp)
            if (temp != null) {
                TempValue(temp, 13.5.sp, slot, Alignment.CenterEnd)
            } else {
                Num("—", 13.5.sp, s.inkDim, slot, TextAlign.End)
            }
        }
    }
}

/** One labelled row; Ronin and Ad Astra draw it as a ruled table line. */
@Composable
private fun RowFrame(label: String, s: PulseStyle, ruled: Boolean, content: @Composable RowScope.() -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(
                if (ruled) {
                    Modifier
                        .drawWithContent {
                            drawContent()
                            drawLine(Color.White.copy(alpha = 0.07f), Offset(0f, size.height), Offset(size.width, size.height), 1f)
                        }
                        .padding(vertical = 4.dp)
                } else {
                    Modifier
                },
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = osdLabel(10.sp, s.inkDim), modifier = Modifier.width((if (s.cardForm == CardForm.GLASS) 44.dp else 40.dp) * (1f + (systemFontScale() - 1f) * 0.35f)).fitLine(s), maxLines = 1)
        content()
    }
}

@Composable
private fun LoadBar(load: Int?, s: PulseStyle, modifier: Modifier) {
    val f = ((load ?: 0) / 100f).coerceIn(0f, 1f)
    Canvas(modifier) {
        if (size.width < 12.dp.toPx()) return@Canvas
        if (s.cardForm == CardForm.CHAMFER) {
            val n = 8
            val gap = 2.dp.toPx()
            val w = (size.width - gap * (n - 1)) / n
            val lit = (f * n).roundToInt()
            for (i in 0 until n) {
                val c = when {
                    i >= lit -> s.track
                    i == lit - 1 && f > 0.9f -> s.warn
                    else -> s.accent
                }
                drawRect(c, Offset(i * (w + gap), 0f), Size(w, size.height))
            }
        } else {
            val r = CornerRadius(size.height / 2)
            drawRoundRect(s.track, cornerRadius = r)
            drawRoundRect(
                Brush.horizontalGradient(listOf(s.accent.copy(alpha = 0.5f), if (f > 0.9f) s.warn else s.accent)),
                size = Size(size.width * f, size.height),
                cornerRadius = r,
            )
        }
    }
}

/** The AutoTDP / profile strip ("AUTOTDP · EFFICIENT · 60" + the session timer). */
@Composable
private fun FooterStrip(stats: OverlayStats, els: Set<OverlayElement>, s: PulseStyle, showTimer: Boolean) {
    val a = stats.autoTdp
    val text: String? = when {
        OverlayElement.AUTOTDP !in els -> null
        a != null -> listOfNotNull(
            "AUTOTDP",
            a.biasLabel?.uppercase(),
            if (a.targetFps <= 0) "MAX" else "${a.targetFps}",
        ).joinToString(if (s.cardForm == CardForm.CHAMFER) "::" else " · ")
        stats.profileLabel.isNotBlank() -> stats.profileLabel.uppercase()
        else -> null
    }
    if (text == null && !showTimer) return
    val boxed = s.soft || s.cardForm == CardForm.CHAMFER
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(
                if (boxed) {
                    val shape = if (s.cardForm == CardForm.CHAMFER) {
                        androidx.compose.foundation.shape.CutCornerShape(topStart = 6.dp, bottomEnd = 6.dp)
                    } else {
                        RoundedCornerShape(10.dp)
                    }
                    val tone = if (s.cardForm == CardForm.CHAMFER) s.accent2 else s.accent
                    Modifier
                        .clip(shape)
                        .background(tone.copy(alpha = 0.10f))
                        .border(1.dp, tone.copy(alpha = 0.45f), shape)
                        .padding(horizontal = 10.dp, vertical = 6.dp)
                } else {
                    Modifier
                        .drawWithContent {
                            drawLine(Color.White.copy(alpha = 0.08f), Offset(0f, 0f), Offset(size.width, 0f), 1f)
                            drawContent()
                        }
                        .padding(top = 7.dp)
                },
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (text != null) {
            if (s.cardForm == CardForm.CHAMFER) {
                Box(Modifier.size(6.dp).background(s.good))
                Spacer(Modifier.width(7.dp))
            } else if (s.soft) {
                Text("⌇", style = osdLabel(11.sp, s.accent))
                Spacer(Modifier.width(6.dp))
            }
            val tone = when (s.cardForm) {
                CardForm.CHAMFER -> s.accent2
                CardForm.SQUARE -> s.ink
                CardForm.GLASS -> s.ink
                CardForm.ROUNDED, CardForm.VOID, CardForm.EMBER -> s.accent
            }
            val a2 = stats.autoTdp
            if (s.cardForm == CardForm.GLASS && a2 != null) {
                Text("AUTOTDP", style = osdLabel(10.sp, s.ink), maxLines = 1)
                Spacer(Modifier.width(8.dp))
                Text(
                    listOfNotNull(a2.biasLabel?.lowercase(), if (a2.targetFps <= 0) "max" else "${a2.targetFps}").joinToString(", "),
                    style = osdMeta(12.sp, s.warn),
                    maxLines = 1,
                    modifier = Modifier.weight(1f),
                )
            } else {
                FitText(text, style = osdLabel(10.sp, tone), modifier = Modifier.weight(1f), minScale = OSD_LINE_MIN_SCALE)
            }
        } else {
            Spacer(Modifier.weight(1f))
        }
        if (showTimer) Text(formatTimer(stats.sessionElapsedMs), style = osdMeta(11.sp, s.inkDim))
    }
}

/** Full: what AutoTDP holds right now — per-cluster CPU caps, the GPU cap, parking and learning. */
@Composable
private fun CapsLine(a: AutoTdpReadout, s: PulseStyle) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(R.string.osd_caps), style = osdLabel(9.sp, s.inkDim))
        FitText(
            "CPU ${a.cpuClusters.joinToString(" ") { "${it.capPercent}%" }}" + (a.gpuCapPercent?.let { " · GPU $it%" } ?: ""),
            style = osdMeta(11.sp, if ((a.cpuClusters.minOfOrNull { it.capPercent } ?: 100) < 100) s.good else s.ink),
            modifier = Modifier.weight(1f),
            minScale = OSD_LINE_MIN_SCALE,
        )
        if (a.primeParked) Text(stringResource(R.string.osd_park), style = osdLabel(9.sp, s.good))
        Text(if (a.learned) "LRN ✓" else "LRN ${a.learningPercent}%", style = osdLabel(9.sp, s.inkDim))
    }
}

@Composable
private fun NotePill(text: String, color: Color) {
    val s = LocalPulseStyle.current
    val cyber = s.cardForm == CardForm.CHAMFER
    val shape = if (cyber) androidx.compose.foundation.shape.CutCornerShape(topStart = 6.dp, bottomEnd = 6.dp) else RoundedCornerShape(if (s.soft) 10.dp else 3.dp)
    Row(
        modifier = Modifier
            .clip(shape)
            .background(if (cyber) color else color.copy(alpha = 0.12f))
            .border(1.dp, color.copy(alpha = if (cyber) 1f else 0.55f), shape)
            .padding(horizontal = 9.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (s.eclipse) {
            Canvas(Modifier.size(10.dp)) {
                val r = size.minDimension / 2 - 1.dp.toPx()
                drawCircle(color, radius = r, style = Stroke(1.2f.dp.toPx()))
                drawCircle(color, radius = 1.8f.dp.toPx(), center = Offset(center.x + r * 0.707f, center.y - r * 0.707f))
            }
        } else {
            Text("⚠", style = osdLabel(10.sp, if (cyber) Color.Black else color))
        }
        Text(
            text,
            style = if (s.cardForm == CardForm.GLASS) osdMeta(11.5.sp, color) else osdLabel(9.5.sp, if (cyber) Color.Black else color),
            maxLines = 2,
        )
    }
}

@Composable
private fun UnlockedControls(onCyclePreset: () -> Unit, onToggleLock: () -> Unit, includeDrag: Boolean = true) {
    val s = LocalPulseStyle.current
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        if (includeDrag) Text(stringResource(R.string.osd_drag), style = osdLabel(9.sp, s.inkDim))
        ControlChip(stringResource(R.string.osd_layout), onCyclePreset)
        ControlChip(stringResource(R.string.osd_lock), onToggleLock)
    }
}

@Composable
private fun ControlChip(text: String, onClick: () -> Unit) {
    val s = LocalPulseStyle.current
    val shape = RoundedCornerShape(if (s.eclipse) 99.dp else 4.dp)
    Text(
        text,
        style = osdLabel(9.sp, s.accent),
        modifier = Modifier
            .clip(shape)
            .border(1.dp, s.accent.copy(alpha = 0.5f), shape)
            .clickable(onClick = onClick)
            .padding(horizontal = if (s.eclipse) 9.dp else 6.dp, vertical = 3.dp),
    )
}

@Composable
internal fun Divider(s: PulseStyle) {
    Box(
        Modifier
            .fillMaxWidth()
            .height(1.dp)
            .background(
                if (s.eclipse) {
                    Brush.horizontalGradient(listOf(Color.White.copy(alpha = 0.30f), Color.White.copy(alpha = 0.04f)))
                } else if (s.cardForm == CardForm.ROUNDED) {
                    Brush.horizontalGradient(listOf(s.accent.copy(alpha = 0.35f), Color.Transparent))
                } else {
                    Brush.horizontalGradient(listOf(Color.White.copy(alpha = 0.08f), Color.White.copy(alpha = 0.08f)))
                },
            ),
    )
}

// ── Numbers, sparkline, core bars ──────────────────────────────────────────────────────────────────────────

@Composable
private fun BigFps(fps: Float?, size: TextUnit) {
    val s = LocalPulseStyle.current
    val text = fpsText(fps)
    val style = TextStyle(fontFamily = s.display, fontWeight = s.displayWeight, fontSize = size, color = lerp(s.accentBright, s.ink, 0.4f), letterSpacing = 0.em)
    Box {
        if (s.glitch) {
            // Cyberpunk's chromatic split: the numeral offset in cyan and magenta behind the white face.
            Text(text, style = style.copy(color = s.accent2.copy(alpha = 0.7f)), modifier = Modifier.offset(x = (-1.5).dp))
            Text(text, style = style.copy(color = s.accent.copy(alpha = 0.7f)), modifier = Modifier.offset(x = 1.5.dp))
        }
        Text(text, style = if (s.cardForm == CardForm.SQUARE || s.cardForm == CardForm.GLASS) style.copy(color = s.ink) else style)
    }
}

/**
 * A temperature: the number in its heat colour, then a small "°C" like the overlay's other units ("GB", "MHz").
 * A bare "58°" could be read as Fahrenheit.
 */
@Composable
private fun TempValue(tempC: Int, size: TextUnit, modifier: Modifier, align: Alignment) {
    val s = LocalPulseStyle.current
    val tone = tempTone(tempC, s)
    Box(modifier, contentAlignment = align) {
        Row(verticalAlignment = Alignment.Bottom) {
            // Eclipse: on the number's baseline, at any overlay size.
            val level = if (s.eclipse || s.crimson) Modifier.alignByBaseline() else Modifier
            Num("$tempC", size, tone, level)
            Text("°C", style = osdMeta(size * 0.72f, tone), maxLines = 1, modifier = level.padding(start = 1.dp, bottom = 1.dp))
        }
    }
}

@Composable
private fun Num(text: String, size: TextUnit, color: Color, modifier: Modifier = Modifier, align: TextAlign? = null) {
    val s = LocalPulseStyle.current
    // Numerals in the theme's display face, except Ad Astra/Ronin small numbers which read better in the
    // body face at this size (the boards use them that way).
    val family = when (s.cardForm) {
        CardForm.CHAMFER -> s.meta
        CardForm.GLASS -> s.display
        else -> s.display
    }
    Text(
        text,
        style = TextStyle(fontFamily = family, fontWeight = if (s.eclipse) FontWeight.Medium else FontWeight.SemiBold, fontSize = size, color = color),
        modifier = modifier.fitLine(s),
        textAlign = align,
        maxLines = 1,
    )
}

@Composable
private fun Sparkline(values: List<Float>, s: PulseStyle, modifier: Modifier, grid: Boolean = false) {
    if (values.size < 2) return
    val min = values.minOrNull() ?: return
    val max = values.maxOrNull() ?: return
    // A minimum span so small frame-to-frame jitter doesn't get amplified into a "seismograph".
    val range = (max - min).coerceAtLeast(15f)
    Canvas(modifier) {
        if (grid) {
            for (i in 1..2) {
                val y = size.height * i / 3f
                drawLine(Color.White.copy(alpha = 0.06f), Offset(0f, y), Offset(size.width, y), 1f)
            }
        }
        val stepX = size.width / (values.size - 1)
        val path = Path()
        values.forEachIndexed { i, v ->
            val p = Offset(i * stepX, size.height - ((v - min) / range).coerceIn(0f, 1f) * (size.height - 4f) - 2f)
            if (i == 0) path.moveTo(p.x, p.y) else path.lineTo(p.x, p.y)
        }
        val brush = if (s.cardForm == CardForm.CHAMFER) Brush.horizontalGradient(listOf(s.accent2, s.accent)) else Brush.horizontalGradient(listOf(s.accent, s.accent))
        val lineColor = if (s.cardForm == CardForm.SQUARE) s.ink else null
        drawPath(path, lineColor?.let { Brush.horizontalGradient(listOf(it, it)) } ?: brush, alpha = 0.25f * s.glow, style = Stroke(5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        drawPath(path, lineColor?.let { Brush.horizontalGradient(listOf(it, it)) } ?: brush, style = Stroke(1.6.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        val last = values.last()
        drawCircle(
            if (s.cardForm == CardForm.SQUARE) s.accent else s.accentBright,
            radius = 2.6.dp.toPx(),
            center = Offset(size.width, size.height - ((last - min) / range).coerceIn(0f, 1f) * (size.height - 4f) - 2f),
        )
    }
}

@Composable
private fun CoreBars(values: List<Int>, s: PulseStyle, modifier: Modifier) {
    Canvas(modifier) {
        val n = values.size
        if (n == 0) return@Canvas
        val gap = 5.dp.toPx()
        val barW = ((size.width - gap * (n - 1)) / n).coerceAtLeast(1f)
        values.forEachIndexed { i, v ->
            val x = i * (barW + gap)
            val f = (v / 100f).coerceIn(0.06f, 1f)
            val h = size.height * f
            val prime = n > 2 && i >= n - 2
            when (s.cardForm) {
                CardForm.CHAMFER -> {
                    // Stacked segments: magenta for the main cores, cyan for the prime cores.
                    val seg = 3.dp.toPx()
                    val segGap = 2.dp.toPx()
                    val count = (size.height / (seg + segGap)).toInt()
                    val lit = (f * count).roundToInt()
                    for (k in 0 until count) {
                        val y = size.height - (k + 1) * (seg + segGap) + segGap
                        drawRect(if (k < lit) (if (prime) s.accent2 else s.accent) else s.track, Offset(x, y), Size(barW, seg))
                    }
                }
                CardForm.SQUARE -> drawRect(if (v > 70) s.ink else s.inkDim.copy(alpha = 0.6f), Offset(x, size.height - h), Size(barW, h))
                CardForm.GLASS -> drawRoundRect(
                    Brush.verticalGradient(if (v > 75) listOf(Color(0xFFFFE3B8), s.warn) else listOf(s.accent, s.accent.copy(alpha = 0.35f)), startY = size.height - h, endY = size.height),
                    Offset(x, size.height - h), Size(barW, h), CornerRadius(2.dp.toPx()),
                )
                CardForm.ROUNDED, CardForm.VOID, CardForm.EMBER -> drawRoundRect(
                    Brush.verticalGradient(listOf(lerp(s.accent, s.accentBright, f), s.accentDeep), startY = size.height - h, endY = size.height),
                    Offset(x, size.height - h), Size(barW, h), CornerRadius(2.dp.toPx()),
                )
            }
        }
    }
}

// ── Type ───────────────────────────────────────────────────────────────────────────────────────────────────

@Composable
internal fun osdLabel(size: TextUnit, color: Color): TextStyle {
    val s = LocalPulseStyle.current
    val family = if (s.cardForm == CardForm.CHAMFER) s.meta else s.label
    val wide = s.label == com.kei.pulse.ui.theme.Michroma
    return TextStyle(
        fontFamily = family,
        fontWeight = s.labelWeight,
        fontSize = if (wide) size * 0.8f else size,
        color = color,
        letterSpacing = (if (s.eclipse) 0.20f else if (wide) 0.12f else 0.14f).em,
    )
}

@Composable
internal fun osdMeta(size: TextUnit, color: Color): TextStyle {
    val s = LocalPulseStyle.current
    return TextStyle(fontFamily = s.meta, fontWeight = FontWeight.Medium, fontSize = size, color = color)
}

private fun fpsTag(s: PulseStyle): String = when (s.labelMark) {
    LabelMark.SLASH -> "/ FPS"
    else -> "FPS"
}

// ── formatting / color helpers ─────────────────────────────────────────────────────────────────────────────

private fun num(v: Int?): String = v?.toString() ?: "—"
private fun pct(v: Int?): String = v?.toString() ?: "—"
internal fun fmt1(v: Float?): String = v?.let { String.format(java.util.Locale.US, "%.1f", it) } ?: "—"
private fun ghz(mhz: Int?): String = mhz?.let { String.format(java.util.Locale.US, "%.2f", it / 1000f) } ?: "—"
internal fun fpsText(fps: Float?): String = fps?.takeIf { it > 0f }?.roundToInt()?.toString() ?: "—"

/** Battery time-left: "2 h 14 m" / "47 m", or "—" when not estimable (charging, idle draw, unknown capacity). */
private fun leftText(minutes: Int?): String {
    val m = minutes ?: return "—"
    val h = m / 60
    val mm = m % 60
    return if (h > 0) "$h h ${"%02d".format(mm)} m" else "$mm m"
}

/** Power readout: "3.4" (system draw on battery) or "⚡18.5" (charge rate while plugged in); "—" when unknown. */
private fun powerValue(stats: OverlayStats): String {
    val v = stats.powerDrawW?.let { String.format(java.util.Locale.US, "%.1f", it) } ?: return "—"
    return if (stats.powerIsCharging) "⚡$v" else v
}

/** The draw turns amber while AutoTDP reports a note (over the mode's watt limit, or the chip is hot). */
private fun powerColor(stats: OverlayStats, s: PulseStyle): Color =
    if (stats.autoTdp?.note != null && !stats.powerIsCharging) s.warn else s.ink

// Mirrors AutoTuneController.THERMAL_C (the hard thermal trip): the pill must light when the controller
// starts thermal-limping, not 5 °C later — keep these two in sync.
private const val THROTTLE_TEMP_C = 85
private fun isThrottling(t: TelemetrySnapshot): Boolean =
    (t.cpuTempC ?: 0) >= THROTTLE_TEMP_C || (t.gpuTempC ?: 0) >= THROTTLE_TEMP_C

/** Temperatures read in the accent until warm, amber from 75 °C, red from the 85 °C trip. */
internal fun tempTone(c: Int, s: PulseStyle): Color = when {
    c >= THROTTLE_TEMP_C -> s.hot
    c >= 75 -> s.warn
    else -> if (s.cardForm == CardForm.SQUARE || s.crimson) s.ink else s.accent
}

internal fun formatTimer(ms: Long): String {
    val s = ms / 1000
    val h = s / 3600
    val m = (s % 3600) / 60
    val sec = s % 60
    return if (h > 0) String.format(java.util.Locale.US, "%d:%02d:%02d", h, m, sec) else String.format(java.util.Locale.US, "%d:%02d", m, sec)
}
