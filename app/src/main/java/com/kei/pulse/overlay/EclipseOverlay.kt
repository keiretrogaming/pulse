package com.kei.pulse.overlay

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.kei.pulse.model.OverlayElement
import com.kei.pulse.ui.theme.LocalPulseStyle
import com.kei.pulse.ui.v2.EclipseBlue
import com.kei.pulse.ui.v2.EclipseGold
import com.kei.pulse.ui.v2.FitText
import com.kei.pulse.ui.v2.drawBead
import com.kei.pulse.ui.v2.drawEclipseLine
import com.kei.pulse.ui.v2.systemFontScale
import com.kei.pulse.ui.v2.fitLine
import com.kei.pulse.ui.v2.trimTracking
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

// Eclipse's overlay pieces. Gradients and strokes only (no picture, no blur, nothing that moves): they are drawn over
// a game. The panels keep the other themes' sizes, so placement and the size estimates hold.

/** How much of the fps ring is lit: fps against the AutoTDP [target]. With no target the ring is whole, never a guess. */
internal fun eclipseRingFraction(fps: Float?, target: Int?): Float {
    val goal = target?.takeIf { it > 0 } ?: return 1f
    return ((fps ?: 0f) / goal).coerceIn(0f, 1f)
}

/** A moon's terminator for a core [load] (0..100): the half-ellipse's width (0..1) and whether it bulges past half. */
internal data class MoonPhase(val ellipse: Float, val gibbous: Boolean)

internal fun moonPhase(load: Int): MoonPhase {
    val f = (load / 100f).coerceIn(0f, 1f)
    return MoonPhase(ellipse = abs(1f - 2f * f), gibbous = f >= 0.5f)
}

/**
 * The lit edge: a star breaks over the top-left corner and the air carries its light away along the edge, white to
 * gold to blue to nothing. [outside]: the glow past the edge and the star on it need about 6 dp of room in the window;
 * a window that is exactly its card passes false and gets the light inside the edge only.
 */
internal fun Modifier.eclipseEdge(corner: Dp, outside: Boolean = true): Modifier = drawWithCache {
    val r = minOf(corner.toPx(), size.minDimension / 2)
    val inset = r * (1f - 0.70710677f)
    val star = if (outside) Offset(inset, inset) else Offset(inset + 5.dp.toPx(), inset + 4.dp.toPx())
    val reach = maxOf(size.width, size.height * if (size.height > size.width * 1.2f) 0.95f else 1.15f)
    val edge = Path().apply { addRoundRect(RoundRect(0f, 0f, size.width, size.height, CornerRadius(r))) }
    val dawn = Color(0xFFFFF0DA)

    fun air(a: Float, span: Float, blue: Float): Brush = Brush.radialGradient(
        0f to Color.White.copy(alpha = a),
        0.06f to dawn.copy(alpha = a),
        0.17f to EclipseGold.copy(alpha = a * 0.85f),
        0.34f to lerp(EclipseGold, EclipseBlue, 0.55f).copy(alpha = a * 0.50f * blue),
        0.55f to EclipseBlue.copy(alpha = a * 0.30f * blue),
        1f to EclipseBlue.copy(alpha = 0f),
        center = star, radius = reach * span,
    )

    val halo = if (outside) (1..10).map { i -> air(0.085f * (1f - i / 11f), 0.72f, 1.5f) to Stroke((1.15f * i).dp.toPx()) } else emptyList()
    val face = Brush.radialGradient(
        0f to EclipseGold.copy(alpha = 0.16f), 0.35f to EclipseGold.copy(alpha = 0.045f), 1f to Color.Transparent,
        center = star, radius = 120.dp.toPx(),
    )
    val rim = air(1f, 1f, 1.35f)
    val rimStroke = Stroke(1.5f.dp.toPx())
    val streakL = star.x - 13.dp.toPx()
    val streakR = star.x + 84.dp.toPx()
    val streak = Brush.horizontalGradient(
        0f to Color.Transparent, 0.134f to Color(0xFF9CC8FF).copy(alpha = 0.55f), 1f to Color.Transparent, startX = streakL, endX = streakR,
    )
    val glowR = 13.5f.dp.toPx()
    val glow = Brush.radialGradient(
        0f to Color.White, 0.12f to Color.White.copy(alpha = 0.95f), 0.22f to Color(0xFFFFEBCB).copy(alpha = 0.60f),
        0.40f to EclipseGold.copy(alpha = 0.26f), 0.66f to EclipseGold.copy(alpha = 0.075f), 0.86f to EclipseGold.copy(alpha = 0.015f),
        1f to Color.Transparent, center = star, radius = glowR,
    )
    val rays = listOf(Triple(0.35f, -0.94f, 13f), Triple(-0.35f, 0.94f, 20f), Triple(0.94f, 0.35f, 28f), Triple(-0.94f, -0.35f, 12f)).map { (dx, dy, l) ->
        val end = Offset(star.x + dx * l.dp.toPx(), star.y + dy * l.dp.toPx())
        end to Brush.linearGradient(listOf(dawn.copy(alpha = 0.55f), Color.Transparent), start = star, end = end)
    }

    fun DrawScope.light() {
        drawPath(edge, face)
        drawPath(edge, rim, style = rimStroke)
        drawLine(streak, Offset(streakL, star.y), Offset(streakR, star.y), 1.dp.toPx())
        drawCircle(glow, radius = glowR, center = star)
        rays.forEach { (end, brush) -> drawLine(brush, star, end, 0.9f.dp.toPx()) }
    }

    onDrawWithContent {
        drawContent()
        if (outside) {
            clipPath(edge, ClipOp.Difference) { halo.forEach { (brush, stroke) -> drawPath(edge, brush, style = stroke) } }
            light()
        } else {
            clipPath(edge) { light() }
        }
    }
}

