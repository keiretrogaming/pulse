package com.kei.pulse.ui.v2

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kei.pulse.R
import com.kei.pulse.data.FanController
import com.kei.pulse.model.FanCurve
import com.kei.pulse.model.FanCurveEditing
import com.kei.pulse.model.FanCurvePoint
import com.kei.pulse.model.FanGraphGeometry
import com.kei.pulse.model.FanTempController
import com.kei.pulse.ui.FanCurveEditorBindings
import com.kei.pulse.ui.theme.LocalPulseStyle
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * The Fan page: the Fan card's Edit opens it in place of Tune (the rail stays; Back, B or Done returns). The
 * fan mode on top; for Custom, the curve (or the held temperature) beside its settings.
 *
 * It used to open inside the Fan card, a third of the screen wide, where the editor didn't fit: "COOL" broke as
 * "COO" / "L", the mode buttons were cut off and the curve was a strip (Odin 3, 2026-11-25).
 *
 * [editor] is null where PULSE can't drive the fan itself (no Custom mode there). [liveTempC] / [liveDutyPercent]
 * come from the Tune page's polls (no second set of reads).
 */
@Composable
fun FanPage(
    mode: Int?,
    onSelectMode: (Int) -> Unit,
    editor: FanCurveEditorBindings?,
    liveTempC: Int?,
    liveDutyPercent: Int?,
    onClose: () -> Unit,
) {
    val s = LocalPulseStyle.current
    val scroll = rememberScrollState()
    val backFocus = remember { FocusRequester() }
    // Opened with the controller: start on the back arrow (does nothing in touch mode).
    LaunchedEffect(Unit) { runCatching { backFocus.requestFocus() } }
    Box(Modifier.fillMaxSize().testTag("fan-page")) {
        Column(
            Modifier
                .fillMaxSize()
                .fadeBelow(scroll.hasMoreBelow())
                .padScroll(scroll)
                .verticalScroll(scroll)
                .padding(horizontal = 24.dp, vertical = 18.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            FanPageHeader(mode, editor, liveTempC, liveDutyPercent, onClose, backFocus)
            val modes = FanController.MODES.filter { it.value != FanController.CUSTOM || editor != null }
            PSegmented(
                options = modes.map { Seg(fanModeLabel(it.value)) },
                selected = modes.indexOfFirst { it.value == mode },
                onSelect = { onSelectMode(modes[it].value) },
                fill = true,
            )
            if (mode == FanController.CUSTOM && editor != null) {
                CustomFan(editor, liveTempC, liveDutyPercent)
            } else {
                PCard(Modifier.fillMaxWidth()) {
                    Text(fanModeBlurb(mode), style = bodyStyle(14.sp, s.ink))
                    if (editor != null) {
                        Text(stringResource(R.string.fan_pick_custom_hint), style = metaStyle(12.5.sp))
                    }
                    Text(
                        stringResource(R.string.fan_autotdp_hint),
                        style = metaStyle(12.5.sp),
                    )
                }
            }
        }
        ScrollMoreHint(more = scroll.hasMoreBelow())
    }
}

@Composable
private fun fanModeLabel(mode: Int?): String = when (mode) {
    FanController.SILENT -> stringResource(R.string.fan_mode_silent)
    FanController.SMART -> if (FanController.hardware.hasVendorModes) stringResource(R.string.fan_mode_smart) else stringResource(R.string.fan_mode_ayaneo)
    FanController.SPORT -> stringResource(R.string.fan_mode_sport)
    FanController.CUSTOM -> stringResource(R.string.fan_mode_custom)
    else -> FanController.labelFor(mode)
}

@Composable
private fun fanModeBlurb(mode: Int?): String = when (mode) {
    FanController.SILENT -> stringResource(R.string.fan_desc_silent)
    FanController.SMART -> if (FanController.hardware.hasVendorModes) {
        stringResource(R.string.fan_desc_smart)
    } else {
        stringResource(R.string.fan_desc_ayaneo)
    }
    FanController.SPORT -> stringResource(R.string.fan_desc_sport)
    else -> stringResource(R.string.fan_desc_default)
}

@Composable
private fun FanPageHeader(
    mode: Int?,
    editor: FanCurveEditorBindings?,
    liveTempC: Int?,
    liveDutyPercent: Int?,
    onClose: () -> Unit,
    backFocus: FocusRequester,
) {
    val s = LocalPulseStyle.current
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(
            Icons.AutoMirrored.Rounded.ArrowBack,
            contentDescription = stringResource(R.string.fan_back_to_tune),
            tint = s.ink,
            modifier = Modifier
                .padding(end = 14.dp)
                .size(26.dp)
                .focusRequester(backFocus)
                .pulseFocusRing(RoundedCornerShape(6.dp))
                .clip(RoundedCornerShape(6.dp))
                .clickable(onClick = onClose),
        )
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(stringResource(R.string.fan_title), style = numStyle(24.sp, s.ink).copy(fontFamily = s.title, fontWeight = s.titleWeight), modifier = Modifier.fitLine(s))
            val sub = when {
                mode == FanController.CUSTOM && editor?.smartEnabled == true -> stringResource(R.string.fan_custom_hold_fmt, editor.targetTempC)
                mode == FanController.CUSTOM && editor != null -> stringResource(R.string.fan_custom_curve)
                else -> fanModeLabel(mode)
            }
            FitText(sub, metaStyle(13.sp))
        }
        Column(horizontalAlignment = Alignment.End, modifier = Modifier.padding(horizontal = 16.dp)) {
            Text(liveTempC?.let { "$it °C" } ?: "— °C", style = numStyle(20.sp, s.ink), modifier = Modifier.fitLine(s))
            Text(stringResource(R.string.fan_duty_label_fmt, liveDutyPercent?.let { "$it %" } ?: "—"), style = metaStyle(12.sp))
        }
        GhostButton(stringResource(R.string.fan_done), onClose)
    }
}

