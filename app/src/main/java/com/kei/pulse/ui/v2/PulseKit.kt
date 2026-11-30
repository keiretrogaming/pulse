package com.kei.pulse.ui.v2

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.kei.pulse.ui.theme.CardForm
import com.kei.pulse.ui.theme.LabelMark
import com.kei.pulse.ui.theme.LocalPulseStyle
import com.kei.pulse.ui.theme.PulseStyle

// The PULSE 2.0 component kit. Every piece reads LocalPulseStyle, so one composable draws all five themes the
// way the 2.0 boards do (rim-lit Signal/Crimson, chamfered Cyberpunk, sumi Ronin, smoked-glass Ad Astra).

// ── Text styles ────────────────────────────────────────────────────────────────────────────────────────────

/** Big numerals ("60", "11.9"). */
@Composable
fun numStyle(size: TextUnit, color: Color = LocalPulseStyle.current.ink): TextStyle {
    val s = LocalPulseStyle.current
    return TextStyle(
        fontFamily = s.display, fontWeight = s.displayWeight, fontSize = size, color = color,
        letterSpacing = if (s.display == com.kei.pulse.ui.theme.Orbitron) 0.02.em else 0.em,
    )
}

/** Small tracked caps label ("AUTOTDP", "CPU · GPU"). */
@Composable
fun labelStyle(size: TextUnit = 11.sp, color: Color = LocalPulseStyle.current.inkDim, tracking: Float? = null): TextStyle {
    val s = LocalPulseStyle.current
    return TextStyle(
        fontFamily = s.label, fontWeight = FontWeight.Bold, fontSize = size, color = color,
        letterSpacing = (tracking ?: s.labelTracking).em,
    )
}

@Composable
fun bodyStyle(size: TextUnit = 13.sp, color: Color = LocalPulseStyle.current.ink, weight: FontWeight = FontWeight.Normal): TextStyle {
    val s = LocalPulseStyle.current
    return TextStyle(fontFamily = s.body, fontWeight = weight, fontSize = size, color = color)
}

@Composable
fun metaStyle(size: TextUnit = 11.5.sp, color: Color = LocalPulseStyle.current.inkDim): TextStyle {
    val s = LocalPulseStyle.current
    return TextStyle(fontFamily = s.meta, fontWeight = FontWeight.Normal, fontSize = size, color = color)
}

// ── Card ───────────────────────────────────────────────────────────────────────────────────────────────────

private fun PulseStyle.borderBrush(strong: Boolean): Brush = when (cardForm) {
    CardForm.ROUNDED, CardForm.CHAMFER -> {
        val a = if (strong) 1f else 0.55f
        val lead = if (cardForm == CardForm.CHAMFER) accent2 else accentBright
        Brush.linearGradient(
            0f to lead.copy(alpha = 0.7f * a),
            0.28f to accent.copy(alpha = 0.18f * a + 0.06f),
            0.55f to hairline.copy(alpha = 0.95f),
            1f to hairline.copy(alpha = 0.6f),
        )
    }
    CardForm.SQUARE -> Brush.linearGradient(listOf(hairline, hairline))
    CardForm.GLASS -> Brush.linearGradient(listOf(hairline, hairline))
}

/**
 * A 2.0 card. [hero] adds the theme's signature trim: the chip pins on the top edge (Signal, Crimson, Ronin)
 * and a stronger rim light. Ad Astra cards always carry their "+" crosshairs.
 */
@Composable
fun PCard(
    modifier: Modifier = Modifier,
    hero: Boolean = false,
    padding: PaddingValues = PaddingValues(horizontal = 18.dp, vertical = 14.dp),
    spacing: Dp = 10.dp,
    /** The card's face fills the height it is given (a tile in a fixed-height grid), instead of wrapping its content. */
    fillHeight: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    val s = LocalPulseStyle.current
    val shape = s.cardShape
    Box(
        modifier = modifier.drawWithContent {
            drawContent()
            if (s.pins && hero) drawPins(s)
            if (s.crosshairs) drawCrosshairs(s)
        },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .then(if (fillHeight) Modifier.fillMaxHeight() else Modifier)
                .clip(shape)
                .background(Brush.verticalGradient(listOf(s.cardTop, s.cardBottom)))
                .drawBehind {
                    // The boards' soft accent bloom in the top-left corner.
                    drawRect(
                        Brush.radialGradient(
                            listOf(s.accent.copy(alpha = if (hero) 0.11f else 0.06f), Color.Transparent),
                            center = Offset(size.width * 0.18f, 0f),
                            radius = size.width * 0.45f,
                        ),
                    )
                    if (s.cardForm == CardForm.SQUARE || s.cardForm == CardForm.GLASS) {
                        // Inset top highlight (the sumi / glass sheen).
                        drawLine(Color.White.copy(alpha = 0.08f), Offset(0f, 1f), Offset(size.width, 1f), 1.dp.toPx())
                    }
                }
                .border(1.dp, s.borderBrush(hero), shape)
                .padding(padding),
            verticalArrangement = Arrangement.spacedBy(spacing),
        ) {
            // Text inside a card defaults to the theme's ink (a bare Text must never fall back to black).
            androidx.compose.runtime.CompositionLocalProvider(androidx.compose.material3.LocalContentColor provides s.ink) {
                content()
            }
        }
    }
}

