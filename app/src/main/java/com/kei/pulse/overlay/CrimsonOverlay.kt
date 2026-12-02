package com.kei.pulse.overlay

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.imageResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kei.pulse.model.OverlayElement
import com.kei.pulse.ui.theme.LocalPulseStyle
import com.kei.pulse.ui.v2.Ember
import com.kei.pulse.ui.v2.EmberAmber
import com.kei.pulse.ui.v2.FitText
import com.kei.pulse.ui.v2.Unlit
import com.kei.pulse.ui.v2.drawEmberTrace
import com.kei.pulse.ui.v2.drawLimb
import com.kei.pulse.ui.v2.drawTicks
import com.kei.pulse.ui.v2.fitLine
import com.kei.pulse.ui.v2.heat
import com.kei.pulse.ui.v2.numStyle
import com.kei.pulse.ui.v2.systemFontScale

// Crimson's overlays: the theme's own picture across the top, the numbers on plain dark ground under it.

internal val CrimsonPanelTop = Color(0xF4040101)
internal val CrimsonPanelBottom = Color(0xF6090202)

/** The picture belongs behind the big frame rate; without it the first row would stand on the star. */
internal fun crimsonPictureShown(els: Set<OverlayElement>): Boolean = OverlayElement.FPS in els

/** The star going down behind the world, across the top of a panel and gone by its end. */
@Composable
internal fun Modifier.crimsonPicture(): Modifier {
    val art = ImageBitmap.imageResource(com.kei.pulse.R.drawable.crimson_head)
    return drawBehind {
        drawPicture(art)
        drawLimb(.72f, 46.dp.toPx(), .55f)
    }
}

private fun DrawScope.drawPicture(art: ImageBitmap) {
    // as wide as the panel; the picture fades out by itself, so the panel under it (a little see-through) carries on unbroken
    val h = art.height * (size.width / art.width)
    drawImage(art, dstOffset = IntOffset.Zero, dstSize = IntSize(size.width.toInt(), h.toInt()), filterQuality = FilterQuality.High)
}

/** The head: the frame rate, large, in the dark of the sky; its history along the foot of the picture. */
@Composable
internal fun CrimsonHead(stats: OverlayStats, els: Set<OverlayElement>, full: Boolean) {
    val s = LocalPulseStyle.current
    val showFps = OverlayElement.FPS in els
    val showTrend = OverlayElement.FPS_TREND in els
    val fs = systemFontScale()
    val showName = full && OverlayElement.SOC_NAME in els
    if (showFps) {
        Row {
            Text(fpsText(stats.fps?.fps), style = numStyle((if (full) 54.sp else 48.sp) / fs, s.ink), maxLines = 1, softWrap = false, modifier = Modifier.alignByBaseline().fitLine(s))
            Spacer(Modifier.width(7.dp))
            Text("FPS", style = osdLabel(11.sp, EmberAmber), maxLines = 1, modifier = Modifier.alignByBaseline())
        }
    }
    if (showTrend) {
        Canvas(Modifier.fillMaxWidth().padding(end = 4.dp).height(if (full) 20.dp else 18.dp).testTag("osd-fps-trace")) {
            val v = stats.fps?.recentFps.orEmpty()
            if (v.size < 2) return@Canvas
            val top = maxOf(v.max(), 1f)
            val low = v.min()
            val span = maxOf(top - low, top * .22f)
            drawEmberTrace(v, { size.height * (.92f - .84f * ((it - (top - span)) / span).coerceIn(0f, 1f)) }, fill = false)
        }
    }
    if (showTrend || showName) {
        Row(Modifier.fillMaxWidth().testTag("osd-fps-stats"), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            if (showTrend) {
                CrimsonFact("avg", fmt1(stats.fps?.avgFps))
                CrimsonFact("low", fpsText(stats.fps?.onePercentLowFps))
                if (full) CrimsonFact("ms", fmt1(stats.fps?.frameTimeMs))
            }
            if (showName) {
                if (showTrend) Spacer(Modifier.weight(1f))
                FitText(stats.socModel ?: "PULSE", style = osdMeta(11.sp, s.inkDim), overflow = TextOverflow.Ellipsis, minScale = OSD_LINE_MIN_SCALE)
            }
        }
    }
}

@Composable
private fun CrimsonFact(label: String, value: String) {
    val s = LocalPulseStyle.current
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = osdMeta(11.sp, s.inkDim), maxLines = 1, softWrap = false)
        Spacer(Modifier.width(4.dp))
        Text(value, style = osdMeta(11.sp, s.ink).copy(fontWeight = FontWeight.SemiBold), maxLines = 1, softWrap = false)
    }
}

@Composable
internal fun CrimsonRule() {
    Canvas(Modifier.fillMaxWidth().height(1.dp)) { drawRect(Unlit.copy(alpha = .13f)) }
}