/** Custom: the curve (or the held temperature) and its settings, side by side when there's room. */
@Composable
private fun CustomFan(editor: FanCurveEditorBindings, liveTempC: Int?, liveDutyPercent: Int?) {
    // ONE stable points state (the BASE curve) + bias; external changes (e.g. Auto-calibrate) sync in. The curve
    // draws the EFFECTIVE curve = base shifted by the Cooler/Quieter bias.
    val pointsState = remember { mutableStateOf(editor.curve.points.sortedBy { it.tempC }) }
    LaunchedEffect(editor.curve) { pointsState.value = editor.curve.points.sortedBy { it.tempC } }
    val biasState = remember { mutableStateOf(editor.bias) }
    LaunchedEffect(editor.bias) { biasState.value = editor.bias }

    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val wide = maxWidth >= 640.dp
        val main: @Composable ColumnScope.() -> Unit = {
            if (editor.smartEnabled) {
                TargetTemp(editor)
            } else {
                SectionTitle(stringResource(R.string.fan_curve_label))
                FanCurveGraph(pointsState, biasState, editor.onCurveChange, liveTempC, liveDutyPercent, Modifier.fillMaxWidth().height(230.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(stringResource(R.string.fan_axis_pct), style = metaStyle(11.5.sp))
                    Text(stringResource(R.string.fan_axis_temp), style = metaStyle(11.5.sp))
                }
                Text(
                    stringResource(R.string.fan_curve_hint),
                    style = metaStyle(12.sp),
                )
            }
        }
        val side: @Composable ColumnScope.() -> Unit = { FanSettings(editor, biasState) }
        if (wide) {
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                PCard(Modifier.weight(1.55f), content = main)
                PCard(Modifier.weight(1f), content = side)
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                PCard(Modifier.fillMaxWidth(), content = main)
                PCard(Modifier.fillMaxWidth(), content = side)
            }
        }
    }
}

/** Hold-target mode: the temperature the fan holds, with the least speed it can. */
@Composable
private fun ColumnScope.TargetTemp(editor: FanCurveEditorBindings) {
    val s = LocalPulseStyle.current
    var target by remember { mutableFloatStateOf(editor.targetTempC.toFloat()) }
    LaunchedEffect(editor.targetTempC) { target = editor.targetTempC.toFloat() }
    SectionTitle(stringResource(R.string.fan_target_temp))
    Text("${target.roundToInt()} °C", style = numStyle(40.sp, s.accentBright))
    PSlider(
        value = target,
        onValueChange = { target = it },
        onValueChangeFinished = { editor.onTargetTempChange(target.roundToInt()) },
        valueRange = FanTempController.TARGET_MIN_C.toFloat()..FanTempController.TARGET_MAX_C.toFloat(),
        modifier = Modifier.pulseFocusRing(RoundedCornerShape(50)),
    )
    EndLabels(stringResource(R.string.fan_cooler_louder), stringResource(R.string.fan_quieter_warmer))
    Text(
        stringResource(R.string.fan_hold_desc),
        style = metaStyle(12.5.sp),
    )
}

