package com.kei.pulse.ui.v2

import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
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
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

// Crimson, "Embers of a dying star". One idea: what glows, glows the colour of its heat.

private val HeatStops = listOf(0f to Color(0xFF9A1A10), .30f to Color(0xFFD02B16), .58f to Color(0xFFF54B28), .82f to Color(0xFFFF8A3D), 1f to Color(0xFFFFD39A))

/** Dull red, red, orange, pale gold: the colour something is when it is this hot. */
internal fun heat(f: Float): Color {
    val t = f.coerceIn(0f, 1f)
    for (i in 1 until HeatStops.size) {
        val (b, cb) = HeatStops[i]
        val (a, ca) = HeatStops[i - 1]
        if (t <= b) return lerp(ca, cb, (t - a) / (b - a))
    }
    return HeatStops.last().second
}

internal val Ember = Color(0xFFF2452A)
internal val EmberAmber = Color(0xFFFFA75E)

/** Banked heat: a switch that is on. */
internal val EmberDeep = Color(0xFF8E1508)

/** What is not lit: ticks, rings and rules, at a low alpha. */
internal val Unlit = Color(0xFFFF9A80)

/** The solid fill of what is picked (white text on it keeps 4.5 : 1 or better). */
internal val EmberFill = Brush.verticalGradient(listOf(Color(0xFFE03A20), Color(0xFFCB2B16)))

/** A row of fine ticks, lit up to [fraction] in the colour of heat. */
internal fun DrawScope.drawTicks(
    fraction: Float?,
    marker: Float? = null,
    markerColor: Color = Color(0xFFFFF3EC),
    tick: Dp = 2.dp,
    gap: Dp = 2.dp,
    litColor: (Float) -> Color = ::heat,
    unlitColor: Color = Unlit.copy(alpha = .13f),
) {
    val w = tick.toPx()
    val pitch = w + gap.toPx()
    val n = ((size.width + gap.toPx()) / pitch).toInt()
    if (n < 2) return
    val step = (size.width - w) / (n - 1)
    val lit = (fraction ?: 0f).coerceIn(0f, 1f) * n
    val r = CornerRadius(w / 2)
    for (i in 0 until n) {
        val on = i + .5f <= lit
        drawRoundRect(if (on) litColor(i / (n - 1f)) else unlitColor, Offset(i * step, 0f), Size(w, size.height), r)
    }
    marker?.let {
        val x = it.coerceIn(0f, 1f) * size.width
        val over = 3.dp.toPx()
        drawLine(markerColor, Offset(x, -over), Offset(x, size.height + over), 1.6f.dp.toPx(), StrokeCap.Round)
    }
}

/** The same ticks in a ring (the fan). */
internal fun DrawScope.drawTickRing(fraction: Float?) {
    val outer = size.minDimension / 2 - 2.dp.toPx()
    val inner = outer - 6.dp.toPx()
    val lit = (fraction ?: 0f).coerceIn(0f, 1f) * RING_TICKS
    for (i in 0 until RING_TICKS) {
        val a = (2.0 * PI * i / RING_TICKS - PI / 2).toFloat()
        val d = Offset(cos(a), sin(a))
        drawLine(if (i + .5f <= lit) heat(i / (RING_TICKS - 1f)) else Unlit.copy(alpha = .14f), center + d * inner, center + d * outer, 2.dp.toPx(), StrokeCap.Round)
    }
}

private const val RING_TICKS = 48

/** The star as a mark: a small disc, hottest at its heart (the picked mode, a switch that is on, a knob). */
internal fun DrawScope.drawStarMark(c: Offset, r: Float, on: Boolean) {
    if (!on) {
        drawCircle(Unlit.copy(alpha = .40f), r, c, style = Stroke(1.4f.dp.toPx()))
        return
    }
    drawCircle(Brush.radialGradient(0f to Ember.copy(alpha = .45f), .45f to Ember.copy(alpha = .16f), 1f to Color.Transparent, center = c, radius = r * 2.3f), r * 2.3f, c)
    drawCircle(Brush.radialGradient(0f to Color(0xFFFFE9CF), .34f to Color(0xFFFFB36B), .72f to Color(0xFFF65A2E), 1f to Color(0xFFC92A14), center = c, radius = r), r, c)
}

/**
 * Light in the air over a horizon: it stands on the panel's bottom edge, brightest at [at] of its width, and falls off
 * upwards as air does.
 */
internal fun DrawScope.drawLimb(at: Float, height: Float, strength: Float) {
    val c = Offset(size.width * at, size.height)
    val r = size.width * .75f
    clipRect {
        scale(1f, height / r, c) {
            drawCircle(
                Brush.radialGradient(0f to Color(0xFFFF6A35).copy(alpha = .42f * strength), .18f to Color(0xFFE0301A).copy(alpha = .26f * strength), .45f to Color(0xFFB01810).copy(alpha = .10f * strength), 1f to Color.Transparent, center = c, radius = r),
                r, c,
            )
        }
    }
}

/** A panel's rim: a faint line all round, and along the bottom the line of light itself. */
internal fun Modifier.emberRim(corner: Dp, at: Float = .72f, strength: Float = 1f): Modifier = drawWithCache {
    val u = 1.dp.toPx()
    val cr = corner.toPx()
    val faint = Brush.verticalGradient(listOf(Color.White.copy(alpha = .10f), Unlit.copy(alpha = .13f)))
    val hot = Brush.horizontalGradient(
        0f to Color.Transparent, (at - .55f).coerceAtLeast(.02f) to Color(0xFFB3200F).copy(alpha = .35f * strength), (at - .16f) to Color(0xFFFF5A2E).copy(alpha = .9f * strength),
        at to Color(0xFFFFD9AE).copy(alpha = strength), (at + .12f).coerceAtMost(.97f) to Color(0xFFFF5A2E).copy(alpha = .8f * strength), 1f to Color.Transparent,
    )
    onDrawWithContent {
        drawContent()
        drawRoundRect(faint, Offset(u / 2, u / 2), Size(size.width - u, size.height - u), CornerRadius(cr), style = Stroke(u))
        clipRect(0f, size.height - cr * .55f, size.width, size.height) {
            drawRoundRect(hot, Offset(u / 2, u / 2), Size(size.width - u, size.height - u), CornerRadius(cr), style = Stroke(1.5f * u))
        }
    }
}

/** A line over time, in the colour of embers, with a little of its own light under it. */
internal fun DrawScope.drawEmberTrace(values: List<Float>, y: (Float) -> Float, fill: Boolean) {
    if (values.size < 2) return
    val step = size.width / (values.size - 1)
    val line = Path().apply { values.forEachIndexed { i, v -> if (i == 0) moveTo(0f, y(v)) else lineTo(i * step, y(v)) } }
    if (fill) {
        val ground = Path().apply { addPath(line); lineTo(size.width, size.height); lineTo(0f, size.height); close() }
        drawPath(ground, Brush.verticalGradient(listOf(Ember.copy(alpha = .22f), Color.Transparent)))
    }
    val b = Brush.horizontalGradient(0f to EmberDeep.copy(alpha = .55f), .45f to Ember, .86f to EmberAmber, 1f to Color(0xFFFFE9CF))
    drawPath(line, b, style = Stroke(1.6f.dp.toPx(), join = StrokeJoin.Round, cap = StrokeCap.Round))
    val end = Offset(size.width, y(values.last()))
    drawCircle(Ember.copy(alpha = .35f), 5.dp.toPx(), end)
    drawCircle(Color(0xFFFFE9CF), 2.2f.dp.toPx(), end)
}