private fun DrawScope.drawPins(s: PulseStyle) {
    val w = 4.dp.toPx()
    val h = 7.dp.toPx()
    val gap = 6.dp.toPx()
    val inset = 34.dp.toPx()
    val color = if (s.cardForm == CardForm.SQUARE) s.inkDim.copy(alpha = 0.7f) else s.accent.copy(alpha = 0.55f)
    fun group(x0: Float) {
        for (i in 0 until 3) {
            drawRoundRect(color, Offset(x0 + i * (w + gap), -h), Size(w, h), CornerRadius(1.5.dp.toPx()))
        }
    }
    group(inset)
    group(size.width - inset - 3 * w - 2 * gap)
}

private fun DrawScope.drawCrosshairs(s: PulseStyle) {
    val arm = 4.5.dp.toPx()
    val stroke = 1.dp.toPx()
    val c = s.accent.copy(alpha = 0.5f)
    fun plus(x: Float, y: Float) {
        drawLine(c, Offset(x - arm, y), Offset(x + arm, y), stroke)
        drawLine(c, Offset(x, y - arm), Offset(x, y + arm), stroke)
    }
    plus(0f, 0f)
    plus(size.width, size.height)
}

// ── Section label ──────────────────────────────────────────────────────────────────────────────────────────

/** "▌MODE" / "/ MODE" / "MODE": the theme's section label, optionally with something on the right. */
@Composable
fun SectionTitle(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = LocalPulseStyle.current.inkDim,
    trailing: (@Composable RowScope.() -> Unit)? = null,
) {
    val s = LocalPulseStyle.current
    Row(modifier = modifier, verticalAlignment = Alignment.CenterVertically) {
        when (s.labelMark) {
            LabelMark.BAR -> {
                Box(
                    Modifier
                        .size(width = 3.dp, height = 12.dp)
                        .background(s.accent, RoundedCornerShape(2.dp)),
                )
                Spacer(Modifier.width(8.dp))
            }
            LabelMark.SLASH -> {
                Text("/", style = labelStyle(13.sp, s.accent, tracking = 0f).copy(fontWeight = FontWeight.Bold))
                Spacer(Modifier.width(8.dp))
            }
            LabelMark.NONE -> Unit
        }
        // Shrinks before it cuts: wide label faces (Michroma, Orbitron) ran out of room in narrow cards.
        FitText(
            text = text.uppercase(),
            style = labelStyle(if (s.labelMark == LabelMark.NONE) 9.5.sp else 11.sp, color),
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = trailing != null),
        )
        trailing?.invoke(this)
    }
}

// ── Segmented control ──────────────────────────────────────────────────────────────────────────────────────

data class Seg(val label: String, val sub: String? = null)

/**
 * The boards' segmented control ("30 40 60 120", "Efficient 11 W …"). [filled] = a solid accent selection
 * (Target); otherwise an outlined one (Bias). [fill] stretches the segments across the width — and then every
 * label shrinks by the SAME amount when one would not fit its segment (the Odin's Quick Access bar is 308 dp
 * wide; "Efficient" used to be cut to "Efficie"), so the row keeps one type size.
 */
@Composable
fun PSegmented(
    options: List<Seg>,
    selected: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    filled: Boolean = true,
    fill: Boolean = false,
    enabled: Boolean = true,
    height: Dp = 40.dp,
) {
    if (!fill) {
        SegmentedRow(options, selected, onSelect, modifier.wrapContentWidth(), filled, fill = false, enabled, height, scale = 1f)
        return
    }
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val density = LocalDensity.current
        // Each segment's text box: the row less its inset and gaps, split evenly, less the padding on each side.
        val segmentPx = with(density) {
            ((maxWidth - SEG_INSET * 2 - SEG_GAP * (options.size - 1)) / options.size.coerceAtLeast(1) - SEG_PAD_FILL * 2).roundToPx()
        }
        val probe = LocalPulseStyle.current.ink
        val labels = options.map { opt ->
            val main = segLabelStyle(opt.label, probe)
            if (opt.sub == null) listOf(opt.label to main) else listOf(opt.label to main, opt.sub to segSubStyle(probe))
        }
        val gapPx = with(density) { SEG_SUB_GAP.roundToPx() }
        val scale = rememberFitScale(labels, segmentPx, extraPx = { parts -> if (parts.size > 1) gapPx else 0 })
        SegmentedRow(options, selected, onSelect, Modifier.fillMaxWidth(), filled, fill = true, enabled, height, scale)
    }
}

private val SEG_INSET = 3.dp
private val SEG_GAP = 2.dp
private val SEG_PAD_FILL = 6.dp
private val SEG_SUB_GAP = 6.dp