/** The Custom fan's settings: hold a temperature or follow the curve; for the curve, its offset and response. */
@Composable
private fun ColumnScope.FanSettings(editor: FanCurveEditorBindings, biasState: MutableState<Int>) {
    val s = LocalPulseStyle.current
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(stringResource(R.string.fan_hold_temp), style = bodyStyle(15.sp, s.ink, FontWeight.SemiBold))
            Text(
                if (editor.smartEnabled) stringResource(R.string.fan_hold_on_desc)
                else stringResource(R.string.fan_hold_off_desc),
                style = metaStyle(12.5.sp),
            )
        }
        Spacer(Modifier.width(12.dp))
        PulseSwitch(checked = editor.smartEnabled, onCheckedChange = editor.onSmartToggle)
    }
    // GitHub #27 asked which sensor this follows. Say it, and say what overrides it.
    Text(
        stringResource(R.string.fan_sensor_note),
        style = metaStyle(12.sp),
    )
    // The system fan tile is the device maker's and can't be relabelled: it has no name for the manual mode PULSE
    // drives the fan in, and reads Smart while PULSE rests the fan on the device's own curve (Odin 3, 2026-11-26).
    Text(
        if (FanController.hardware.hasVendorModes) {
            stringResource(R.string.fan_sys_tile_vendor)
        } else {
            // AYANEO: there is no fan tile; AYANEO's own fan setting runs the fan whenever PULSE rests it.
            stringResource(R.string.fan_sys_tile_ayaneo)
        },
        style = metaStyle(12.sp),
    )
    if (!editor.smartEnabled) {
        // Cooler / Quieter: shifts the whole curve up (cooler, louder) or down (quieter, warmer).
        val bias = biasState.value
        val biasLabel = when {
            bias == 0 -> stringResource(R.string.fan_offset_none)
            bias > 0 -> stringResource(R.string.fan_offset_cooler_fmt, bias)
            else -> stringResource(R.string.fan_offset_quieter_fmt, bias)
        }
        ValueRow(stringResource(R.string.fan_curve_offset), biasLabel)
        PSlider(
            value = bias.toFloat(),
            onValueChange = { biasState.value = it.roundToInt() },
            onValueChangeFinished = { editor.onBiasChange(biasState.value) },
            valueRange = -FanCurve.MAX_BIAS.toFloat()..FanCurve.MAX_BIAS.toFloat(),
            modifier = Modifier.pulseFocusRing(RoundedCornerShape(50)),
        )
        EndLabels(stringResource(R.string.fan_quieter), stringResource(R.string.fan_cooler))

        // Response = how fast the fan ramps toward the curve. Lower = smoother and quieter, higher = snappier.
        var step by remember { mutableFloatStateOf(editor.responseStep.toFloat()) }
        LaunchedEffect(editor.responseStep) { step = editor.responseStep.toFloat() }
        ValueRow(stringResource(R.string.fan_response), "${step.roundToInt()} %/s")
        PSlider(
            value = step,
            onValueChange = { step = it },
            onValueChangeFinished = { editor.onResponseStepChange(step.roundToInt()) },
            valueRange = FanCurve.MIN_SLEW.toFloat()..FanCurve.MAX_SLEW.toFloat(),
            modifier = Modifier.pulseFocusRing(RoundedCornerShape(50)),
        )
        EndLabels(stringResource(R.string.fan_smoother), stringResource(R.string.fan_snappier))

        Spacer(Modifier.height(2.dp))
        GhostButton(
            if (editor.calibrating) stringResource(R.string.fan_calibrating) else stringResource(R.string.fan_auto_calibrate),
            editor.onAutocalibrate,
            modifier = Modifier.fillMaxWidth(),
            enabled = !editor.calibrating,
        )
        Text(
            stringResource(R.string.fan_calibrate_desc),
            style = metaStyle(12.sp),
        )
    }
}

@Composable
private fun ValueRow(label: String, value: String) {
    val s = LocalPulseStyle.current
    Row(Modifier.fillMaxWidth().padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = bodyStyle(14.sp, s.ink, FontWeight.SemiBold), modifier = Modifier.weight(1f))
        Text(value, style = numStyle(14.sp, s.accentBright), textAlign = TextAlign.End)
    }
}

