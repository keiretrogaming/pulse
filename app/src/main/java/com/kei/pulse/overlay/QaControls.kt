package com.kei.pulse.overlay

import com.kei.pulse.ui.v2.drawLimb
import com.kei.pulse.ui.v2.drawSmallEclipse
import androidx.compose.ui.graphics.drawscope.Stroke
import android.provider.Settings
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kei.pulse.ui.theme.CardForm
import com.kei.pulse.ui.theme.LocalPulseStyle
import com.kei.pulse.ui.v2.PSegmented
import com.kei.pulse.ui.v2.PulseSwitch
import com.kei.pulse.ui.v2.Seg
import com.kei.pulse.ui.v2.bodyStyle
import com.kei.pulse.ui.v2.drawStarMark
import com.kei.pulse.ui.v2.emberRim
import com.kei.pulse.ui.v2.labelStyle
import com.kei.pulse.ui.v2.metaStyle
import com.kei.pulse.ui.v2.numStyle

/**
 * The 2.0 Quick Access control vocabulary — custom-drawn (not Material chips/switches) so the bar matches the
 * in-game overlay and so controller FOCUS (the highlighted row) is visually distinct from the SELECTED value
 * (the filled radio, segment or switch). Every colour comes from the active theme ([LocalPulseStyle]).
 */
internal object QaColors {
    val Surface: Color @Composable get() = LocalPulseStyle.current.let { lerp(it.screenBottom, Color.Black, 0.25f).copy(alpha = 0.95f) }
    val RailFill: Color @Composable get() = LocalPulseStyle.current.accent.copy(alpha = 0.05f)
    val FocusFill: Color @Composable get() = LocalPulseStyle.current.accent.copy(alpha = 0.10f)
    val Text: Color @Composable get() = LocalPulseStyle.current.ink
    val Muted: Color @Composable get() = LocalPulseStyle.current.inkDim
    val Outline: Color @Composable get() = LocalPulseStyle.current.hairline
    val TrackBg: Color @Composable get() = LocalPulseStyle.current.track
}

/**
 * True when the bar is narrower than [QA_COMPACT_WIDTH] (the Odin 3 and Portal give it 308 dp). Rows then stack
 * their label above the control, so nothing has to be cut off to fit beside a label.
 */
internal val LocalQaCompact = staticCompositionLocalOf { false }

/**
 * Below this panel width the bar uses its compact layout. Measured: the wide layout fits from here up in every
 * theme (it was 380 dp until the temperature chip gained its "°C", 2026-11-25; Ad Astra's title no longer fit).
 */
internal val QA_COMPACT_WIDTH = 400.dp

/** True when the OS animator scale is 0 (Developer Options "Animations off" / reduced motion) — read once. */
@Composable
internal fun rememberReduceMotion(): Boolean {
    val resolver = LocalContext.current.contentResolver
    return remember {
        runCatching { Settings.Global.getFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) }
            .getOrDefault(1f) == 0f
    }
}

