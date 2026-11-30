package com.kei.pulse.ui.theme

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.withTransform
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

/**
 * The Ad Astra background: a ray-traced black hole baked offline (tools/adastra/bake_gargantua.py) in the
 * NullSpace look — lensed far disk arcing over the shadow, the near disk crossing in front and melting out of
 * focus, a faint polar jet, lifted blue-tinted blacks, bloom, grain — with light live layers on top.
 *
 * Cost per frame: one bitmap draw (the art, scaled to cover the screen), a handful of twinkling stars and
 * seven soft bokeh discs. The art drifts and breathes very slowly (about 2 % over a minute and a half), the way
 * the reference shots' camera never quite stops.
 */
internal class AstraRenderer {
    private val rnd = java.util.Random(618)

    private class Twinkle(val x: Float, val y: Float, val r: Float, val period: Float, val phase: Float)
    private class Bokeh(val x: Float, val y: Float, val r: Float, val color: Color, val alpha: Float, val period: Float, val phase: Float)

    // Twinkles in open space only (fractions of the art: the upper left, clear of the disk and the jet).
    private val twinkles: List<Twinkle> = List(9) {
        Twinkle(
            x = 0.03f + rnd.nextFloat() * 0.45f,
            y = 0.04f + rnd.nextFloat() * 0.40f,
            r = 1.6f + rnd.nextFloat() * 1.6f,
            period = 3.5f + rnd.nextFloat() * 4f,
            phase = rnd.nextFloat() * 10f,
        )
    }

    // Foreground bokeh drifting slowly across the lower part (out-of-focus dust in front of the lens).
    private val bokeh: List<Bokeh> = List(7) {
        val cols = listOf(Color(0xFFFFD9A8), Color(0xFFCFE6FF), Color.White)
        Bokeh(
            x = 0.08f + rnd.nextFloat() * 0.84f, y = 0.62f + rnd.nextFloat() * 0.32f, r = 0.006f + rnd.nextFloat() * 0.011f,
            color = cols[rnd.nextInt(3)], alpha = 0.05f + rnd.nextFloat() * 0.07f, period = 70f + rnd.nextInt(41), phase = rnd.nextFloat() * 60f,
        )
    }

    fun DrawScope.draw(tau: Float, art: ImageBitmap) {
        val w = size.width
        val h = size.height
        // Cover the screen with a little overscan for the drift.
        val cover = max(w / art.width, h / art.height) * 1.05f
        val breathe = 1f + 0.012f * sin(2f * PI.toFloat() * tau / 110f)
        val k = cover * breathe
        val dx = 0.011f * w * sin(2f * PI.toFloat() * tau / 90f)
        val dy = 0.008f * h * sin(2f * PI.toFloat() * tau / 130f + 1.1f)
        val artW = art.width * k
        val artH = art.height * k
        // Anchor the art's lower right (where the hole is) so it stays put on any aspect ratio.
        val ox = w - artW + (artW - w) * 0.35f + dx
        val oy = h - artH + (artH - h) * 0.4f + dy
        withTransform({
            translate(ox, oy)
            scale(k, k, Offset.Zero)
        }) {
            drawImage(art)
        }
        fun at(fx: Float, fy: Float) = Offset(ox + fx * artW, oy + fy * artH)
        // Twinkling stars: a slow breath 0.15 -> 1.
        twinkles.forEach { t ->
            val a = 0.15f + 0.85f * (0.5f - 0.5f * cos(2f * PI.toFloat() * ((tau + t.phase) / t.period)))
            val c = at(t.x, t.y)
            val rr = t.r * k * 2.2f
            drawCircle(
                Brush.radialGradient(
                    0f to Color.White.copy(alpha = 0.9f * a), 0.25f to Color(0xFFDCEBFF).copy(alpha = 0.35f * a), 1f to Color.Transparent,
                    center = c, radius = rr * 3f,
                ),
                radius = rr * 3f, center = c,
            )
        }
        // Bokeh drifting (0,0) -> (-8 %, +3 %) and back.
        bokeh.forEach { b ->
            val p = ease(pingPong((tau + b.phase) / b.period))
            val c = Offset(w * (b.x - 0.08f * p), h * (b.y + 0.03f * p))
            val rr = b.r * w
            drawCircle(
                Brush.radialGradient(listOf(b.color.copy(alpha = b.alpha), b.color.copy(alpha = b.alpha * 0.6f), Color.Transparent), center = c, radius = rr * 1.6f),
                radius = rr * 1.6f, center = c,
            )
        }
    }

    private companion object {
        fun pingPong(x: Float): Float {
            val m = ((x % 2f) + 2f) % 2f
            return if (m <= 1f) m else 2f - m
        }

        fun ease(t: Float): Float = ((1 - cos(PI * t)) / 2).toFloat()
    }
}