@Composable
private fun segLabelStyle(label: String, color: Color): TextStyle =
    if (label.firstOrNull()?.isDigit() == true) {
        numStyle(17.sp, color).copy(fontWeight = FontWeight.SemiBold)
    } else {
        bodyStyle(15.sp, color, FontWeight.SemiBold)
    }

@Composable
private fun segSubStyle(color: Color): TextStyle = labelStyle(10.sp, color, 0.04f)

@Composable
private fun SegmentedRow(
    options: List<Seg>,
    selected: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier,
    filled: Boolean,
    fill: Boolean,
    enabled: Boolean,
    height: Dp,
    scale: Float,
) {
    val s = LocalPulseStyle.current
    val shape = s.controlShape
    Row(
        modifier = modifier
            .height(height)
            .clip(shape)
            .background(s.well.copy(alpha = if (s.cardForm == CardForm.GLASS) 0.55f else 0.85f))
            .border(1.dp, s.hairline, shape)
            .padding(SEG_INSET)
            .alpha(if (enabled) 1f else 0.45f),
        horizontalArrangement = Arrangement.spacedBy(SEG_GAP),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        options.forEachIndexed { i, opt ->
            val on = i == selected
            val segShape = s.controlShape
            val bg: Modifier = when {
                !on -> Modifier
                filled -> Modifier.background(
                    Brush.verticalGradient(listOf(s.accentBright.copy(alpha = 0.95f), s.accent)),
                    segShape,
                )
                else -> Modifier
                    .background(s.accent.copy(alpha = 0.12f), segShape)
                    .border(1.dp, s.accent.copy(alpha = 0.7f), segShape)
            }
            val textColor = when {
                on && filled -> s.screenBottom
                on -> s.ink
                else -> s.inkDim
            }
            Row(
                modifier = Modifier
                    .then(if (fill) Modifier.weight(1f) else Modifier)
                    .fillMaxHeight()
                    .pulseFocusRing(segShape)
                    .clip(segShape)
                    .then(bg)
                    .selectable(selected = on, enabled = enabled, role = Role.RadioButton) { onSelect(i) }
                    .padding(horizontal = if (fill) SEG_PAD_FILL else 14.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(opt.label, style = segLabelStyle(opt.label, textColor).scaled(scale), maxLines = 1)
                opt.sub?.let {
                    Spacer(Modifier.width(SEG_SUB_GAP))
                    Text(
                        it,
                        style = segSubStyle(if (on) s.accent.takeIf { !filled } ?: textColor else s.inkFaint).scaled(scale),
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

// ── Shrink to fit ──────────────────────────────────────────────────────────────────────────────────────────

/** [this] with its font size multiplied by [scale] (letter spacing is in em, so it follows). */
fun TextStyle.scaled(scale: Float): TextStyle = if (scale >= 1f) this else copy(fontSize = fontSize * scale)

/** The smallest a label may shrink to fit; past this it is too small to read and the layout must give it room. */
const val FIT_MIN_SCALE = 0.72f

/**
 * The one font scale (≤ 1, ≥ [minScale]) at which every group of [labels] fits [widthPx] on one line, so a row
 * of labels shrinks together. A group is one box's texts measured side by side (a label and its sub), plus
 * [extraPx] for the gaps between them.
 */
@Composable
fun rememberFitScale(
    labels: List<List<Pair<String, TextStyle>>>,
    widthPx: Int,
    minScale: Float = FIT_MIN_SCALE,
    extraPx: (List<Pair<String, TextStyle>>) -> Int = { 0 },
): Float {
    val measurer = rememberTextMeasurer(cacheSize = 16)
    return remember(labels, widthPx, minScale) {
        if (widthPx <= 0 || widthPx == Constraints.Infinity) return@remember 1f
        labels.minOfOrNull { group ->
            val natural = group.sumOf { (text, style) -> measurer.measure(text, style, maxLines = 1, softWrap = false).size.width } + extraPx(group)
            // 2 % headroom: glyph hinting does not scale exactly linearly with the font size.
            if (natural <= widthPx) 1f else widthPx * 0.98f / natural
        }?.coerceIn(minScale, 1f) ?: 1f
    }
}

/**
 * One line of text that shrinks (down to [minScale]) instead of being cut off when its box is too narrow.
 * Uses BoxWithConstraints, so it must not sit inside a parent that asks for intrinsic sizes.
 */
@Composable
fun FitText(
    text: String,
    style: TextStyle,
    modifier: Modifier = Modifier,
    minScale: Float = FIT_MIN_SCALE,
    overflow: TextOverflow = TextOverflow.Clip,
) {
    BoxWithConstraints(modifier) {
        val scale = rememberFitScale(listOf(listOf(text to style)), constraints.maxWidth, minScale)
        Text(text, style = style.scaled(scale), maxLines = 1, overflow = overflow)
    }
}

// ── Mode tile ──────────────────────────────────────────────────────────────────────────────────────────────

/** The least a slash name ("AAA / Max") shrinks to stay on one line before it is allowed to wrap. */
private const val SLASH_TITLE_MIN_SCALE = 0.8f

/**
 * A Mode tile's name, up to two lines ("Power Saving" wraps between its words). A slash name is one name, so it
 * is kept together: "AAA / Max" broke as "AAA /" over "Max" (Thor, 2026-11-25). It shrinks a little to stay on
 * one line; only when even that can't fit does it wrap (at the slash, as before).
 */
@Composable
private fun ModeTileTitle(title: String, style: TextStyle) {
    if (!title.contains(" / ")) {
        Text(title, style = style, maxLines = 2, overflow = TextOverflow.Ellipsis)
        return
    }
    val joined = title.replace(" / ", "\u00A0/\u00A0")
    BoxWithConstraints {
        val scale = rememberFitScale(listOf(listOf(joined to style)), constraints.maxWidth, minScale = 0f)
        if (scale >= SLASH_TITLE_MIN_SCALE) {
            Text(joined, style = style.scaled(scale), maxLines = 1, softWrap = false)
        } else {
            Text(title, style = style, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
fun ModeTile(
    title: String,
    subtitle: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    enabled: Boolean = true,
) {
    val s = LocalPulseStyle.current
    val shape = s.controlShape
    val border = if (selected) s.accent.copy(alpha = 0.85f) else s.hairline
    Column(
        // One fixed height for every tile, so a row of modes is even whatever each one's text ("Full clocks" fits
        // one line, "Tunes to your target" takes two): sizing each tile to its own text made a ragged row.
        modifier = modifier
            .testTag("mode-tile")
            .height(MODE_TILE_HEIGHT)
            .drawWithContent {
                drawContent()
                if (selected) drawSelectionMarks(s)
            }
            .pulseFocusRing(shape)
            .clip(shape)
            .background(
                if (selected) {
                    Brush.radialGradient(
                        listOf(s.accent.copy(alpha = 0.18f), s.cardBottom),
                        center = Offset(0f, 0f), radius = 420f,
                    )
                } else {
                    Brush.verticalGradient(listOf(s.cardTop, s.cardBottom))
                },
            )
            .border(1.dp, border, shape)
            .selectable(selected = selected, enabled = enabled, role = Role.RadioButton, onClick = onClick)
            .alpha(if (enabled) 1f else 0.5f)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        if (icon != null) {
            Icon(icon, contentDescription = null, tint = if (selected) s.accent else s.inkDim, modifier = Modifier.size(15.dp))
        }
        // The name has room for two lines ("Power Saving" wraps), the description sits on the tile's bottom edge;
        // fixed line heights keep every theme's fonts to the same grid, so all descriptions share one baseline.
        ModeTileTitle(
            title,
            bodyStyle(14.5.sp, if (selected) s.accentBright else s.ink, FontWeight.SemiBold).copy(lineHeight = 18.sp),
        )
        Spacer(Modifier.weight(1f))
        Text(
            subtitle,
            style = bodyStyle(11.5.sp, s.inkDim).copy(lineHeight = 15.sp),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

private val MODE_TILE_HEIGHT = 112.dp

private fun DrawScope.drawSelectionMarks(s: PulseStyle) {
    if (s.cardForm == CardForm.GLASS) {
        // Ad Astra: a small ring in the top-right corner.
        drawCircle(s.accent, radius = 4.dp.toPx(), center = Offset(size.width - 12.dp.toPx(), 12.dp.toPx()), style = Stroke(1.4.dp.toPx()))
        return
    }
    val l = 9.dp.toPx()
    val w = 2.dp.toPx()
    val c = s.accent
    // Corner brackets: top-left and bottom-right.
    drawLine(c, Offset(0f, w / 2), Offset(l, w / 2), w)
    drawLine(c, Offset(w / 2, 0f), Offset(w / 2, l), w)
    drawLine(c, Offset(size.width - l, size.height - w / 2), Offset(size.width, size.height - w / 2), w)
    drawLine(c, Offset(size.width - w / 2, size.height - l), Offset(size.width - w / 2, size.height), w)
}

// ── Meters ─────────────────────────────────────────────────────────────────────────────────────────────────

/**
 * The segmented power meter: [watts] against [maxW], with the bias's watt [limitW] marked (segments past it
 * turn amber). A null limit draws no marker (devices where AutoTDP has no watt limit).
 */
@Composable
fun PowerMeter(watts: Float?, limitW: Float?, maxW: Float, modifier: Modifier = Modifier, segments: Int = 16) {
    val s = LocalPulseStyle.current
    Column(modifier) {
        // The scale's own height: a fixed 14 dp cut the labels in fonts with a tall line (Ad Astra's).
        Box(Modifier.fillMaxWidth()) {
            Text("0", style = labelStyle(10.sp, s.inkDim, 0.06f), modifier = Modifier.align(Alignment.CenterStart))
            if (limitW != null) {
                val frac = (limitW / maxW).coerceIn(0f, 1f)
                Text(
                    "${fmt0(limitW)} W",
                    style = labelStyle(10.sp, s.warn, 0.06f),
                    modifier = Modifier.align(BiasAlignment(frac * 2f - 1f, 0f)),
                )
            }
            Text("${fmt0(maxW)} W", style = labelStyle(10.sp, s.inkDim, 0.06f), modifier = Modifier.align(Alignment.CenterEnd))
        }
        Spacer(Modifier.height(6.dp))
        Canvas(Modifier.fillMaxWidth().height(14.dp)) {
            val gap = 3.dp.toPx()
            val segW = (size.width - gap * (segments - 1)) / segments
            val lit = watts?.let { (it / maxW * segments).coerceIn(0f, segments.toFloat()) } ?: 0f
            val limitSeg = limitW?.let { it / maxW * segments }
            for (i in 0 until segments) {
                val x = i * (segW + gap)
                val on = i < lit
                val over = limitSeg != null && i + 1 > limitSeg
                val t = i / (segments - 1f)
                val color = when {
                    !on -> s.track
                    over -> s.warn
                    else -> lerp(lerp(s.accentDeep, s.accent2, 0.35f), lerp(s.accent, s.accentBright, 0.6f), t)
                }
                drawRoundRect(color, Offset(x, 0f), Size(segW, size.height), CornerRadius(2.dp.toPx()))
            }
            if (limitSeg != null) {
                val x = (limitSeg / segments) * size.width
                drawLine(s.warn, Offset(x, -3.dp.toPx()), Offset(x, size.height + 3.dp.toPx()), 2.dp.toPx())
            }
        }
    }
}

/** A thin horizontal bar with an optional cap marker ("Capped at 55 %"). */
@Composable
fun StatBar(fraction: Float?, modifier: Modifier = Modifier, marker: Float? = null, secondHue: Boolean = false) {
    val s = LocalPulseStyle.current
    Canvas(modifier.fillMaxWidth().height(6.dp)) {
        val r = CornerRadius(size.height / 2)
        drawRoundRect(s.track, cornerRadius = r)
        val f = (fraction ?: 0f).coerceIn(0f, 1f)
        if (f > 0f) {
            val end = if (secondHue) s.accent2 else s.accentBright
            drawRoundRect(
                Brush.horizontalGradient(listOf(s.accentDeep, s.accent, end), endX = size.width * f),
                size = Size(size.width * f, size.height),
                cornerRadius = r,
            )
        }
        marker?.let {
            val x = it.coerceIn(0f, 1f) * size.width
            drawLine(s.ink, Offset(x, -2.dp.toPx()), Offset(x, size.height + 2.dp.toPx()), 2.dp.toPx())
        }
    }
}

/** The fan ring ("46 %"). */
@Composable
fun RingGauge(percent: Int?, modifier: Modifier = Modifier, size: Dp = 62.dp) {
    val s = LocalPulseStyle.current
    Box(modifier.size(size), contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(size)) {
            val stroke = 5.dp.toPx()
            val inset = stroke / 2 + 3.dp.toPx()
            val arcSize = Size(this.size.width - inset * 2, this.size.height - inset * 2)
            drawArc(s.track, 0f, 360f, false, Offset(inset, inset), arcSize, style = Stroke(stroke))
            val f = ((percent ?: 0) / 100f).coerceIn(0f, 1f)
            drawArc(
                Brush.sweepGradient(listOf(s.accentDeep, s.accent, s.accentBright, s.accentDeep)),
                -90f, 360f * f, false, Offset(inset, inset), arcSize, style = Stroke(stroke, cap = StrokeCap.Round),
            )
            // Outer tick ring.
            val c = Offset(this.size.width / 2, this.size.height / 2)
            val ro = this.size.width / 2
            for (i in 0 until 24) {
                val a = Math.toRadians(i * 15.0)
                val dx = kotlin.math.cos(a).toFloat()
                val dy = kotlin.math.sin(a).toFloat()
                drawLine(s.inkFaint.copy(alpha = 0.35f), Offset(c.x + dx * (ro - 1.5.dp.toPx()), c.y + dy * (ro - 1.5.dp.toPx())), Offset(c.x + dx * ro, c.y + dy * ro), 1.dp.toPx())
            }
        }
        Text(percent?.let { "$it%" } ?: "—", style = numStyle(14.sp).copy(fontWeight = FontWeight.SemiBold))
    }
}

/**
 * A live line trace (newest at the right) with the boards' glow line, soft fill and an end dot. [tag] is the
 * small boxed value at the right end. [ceiling] scales the y axis.
 */
@Composable
fun TraceChart(values: List<Float>, ceiling: Float, modifier: Modifier = Modifier, tag: String? = null) {
    val s = LocalPulseStyle.current
    Box(modifier) {
        Canvas(Modifier.matchParentSize()) {
            // Faint grid.
            for (i in 1..3) {
                val y = size.height * i / 4f
                drawLine(s.track.copy(alpha = 0.7f), Offset(0f, y), Offset(size.width, y), 1f)
            }
            if (values.size < 2 || ceiling <= 0f) return@Canvas
            val n = values.size
            val step = size.width / (n - 1)
            val path = Path()
            values.forEachIndexed { i, v ->
                val x = i * step
                val y = size.height * (1f - (v / ceiling).coerceIn(0.02f, 0.98f))
                if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            val fill = Path().apply {
                addPath(path)
                lineTo(size.width, size.height)
                lineTo(0f, size.height)
                close()
            }
            drawPath(fill, Brush.verticalGradient(listOf(s.accent.copy(alpha = 0.20f), Color.Transparent)))
            val lineBrush = if (s.accent2 != s.accent && s.cardForm == CardForm.CHAMFER) {
                Brush.horizontalGradient(listOf(s.accent2, s.accent))
            } else {
                Brush.horizontalGradient(listOf(s.accent.copy(alpha = 0.75f), s.accent))
            }
            drawPath(path, lineBrush, alpha = 0.22f * s.glow, style = Stroke(7.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
            drawPath(path, lineBrush, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
            val last = Offset(size.width, size.height * (1f - (values.last() / ceiling).coerceIn(0.02f, 0.98f)))
            drawCircle(s.accentBright, radius = 3.5.dp.toPx(), center = last)
        }
        if (tag != null) {
            Text(
                tag,
                style = labelStyle(10.sp, s.accentBright, 0.04f),
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(end = 4.dp)
                    .background(s.cardBottom.copy(alpha = 0.9f), RoundedCornerShape(4.dp))
                    .border(1.dp, s.accent.copy(alpha = 0.6f), RoundedCornerShape(4.dp))
                    .padding(horizontal = 6.dp, vertical = 2.dp),
            )
        }
    }
}

// ── Toggle, pills, buttons ─────────────────────────────────────────────────────────────────────────────────

@Composable
fun PulseSwitch(checked: Boolean, onCheckedChange: ((Boolean) -> Unit)?, modifier: Modifier = Modifier, enabled: Boolean = true) {
    val s = LocalPulseStyle.current
    val trackShape = if (s.cardForm == CardForm.SQUARE) RoundedCornerShape(3.dp) else RoundedCornerShape(50)
    val knobShape = if (s.cardForm == CardForm.SQUARE) RoundedCornerShape(2.dp) else CircleShape
    Box(
        modifier = modifier
            .size(width = 48.dp, height = 28.dp)
            .alpha(if (enabled) 1f else 0.45f)
            .pulseFocusRing(trackShape)
            .then(
                if (onCheckedChange != null) {
                    Modifier.toggleable(value = checked, enabled = enabled, role = Role.Switch, onValueChange = onCheckedChange)
                } else {
                    Modifier
                },
            )
            .clip(trackShape)
            .background(if (checked) s.accent.copy(alpha = 0.9f) else s.well)
            .border(1.dp, if (checked) s.accentBright.copy(alpha = 0.6f) else s.hairline, trackShape)
            .padding(4.dp),
        contentAlignment = if (checked) Alignment.CenterEnd else Alignment.CenterStart,
    ) {
        Box(
            Modifier
                .size(20.dp)
                .background(if (checked) s.screenBottom else s.inkFaint, knobShape),
        )
    }
}

/** "● Holding 60 fps"-style status pill. */
@Composable
fun StatusPill(text: String, color: Color, modifier: Modifier = Modifier) {
    val s = LocalPulseStyle.current
    Row(
        modifier = modifier
            .clip(s.chipShape)
            .background(color.copy(alpha = 0.12f))
            .border(1.dp, color.copy(alpha = 0.35f), s.chipShape)
            .padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        Box(Modifier.size(7.dp).background(color, CircleShape))
        Text(text, style = bodyStyle(12.5.sp, color, FontWeight.SemiBold), maxLines = 1)
    }
}

/** A quiet outlined button ("Edit"). */
@Composable
fun GhostButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    val s = LocalPulseStyle.current
    val shape = s.controlShape
    Box(
        modifier = modifier
            .heightIn(min = 40.dp)
            .pulseFocusRing(shape)
            .clip(shape)
            .background(s.well.copy(alpha = 0.6f))
            .border(1.dp, if (s.cardForm == CardForm.GLASS) s.accent.copy(alpha = 0.4f) else s.hairline.copy(alpha = 1f).let { lerp(it, s.inkFaint, 0.35f) }, shape)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = ripple(),
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            )
            .padding(horizontal = 18.dp, vertical = 10.dp)
            .alpha(if (enabled) 1f else 0.45f),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, style = bodyStyle(13.5.sp, s.ink, FontWeight.SemiBold))
    }
}

/** A dark glass chip for the header (battery, profile). */
@Composable
fun HeaderChip(modifier: Modifier = Modifier, onClick: (() -> Unit)? = null, content: @Composable RowScope.() -> Unit) {
    val s = LocalPulseStyle.current
    Row(
        modifier = modifier
            .height(44.dp)
            .then(if (onClick != null) Modifier.pulseFocusRing(s.controlShape) else Modifier)
            .clip(s.controlShape)
            .background(s.cardBottom.copy(alpha = 0.75f))
            .border(1.dp, s.hairline, s.controlShape)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        content = content,
    )
}

// ── Formatting ─────────────────────────────────────────────────────────────────────────────────────────────

fun fmt0(v: Float): String = if (v % 1f == 0f) v.toInt().toString() else String.format(java.util.Locale.US, "%.1f", v)
fun fmt1(v: Float): String = String.format(java.util.Locale.US, "%.1f", v)

/** The pulse-wave glyph from the boards (`M3 13h4l2-5 4 10 2-5h6`). */
@Composable
fun PulseWaveGlyph(color: Color, modifier: Modifier = Modifier.size(18.dp)) {
    Canvas(modifier) {
        val k = size.width / 24f
        val p = Path().apply {
            moveTo(3 * k, 13 * k); lineTo(7 * k, 13 * k); lineTo(9 * k, 8 * k); lineTo(13 * k, 18 * k)
            lineTo(15 * k, 13 * k); lineTo(21 * k, 13 * k)
        }
        drawPath(p, color, style = Stroke(2.4f * k, cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

/** BiasAlignment shorthand used by the meter's limit label. */
private fun BiasAlignment(h: Float, v: Float) = androidx.compose.ui.BiasAlignment(h.coerceIn(-1f, 1f), v)

// ── Scroll hint ────────────────────────────────────────────────────────────────────────────────────────────

/**
 * True while there is real content below — more than [slack] still to scroll. A focused row scrolled into view
 * (or a list's own bottom padding) can leave a few pixels unscrolled, which must not count as "more".
 */
@Composable
fun androidx.compose.foundation.ScrollState.hasMoreBelow(slack: Dp = 12.dp): Boolean {
    val px = with(androidx.compose.ui.platform.LocalDensity.current) { slack.toPx() }
    return maxValue - value > px
}

/**
 * Fades what scrolls in this area out to nothing toward its bottom edge while there is [more] below. The page itself
 * fades, so the theme's background shows through clean: a dark fade laid over the page was a hard-edged slab on the
 * picture themes (Ad Astra on the Portal, 2026-11-29). Place it on the viewport, before verticalScroll.
 */
@Composable
fun Modifier.fadeBelow(more: Boolean, height: Dp = 52.dp): Modifier {
    val shown by androidx.compose.animation.core.animateFloatAsState(if (more) 1f else 0f, androidx.compose.animation.core.tween(220), label = "fadeBelow")
    if (shown <= 0.01f) return this
    return this
        // A layer of its own, so the fade cuts only this page's pixels and not what is drawn behind it.
        .graphicsLayer { compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.Offscreen }
        .drawWithContent {
            drawContent()
            val h = minOf(height.toPx(), size.height)
            drawRect(
                // Steeper toward the bottom, so what scrolls under the chevron is mostly faded out.
                Brush.verticalGradient(
                    0f to Color.Black,
                    0.45f to Color.Black.copy(alpha = 1f - 0.65f * shown),
                    1f to Color.Black.copy(alpha = 1f - shown),
                    startY = size.height - h,
                    endY = size.height,
                ),
                topLeft = Offset(0f, size.height - h),
                size = Size(size.width, h),
                blendMode = androidx.compose.ui.graphics.BlendMode.DstIn,
            )
        }
}

/**
 * "There's more below": a small chevron that bobs a few times when it appears (then rests, so it costs nothing while
 * you read), and on a panel of one solid colour a soft fade to that [fadeColor] (a page over the theme's background
 * passes none and uses [fadeBelow]). Both fade away once the end is reached, or when nothing scrolls. Purely visual:
 * it never takes a touch.
 *
 * [badge]: the chevron sits on its own small backdrop in the theme's control shape. Over a page, a bare
 * chevron landed on whatever was scrolling past and read as part of it: under "Balanced" in the Bias row it
 * looked like a selection mark (Thor, 2026-11-25). The Quick Access bar keeps the bare chevron (it sits in
 * the clear space above the Close button).
 */
@Composable
fun BoxScope.ScrollMoreHint(
    more: Boolean,
    fadeColor: Color? = null,
    modifier: Modifier = Modifier,
    chevronAlignment: Alignment = Alignment.BottomCenter,
    chevronPadding: PaddingValues = PaddingValues(bottom = 6.dp),
    fadeHeight: Dp = 52.dp,
    badge: Boolean = true,
) {
    val s = LocalPulseStyle.current
    val shown by androidx.compose.animation.core.animateFloatAsState(if (more) 1f else 0f, androidx.compose.animation.core.tween(220), label = "scrollHint")
    if (shown <= 0.01f) return
    val context = androidx.compose.ui.platform.LocalContext.current
    val reduceMotion = remember {
        runCatching {
            android.provider.Settings.Global.getFloat(context.contentResolver, android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
        }.getOrDefault(1f) == 0f
    }
    val bob = remember { androidx.compose.animation.core.Animatable(0f) }
    androidx.compose.runtime.LaunchedEffect(more) {
        if (more && !reduceMotion) {
            repeat(3) {
                bob.animateTo(1f, androidx.compose.animation.core.tween(420))
                bob.animateTo(0f, androidx.compose.animation.core.tween(420))
            }
        }
    }
    Box(
        modifier
            .align(Alignment.BottomCenter)
            .fillMaxWidth()
            .height(fadeHeight)
            .alpha(shown)
            .then(
                when {
                    fadeColor == null -> Modifier
                    // Steeper toward the bottom, so what scrolls under the badge is mostly faded out.
                    badge -> Modifier.background(
                        Brush.verticalGradient(
                            0f to fadeColor.copy(alpha = 0f),
                            0.45f to fadeColor.copy(alpha = fadeColor.alpha * 0.7f),
                            1f to fadeColor,
                        ),
                    )
                    else -> Modifier.background(Brush.verticalGradient(listOf(fadeColor.copy(alpha = 0f), fadeColor)))
                },
            ),
    ) {
        val chevron = Modifier
            .align(chevronAlignment)
            .padding(chevronPadding)
            .graphicsLayer { translationY = bob.value * 4.dp.toPx() }
        if (badge) {
            Box(
                chevron
                    .size(30.dp)
                    .clip(s.controlShape)
                    .background(s.cardBottom.copy(alpha = 0.96f))
                    .border(1.dp, s.accent.copy(alpha = 0.45f), s.controlShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    androidx.compose.material.icons.Icons.Rounded.KeyboardArrowDown,
                    contentDescription = "More below",
                    tint = s.accent,
                    modifier = Modifier.size(22.dp),
                )
            }
        } else {
            Icon(
                androidx.compose.material.icons.Icons.Rounded.KeyboardArrowDown,
                contentDescription = "More below",
                tint = s.accent,
                modifier = chevron.size(24.dp),
            )
        }
    }
}

// ── Controller focus ───────────────────────────────────────────────────────────────────────────────────────

/**
 * The controller focus ring: an accent outline drawn just outside whatever has focus. Place it in the modifier
 * chain BEFORE the control's clip (so the ring isn't clipped) and before its clickable/selectable (whose focus
 * it watches). Touch never shows it: Compose only moves focus there when a D-pad or keyboard is used.
 */
fun Modifier.pulseFocusRing(shape: Shape? = null): Modifier = composed {
    val s = LocalPulseStyle.current
    var focused by remember { mutableStateOf(false) }
    val ringShape = shape ?: s.controlShape
    this
        .onFocusChanged { focused = it.hasFocus }
        .drawWithContent {
            drawContent()
            if (focused) {
                val gap = 3.dp.toPx()
                val w = 2.dp.toPx()
                val box = Size(size.width + 2 * gap, size.height + 2 * gap)
                val outline = ringShape.createOutline(box, layoutDirection, this)
                translate(-gap, -gap) {
                    // Each theme marks focus in its own language (the same marks its overlay and cards use).
                    when (s.cardForm) {
                        CardForm.ROUNDED -> {               // Signal, Crimson: a soft accent glow with a bright edge
                            drawOutline(outline, s.accent.copy(alpha = 0.28f), style = Stroke(w * 3.5f))
                            drawOutline(outline, s.accentBright, style = Stroke(w))
                        }
                        CardForm.CHAMFER -> {               // Cyberpunk: two-tone neon on the cut corners
                            drawOutline(outline, s.accent2.copy(alpha = 0.35f), style = Stroke(w * 3.5f))
                            drawOutline(outline, s.accent, style = Stroke(w))
                        }
                        CardForm.SQUARE -> {                // Ronin: a thin crimson line, bold corner brackets
                            drawOutline(outline, s.accent.copy(alpha = 0.55f), style = Stroke(1.dp.toPx()))
                            val l = minOf(10.dp.toPx(), box.width / 3, box.height / 3)
                            val t = 2.5.dp.toPx()
                            for ((x, y, dx, dy) in listOf(
                                listOf(0f, 0f, 1f, 1f), listOf(box.width, 0f, -1f, 1f),
                                listOf(0f, box.height, 1f, -1f), listOf(box.width, box.height, -1f, -1f),
                            )) {
                                drawLine(s.accent, Offset(x, y), Offset(x + dx * l, y), t)
                                drawLine(s.accent, Offset(x, y), Offset(x, y + dy * l), t)
                            }
                        }
                        CardForm.GLASS -> {                 // Ad Astra: a faint glass edge and HUD crosshairs
                            drawOutline(outline, s.accent.copy(alpha = 0.45f), style = Stroke(1.dp.toPx()))
                            val arm = 5.dp.toPx()
                            val t = 1.5.dp.toPx()
                            for ((x, y) in listOf(0f to 0f, box.width to 0f, 0f to box.height, box.width to box.height)) {
                                drawLine(s.accentBright, Offset(x - arm, y), Offset(x + arm, y), t)
                                drawLine(s.accentBright, Offset(x, y - arm), Offset(x, y + arm), t)
                            }
                        }
                    }
                }
            }
        }
}

/** Material's text button with the controller focus ring (Settings actions, dialog buttons). */
@Composable
fun PTextButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    content: @Composable RowScope.() -> Unit,
) {
    androidx.compose.material3.TextButton(
        onClick = onClick,
        modifier = modifier.pulseFocusRing(RoundedCornerShape(50)),
        enabled = enabled,
        content = content,
    )
}

