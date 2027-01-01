package com.kei.pulse.ui.theme

import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.IntOffset
import android.os.SystemClock
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.res.imageResource
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PointMode
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.lerp
import com.kei.pulse.model.PulseThemeId
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.sin
import kotlin.random.Random
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay

/** Cheap deterministic hash → 0..1, used to vary every leaf flight so no fall ever repeats. */
private fun hash(n: Float): Float {
    val s = sin(n) * 43758.547f
    return s - floor(s)
}

/**
 * The PULSE atmosphere: a procedurally-seeded constellation telemetry field. A fresh random
 * seed on every launch lays out a unique set of drifting nodes; each gently orbits its anchor
 * (seamless, so there is no obvious loop), faint links connect nearby nodes, and some nodes
 * emit slow expanding PULSE rings. Deliberately low-contrast so content stays readable.
 * Pure Compose drawing, themed from the active palette.
 */
private class HudNode(
    val x: Float,
    val y: Float,
    val ampX: Float,
    val ampY: Float,
    val phaseX: Float,
    val phaseY: Float,
    val freqX: Int,
    val freqY: Int,
    val emitter: Boolean,
    val emitSpeed: Int,
    val emitPhase: Float,
)

/** What makes the background different every launch and every moment. The screenshot tests hold both still. */
internal object BackgroundMotion {
    @Volatile var seed: () -> Long = System::nanoTime
    @Volatile var millis: () -> Long = SystemClock::uptimeMillis
}