@Composable
private fun EndLabels(start: String, end: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(start, style = metaStyle(11.5.sp))
        Text(end, style = metaStyle(11.5.sp))
    }
}

/**
 * The temperature → fan % curve. Drag a knee to shape it; tap an empty spot to add one; drag a knee off the bottom
 * to remove it. A live marker rides the curve at the current temperature, labelled with the real fan %. All the
 * coordinate and edit math is unit-tested ([FanGraphGeometry], [FanCurveEditing]).
 *
 * Gesture notes (CLAUDE.md gotchas): the points live in ONE stable state (re-creating it per external change would
 * strand the gesture's captured reference); [onCurveChange] is read through [rememberUpdatedState]; the drag
 * consumes from touch-down only when a knee is grabbed, so it wins over the page's scroll without freezing taps.
 */
@Composable
private fun FanCurveGraph(
    pointsState: MutableState<List<FanCurvePoint>>,
    biasState: MutableState<Int>,
    onCurveChangeArg: (FanCurve) -> Unit,
    liveTemp: Int?,
    liveDutyPercent: Int?,
    modifier: Modifier,
) {
    val s = LocalPulseStyle.current
    val curveColor = s.accent
    val markerColor = s.accent2
    // Eclipse's card lets the rings through: its plot gets a dark bed, a lit grid and solid knees (Crimson: the knees).
    val kneeFill = if (s.eclipse || s.crimson) Color.Black else s.cardBottom
    val grid = if (s.eclipse) Color.White.copy(alpha = 0.10f) else s.track
    val onCurveChange by rememberUpdatedState(onCurveChangeArg)
    val textMeasurer = rememberTextMeasurer()
    val tickStyle = metaStyle(9.5.sp)
    val markerLabelStyle = metaStyle(10.5.sp, markerColor)
    fun effective() = FanCurve(pointsState.value).shiftedBy(biasState.value)

    val d = LocalDensity.current
    val padL = with(d) { 26.dp.toPx() } // room for the % tick labels
    val padR = with(d) { 8.dp.toPx() }
    val padT = with(d) { 12.dp.toPx() }
    val padB = with(d) { 18.dp.toPx() } // room for the °C tick labels
    Canvas(
        modifier = modifier
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val left = padL; val top = padT
                    val w = size.width - padL - padR; val h = size.height - padT - padB
                    val bias = biasState.value
                    // Hit-test against the EFFECTIVE knee positions (where the dots are drawn).
                    val effPts = FanCurve(pointsState.value).shiftedBy(bias).points
                    var idx = -1; var best = Float.MAX_VALUE
                    effPts.forEachIndexed { i, p ->
                        val (nx, ny) = FanGraphGeometry.toNorm(p.tempC, p.percent)
                        val dist = hypot(down.position.x - (left + nx * w), down.position.y - (top + ny * h))
                        if (dist < best) { best = dist; idx = i }
                    }
                    val downNp = FanGraphGeometry.fromNorm(
                        (down.position.x - left) / w, (down.position.y - top) / h,
                    )
                    if (best > 60f || idx < 0) {
                        // Empty spot: a TAP adds a knee here; a SWIPE should scroll the page. Watch
                        // WITHOUT consuming and only add on a tap (no real movement) so scrolling works.
                        var moved = false
                        while (true) {
                            val e = awaitPointerEvent()
                            val c = e.changes.firstOrNull() ?: break
                            if (!c.pressed) break
                            if ((c.position - down.position).getDistance() > viewConfiguration.touchSlop) {
                                moved = true; break
                            }
                        }
                        if (moved) return@awaitEachGesture // it was a scroll — leave it to the page
                        val added = FanCurveEditing.addPoint(pointsState.value, downNp.tempC, downNp.percent - bias)
                        if (added.size != pointsState.value.size) {
                            pointsState.value = added
                            onCurveChange(FanCurve(pointsState.value))
                        }
                        return@awaitEachGesture
                    }
                    // Grabbed a knee → claim the pointer and drag it (drag off the bottom to delete).
                    down.consume()
                    var dragNy = (down.position.y - top) / h
                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull() ?: break
                        if (!change.pressed) break
                        change.consume()
                        val nx = (change.position.x - left) / w
                        dragNy = (change.position.y - top) / h
                        val np = FanGraphGeometry.fromNorm(nx, dragNy)
                        pointsState.value = FanCurveEditing.movePointBiased(
                            pointsState.value, idx, np.tempC, np.percent, bias,
                        )
                    }
                    // Dragged off the bottom of the graph → DELETE the knee (keeps ≥ 2).
                    if (dragNy > 1.12f) pointsState.value = FanCurveEditing.removePoint(pointsState.value, idx)
                    onCurveChange(FanCurve(pointsState.value)) // persist BASE once, at gesture end
                }
            },
    ) {
        val left = padL; val top = padT
        val w = this.size.width - padL - padR; val h = this.size.height - padT - padB
        fun pt(tempC: Int, percent: Int): Offset {
            val (nx, ny) = FanGraphGeometry.toNorm(tempC, percent)
            return Offset(left + nx * w, top + ny * h)
        }

        if (s.eclipse) drawRect(Color.Black.copy(alpha = 0.5f), Offset(left, top), Size(w, h))
        for (t in FanGraphGeometry.TEMP_MIN_C..FanGraphGeometry.TEMP_MAX_C step 20) {
            val x = pt(t, 0).x
            drawLine(grid, Offset(x, top), Offset(x, top + h), 1f)
            val tl = textMeasurer.measure("$t", tickStyle)
            drawText(tl, topLeft = Offset(x - tl.size.width / 2f, top + h + 3f))
        }
        for (p in 0..100 step 20) {
            val y = pt(FanGraphGeometry.TEMP_MIN_C, p).y
            drawLine(grid, Offset(left, y), Offset(left + w, y), 1f)
            val tl = textMeasurer.measure("$p", tickStyle)
            drawText(tl, topLeft = Offset(left - tl.size.width - 5f, y - tl.size.height / 2f))
        }

        // SMOOTH curve: sample the effective spline at FLOAT precision across the temp axis so the drawn line
        // exactly matches the fan's response with no integer stair-stepping. Knee dots mark the control points.
        val spanC = (FanGraphGeometry.TEMP_MAX_C - FanGraphGeometry.TEMP_MIN_C).toFloat()
        fun ptF(tempC: Float, percentF: Float): Offset {
            val nx = ((tempC - FanGraphGeometry.TEMP_MIN_C) / spanC).coerceIn(0f, 1f)
            val ny = (1f - percentF / 100f).coerceIn(0f, 1f)
            return Offset(left + nx * w, top + ny * h)
        }
        val effCurve = effective()
        val pts = effCurve.points.sortedBy { it.tempC }
        if (pts.isNotEmpty()) {
            val path = Path()
            val first = FanGraphGeometry.TEMP_MIN_C.toFloat()
            val start = ptF(first, effCurve.percentForExact(first))
            path.moveTo(start.x, start.y)
            var t = first + 1f
            while (t <= FanGraphGeometry.TEMP_MAX_C) {
                val o = ptF(t, effCurve.percentForExact(t))
                path.lineTo(o.x, o.y)
                t += 1f
            }
            drawPath(path, curveColor, style = Stroke(width = 2.5.dp.toPx()))
            pts.forEach { p ->
                val o = pt(p.tempC, p.percent)
                drawCircle(kneeFill, 7.dp.toPx(), o)
                drawCircle(curveColor, 7.dp.toPx(), o, style = Stroke(width = 2.dp.toPx()))
            }
        }

        // Live marker: a dot riding the effective curve at the current temp + the live fan speed.
        liveTemp?.let { tC ->
            val ePct = effCurve.effectivePercent(tC)
            val o = pt(tC.coerceIn(FanGraphGeometry.TEMP_MIN_C, FanGraphGeometry.TEMP_MAX_C), ePct)
            drawLine(
                markerColor.copy(alpha = 0.5f),
                Offset(o.x, top + h), o, 2f,
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 6f)),
            )
            drawCircle(markerColor.copy(alpha = 0.25f), 9.dp.toPx(), o)
            drawCircle(markerColor, 4.5.dp.toPx(), o)
            liveDutyPercent?.let { pctNow ->
                val tl = textMeasurer.measure("$pctNow %", markerLabelStyle)
                val lx = (o.x - tl.size.width / 2f).coerceIn(left, left + w - tl.size.width)
                drawText(tl, topLeft = Offset(lx, (o.y - tl.size.height - 8f).coerceAtLeast(top)))
            }
        }
    }
}
