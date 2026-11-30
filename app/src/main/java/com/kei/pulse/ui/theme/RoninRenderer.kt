package com.kei.pulse.ui.theme

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max

/**
 * The Ronin 2.0 background: a blood moon rising behind an ink crag where a lone ronin stands, ukiyo-e mist
 * wisps drifting across it, a cloud-pruned pine and falling maple leaves — the approved board's exact geometry
 * ([RoninScene]). Cheap by construction: the near layer (hills, crag, pine, ronin) is drawn ONCE per size into
 * a bitmap; each frame draws the sky, the moon, two wisp bands, the far hills, that bitmap, two mist bands and
 * five leaves, all with transform-only motion on the background's 30 fps clock.
 */
internal class RoninRenderer {
    private class P(val s: RoninScene.S, val path: Path) {
        val bounds: Rect = path.getBounds()
    }

    private fun parse(d: String): Path = PathParser().parsePathString(d).toPath()

    private val bandA = RoninScene.bandA.map { P(it, parse(it.d)) }
    private val far = RoninScene.far.map { P(it, parse(it.d)) }
    private val bandB = RoninScene.bandB.map { P(it, parse(it.d)) }
    private val near = RoninScene.near.map { P(it, parse(it.d)) }
    private val leaves = RoninScene.leaves.map { it to parse(it.d) }
    private val moonClip = Path().apply { addOval(Rect(Offset(1000f, 690f), 250f)) }

    private var nearBitmap: ImageBitmap? = null
    private var nearSize = Size.Zero

    fun DrawScope.draw(tau: Float) {
        val w = size.width
        val h = size.height
        // Sky over the whole screen.
        drawRect(
            Brush.verticalGradient(
                0f to Color(0xFF0E0D0F), 0.55f to Color(0xFF151216), 0.82f to Color(0xFF1C1215), 1f to Color(0xFF0B0A0B),
            ),
        )
        // The board is 1280 × 720, anchored bottom-right and scaled to cover (the moon and the ronin sit right).
        val k = max(w / 1280f, h / 720f)
        val ox = w - 1280f * k
        val oy = h - 720f * k
        withTransform({
            translate(ox, oy)
            scale(k, k, Offset.Zero)
        }) {
            // Halo (breathes 0.72 → 1 over 7 s) and the moon with its soft maria.
            val glow = 0.72f + 0.28f * ease(pingPong(tau / 7f))
            drawCircle(
                Brush.radialGradient(
                    0f to Color(0xFFE11D36).copy(alpha = 0.3f * glow),
                    0.5f to Color(0xFFE11D36).copy(alpha = 0.3f * glow),
                    0.72f to Color(0xFFE11D36).copy(alpha = 0.09f * glow),
                    1f to Color.Transparent,
                    center = Offset(1000f, 690f), radius = 475f,
                ),
                radius = 475f, center = Offset(1000f, 690f),
            )
            drawCircle(
                Brush.radialGradient(
                    0f to Color(0xFFFF4B56), 0.48f to Color(0xFFE11D36), 0.86f to Color(0xFFA20F25), 1f to Color(0xFF760A1B),
                    center = Offset(930f, 605f), radius = 280f,
                ),
                radius = 250f, center = Offset(1000f, 690f),
            )
            clipPath(moonClip) {
                for ((cx, cy, r) in MARIA) {
                    drawCircle(
                        Brush.radialGradient(listOf(Color(0xFF6A0817).copy(alpha = 0.3f), Color.Transparent), center = Offset(cx, cy), radius = r),
                        radius = r, center = Offset(cx, cy),
                    )
                }
            }
            drawCircle(Color(0xFFFF8A90).copy(alpha = 0.28f), radius = 249.3f, center = Offset(1000f, 690f), style = Stroke(1.4f))

            // Wisp band A drifts −36 → +44 px (64 s), behind the far hills; band B ±20 px (82 s), in front.
            withTransform({ translate(-36f + 80f * ease(pingPong(tau / 64f)), 0f) }) { bandA.forEach { shape(it) } }
            far.forEach { shape(it) }
            withTransform({ translate(20f - 40f * ease(pingPong(tau / 82f)), 0f) }) { bandB.forEach { shape(it) } }
        }
        // The near layer from its cached bitmap.
        val bmp = nearBitmap?.takeIf { nearSize == size } ?: renderNear(w, h, k, ox, oy).also {
            nearBitmap = it
            nearSize = size
        }
        drawImage(bmp)
        withTransform({
            translate(ox, oy)
            scale(k, k, Offset.Zero)
        }) {
            // Ground mist (blurred white bands on the board) drifting in opposite directions.
            mist(648f, 40f, 0.05f, -260f * pingPong(tau / 70f))
            mist(684f, 34f, 0.04f, -260f + 260f * pingPong(tau / 90f))
            // Falling leaves.
            leaves.forEach { (leaf, path) -> leafAt(leaf, path, tau) }
        }
    }