/** Fades a scrolling list out at its foot. A hand-drawn layer: the panel is see-through, so a dark fade on it would be a slab. */
internal fun Modifier.eclipseListFade(more: Boolean): Modifier = if (!more) {
    this
} else {
    drawWithCache {
        val h = minOf(54.dp.toPx(), size.height)
        val brush = Brush.verticalGradient(
            0f to Color.Black, 0.5f to Color.Black.copy(alpha = 0.40f), 1f to Color.Transparent, startY = size.height - h, endY = size.height,
        )
        val bounds = Rect(0f, 0f, size.width, size.height)
        val paint = Paint()
        onDrawWithContent {
            drawIntoCanvas { it.saveLayer(bounds, paint) }
            drawContent()
            drawRect(brush, topLeft = Offset(0f, size.height - h), size = Size(size.width, h), blendMode = BlendMode.DstIn)
            drawIntoCanvas { it.restore() }
        }
    }
}

/** The controller cursor: first light along a row's left end. */
internal fun DrawScope.drawEclipseFirstLight() {
    drawRect(
        Brush.radialGradient(
            0f to EclipseGold.copy(alpha = 0.30f), 0.5f to EclipseBlue.copy(alpha = 0.10f), 1f to Color.Transparent,
            center = Offset(0f, size.height / 2), radius = 90.dp.toPx(),
        ),
    )
}

internal fun eclipseCursorBorder(): Brush =
    Brush.horizontalGradient(listOf(Color(0xFFFFE9CC), Color(0xFF9CC8FF).copy(alpha = 0.45f), Color.White.copy(alpha = 0.08f)))

/** The screen-edge handle: the limb of a dark world coming up over the edge, its star on it. */
internal fun DrawScope.drawEclipseHandle(light: Color) {
    val r = 27.dp.toPx()
    val c = Offset(size.width + r - 13.dp.toPx(), size.height / 2)
    val g = r + 5.5f.dp.toPx()
    drawCircle(
        Brush.radialGradient(
            0f to Color.Transparent, r / g - 0.002f to Color.Transparent, r / g to EclipseGold.copy(alpha = 0.55f),
            (r + 2.5f.dp.toPx()) / g to EclipseBlue.copy(alpha = 0.30f), 1f to Color.Transparent, center = c, radius = g,
        ),
        radius = g, center = c,
    )
    drawCircle(Color.Black.copy(alpha = 0.96f), radius = r, center = c)
    drawCircle(Color(0xFFFFF0DA), radius = r, center = c, style = Stroke(1.2f.dp.toPx()))
    drawBead(c.x - r * 0.94f, c.y - r * 0.34f, 0.5f, light)
}

/** A load line for the overlay rows: white, amber past 90 %. Left out where a large font leaves it no room. */
@Composable
internal fun EclipseBar(load: Int?, modifier: Modifier) {
    val s = LocalPulseStyle.current
    Canvas(modifier) {
        if (size.width < 16.dp.toPx()) return@Canvas
        val f = ((load ?: 0) / 100f).coerceIn(0f, 1f)
        drawEclipseLine(f, beadScale = 0.45f, light = if (f > 0.9f) s.warn else s.accentBright)
    }
}