@Composable
fun HudBackground(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val baseTop = scheme.background
    val baseMid = scheme.surfaceContainerLow
    val accent = scheme.primary
    val accent2 = scheme.secondary
    val warm = scheme.tertiary
    val themeId = LocalPulseThemeId.current

    val nodes = remember {
        val rng = Random(BackgroundMotion.seed())
        val count = 16 + rng.nextInt(7) // 16..22, varies per launch
        List(count) {
            HudNode(
                x = rng.nextFloat(),
                y = rng.nextFloat(),
                ampX = 0.012f + rng.nextFloat() * 0.030f,
                ampY = 0.012f + rng.nextFloat() * 0.030f,
                phaseX = rng.nextFloat(),
                phaseY = rng.nextFloat(),
                freqX = 1 + rng.nextInt(2),
                freqY = 1 + rng.nextInt(2),
                emitter = rng.nextFloat() < 0.32f,
                emitSpeed = 1 + rng.nextInt(3),
                emitPhase = rng.nextFloat(),
            )
        }
    }


    val roninRenderer = remember { RoninRenderer() }
    val astraRenderer = remember { AstraRenderer() }
    // The baked Ad Astra art (2400 x 1350, decoded once) is only loaded while Ad Astra is the theme.
    val astraArt = if (themeId == PulseThemeId.ADASTRA) {
        ImageBitmap.imageResource(com.kei.pulse.R.drawable.astra_gargantua)
    } else {
        null
    }

    // Eclipse's picture (2400 x 1350, decoded once), also only while it is the theme.
    val eclipseArt = if (themeId == PulseThemeId.ECLIPSE) {
        ImageBitmap.imageResource(com.kei.pulse.R.drawable.eclipse_world)
    } else {
        null
    }

    // Crimson's, the same. A squarer screen (Nova, the Thor's second) gets a taller picture, its star smaller and in
    // the gap of the header.
    val config = LocalConfiguration.current
    val crimsonTall = crimsonTallPicture(config.screenWidthDp, config.screenHeightDp)
    val crimsonArt = if (themeId == PulseThemeId.CRIMSON) {
        ImageBitmap.imageResource(if (crimsonTall) com.kei.pulse.R.drawable.crimson_world_tall else com.kei.pulse.R.drawable.crimson_world)
    } else {
        null
    }

    // 30fps ambient clock — a slow background gains nothing from 120Hz, and stepping the
    // clock (instead of an infinite transition) cuts the draw work ~4x on these panels.
    // Emits absolute seconds: Ronin's motion never loops; the other themes derive their
    // seamless 22s loop from it. Wraps every 2h (one invisible frame) for float precision.
    // Only ticks while the screen is visible (STARTED): with PULSE in Recents the loop must not keep waking.
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    val clock = produceState(0f, lifecycle, themeId) {
        if (themeId == PulseThemeId.ECLIPSE || themeId == PulseThemeId.CRIMSON) return@produceState
        lifecycle.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.STARTED) {
            while (true) {
                value = (BackgroundMotion.millis() % 7_200_000L) / 1000f
                delay(33)
            }
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .drawBehind {
                if (eclipseArt != null) {
                    // Eclipse never moves: it does not read the clock, so nothing redraws it.
                    drawEclipse(eclipseArt)
                    return@drawBehind
                }
                if (crimsonArt != null) {
                    // Crimson is a still picture too.
                    if (crimsonTall) drawCrimsonTall(crimsonArt) else drawCrimsonWide(crimsonArt, CrimsonStarGap.chipRight, 16.dp.toPx())
                    return@drawBehind
                }
                val tau = clock.value
                val t = (tau % 22f) / 22f
                val w = size.width
                val h = size.height
                val twoPi = (2.0 * PI).toFloat()
                val linkDist = minOf(w, h) * 0.22f

                // base wash shared by every theme
                drawRect(brush = Brush.verticalGradient(0f to baseTop, 0.5f to baseMid, 1f to baseTop))

                when (themeId) {
                    PulseThemeId.ADASTRA ->
                        // Ad Astra: the baked, ray-traced black hole with a slow drift and live sparkle (AstraRenderer).
                        astraArt?.let { art -> with(astraRenderer) { draw(tau, art) } }
                    PulseThemeId.CYBERPUNK ->
                        // Cyberpunk: a neon perspective grid + CRT scanline instead of the constellation.
                        drawNeonGrid(w = w, h = h, t = t, cyan = accent, magenta = accent2)
                    PulseThemeId.RONIN ->
                        // Ronin 2.0: the blood moon, the ronin on the crag, mist wisps and falling leaves
                        // (the approved board's own geometry — see RoninRenderer).
                        with(roninRenderer) { draw(tau) }
                    else -> {
                    // a soft, slowly breathing central glow
                    val glowPulse = 0.06f + 0.02f * sin(t * twoPi)
                    drawRect(
                        brush = Brush.radialGradient(
                            colors = listOf(accent.copy(alpha = glowPulse), Color.Transparent),
                            center = Offset(w * 0.5f, h * 0.38f),
                            radius = w * 0.85f,
                        ),
                    )

                    // resolve live node positions
                    val pts = nodes.map { n ->
                        val px = (n.x + n.ampX * sin((n.freqX * t + n.phaseX) * twoPi)) * w
                        val py = (n.y + n.ampY * sin((n.freqY * t + n.phaseY) * twoPi)) * h
                        Offset(px, py)
                    }

                    // faint links between nearby nodes
                    for (i in pts.indices) {
                        for (j in i + 1 until pts.size) {
                            val dx = pts[i].x - pts[j].x
                            val dy = pts[i].y - pts[j].y
                            val d = kotlin.math.sqrt(dx * dx + dy * dy)
                            if (d < linkDist) {
                                val a = (1f - d / linkDist) * 0.085f
                                drawLine(accent.copy(alpha = a), pts[i], pts[j], strokeWidth = 1f)
                            }
                        }
                    }

                    // emitter pulse rings + node dots
                    nodes.forEachIndexed { idx, n ->
                        val p = pts[idx]
                        if (n.emitter) {
                            val prog = (n.emitSpeed * t + n.emitPhase) % 1f
                            val a = (1f - prog) * 0.07f
                            if (a > 0.004f) {
                                drawCircle(
                                    color = accent2.copy(alpha = a),
                                    radius = prog * (linkDist * 1.6f),
                                    center = p,
                                    style = Stroke(width = 1.5f),
                                )
                            }
                            drawCircle(accent.copy(alpha = 0.30f), radius = 2.6f, center = p)
                        } else {
                            drawCircle(accent.copy(alpha = 0.16f), radius = 1.8f, center = p)
                        }
                    }

                    // a faint travelling PULSE wave low in the frame — the signature, kept subtle
                    drawPulseWave(
                        w = w,
                        baseY = h * 0.82f,
                        twoPi = twoPi,
                        cx = t * (w * 1.3f) - w * 0.15f,
                        sigma = w * 0.14f,
                        wavelength = w * 0.06f,
                        amp = h * 0.05f,
                        color = accent,
                    )
                    }
                }

                // edge vignette to focus the centre and lift text legibility
                drawRect(
                    brush = Brush.radialGradient(
                        colors = listOf(Color.Transparent, Color.Black.copy(alpha = 0.40f)),
                        center = Offset(w * 0.5f, h * 0.5f),
                        radius = max(w, h) * 0.70f,
                    ),
                )
            },
    ) {
        content()
    }
}