/**
 * Wraps a row so that when it's the controller cursor ([focused]) it becomes a lit card — accent border, a
 * soft fill, the accent left edge and corner brackets — with a slight scale, and pulls itself into view (so
 * the cursor never walks off-screen). The selected VALUE lives inside [content], separate from this focus.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun QaFocusRow(focused: Boolean, content: @Composable () -> Unit) {
    val s = LocalPulseStyle.current
    val reduce = rememberReduceMotion()
    val bring = remember { BringIntoViewRequester() }
    LaunchedEffect(focused) { if (focused) runCatching { bring.bringIntoView() } }
    val scale by animateFloatAsState(
        targetValue = if (focused && !reduce) 1.015f else 1f,
        animationSpec = tween(if (reduce) 0 else 150),
        label = "qaFocusScale",
    )
    val shape = s.controlShape
    val vertical = if (LocalQaCompact.current) 7.dp else 9.dp
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .bringIntoViewRequester(bring)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                transformOrigin = TransformOrigin(0f, 0.5f)
            }
            .drawWithContent {
                drawContent()
                if (focused && s.cardForm != CardForm.GLASS && !s.eclipse && !s.crimson) {
                    val l = 8.dp.toPx()
                    val w = 1.6.dp.toPx()
                    drawLine(s.accent, Offset(size.width - l, w / 2), Offset(size.width, w / 2), w)
                    drawLine(s.accent, Offset(size.width - w / 2, 0f), Offset(size.width - w / 2, l), w)
                    drawLine(s.accent, Offset(size.width - l, size.height - w / 2), Offset(size.width, size.height - w / 2), w)
                    drawLine(s.accent, Offset(size.width - w / 2, size.height - l), Offset(size.width - w / 2, size.height), w)
                }
            }
            .clip(shape)
            .background(
                if (focused) {
                    Brush.horizontalGradient(
                        when {
                            s.crimson -> listOf(Color(0xFF2A0A06), Color(0xFF160604))
                            s.eclipse -> listOf(s.accent.copy(alpha = 0.07f), Color.Transparent)
                            else -> listOf(s.accent.copy(alpha = 0.16f), s.accent.copy(alpha = 0.04f))
                        },
                    )
                } else {
                    Brush.horizontalGradient(listOf(Color.Transparent, Color.Transparent))
                },
            )
            .then(
                when {
                    !focused -> Modifier
                    s.crimson -> Modifier.emberRim(9.dp, at = .30f)
                    s.eclipse -> Modifier.border(1.dp, eclipseCursorBorder(), shape)
                    else -> Modifier.border(1.dp, s.accent.copy(alpha = 0.55f), shape)
                },
            )
            .drawBehind {
                if (focused && s.crimson) {
                    drawLimb(.30f, size.height * .8f, .8f)
                } else if (focused && s.eclipse) {
                    drawEclipseFirstLight()
                } else if (focused) {
                    val w = 3.dp.toPx()
                    drawRoundRect(color = s.accent, topLeft = Offset(0f, 0f), size = Size(w, size.height), cornerRadius = CornerRadius(w))
                }
            }
            .padding(start = 14.dp, end = 12.dp, top = vertical, bottom = vertical),
    ) { content() }
}

/**
 * One mode in the vertical Mode list: a radio ring + label, the tagline at the right (compact: under the label,
 * where it has the row's full width instead of what the label leaves).
 */
@Composable
internal fun QaModeRow(label: String, tagline: String, selected: Boolean, onSelect: () -> Unit) {
    val s = LocalPulseStyle.current
    val compact = LocalQaCompact.current
    val nameStyle = bodyStyle(if (compact) 15.sp else 16.sp, if (selected) s.ink else s.ink.copy(alpha = 0.86f), if (selected) FontWeight.SemiBold else FontWeight.Medium)
    val tagStyle = metaStyle(if (compact) 11.5.sp else 12.sp, if (!selected) s.inkDim else if (s.crimson) s.accent2 else s.accent)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().clickable { onSelect() },
    ) {
        if (s.crimson) {
            // The picked mode is the star; the others are bare rings.
            androidx.compose.foundation.Canvas(Modifier.size(22.dp)) { drawStarMark(center, size.minDimension / 2 - 3.5f.dp.toPx(), selected) }
        } else if (s.eclipse) {
            // The picked mode is an eclipse; the others are the bare disc.
            androidx.compose.foundation.Canvas(Modifier.size(22.dp)) {
                val r = size.minDimension / 2 - 2.5f.dp.toPx()
                if (selected) {
                    drawSmallEclipse(center, r, s.accentBright, beadScale = 0.5f, glow = 1.75f)
                } else {
                    drawCircle(Color.White.copy(alpha = 0.34f), radius = r, style = Stroke(1.2f.dp.toPx()))
                }
            }
        } else {
            Box(
                modifier = Modifier
                    .size(20.dp)
                    .clip(CircleShape)
                    .border(2.dp, if (selected) s.accent else s.inkFaint, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                if (selected) Box(Modifier.size(10.dp).clip(CircleShape).background(s.accent))
            }
        }
        Spacer(Modifier.width(14.dp))
        if (compact) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                Text(label, style = nameStyle, maxLines = 1)
                if (tagline.isNotBlank()) Text(tagline, style = tagStyle, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        } else {
            Text(label, style = nameStyle, maxLines = 1)
            Spacer(Modifier.width(10.dp))
            Spacer(Modifier.weight(1f))
            if (tagline.isNotBlank()) {
                Text(
                    tagline,
                    style = tagStyle,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.widthIn(max = 190.dp),
                )
            }
        }
    }
}