/** A black disc rimmed with light; the bright arc is how close the game is to its AutoTDP target. */
@Composable
internal fun EclipseRing(fps: Float?, target: Int?, modifier: Modifier, mini: Boolean = false) {
    val s = LocalPulseStyle.current
    val f = eclipseRingFraction(fps, target)
    Canvas(modifier) {
        val r = size.minDimension / 2 * (if (mini) 0.80f else 0.84f)
        val glow = r * 1.30f
        drawCircle(
            Brush.radialGradient(
                0f to Color.Transparent, 0.70f to Color.Transparent, 0.765f to EclipseGold.copy(alpha = if (mini) 0.26f else 0.34f),
                0.83f to EclipseBlue.copy(alpha = 0.13f), 1f to Color.Transparent, center = center, radius = glow,
            ),
            radius = glow,
        )
        drawCircle(Color.Black, radius = r)
        drawCircle(Color.White.copy(alpha = 0.18f), radius = r, style = Stroke(1.1f.dp.toPx()))
        drawArc(
            Brush.sweepGradient(
                0f to Color(0xFFFFE9CC), 0.25f to EclipseGold, 0.5f to Color(0xFFBFD8FF), 0.75f to Color(0xFFE9F2FF), 1f to Color(0xFFFFE9CC), center = center,
            ),
            RING_START, -360f * f, false, Offset(center.x - r, center.y - r), Size(2 * r, 2 * r),
            style = Stroke((if (mini) 1.5f else 2f).dp.toPx(), cap = StrokeCap.Round),
        )
        val a = Math.toRadians(RING_START.toDouble())
        drawBead(center.x + r * cos(a).toFloat(), center.y + r * sin(a).toFloat(), if (mini) 0.42f else 0.62f, s.accentBright)
    }
}

/** Where the ring's bead sits: up and to the right, as in a diamond ring. */
private const val RING_START = -44f

/** The head of Detailed and Full: fps inside the eclipse, its trace and facts beside it. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun EclipseHead(stats: OverlayStats, els: Set<OverlayElement>, full: Boolean) {
    val s = LocalPulseStyle.current
    val showFps = OverlayElement.FPS in els
    val showTrend = OverlayElement.FPS_TREND in els
    val chip: @Composable () -> Unit = {
        if (full && OverlayElement.SOC_NAME in els) {
            Text((stats.socModel ?: "PULSE").uppercase(), style = osdLabel(8.5.sp, s.inkDim), maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis, modifier = Modifier.fitLine(s))
        }
    }
    if (!showFps && !showTrend) {
        chip()
        return
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (showFps) {
            val d = if (full) 82.dp else 74.dp
            val size = if (full) 31.sp else 28.sp
            Box(Modifier.size(d), contentAlignment = Alignment.Center) {
                EclipseRing(stats.fps?.fps, stats.autoTdp?.targetFps, Modifier.size(d))
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    val text = fpsText(stats.fps?.fps)
                    Text(
                        text,
                        style = TextStyle(
                            fontFamily = s.display,
                            fontWeight = FontWeight.ExtraLight,
                            // Three digits (120) keep inside the ring.
                            fontSize = if (text.length > 2) size * 0.88f else size,
                            lineHeight = size,
                            color = s.ink,
                            lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.Both),
                        ),
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.offset(y = 3.dp),
                    )
                    Text("FPS", style = osdLabel(7.5.sp, s.inkDim), maxLines = 1, modifier = Modifier.offset(y = (-5).dp))
                }
            }
            Spacer(Modifier.width(12.dp))
        }
        if (showTrend) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                chip()
                stats.fps?.recentFps?.let { EclipseTrace(it, Modifier.fillMaxWidth().height(24.dp).testTag("osd-fps-trace")) }
                // One line; a large font gives up some of the gaps first, then wraps.
                FlowRow(Modifier.testTag("osd-fps-stats"), horizontalArrangement = Arrangement.spacedBy(if (systemFontScale() > 1.05f) 4.dp else 6.dp)) {
                    EclipseFact("avg", fmt1(stats.fps?.avgFps), 30.dp)
                    EclipseFact("low", fpsText(stats.fps?.onePercentLowFps), 21.dp)
                    if (full) EclipseFact("ms", fmt1(stats.fps?.frameTimeMs), 28.dp)
                }
            }
        } else {
            chip()
        }
    }
    Divider(s)
}

/** A dim label and its value in a fixed slot, so nothing beside it shifts as the number changes. */
@Composable
private fun EclipseFact(label: String, value: String, slot: Dp) {
    val s = LocalPulseStyle.current
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = osdMeta(10.5.sp, s.inkFaint), maxLines = 1, softWrap = false)
        Spacer(Modifier.width(4.dp))
        Text(value, style = osdMeta(10.5.sp, s.ink), maxLines = 1, softWrap = false, modifier = Modifier.width(slot * systemFontScale()))
    }
}