@Composable
internal fun CrimsonTicks(load: Int?, modifier: Modifier) {
    Canvas(modifier) {
        if (size.width < 14.dp.toPx()) return@Canvas
        drawTicks(load?.let { it / 100f }, tick = 1.5f.dp, gap = 1.5f.dp)
    }
}

/** Every core is a cell, the colour of its load. The prime cores stand apart. */
@Composable
internal fun CrimsonCores(loads: List<Int>) {
    val s = LocalPulseStyle.current
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("CORES", style = osdLabel(10.sp, s.inkDim), modifier = Modifier.width(52.dp * systemFontScale()), maxLines = 1, softWrap = false)
        Canvas(Modifier.weight(1f).height(13.dp)) {
            val n = loads.size
            val gap = 3.dp.toPx()
            val apart = if (n > 2) 7.dp.toPx() else 0f
            val w = (size.width - gap * (n - 1) - apart) / n
            val r = CornerRadius(3.dp.toPx())
            loads.forEachIndexed { i, load ->
                val x = i * (w + gap) + if (n > 2 && i >= n - 2) apart else 0f
                val f = (load / 100f).coerceIn(0f, 1f)
                drawRoundRect(Unlit.copy(alpha = .10f), Offset(x, 0f), Size(w, size.height), r)
                drawRoundRect(heat(f).copy(alpha = .18f + .82f * f), Offset(x, 0f), Size(w, size.height), r)
            }
        }
    }
}

/** The foot: what AutoTDP is doing. */
@Composable
internal fun CrimsonFoot(stats: OverlayStats, els: Set<OverlayElement>, showTimer: Boolean, caps: Boolean) {
    val s = LocalPulseStyle.current
    val auto = stats.autoTdp
    val on = OverlayElement.AUTOTDP in els
    val name = when {
        !on -> null
        auto != null -> "AutoTDP"
        stats.profileLabel.isNotBlank() -> stats.profileLabel
        else -> null
    }
    if (name == null && !showTimer) return
    CrimsonRule()
    Row(verticalAlignment = Alignment.CenterVertically) {
        FitText(name.orEmpty(), style = TextStyle(fontFamily = s.title, fontWeight = FontWeight.Bold, fontSize = 14.sp, color = s.ink), overflow = TextOverflow.Ellipsis)
        if (on && auto != null) {
            Spacer(Modifier.width(8.dp))
            FitText(
                listOfNotNull(auto.biasLabel, if (auto.targetFps <= 0) "max" else "${auto.targetFps} fps").joinToString("  "),
                style = osdMeta(12.sp, EmberAmber), modifier = Modifier.weight(1f), overflow = TextOverflow.Ellipsis,
            )
        } else {
            Spacer(Modifier.weight(1f))
        }
        if (showTimer) Text(formatTimer(stats.sessionElapsedMs), style = osdMeta(11.5.sp, s.inkDim), maxLines = 1, softWrap = false)
    }
    if (caps && on && auto != null) {
        FitText(
            "Caps  CPU " + auto.cpuClusters.joinToString(" ") { "${it.capPercent}%" } + (auto.gpuCapPercent?.let { "   GPU $it%" } ?: "") +
                (if (auto.primeParked) "   parked" else "") + (if (auto.learned) "   tuned" else "   learning ${auto.learningPercent} %"),
            style = osdMeta(11.sp, s.inkDim), modifier = Modifier.fillMaxWidth(), minScale = .5f,
        )
    }
}

/** The screen-edge handle: a sliver of the star. */
internal fun DrawScope.drawCrimsonHandle() {
    val u = density
    val w = size.width
    drawRoundRect(Color(0xF2060101), Offset(w - 12 * u, 0f), Size(20 * u, size.height), CornerRadius(10 * u))
    drawRoundRect(Brush.verticalGradient(listOf(Ember.copy(alpha = .25f), EmberAmber, Ember.copy(alpha = .25f))), Offset(w - 7 * u, 10 * u), Size(3 * u, size.height - 20 * u), CornerRadius(2 * u))
}

/** Quick Access: the same star, half off the screen's edge, behind the title and gone before the list. */
@Composable
internal fun Modifier.crimsonQaPicture(): Modifier {
    val art = ImageBitmap.imageResource(com.kei.pulse.R.drawable.crimson_qa)
    return drawBehind {
        drawPicture(art)
        // the edge facing the game
        drawRect(Brush.verticalGradient(0f to Ember.copy(alpha = .15f), .18f to EmberAmber.copy(alpha = .75f), .55f to Ember.copy(alpha = .30f), 1f to Ember.copy(alpha = .08f)), size = Size(1.2f.dp.toPx(), size.height))
    }
}