/**
 * A labelled selector. Short option sets draw as the 2.0 segmented control (label at the left, the segments
 * filling the rest); long ones wrap as chips so nothing is cut off. Selected = the filled accent segment.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun QaSegmentedRow(label: String, options: List<String>, selectedIndex: Int, filled: Boolean = true, onSelect: (Int) -> Unit) {
    val s = LocalPulseStyle.current
    val fits = options.size <= 4 && options.sumOf { it.length } <= 30
    if (fits && LocalQaCompact.current) {
        Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
            Text(label.uppercase(), style = labelStyle(10.sp, s.inkDim, 0.14f), maxLines = 1)
            PSegmented(
                options = options.map { Seg(it) },
                selected = selectedIndex,
                onSelect = onSelect,
                fill = true,
                filled = filled,
                height = 38.dp,
            )
        }
    } else if (fits) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(label, style = bodyStyle(13.sp, s.inkDim), modifier = Modifier.width(62.dp), maxLines = 2)
            PSegmented(
                options = options.map { Seg(it) },
                selected = selectedIndex,
                onSelect = onSelect,
                fill = true,
                filled = filled,
                height = 38.dp,
            )
        }
    } else {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(label.uppercase(), style = labelStyle(10.sp, s.inkDim, 0.14f))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                options.forEachIndexed { i, text ->
                    val sel = i == selectedIndex
                    val shape = s.controlShape
                    Box(
                        modifier = Modifier
                            .clip(shape)
                            .background(if (sel) s.accent else s.well.copy(alpha = 0.7f))
                            .border(1.dp, if (sel) s.accent else s.hairline, shape)
                            .clickable { onSelect(i) }
                            .padding(horizontal = 12.dp, vertical = 7.dp),
                    ) {
                        Text(text, style = bodyStyle(13.sp, if (sel) s.screenBottom else s.ink, if (sel) FontWeight.SemiBold else FontWeight.Medium))
                    }
                }
            }
        }
    }
}

/** A label + the theme switch. The whole row taps; the controller path activates via [onToggle]. */
@Composable
internal fun QaToggleRow(label: String, checked: Boolean, onToggle: () -> Unit) {
    val s = LocalPulseStyle.current
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().clickable { onToggle() },
    ) {
        Text(label, style = bodyStyle(15.sp, s.ink, FontWeight.Medium), modifier = Modifier.weight(1f))
        PulseSwitch(checked = checked, onCheckedChange = null)
    }
}

/** A label + −/value/+ stepper. Controller steps via ←/→; the buttons handle touch. */
@Composable
internal fun QaStepperRow(label: String, value: String, caption: String? = null, onStep: (Int) -> Unit) {
    val s = LocalPulseStyle.current
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        // [caption]: a short line under the label (what − and + do, where the value alone doesn't say).
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(label, style = bodyStyle(15.sp, s.ink, FontWeight.Medium))
            caption?.let { Text(it, style = metaStyle(12.sp)) }
        }
        QaStepButton("−") { onStep(-1) }
        // Eclipse's numerals are wider: at the Nova's panel width the caption ran into the − button.
        Text(value, style = numStyle(15.sp, s.accent).copy(fontWeight = FontWeight.SemiBold), modifier = Modifier.padding(horizontal = if (s.eclipse) 8.dp else 12.dp))
        QaStepButton("+") { onStep(1) }
    }
}

@Composable
private fun QaStepButton(glyph: String, onClick: () -> Unit) {
    val s = LocalPulseStyle.current
    Box(
        modifier = Modifier
            .size(32.dp)
            .clip(s.controlShape)
            .background(s.well.copy(alpha = 0.7f))
            .border(1.dp, s.hairline, s.controlShape)
            .clickable { onClick() },
        contentAlignment = Alignment.Center,
    ) {
        Text(glyph, style = bodyStyle(17.sp, s.ink, FontWeight.SemiBold))
    }
}

// Live telemetry values use the shared MeterColors ramp (the same cool→warm→hot the OSD uses).
