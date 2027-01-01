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
import androidx.compose.foundation.layout.offset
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
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.layout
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
        fontFamily = s.label, fontWeight = s.labelWeight, fontSize = size, color = color,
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
    CardForm.EMBER -> Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.10f), Unlit.copy(alpha = 0.12f)))
    CardForm.VOID -> Brush.linearGradient(0f to Color.White.copy(alpha = 0.34f), 0.35f to Color.White.copy(alpha = 0.13f), 1f to Color.White.copy(alpha = 0.07f))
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
                .background(
                    // Eclipse's hero card lets more of the picture through than its other cards.
                    if (s.eclipse && hero) {
                        Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.46f), Color.Black.copy(alpha = 0.60f)))
                    } else {
                        Brush.verticalGradient(listOf(s.cardTop, s.cardBottom))
                    },
                )
                .drawBehind {
                    // The boards' soft accent bloom in the top-left corner.
                    // Crimson: the light in the air over a horizon, along the hero card's foot.
                    if (s.crimson && hero) drawLimb(at = 0.72f, height = 90.dp.toPx(), strength = 0.34f)
                    if (!s.eclipse && !s.crimson) {
                        drawRect(
                            Brush.radialGradient(
                                listOf(s.accent.copy(alpha = if (hero) 0.11f else 0.06f), Color.Transparent),
                                center = Offset(size.width * 0.18f, 0f),
                                radius = size.width * 0.45f,
                            ),
                        )
                    }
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
            LabelMark.RING -> {
                Canvas(Modifier.size(11.dp)) {
                    val r = size.minDimension / 2 - 1.2f.dp.toPx()
                    drawCircle(Brush.linearGradient(listOf(Color.White, Color.White.copy(alpha = 0.18f)), start = Offset(size.width, 0f), end = Offset(0f, size.height)), radius = r, style = Stroke(1.3f.dp.toPx()))
                    val k = r * 0.707f
                    drawCircle(Color.White, radius = 1.5f.dp.toPx(), center = Offset(size.width / 2 + k, size.height / 2 - k))
                }
                Spacer(Modifier.width(9.dp))
            }
        }
        // Shrinks before it cuts: wide label faces (Michroma, Orbitron) ran out of room in narrow cards.
        FitText(
            text = text.uppercase(),
            // Eclipse's "MODE" stands on the bare picture, over the rings once the page is scrolled: a dark halo keeps it legible.
            style = labelStyle(if (s.labelMark == LabelMark.NONE) 9.5.sp else 11.sp, color)
                .let { if (s.eclipse) it.copy(shadow = Shadow(Color.Black, blurRadius = 10f)) else it },
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = trailing != null).fitLine(s),
            minScale = FIT_MIN_SCALE / systemFontScale(),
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
        val scale = rememberFitScale(labels, segmentPx, FIT_MIN_SCALE / systemFontScale(), extraPx = { parts -> if (parts.size > 1) gapPx else 0 })
        SegmentedRow(options, selected, onSelect, Modifier.fillMaxWidth(), filled, fill = true, enabled, height, scale)
    }
}

private val SEG_INSET = 3.dp
private val SEG_GAP = 2.dp
private val SEG_PAD_FILL = 6.dp
private val SEG_SUB_GAP = 6.dp