@Composable
private fun EclipseTrace(values: List<Float>, modifier: Modifier) {
    val light = LocalPulseStyle.current.accentBright
    if (values.size < 2) return
    val min = values.min()
    // A minimum span so small frame-to-frame jitter isn't amplified (as the other themes' trace does).
    val range = (values.max() - min).coerceAtLeast(15f)
    Canvas(modifier) {
        val step = size.width / (values.size - 1)
        val pad = 4.dp.toPx()
        fun y(v: Float) = size.height - ((v - min) / range).coerceIn(0f, 1f) * (size.height - 2 * pad) - pad
        val path = Path()
        values.forEachIndexed { i, v -> if (i == 0) path.moveTo(0f, y(v)) else path.lineTo(i * step, y(v)) }
        val brush = Brush.horizontalGradient(0f to light.copy(alpha = 0f), 0.35f to light.copy(alpha = 0.45f), 1f to light)
        drawPath(path, brush, alpha = 0.10f, style = Stroke(5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        drawPath(path, brush, style = Stroke(1.3f.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        drawCircle(light, radius = 1.8f.dp.toPx(), center = Offset(size.width, y(values.last())))
    }
}

/** Every core is a moon: new at rest, full at 100 %. The two prime cores burn gold. */
@Composable
internal fun EclipseCores(loads: List<Int>) {
    val s = LocalPulseStyle.current
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("CORES", style = osdLabel(10.sp, s.inkDim), modifier = Modifier.width(58.dp * systemFontScale()).fitLine(s), maxLines = 1, softWrap = false)
        Row(Modifier.weight(1f), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            loads.forEachIndexed { i, load ->
                val prime = loads.size > 2 && i >= loads.size - 2
                val lit = if (prime) EclipseGold else lerp(s.accentBright, Color(0xFFEFF4FF), 0.5f)
                Canvas(Modifier.size(if (prime) 21.dp else 18.dp)) { drawMoon(load, lit) }
            }
        }
    }
}

private fun DrawScope.drawMoon(load: Int, lit: Color) {
    val r = size.minDimension / 2 - 1.6f.dp.toPx()
    val phase = moonPhase(load)
    val glow = r * 1.45f
    drawCircle(
        Brush.radialGradient(0.72f to lit.copy(alpha = 0.26f * (load / 100f).coerceIn(0f, 1f)), 1f to Color.Transparent, center = center, radius = glow),
        radius = glow,
    )
    drawCircle(Color(0xFF15171B), radius = r)
    // The lit limb on the left; the terminator is an ellipse that swings across as the load climbs.
    val disc = Path().apply {
        arcTo(Rect(center.x - r, center.y - r, center.x + r, center.y + r), 90f, 180f, true)
        val e = r * phase.ellipse
        arcTo(Rect(center.x - e, center.y - r, center.x + e, center.y + r), -90f, if (phase.gibbous) 180f else -180f, false)
        close()
    }
    drawPath(disc, Brush.horizontalGradient(listOf(lit, lit.copy(alpha = 0.86f)), startX = center.x - r, endX = center.x + r))
    drawCircle(lit.copy(alpha = 0.40f), radius = r, style = Stroke(0.8f.dp.toPx()))
}

/** The title card: a name, then its facts underneath, the way the films label a world. */
@Composable
internal fun EclipseTitleCard(stats: OverlayStats, els: Set<OverlayElement>, showTimer: Boolean, caps: Boolean = false) {
    val s = LocalPulseStyle.current
    val auto = stats.autoTdp
    val on = OverlayElement.AUTOTDP in els
    val name = when {
        !on -> null
        auto != null -> "AUTOTDP"
        stats.profileLabel.isNotBlank() -> stats.profileLabel.uppercase()
        else -> null
    }
    if (name == null && !showTimer) return
    Divider(s)
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            FitText(
                name.orEmpty(),
                style = TextStyle(fontFamily = s.title, fontWeight = FontWeight.Light, fontSize = 15.sp, letterSpacing = 0.36.em, color = s.ink),
                modifier = Modifier.weight(1f).trimTracking(15.sp, 0.36f).fitLine(s),
                overflow = TextOverflow.Ellipsis,
            )
            if (showTimer) {
                Spacer(Modifier.width(8.dp))
                Text(formatTimer(stats.sessionElapsedMs), style = osdMeta(11.sp, s.inkDim), maxLines = 1, softWrap = false)
            }
        }
        if (on && auto != null) {
            FitText(
                listOfNotNull(
                    auto.biasLabel,
                    if (auto.targetFps <= 0) "max" else "${auto.targetFps} fps",
                    if (!caps) null else if (auto.learned) "tuned" else "learning ${auto.learningPercent} %",
                ).joinToString("  ·  "),
                style = osdMeta(10.5.sp, s.inkDim),
                modifier = Modifier.fillMaxWidth(),
            )
            if (caps) {
                FitText(
                    "Caps  CPU " + auto.cpuClusters.joinToString(" ") { "${it.capPercent}%" } + (auto.gpuCapPercent?.let { "   GPU $it%" } ?: "") + if (auto.primeParked) "   parked" else "",
                    style = osdMeta(10.5.sp, s.inkDim),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}