/** A localized travelling pulse packet centred at [cx], flat baseline elsewhere. */
private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawPulseWave(
    w: Float,
    baseY: Float,
    twoPi: Float,
    cx: Float,
    sigma: Float,
    wavelength: Float,
    amp: Float,
    color: Color,
) {
    val path = Path()
    var x = 0f
    var first = true
    val twoSigmaSq = 2f * sigma * sigma
    while (x <= w) {
        val d = x - cx
        val env = exp(-(d * d) / twoSigmaSq)
        val y = baseY + sin(d / wavelength * twoPi) * amp * env
        if (first) {
            path.moveTo(x, y)
            first = false
        } else {
            path.lineTo(x, y)
        }
        x += 3f
    }
    drawPath(path, color = color.copy(alpha = 0.05f), style = Stroke(width = 8f))
    drawPath(path, color = color.copy(alpha = 0.22f), style = Stroke(width = 1.8f))
    drawCircle(color.copy(alpha = 0.45f), radius = 3.2f, center = Offset(cx, baseY))
}

/**
 * Cyberpunk's signature: a synthwave perspective grid scrolling toward a neon horizon, with a
 * slow CRT scanline sweep. Pure Canvas lines on the one shared rotation — no shaders — so it
 * stays in the same resource class as the constellation field. Kept low-alpha for legibility.
 */
private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawNeonGrid(
    w: Float,
    h: Float,
    t: Float,
    cyan: Color,
    magenta: Color,
) {
    val horizon = h * 0.52f
    val vp = Offset(w * 0.5f, horizon)

    // converging vertical lines from the bottom edge up to the vanishing point
    val cols = 12
    for (i in 0..cols) {
        val fx = i / cols.toFloat()
        val bottomX = (fx - 0.5f) * w * 2.4f + w * 0.5f
        drawLine(cyan.copy(alpha = 0.10f), Offset(bottomX, h), vp, strokeWidth = 1f)
    }

    // horizontal grid lines scrolling toward the viewer; perspective bunches them near the horizon
    val rows = 16
    val scroll = (t * 3f) % 1f
    for (i in 0 until rows) {
        val d = ((i / rows.toFloat()) + scroll) % 1f
        val yy = horizon + (h - horizon) * (d * d)
        val a = 0.04f + 0.14f * d
        val col = if (i % 2 == 0) cyan else magenta
        drawLine(col.copy(alpha = a), Offset(0f, yy), Offset(w, yy), strokeWidth = 1f)
    }

    // a soft neon wash above the horizon + the bright horizon line itself
    drawRect(
        brush = Brush.verticalGradient(
            colors = listOf(Color.Transparent, magenta.copy(alpha = 0.10f)),
            startY = horizon - h * 0.18f,
            endY = horizon,
        ),
        topLeft = Offset(0f, horizon - h * 0.18f),
        size = Size(w, h * 0.18f),
    )
    drawLine(cyan.copy(alpha = 0.55f), Offset(0f, horizon), Offset(w, horizon), strokeWidth = 1.6f)

    // a CRT scanline sweeping down the screen (whole sweeps per cycle = seamless loop)
    val scanY = ((t * 2f) % 1f) * h
    drawRect(
        color = cyan.copy(alpha = 0.05f),
        topLeft = Offset(0f, scanY - 10f),
        size = Size(w, 20f),
    )
    drawLine(cyan.copy(alpha = 0.20f), Offset(0f, scanY), Offset(w, scanY), strokeWidth = 1.5f)
}


/**
 * Eclipse: a baked still (a ringed world eclipsing its star, true black where the cards sit). Covers the screen; on a
 * squarer screen it is the rings at the left that are cut, so the star stays between the two columns.
 */
private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawEclipse(art: ImageBitmap) {
    drawRect(Color.Black)
    val k = max(size.width / art.width, size.height / art.height)
    val w = (art.width * k).roundToInt()
    val h = (art.height * k).roundToInt()
    drawImage(
        art,
        dstOffset = IntOffset(((size.width - w) * ECLIPSE_STAR_X).roundToInt(), ((size.height - h) * ECLIPSE_STAR_Y).roundToInt()),
        dstSize = IntSize(w, h),
        filterQuality = FilterQuality.High,
    )
}

/** Where the star sits in the picture (fractions); the same point of the screen keeps it on any shape of screen. */
private const val ECLIPSE_STAR_X = 0.64f
private const val ECLIPSE_STAR_Y = 0.14f

/**
 * Where the Tune header's profile chip ends (px in the window), once it has been laid out. The chip is as wide as the
 * device's name and the per-game count make it, so Crimson's star is placed from it: just clear of the chip.
 */