/** The text scale up to which a segmented row keeps its own height. */
private const val SEG_GROW_FROM = 1.3f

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
            // Taller past 1.3 text (the Odin 3 offers 1.5): the labels' lines no longer fit 40 dp.
            .height(height * (systemFontScale() / SEG_GROW_FROM).coerceAtLeast(1f))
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
                    if (s.crimson) EmberFill else Brush.verticalGradient(listOf(s.accentBright.copy(alpha = 0.95f), s.accent)),
                    segShape,
                )
                else -> Modifier
                    .background(s.accent.copy(alpha = 0.12f), segShape)
                    .border(1.dp, s.accent.copy(alpha = 0.7f), segShape)
            }
            val textColor = when {
                on && filled -> if (s.crimson) Color.White else s.screenBottom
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
                // Never broken inside a word (a label a pixel too wide for its segment read "12" for "120").
                Text(opt.label, style = segLabelStyle(opt.label, textColor).scaled(scale), maxLines = 1, softWrap = false)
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

/**
 * One line of Eclipse's (and Crimson's) face without the spare room around it: Saira's line is 1.57 em, and a text style can't make
 * a line shorter than its font. Trimmed to 1.30 em it takes the same box as Signal's Chakra Petch, so Eclipse's rows have
 * the other themes' heights and its numbers stand level with the text beside them. Other themes: no change. Single lines only.
 */
internal fun Modifier.fitLine(s: PulseStyle): Modifier = if (!s.eclipse && !s.crimson) {
    this
} else {
    layout { measurable, constraints ->
        val p = measurable.measure(constraints)
        val h = kotlin.math.round(p.height * FIT_LINE).toInt()
        layout(p.width, h) { p.place(0, -(p.height - h) / 2) }
    }
}

private const val FIT_LINE = 0.825f

/**
 * Before Android 15 letter spacing is split around each letter, so a widely spaced title starts half a space in from
 * the text under it. This pulls it back; later versions start it at the edge themselves.
 */
internal fun Modifier.trimTracking(size: TextUnit, em: Float): Modifier =
    if (android.os.Build.VERSION.SDK_INT >= 35) this else offset { androidx.compose.ui.unit.IntOffset(-kotlin.math.round(size.toPx() * em / 2f).toInt(), 0) }

/** [this] with its font size multiplied by [scale] (letter spacing is in em, so it follows). */
fun TextStyle.scaled(scale: Float): TextStyle = if (scale >= 1f) this else copy(fontSize = fontSize * scale)

/**
 * Android's font size setting (never below 1): fixed slots grow with it, or values fall out of them, and labels may shrink by as
 * much again, to the size they can have at the normal font. At the normal font it is 1 and changes nothing.
 */
@Composable
internal fun systemFontScale(): Float = LocalDensity.current.fontScale.coerceAtLeast(1f)

/**
 * The text scale past which fixed-size chrome stops growing (Android's steps go 1.15, 1.3, then 1.5 on Android 15; the
 * Odin 3 and Portal offer 1.5). Up to it nothing changes.
 */
internal const val TEXT_SCALE_CAP = 1.3f

/** [content]'s text follows Android's size up to [TEXT_SCALE_CAP] and no further (the side rail, the in-game overlay). */
@Composable
internal fun CappedTextScale(content: @Composable () -> Unit) {
    val base = LocalDensity.current
    if (base.fontScale <= TEXT_SCALE_CAP) {
        content()
    } else {
        androidx.compose.runtime.CompositionLocalProvider(LocalDensity provides androidx.compose.ui.unit.Density(base.density, TEXT_SCALE_CAP)) { content() }
    }
}

/** A label's own scale that stops its text growing past [TEXT_SCALE_CAP] (1 up to it). */
@Composable
internal fun cappedTextScale(): Float = (TEXT_SCALE_CAP / systemFontScale()).coerceAtMost(1f)

/**
 * Measures at its natural size and, only if that is more than it is given, draws itself smaller until it fits (the overlay's
 * Compact pill with the thermal warning on the Nova, its Full panel with everything on, and both at large fonts).
 */
internal fun Modifier.shrinkToFit(): Modifier = layout { measurable, constraints ->
    val p = measurable.measure(constraints.copy(minWidth = 0, maxWidth = Constraints.Infinity, minHeight = 0, maxHeight = Constraints.Infinity))
    val kw = if (constraints.hasBoundedWidth && p.width > constraints.maxWidth) constraints.maxWidth / p.width.toFloat() else 1f
    val kh = if (constraints.hasBoundedHeight && p.height > constraints.maxHeight) constraints.maxHeight / p.height.toFloat() else 1f
    val k = minOf(kw, kh)
    if (k >= 1f) {
        layout(p.width, p.height) { p.place(0, 0) }
    } else {
        layout(kotlin.math.ceil(p.width * k).toInt().coerceAtMost(constraints.maxWidth), kotlin.math.ceil(p.height * k).toInt()) {
            p.placeWithLayer(0, 0) {
                scaleX = k
                scaleY = k
                transformOrigin = TransformOrigin(0f, 0f)
            }
        }
    }
}

/** The smallest a label may shrink to fit; past this it is too small to read and the layout must give it room. */
const val FIT_MIN_SCALE = 0.72f

/** How often a shrunk label is measured again, a step smaller each time, before it is left as it is. */
private const val FIT_CHECKS = 4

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
    // Scaling a large font down lands less exactly than scaling the normal one.
    val headroom = if (systemFontScale() > 1f) 0.95f else 0.98f
    return remember(labels, widthPx, minScale, headroom) {
        if (widthPx <= 0 || widthPx == Constraints.Infinity) return@remember 1f
        labels.minOfOrNull { group ->
            fun widthAt(scale: Float) = extraPx(group) + group.sumOf { (text, style) ->
                measurer.measure(text, if (scale == 1f) style else style.scaled(scale), maxLines = 1, softWrap = false).size.width
            }
            val natural = widthAt(1f)
            if (natural <= widthPx) {
                1f
            } else {
                // Glyph hinting does not scale exactly linearly with the font size: some headroom, then checked at that size.
                // A mono font can round every letter up (Cyberpunk's caps line, 18 letters: 252 px where 249 fit).
                var scale = widthPx * headroom / natural
                repeat(FIT_CHECKS) { if (scale > minScale && widthAt(scale) > widthPx) scale *= headroom }
                scale
            }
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
        // Never broken inside a word ("AutoTD" / "P" at Android's largest font): the longest word decides the size.
        BoxWithConstraints {
            val scale = rememberFitScale(title.split(' ').map { listOf(it to style) }, constraints.maxWidth, FIT_MIN_SCALE / systemFontScale())
            Text(title, style = style.scaled(scale), maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        return
    }
    val joined = title.replace(" / ", "\u00A0/\u00A0")
    BoxWithConstraints {
        val scale = rememberFitScale(listOf(listOf(joined to style)), constraints.maxWidth, minScale = 0f)
        if (scale >= SLASH_TITLE_MIN_SCALE / systemFontScale()) {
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
            .height(MODE_TILE_HEIGHT * systemFontScale())
            .drawWithContent {
                drawContent()
                if (selected) drawSelectionMarks(s)
            }
            .pulseFocusRing(shape)
            .clip(shape)
            // Eclipse's tiles lie over the bright rings: black first, then the tile's own tint.
            .then(if (s.eclipse) Modifier.background(Color.Black.copy(alpha = 0.55f)) else Modifier)
            .background(
                if (selected) {
                    Brush.radialGradient(
                        if (s.crimson) {
                            listOf(Color(0xE03A0D08), Color(0xE80C0303))
                        } else {
                            listOf(s.accent.copy(alpha = if (s.eclipse) 0.11f else 0.18f), s.cardBottom.copy(alpha = if (s.eclipse) 0.4f else s.cardBottom.alpha))
                        },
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
        // The caption keeps to its two lines: it grows with the font a little less than the rest.
        val captionScale = (1.12f / systemFontScale()).coerceAtMost(1f)
        Text(
            subtitle,
            style = bodyStyle(11.5.sp, s.inkDim).copy(lineHeight = 15.sp * captionScale).scaled(captionScale),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

private val MODE_TILE_HEIGHT = 112.dp

private fun DrawScope.drawSelectionMarks(s: PulseStyle) {
    if (s.crimson) {
        // Crimson: the line of light along the tile's foot.
        val y = size.height - 0.75f.dp.toPx()
        val inset = 9.dp.toPx()
        drawLine(
            Brush.horizontalGradient(0f to Color.Transparent, 0.5f to Color(0xFFFFD0A0), 1f to Color.Transparent),
            Offset(inset, y), Offset(size.width - inset, y), 1.5f.dp.toPx(),
        )
        return
    }
    if (s.eclipse) {
        // Eclipse: a small eclipse, top right.
        drawSmallEclipse(Offset(size.width - 18.dp.toPx(), 18.dp.toPx()), 6.dp.toPx(), s.accentBright, beadScale = 0.45f)
        return
    }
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
        if (s.crimson) {
            Canvas(Modifier.fillMaxWidth().height(14.dp)) {
                drawTicks(watts?.let { it / maxW }, marker = limitW?.let { it / maxW }, markerColor = s.warn, tick = 2.5f.dp, gap = 2.5f.dp)
            }
            return@Column
        }
        if (s.eclipse) {
            Canvas(Modifier.fillMaxWidth().height(14.dp)) {
                if (limitW != null) {
                    val x = limitW / maxW * size.width
                    drawLine(s.warn, Offset(x, 0f), Offset(x, size.height), 1.4f.dp.toPx(), StrokeCap.Round)
                }
                drawEclipseLine(watts?.let { it / maxW }, beadScale = 1f, light = s.accentBright)
            }
            return@Column
        }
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
    if (s.crimson) {
        Canvas(modifier.fillMaxWidth().height(6.dp)) { drawTicks(fraction, marker = marker) }
        return
    }
    if (s.eclipse) {
        Canvas(modifier.fillMaxWidth().height(6.dp)) { drawEclipseLine(fraction, beadScale = 0.72f, light = s.accentBright, marker = marker) }
        return
    }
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
            if (s.crimson) {
                drawTickRing(percent?.let { it / 100f })
                return@Canvas
            }
            if (s.eclipse) {
                val c = Offset(this.size.width / 2, this.size.height / 2)
                val r = arcSize.width / 2
                val topLeft = Offset(inset, inset)
                drawArc(Color.White.copy(alpha = 0.17f), 0f, 360f, false, topLeft, arcSize, style = Stroke(1.4f.dp.toPx()))
                if (percent == null) return@Canvas
                val f = (percent / 100f).coerceIn(0f, 1f)
                for (k in 0 until 7) {
                    drawArc(s.accentBright.copy(alpha = 0.035f), -90f, 360f * f, false, topLeft, arcSize, style = Stroke((3f + 1.6f * k).dp.toPx(), cap = StrokeCap.Round))
                }
                drawArc(
                    Brush.sweepGradient(
                        0f to s.accentBright, 0.75f to s.accentBright, 0.751f to s.accentBright.copy(alpha = 0.25f), 1f to s.accentBright, center = c,
                    ),
                    -90f, 360f * f, false, topLeft, arcSize, style = Stroke(2.2f.dp.toPx(), cap = StrokeCap.Round),
                )
                val a = Math.toRadians(-90.0 + 360.0 * f)
                drawBead(c.x + r * kotlin.math.cos(a).toFloat(), c.y + r * kotlin.math.sin(a).toFloat(), 0.8f, s.accentBright)
                return@Canvas
            }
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
            if (s.crimson) {
                if (values.size >= 2 && ceiling > 0f) drawEmberTrace(values, { size.height * (0.92f - 0.80f * (it / ceiling).coerceIn(0.02f, 1f)) }, fill = true)
                return@Canvas
            }
            if (s.eclipse) {
                if (values.size >= 2 && ceiling > 0f) drawEclipseTrace(values, ceiling, s.accentBright)
                return@Canvas
            }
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
            .background(
                when {
                    s.eclipse -> Color.White.copy(alpha = if (checked) 0.10f else 0f)
                    s.crimson -> if (checked) EmberDeep.copy(alpha = 0.62f) else Color.Black.copy(alpha = 0.40f)
                    checked -> s.accent.copy(alpha = 0.9f)
                    else -> s.well
                },
            )
            .border(1.dp, if (checked) s.accentBright.copy(alpha = 0.6f) else s.hairline, trackShape)
            .padding(4.dp),
        contentAlignment = if (checked) Alignment.CenterEnd else Alignment.CenterStart,
    ) {
        if (s.crimson) {
            // On is the star; off is the bare ring.
            Canvas(Modifier.size(20.dp)) { drawStarMark(center, size.minDimension / 2 - 2.dp.toPx(), checked) }
        } else if (s.eclipse) {
            // On is an eclipse; off is the bare disc.
            Canvas(Modifier.size(20.dp)) {
                val r = size.minDimension / 2 - 1.5f.dp.toPx()
                if (checked) {
                    drawSmallEclipse(center, r, s.accentBright, beadScale = 0.55f)
                } else {
                    drawCircle(Color.White.copy(alpha = 0.35f), radius = r, center = center, style = Stroke(1.3f.dp.toPx()))
                }
            }
        } else {
            Box(
                Modifier
                    .size(20.dp)
                    .background(if (checked) s.screenBottom else s.inkFaint, knobShape),
            )
        }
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
            .border(1.dp, if (s.cardForm == CardForm.GLASS) s.accent.copy(alpha = 0.4f) else if (s.crimson) s.hairline.copy(alpha = .42f) else s.hairline.copy(alpha = 1f).let { lerp(it, s.inkFaint, 0.35f) }, shape)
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
                        CardForm.ROUNDED, CardForm.VOID, CardForm.EMBER -> {  // Signal, Eclipse, Crimson: a soft accent glow with a bright edge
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



/** Eclipse's one ornament, Baily's bead: a point of [light] with a soft halo and a short flare. */
internal fun DrawScope.drawBead(x: Float, y: Float, k: Float, light: Color) {
    val c = Offset(x, y)
    val halo = 15.dp.toPx() * k
    drawCircle(
        Brush.radialGradient(
            0f to light.copy(alpha = 0.55f), 0.10f to light.copy(alpha = 0.33f), 0.22f to light.copy(alpha = 0.155f), 0.38f to light.copy(alpha = 0.062f),
            0.58f to light.copy(alpha = 0.020f), 0.80f to light.copy(alpha = 0.005f), 1f to Color.Transparent,
            center = c, radius = halo,
        ),
        radius = halo, center = c,
    )
    val l = 11.dp.toPx() * k
    drawLine(
        Brush.horizontalGradient(listOf(Color.Transparent, light.copy(alpha = 0.75f), Color.Transparent), startX = x - l, endX = x + l),
        Offset(x - l, y), Offset(x + l, y), 1.dp.toPx(),
    )
    drawLine(
        Brush.verticalGradient(listOf(Color.Transparent, light.copy(alpha = 0.6f), Color.Transparent), startY = y - l * 0.7f, endY = y + l * 0.7f),
        Offset(x, y - l * 0.7f), Offset(x, y + l * 0.7f), 1.dp.toPx(),
    )
    drawCircle(light, radius = 2.4f.dp.toPx() * k, center = c)
}

/**
 * Eclipse's line: a hairline track, the lit part brightening toward its end, the bead on the end ([beadScale] 0: none).
 * [marker] (0..1) is a small tick, left out when the line ends right at it. A null [fraction] draws the bare track.
 */
internal fun DrawScope.drawEclipseLine(fraction: Float?, beadScale: Float, light: Color, marker: Float? = null) {
    val cy = size.height / 2
    drawLine(Color.White.copy(alpha = 0.17f), Offset(0f, cy), Offset(size.width, cy), 1.4f.dp.toPx(), StrokeCap.Round)
    val end = fraction?.let { size.width * it.coerceIn(0f, 1f) }
    if (end != null && end > 1f) {
        drawLine(Brush.horizontalGradient(listOf(light.copy(alpha = 0.10f), light), endX = end), Offset(0f, cy), Offset(end, cy), 2.dp.toPx(), StrokeCap.Round)
    }
    marker?.let {
        val x = it.coerceIn(0f, 1f) * size.width
        if (end == null || kotlin.math.abs(x - end) > 9.dp.toPx()) {
            drawLine(Color.White.copy(alpha = 0.5f), Offset(x, 0f), Offset(x, size.height), 1.2f.dp.toPx(), StrokeCap.Round)
        }
    }
    if (end != null && beadScale > 0f) drawBead(end, cy, beadScale, light)
}

/** A small eclipse: a black disc rimmed with light, its bead at the upper right (the switch, the picked mode). */
internal fun DrawScope.drawSmallEclipse(c: Offset, r: Float, light: Color, beadScale: Float, glow: Float = 1.9f) {
    val g = r * glow
    drawCircle(
        Brush.radialGradient(1f / glow to EclipseGold.copy(alpha = 0.45f), (1f + 1f / glow) / 2 to EclipseBlue.copy(alpha = 0.15f), 1f to Color.Transparent, center = c, radius = g),
        radius = g, center = c,
    )
    drawCircle(Color.Black, radius = r, center = c)
    drawCircle(light, radius = r, center = c, style = Stroke(1.6f.dp.toPx()))
    drawBead(c.x + r * 0.707f, c.y - r * 0.707f, beadScale, light)
}

/** Eclipse's two fixed lights: the sunlit edge and the air beyond it. */
internal val EclipseGold = Color(0xFFFFC98A)
internal val EclipseBlue = Color(0xFF5FA2FF)

/** Eclipse's power trace: one line coming up out of the dark to the bead at "now". */
private fun DrawScope.drawEclipseTrace(values: List<Float>, ceiling: Float, light: Color) {
    val step = size.width / (values.size - 1)
    fun y(v: Float) = size.height * (0.94f - 0.80f * (v / ceiling).coerceIn(0.02f, 1f))
    val path = Path().apply {
        moveTo(0f, y(values[0]))
        for (i in 1 until values.size) {
            // Eased between samples, so it reads as one line and not a chart of points.
            val x0 = (i - 1) * step
            cubicTo(x0 + step / 2, y(values[i - 1]), x0 + step / 2, y(values[i]), i * step, y(values[i]))
        }
    }
    val brush = Brush.horizontalGradient(listOf(Color.Transparent, light.copy(alpha = 0.45f), light))
    drawPath(path, brush, alpha = 0.08f, style = Stroke(6.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
    drawPath(path, brush, style = Stroke(1.5f.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
    drawBead(size.width, y(values.last()), 0.9f, light)
}

/**
 * PULSE's slider: Material's own in every theme but Eclipse, which draws its hairline and bead (same behaviour). It draws the
 * controller's focus ring itself: left to each page, Custom's sliders had none.
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun PSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    valueRange: ClosedFloatingPointRange<Float> = 0f..1f,
    steps: Int = 0,
    onValueChangeFinished: (() -> Unit)? = null,
    colors: androidx.compose.material3.SliderColors = androidx.compose.material3.SliderDefaults.colors(),
) {
    val s = LocalPulseStyle.current
    val ringed = modifier.pulseFocusRing(RoundedCornerShape(50))
    if (s.crimson) {
        androidx.compose.material3.Slider(
            value = value, onValueChange = onValueChange, modifier = ringed, enabled = enabled, valueRange = valueRange, steps = steps,
            onValueChangeFinished = onValueChangeFinished, colors = colors,
            thumb = { Canvas(Modifier.size(20.dp)) { drawStarMark(center, 8.dp.toPx(), true) } },
            track = { state ->
                val span = state.valueRange.endInclusive - state.valueRange.start
                val f = if (span > 0f) ((state.value - state.valueRange.start) / span).coerceIn(0f, 1f) else 0f
                Canvas(Modifier.fillMaxWidth().height(6.dp)) { drawTicks(f) }
            },
        )
        return
    }
    if (!s.eclipse) {
        androidx.compose.material3.Slider(
            value = value, onValueChange = onValueChange, modifier = ringed, enabled = enabled, valueRange = valueRange, steps = steps,
            onValueChangeFinished = onValueChangeFinished, colors = colors,
        )
        return
    }
    val light = (if (colors.activeTrackColor == s.warn) s.warn else s.accentBright).copy(alpha = if (enabled) 1f else 0.4f)
    androidx.compose.material3.Slider(
        value = value, onValueChange = onValueChange, modifier = ringed, enabled = enabled, valueRange = valueRange, steps = steps,
        onValueChangeFinished = onValueChangeFinished, colors = colors,
        // The thumb is the bead on the line's end (drawn past its narrow slot, so the line runs the full width).
        thumb = { Canvas(Modifier.size(width = 4.dp, height = 20.dp)) { drawBead(center.x, center.y, 1.25f, light) } },
        track = { state ->
            val span = state.valueRange.endInclusive - state.valueRange.start
            val f = if (span > 0f) ((state.value - state.valueRange.start) / span).coerceIn(0f, 1f) else 0f
            Canvas(Modifier.fillMaxWidth().height(16.dp)) { drawEclipseLine(f, beadScale = 0f, light = light) }
        },
    )
}