    private fun DrawScope.renderNear(w: Float, h: Float, k: Float, ox: Float, oy: Float): ImageBitmap {
        val bmp = ImageBitmap(w.toInt().coerceAtLeast(1), h.toInt().coerceAtLeast(1))
        CanvasDrawScope().draw(Density(density, fontScale), LayoutDirection.Ltr, androidx.compose.ui.graphics.Canvas(bmp), Size(w, h)) {
            withTransform({
                translate(ox, oy)
                scale(k, k, Offset.Zero)
            }) {
                near.forEach { shape(it) }
            }
        }
        return bmp
    }

    private fun DrawScope.shape(p: P) {
        val s = p.s
        val draw: DrawScope.() -> Unit = {
            when {
                s.wisp -> drawPath(
                    p.path,
                    Brush.horizontalGradient(
                        0f to Color(0xFF2E2329).copy(alpha = 0f), 0.28f to Color(0xFF2E2329).copy(alpha = 0.95f), 1f to Color(0xFF262026),
                        startX = p.bounds.left, endX = p.bounds.right,
                    ),
                    alpha = s.fillAlpha,
                )
                s.fill != null -> drawPath(p.path, Color(s.fill), alpha = s.fillAlpha)
            }
            if (s.stroke != null) {
                drawPath(p.path, Color(s.stroke), alpha = s.strokeAlpha, style = Stroke(s.strokeWidth, cap = StrokeCap.Round))
            }
        }
        if (s.tx != 0f || s.ty != 0f || s.scale != 1f) {
            withTransform({
                translate(s.tx, s.ty)
                scale(s.scale, s.scale, Offset.Zero)
            }) { draw() }
        } else {
            draw()
        }
    }

    private fun DrawScope.mist(top: Float, height: Float, alpha: Float, dx: Float) {
        val pad = 32f // the board's 16 px blur, as a soft vertical falloff
        drawRect(
            Brush.verticalGradient(
                0f to Color.Transparent, 0.5f to Color(0xFFF5F5F0).copy(alpha = alpha), 1f to Color.Transparent,
                startY = top - pad, endY = top + height + pad,
            ),
            topLeft = Offset(-300f + dx, top - pad),
            size = Size(1900f, height + pad * 2),
        )
    }

    private fun DrawScope.leafAt(leaf: RoninScene.Leaf, path: Path, tau: Float) {
        val p = (((tau + leaf.delay) % leaf.period) + leaf.period) % leaf.period / leaf.period
        val (dx, dy, rot) = leafTrack(p)
        val a = when {
            p < 0.08f -> 0.85f * (p / 0.08f)
            p < 0.92f -> 0.85f - 0.15f * ((p - 0.08f) / 0.84f)
            else -> 0.7f * (1f - (p - 0.92f) / 0.08f)
        }
        withTransform({
            translate(leaf.x + dx, dy)
            rotate(rot, Offset.Zero)
            scale(leaf.scale, leaf.scale, Offset.Zero)
        }) {
            drawPath(path, Color(leaf.color), alpha = leaf.alpha * a.coerceIn(0f, 1f))
        }
    }

    private companion object {
        /** The maria: soft dark patches on the moon (the board blurs ellipses; radial falloff here). */
        val MARIA = listOf(Triple(925f, 585f, 95f), Triple(1070f, 665f, 85f), Triple(987f, 775f, 105f))

        /** The board's rkLeaf keyframes: (dx, dy, rotation) at 0, 35, 65 and 100 %. */
        val TRACK = listOf(
            0f to Triple(0f, -30f, 0f),
            0.35f to Triple(70f, 250f, 120f),
            0.65f to Triple(-10f, 500f, 230f),
            1f to Triple(50f, 790f, 340f),
        )

        fun leafTrack(p: Float): Triple<Float, Float, Float> {
            for (i in 0 until TRACK.size - 1) {
                val (p0, a) = TRACK[i]
                val (p1, b) = TRACK[i + 1]
                if (p <= p1) {
                    val f = ((p - p0) / (p1 - p0)).coerceIn(0f, 1f)
                    return Triple(a.first + (b.first - a.first) * f, a.second + (b.second - a.second) * f, a.third + (b.third - a.third) * f)
                }
            }
            return TRACK.last().second
        }

        /** 0 → 1 → 0 over one period of 2 units (CSS `alternate`). */
        fun pingPong(x: Float): Float {
            val m = ((x % 2f) + 2f) % 2f
            return if (m <= 1f) m else 2f - m
        }

        /** CSS ease-in-out, close enough for slow drift. */
        fun ease(t: Float): Float = ((1 - cos(PI * t)) / 2).toFloat()
    }
}