internal object CrimsonStarGap {
    var chipRight by mutableStateOf<Float?>(null)
}

/**
 * Where Crimson's wide picture goes on a [w] x [h] screen: it covers the screen, and its star stands [gap] right of the
 * profile chip's end ([chipRight]) with its big loop clear of it, as far as the picture's spare width allows. Before the
 * chip is known, the star stands at [CRIMSON_WIDE_DEFAULT] of the width. Returns left, top, width, height.
 */
internal fun crimsonWidePlacement(w: Float, h: Float, artW: Float, artH: Float, chipRight: Float?, gap: Float): FloatArray {
    val k = maxOf(w / artW, h / artH)
    val iw = artW * k
    val ih = artH * k
    val r = CRIMSON_WIDE_R * iw
    val want = if (chipRight != null) chipRight + gap + CRIMSON_LOOP_REACH * r else CRIMSON_WIDE_DEFAULT * w
    val left = (want - CRIMSON_WIDE_X * iw).coerceIn(w - iw, 0f)
    val top = (h - ih) * ECLIPSE_STAR_Y
    return floatArrayOf(left, top, iw, ih)
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawCrimsonWide(art: ImageBitmap, chipRight: Float?, gap: Float) {
    drawRect(Color.Black)
    val (left, top, iw, ih) = crimsonWidePlacement(size.width, size.height, art.width.toFloat(), art.height.toFloat(), chipRight, gap)
    drawImage(
        art,
        dstOffset = IntOffset(left.roundToInt(), top.roundToInt()),
        dstSize = IntSize(iw.roundToInt(), ih.roundToInt()),
        filterQuality = FilterQuality.High,
    )
}

/** Where the star stands in the wide picture and its radius (fractions of the picture's width). */
internal const val CRIMSON_WIDE_X = 0.7299f
internal const val CRIMSON_WIDE_R = 0.15f

/** How far the big loop reaches left of the star's centre, in radii (with its glow). */
internal const val CRIMSON_LOOP_REACH = 0.70f

/** Where the star stands before the chip has been laid out (the Odin 3's place). */
internal const val CRIMSON_WIDE_DEFAULT = 0.712f

/** Whether Crimson draws its tall picture: the screens squarer than 3 : 2. */
internal fun crimsonTallPicture(widthDp: Int, heightDp: Int): Boolean = widthDp < heightDp * 1.5f

/**
 * Where Crimson's tall picture goes on a [w] x [h] screen: its star at [CRIMSON_TALL_X], [CRIMSON_TALL_Y] of the screen
 * with a radius of [CRIMSON_TALL_R] of its width, so the star sits low, between the header's chip row and the cards, and
 * its loop points into the space beside the PULSE switch. The picture always covers the screen (the star gives way
 * first). Returns left, top, width, height.
 */
internal fun crimsonTallPlacement(w: Float, h: Float, artW: Float, artH: Float): FloatArray {
    val k = maxOf(CRIMSON_TALL_R * w / (CRIMSON_STAR_R * artW), w / artW, h / artH)
    val iw = artW * k
    val ih = artH * k
    val left = (CRIMSON_TALL_X * w - CRIMSON_STAR_X * iw).coerceIn(w - iw, 0f)
    val top = (CRIMSON_TALL_Y * h - CRIMSON_STAR_Y * ih).coerceIn(h - ih, 0f)
    return floatArrayOf(left, top, iw, ih)
}

/** Crimson's tall picture (Nova, the Thor's second screen), placed by its star. */
private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawCrimsonTall(art: ImageBitmap) {
    drawRect(Color.Black)
    val (left, top, iw, ih) = crimsonTallPlacement(size.width, size.height, art.width.toFloat(), art.height.toFloat())
    drawImage(
        art,
        dstOffset = IntOffset(left.roundToInt(), top.roundToInt()),
        dstSize = IntSize(iw.roundToInt(), ih.roundToInt()),
        filterQuality = FilterQuality.High,
    )
}

/** Where the star stands in the tall picture, and its radius (fractions of the picture's width and height; the radius of its width). */
internal const val CRIMSON_STAR_X = 0.6063f
internal const val CRIMSON_STAR_Y = 0.4559f
internal const val CRIMSON_STAR_R = 0.1099f

/** Where the star goes on the screen (fractions of its width and height) and its radius (of the width). */
internal const val CRIMSON_TALL_X = 0.62f
internal const val CRIMSON_TALL_Y = 0.30f
internal const val CRIMSON_TALL_R = 0.115f
