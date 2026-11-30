package com.kei.pulse.ui.v2

import android.view.KeyEvent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kei.pulse.R
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.kei.pulse.model.DeviceSpecs
import com.kei.pulse.model.DeviceSpecs.Health
import com.kei.pulse.overlay.QuickAccessNav
import com.kei.pulse.ui.theme.LocalPulseStyle
import com.kei.pulse.ui.theme.PulseStyle
import kotlinx.coroutines.delay

/**
 * The Device page's state, held by the activity so its controller hook can drive it: Y opens and closes the spec
 * sheet, L1 / R1 change the sheet's section (outside the sheet they keep switching pages).
 */
@Stable
class DevicePageState {
    var sheetOpen by mutableStateOf(false)
        private set
    var section by mutableIntStateOf(0)
    internal var sectionCount = 1

    /** Set when the sheet closes, so a controller user lands back on the button that opened it. */
    internal var returningFromSheet = false

    /**
     * The last change came from a controller key. Android leaves touch mode only for the D-pad, so Y or L1 / R1
     * pressed straight after a touch would otherwise leave nothing focused and the next D-pad press would land
     * wherever Compose looks first (the section list, on the Portal). The views use this to take controller focus.
     */
    internal var keyDriven = false

    fun openSheet() {
        keyDriven = false
        sheetOpen = true
    }

    fun closeSheet() {
        if (sheetOpen) {
            sheetOpen = false
            returningFromSheet = true
        }
    }

    /** Leaving the page: the next visit starts on Under the Hood. */
    fun reset() {
        sheetOpen = false
        returningFromSheet = false
        keyDriven = false
    }

    /** A controller key for the page; true when the page used it. */
    fun onKey(keyCode: Int): Boolean = when (keyCode) {
        KeyEvent.KEYCODE_BUTTON_Y -> {
            if (sheetOpen) {
                closeSheet()
            } else {
                sheetOpen = true
            }
            keyDriven = true
            true
        }
        KeyEvent.KEYCODE_BUTTON_L1, KeyEvent.KEYCODE_BUTTON_R1 -> if (sheetOpen) {
            section = QuickAccessNav.moveTab(section, if (keyCode == KeyEvent.KEYCODE_BUTTON_L1) -1 else 1, sectionCount.coerceAtLeast(1))
            keyDriven = true
            true
        } else {
            false
        }
        else -> false
    }
}

/**
 * Puts controller focus on [target] when the page is being driven by a controller: already in key mode, or the change
 * came from a controller key ([DevicePageState.keyDriven], which also switches the window out of touch mode).
 */
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
private suspend fun focusForController(
    inputModes: androidx.compose.ui.input.InputModeManager,
    keyDriven: Boolean,
    target: FocusRequester,
) {
    if (inputModes.inputMode != InputMode.Keyboard) {
        if (!keyDriven) return
        inputModes.requestInputMode(InputMode.Keyboard)
    }
    withFrameNanos { }
    runCatching { target.requestFocus() }
}

/** The fixed readings from the last visit, so a return to the page draws at once (they are re-read anyway). */
private object DeviceReadingsCache {
    @Volatile var fixed: DeviceSpecs.Fixed? = null
}

/**
 * "Under the Hood": how THIS unit is doing (battery health, storage wear, charging, screens, cooling), each tile with
 * a plain explanation and where PULSE read it; Y opens the full spec sheet. Fixed values are read once per visit,
 * live ones every second while the page is on screen. [readFixed] / [readLive] are the device reads (tests pass
 * fixtures).
 */
@Composable
fun DevicePage(
    state: DevicePageState,
    readFixed: suspend () -> DeviceSpecs.Fixed,
    readLive: suspend (displayCount: Int) -> DeviceSpecs.Live,
) {
    var fixed by remember { mutableStateOf(DeviceReadingsCache.fixed) }
    LaunchedEffect(Unit) {
        val f = readFixed()
        DeviceReadingsCache.fixed = f
        fixed = f
    }
    val report = remember(fixed) { fixed?.let { DeviceSpecs.report(it) } }
    var live by remember { mutableStateOf(DeviceSpecs.Live()) }
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    val displayCount = fixed?.displays?.size ?: 1
    LaunchedEffect(lifecycle, displayCount) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                live = readLive(displayCount)
                delay(LIVE_MS)
            }
        }
    }
    val sectionCount = report?.sections?.size ?: 1
    androidx.compose.runtime.SideEffect { state.sectionCount = sectionCount }
    BackHandler(enabled = state.sheetOpen) { state.closeSheet() }

    if (state.sheetOpen) {
        SpecSheet(report, state, onClose = state::closeSheet)
    } else {
        Hood(report, fixed, live, state, onOpenSheet = state::openSheet)
    }
}

private const val LIVE_MS = 1_000L

// ── Under the Hood ─────────────────────────────────────────────────────────────────────────────────────────────

private enum class Tile { BATTERY, STORAGE, CHARGING, DISPLAY, COOLING }

@Composable
private fun Hood(
    report: DeviceSpecs.Report?,
    fixed: DeviceSpecs.Fixed?,
    live: DeviceSpecs.Live,
    state: DevicePageState,
    onOpenSheet: () -> Unit,
) {
    val s = LocalPulseStyle.current
    var selected by rememberSaveable { mutableStateOf(Tile.BATTERY) }
    val scroll = rememberScrollState()
    val sheetButton = remember { FocusRequester() }
    val inputModes = LocalInputModeManager.current
    // Back from the spec sheet with a controller: land on the button that opened it.
    LaunchedEffect(Unit) {
        if (state.returningFromSheet) focusForController(inputModes, state.keyDriven, sheetButton)
        state.returningFromSheet = false
    }
    Box(Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .fadeBelow(scroll.hasMoreBelow())
                .padScroll(scroll)
                .verticalScroll(scroll)
                // Tighter than the other pages at the top and bottom: on the Portal the status bar AND the gesture bar
                // both show, leaving ~420 dp, and the explanation strip must still sit fully on screen.
                .padding(start = 24.dp, end = 24.dp, top = 16.dp, bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(verticalAlignment = Alignment.Top) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    ScreenTitle(stringResource(R.string.device_title), report?.deviceName)
                    Text(
                        report?.summary ?: if (report == null) stringResource(R.string.device_reading) else stringResource(R.string.device_subtitle),
                        style = metaStyle(13.sp),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(Modifier.width(12.dp))
                KeyButton("Y", stringResource(R.string.device_spec_sheet), onOpenSheet, Modifier.focusRequester(sheetButton))
            }
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val tiles = @Composable { t: Tile, m: Modifier ->
                    HoodTileFor(t, report, fixed, live, selected == t, { selected = t }, m)
                }
                if (maxWidth >= 600.dp) {
                    Row(Modifier.fillMaxWidth().height(276.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        tiles(Tile.BATTERY, Modifier.weight(0.36f).fillMaxHeight())
                        Column(Modifier.weight(0.64f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                tiles(Tile.STORAGE, Modifier.weight(1f).fillMaxHeight())
                                tiles(Tile.CHARGING, Modifier.weight(1f).fillMaxHeight())
                            }
                            Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                tiles(Tile.DISPLAY, Modifier.weight(1f).fillMaxHeight())
                                tiles(Tile.COOLING, Modifier.weight(1f).fillMaxHeight())
                            }
                        }
                    }
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        tiles(Tile.BATTERY, Modifier.fillMaxWidth())
                        Row(Modifier.fillMaxWidth().height(128.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            tiles(Tile.STORAGE, Modifier.weight(1f).fillMaxHeight())
                            tiles(Tile.CHARGING, Modifier.weight(1f).fillMaxHeight())
                        }
                        Row(Modifier.fillMaxWidth().height(128.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            tiles(Tile.DISPLAY, Modifier.weight(1f).fillMaxHeight())
                            tiles(Tile.COOLING, Modifier.weight(1f).fillMaxHeight())
                        }
                    }
                }
            }
            DetailStrip(detailFor(selected, report, fixed, live))
        }
        ScrollMoreHint(scroll.hasMoreBelow())
    }
}

@Composable
private fun HoodTileFor(
    t: Tile,
    report: DeviceSpecs.Report?,
    fixed: DeviceSpecs.Fixed?,
    live: DeviceSpecs.Live,
    selected: Boolean,
    onSelect: () -> Unit,
    modifier: Modifier,
) {
    when (t) {
        Tile.BATTERY -> HoodTile(stringResource(R.string.device_battery_health), live = false, selected, onSelect, modifier, hero = true) { BatteryBody(report?.battery, live) }
        Tile.STORAGE -> HoodTile(stringResource(R.string.device_storage_wear), live = false, selected, onSelect, modifier) { StorageBody(report, fixed) }
        Tile.CHARGING -> HoodTile(stringResource(R.string.device_charging), live = true, selected, onSelect, modifier) { ChargingBody(report, live) }
        Tile.DISPLAY -> HoodTile(stringResource(R.string.device_display), live = true, selected, onSelect, modifier) { DisplayBody(fixed, live) }
        Tile.COOLING -> HoodTile(stringResource(R.string.device_cooling), live = true, selected, onSelect, modifier) { CoolingBody(live) }
    }
}

@Composable
private fun HoodTile(
    title: String,
    live: Boolean,
    selected: Boolean,
    onSelect: () -> Unit,
    modifier: Modifier,
    hero: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    val s = LocalPulseStyle.current
    val shape = s.cardShape
    PCard(
        modifier = modifier
            .pulseFocusRing(shape)
            .onFocusChanged { if (it.isFocused) onSelect() }
            .then(if (selected) Modifier.border(1.dp, s.accent.copy(alpha = 0.55f), shape) else Modifier)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                role = Role.Button,
                onClickLabel = stringResource(R.string.device_explain),
                onClick = onSelect,
            ),
        hero = hero,
        padding = PaddingValues(horizontal = 16.dp, vertical = 13.dp),
        spacing = 0.dp,
        fillHeight = true,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title.uppercase(), style = labelStyle(9.5.sp, if (selected) s.accent else s.inkDim), maxLines = 1, modifier = Modifier.weight(1f))
            if (live) LiveTag()
        }
        content()
    }
}

@Composable
private fun LiveTag() {
    val s = LocalPulseStyle.current
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(5.dp).background(s.accent, CircleShape))
        Spacer(Modifier.width(4.dp))
        Text(stringResource(R.string.device_live), style = labelStyle(7.5.sp, s.accent, 0.16f))
    }
}

/** A tile's headline ("0–10 % used", "Not plugged in"), in the theme's title face. */
@Composable
private fun Headline(text: String, color: Color = LocalPulseStyle.current.ink) {
    val s = LocalPulseStyle.current
    Text(
        if (s.capsTitles) text.uppercase() else text,
        style = numStyle(19.sp, color).copy(fontFamily = s.title, fontWeight = s.titleWeight, lineHeight = 23.sp),
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.padding(top = 8.dp),
    )
}

@Composable
private fun TileNote(text: String, color: Color = LocalPulseStyle.current.inkDim) {
    Text(text, style = bodyStyle(12.sp, color).copy(lineHeight = 16.sp), maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 6.dp))
}

@Composable
private fun TileFoot(left: String, right: String? = null) {
    val s = LocalPulseStyle.current
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(left, style = bodyStyle(12.sp, if (right == null) s.ink else s.inkDim), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        if (right != null) Text(right, style = bodyStyle(12.sp, s.ink), maxLines = 1)
    }
}

private fun PulseStyle.healthColor(h: Health): Color = when (h) {
    Health.GOOD -> good
    Health.FAIR -> warn
    Health.POOR -> hot
}

@Composable
private fun ColumnScope.BatteryBody(b: DeviceSpecs.Battery?, live: DeviceSpecs.Live) {
    val s = LocalPulseStyle.current
    val color = b?.let { s.healthColor(it.health) } ?: s.inkDim
    Row(verticalAlignment = Alignment.Bottom, modifier = Modifier.padding(top = 4.dp)) {
        Text(
            b?.let { DeviceSpecs.pct1(it.percent) } ?: "—",
            style = numStyle(46.sp, if (b != null) s.ink.takeIf { b.health == Health.GOOD } ?: color else s.inkDim).copy(
                shadow = if (b != null && s.glow > 0f) Shadow(color.copy(alpha = 0.35f * s.glow.coerceAtMost(1f)), blurRadius = 22f) else null,
                lineHeight = 50.sp,
            ),
            maxLines = 1,
        )
        if (b != null) {
            Text("%", style = numStyle(21.sp, s.inkDim), modifier = Modifier.padding(start = 4.dp, bottom = 6.dp))
        }
    }
    Text(
        if (b != null) stringResource(R.string.device_of_design_cap) else stringResource(R.string.device_no_fuel_gauge),
        style = bodyStyle(12.5.sp, s.ink.copy(alpha = 0.85f)),
        maxLines = 2,
    )
    if (b != null) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 8.dp)) {
            Box(Modifier.size(7.dp).background(color, CircleShape))
            Spacer(Modifier.width(7.dp))
            Text(
                when (b.health) {
                    Health.GOOD -> stringResource(R.string.device_healthy)
                    Health.FAIR -> stringResource(R.string.device_some_wear)
                    Health.POOR -> stringResource(R.string.device_worn)
                },
                style = labelStyle(9.sp, color, 0.24f),
            )
        }
        HealthBar(b, Modifier.padding(top = 8.dp))
        Row(Modifier.padding(top = 6.dp)) {
            Text(stringResource(R.string.device_now_mah_fmt, DeviceSpecs.group(b.fullMah.toLong())), style = bodyStyle(12.sp, s.ink.copy(alpha = 0.85f)), modifier = Modifier.weight(1f), maxLines = 1)
            if (b.wornMah > 0) {
                Text(stringResource(R.string.device_worn_mah_fmt, DeviceSpecs.group(b.wornMah.toLong())), style = bodyStyle(12.sp, s.warn), maxLines = 1)
            }
        }
    }
    Spacer(Modifier.weight(1f))
    Box(Modifier.fillMaxWidth().height(1.dp).background(s.hairline))
    Column(Modifier.padding(top = 7.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        if (b != null) {
            TileFoot(stringResource(R.string.device_design_cap), "${DeviceSpecs.group(b.designMah.toLong())} mAh")
            TileFoot(stringResource(R.string.device_charge_cycles), b.cycles?.toString() ?: "—")
        }
        TileFoot(stringResource(R.string.device_cell_temp), live.batteryTempC?.let { String.format(java.util.Locale.US, "%.1f °C", it) } ?: "—")
    }
}

/** The health bar: the share of the design capacity still held, the worn share hatched in the warning colour. */
@Composable
private fun HealthBar(b: DeviceSpecs.Battery, modifier: Modifier = Modifier) {
    val s = LocalPulseStyle.current
    val f = (b.percent / 100f).coerceIn(0f, 1f)
    val color = s.healthColor(b.health)
    if (s.crimson) {
        // Crimson's ticks, the worn share in its hot red (its warning amber is too near the lit ticks).
        Canvas(modifier.fillMaxWidth().height(9.dp)) { drawTicks(f, litColor = { color }, unlitColor = s.hot) }
        return
    }
    if (s.eclipse) {
        // Eclipse's line, the worn end in the warning colour.
        Canvas(modifier.fillMaxWidth().height(9.dp)) {
            drawEclipseLine(f, beadScale = 0.72f, light = color)
            val worn = size.width * f + 5.dp.toPx()
            if (worn < size.width) drawLine(s.warn, Offset(worn, size.height / 2), Offset(size.width, size.height / 2), 1.6.dp.toPx())
        }
        return
    }
    Canvas(modifier.fillMaxWidth().height(9.dp)) {
        val r = CornerRadius(2.dp.toPx())
        drawRoundRect(s.track, cornerRadius = r)
        drawRoundRect(
            Brush.horizontalGradient(listOf(color.copy(alpha = 0.35f), color), endX = size.width * f),
            size = Size(size.width * f, size.height),
            cornerRadius = r,
        )
        if (f < 1f) {
            val step = 5.dp.toPx()
            val start = size.width * f + 2.dp.toPx()
            clipRect(left = start, right = size.width) {
                var x = start
                while (x < size.width + size.height) {
                    drawLine(s.warn, Offset(x, size.height), Offset(x - size.height, 0f), 1.6.dp.toPx())
                    x += step
                }
            }
        }
    }
}

@Composable
private fun ColumnScope.StorageBody(report: DeviceSpecs.Report?, fixed: DeviceSpecs.Fixed?) {
    val s = LocalPulseStyle.current
    val w = report?.storage
    // The chip only counts wear in 10 % steps, so the headline is a word ("Nearly new"), the step sits beside the
    // meter, and the exact figure is what the filesystem has written since setup.
    Headline(w?.word ?: stringResource(R.string.device_not_reported), if (w == null) s.inkDim else s.ink)
    if (w != null) {
        val color = s.healthColor(w.health)
        Row(Modifier.padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Canvas(Modifier.weight(1f).height(8.dp)) {
                val gap = 3.dp.toPx()
                val segW = (size.width - gap * 9) / 10
                for (i in 0 until 10) {
                    drawRoundRect(
                        if (i < w.litSteps) color else s.track,
                        Offset(i * (segW + gap), 0f),
                        Size(segW, size.height),
                        CornerRadius(1.5.dp.toPx()),
                    )
                }
            }
            Spacer(Modifier.width(10.dp))
            Text(w.meterLabel, style = bodyStyle(12.sp, if (w.health == Health.GOOD) s.inkDim else color), maxLines = 1)
        }
    }
    Spacer(Modifier.weight(1f))
    val written = DeviceSpecs.written(fixed?.dataWrittenKb)
    TileFoot(written?.let { stringResource(R.string.device_written_fmt, it) } ?: report?.storageLine ?: "—")
}

@Composable
private fun ColumnScope.ChargingBody(report: DeviceSpecs.Report?, live: DeviceSpecs.Live) {
    val c = DeviceSpecs.charger(live)
    when {
        c == null -> Headline("—")
        !c.plugged -> {
            Headline(stringResource(R.string.device_not_plugged_in))
            TileNote(stringResource(R.string.device_plug_charger_hint))
        }
        c.full -> {
            Headline(stringResource(R.string.device_full))
            TileNote(chargerLine(c) ?: stringResource(R.string.device_on_charger))
        }
        c.watts != null -> {
            // Live: what is coming in now. Under it, the charger's agreed speed ("USB PD · 27 W charger").
            Headline(stringResource(R.string.device_watts_in_fmt, fmt1(c.watts)))
            TileNote(chargerLine(c) ?: "${fmt1(c.volts ?: 0f)} V × ${String.format(java.util.Locale.US, "%.2f", c.amps ?: 0f)} A")
        }
        else -> {
            Headline(c.contractWatts?.let { stringResource(R.string.device_watts_charger_fmt, fmt0(Math.round(it).toFloat())) } ?: stringResource(R.string.device_charging_default))
            TileNote(c.type ?: stringResource(R.string.device_port_no_speed))
        }
    }
    Spacer(Modifier.weight(1f))
    TileFoot(report?.usbLine?.let { "USB-C, $it" } ?: "USB-C")
}

/** "USB PD · 27 W charger": the charger's type and its agreed speed, whichever the port reports. */
@Composable
private fun chargerLine(c: DeviceSpecs.Charger): String? =
    listOfNotNull(c.type, c.contractWatts?.let { stringResource(R.string.device_watts_charger_fmt, fmt0(Math.round(it).toFloat())) })
        .joinToString(" · ").takeIf { it.isNotEmpty() }

private fun volts(v: Float?): String = v?.let { fmt1(it) } ?: "—"

private fun amps(a: Float?): String = a?.let { String.format(java.util.Locale.US, "%.2f", it) } ?: "—"

@Composable
private fun ColumnScope.DisplayBody(fixed: DeviceSpecs.Fixed?, live: DeviceSpecs.Live) {
    val displays = fixed?.displays.orEmpty()
    val now = live.refreshHz.map { hz -> hz?.let { "${Math.round(it)}" } ?: "—" }
    Headline(
        when {
            displays.isEmpty() -> "—"
            displays.size > 1 && now.size > 1 -> stringResource(R.string.device_hz_now_dual_fmt, now[0], now[1])
            now.isNotEmpty() -> stringResource(R.string.device_hz_now_fmt, now[0])
            else -> "—"
        },
    )
    val main = displays.firstOrNull()
    if (main != null) {
        TileNote(DeviceSpecs.hzList(main.modesHz)?.let { stringResource(R.string.device_modes_fmt, it) } ?: "—")
    }
    Spacer(Modifier.weight(1f))
    // One screen: its resolution and HDR on the foot. Two (the Thor): both resolutions; HDR is in the spec sheet.
    val hdr = main?.let { DeviceSpecs.hdrList(it.hdrTypes) }?.takeIf { it != "None declared" }
    TileFoot(
        when {
            displays.size > 1 -> stringResource(
                R.string.device_dual_res_fmt,
                DeviceSpecs.resolution(displays[0].widthPx, displays[0].heightPx) ?: "—",
                DeviceSpecs.resolution(displays[1].widthPx, displays[1].heightPx) ?: "—",
            )
            main != null -> listOfNotNull(DeviceSpecs.resolution(main.widthPx, main.heightPx), hdr).joinToString(" · ").ifEmpty { "—" }
            else -> "—"
        },
    )
}

@Composable
private fun ColumnScope.CoolingBody(live: DeviceSpecs.Live) {
    val pct = DeviceSpecs.fanPercent(live.fanDuty, live.fanPeriod)
    Headline(
        when {
            pct == null -> "${stringResource(R.string.fan_title)} —"
            pct == 0 -> stringResource(R.string.device_fan_idle)
            else -> stringResource(R.string.device_fan_at_fmt, pct)
        },
    )
    TileNote(
        live.fanRpm?.let { stringResource(R.string.device_fan_rpm_fmt, DeviceSpecs.group(it.toLong())) }
            ?: stringResource(R.string.device_fan_duty_note),
    )
    Spacer(Modifier.weight(1f))
    TileFoot(
        listOfNotNull(live.cpuTempC?.let { "CPU $it °C" }, live.gpuTempC?.let { "GPU $it °C" }).joinToString(" · ").ifEmpty { "—" },
    )
}

/** The explanation under the tiles: what the focused tile's reading means and where PULSE read it. */
private data class Detail(val title: String, val text: String, val source: String)

private fun detailFor(t: Tile, report: DeviceSpecs.Report?, fixed: DeviceSpecs.Fixed?, live: DeviceSpecs.Live): Detail = when (t) {
    Tile.BATTERY -> {
        val b = report?.battery
        val cycles = b?.cycles?.let {
            when (it) {
                0 -> ", before its first full charge cycle"
                1 -> ", after 1 charge cycle"
                else -> ", after $it charge cycles"
            }
        } ?: ""
        Detail(
            "Battery health",
            when {
                b == null -> "This battery's fuel gauge doesn't report how much it holds, so PULSE can't work out its health."
                b.aboveDesign -> "Holds ${DeviceSpecs.pct1(b.percent)} % of its design capacity$cycles. Newer batteries often read above 100 %: the design figure is a conservative rating."
                b.health == Health.GOOD -> "Holds ${DeviceSpecs.pct1(b.percent)} % of what it was built to hold$cycles. A battery is usually called worn below 80 %."
                b.health == Health.FAIR -> "Holds ${DeviceSpecs.pct1(b.percent)} % of what it was built to hold$cycles. Some wear; below 80 % a battery is usually called worn."
                else -> "Holds ${DeviceSpecs.pct1(b.percent)} % of what it was built to hold$cycles. Below 80 % it's called worn, and runtime is noticeably shorter."
            },
            "charge_full ÷ charge_full_design",
        )
    }
    Tile.STORAGE -> {
        val w = report?.storage
        val written = DeviceSpecs.written(fixed?.dataWrittenKb)
        val writtenText = written?.let { " The exact figure is what's been written: $it since setup, counted by the filesystem." } ?: ""
        Detail(
            "Storage wear",
            when {
                w == null -> "This storage chip doesn't report its wear." + writtenText
                else -> "The storage chip counts its own wear, but only in 10 % steps: ${w.used.replaceFirstChar { it.lowercase() }}." +
                    writtenText +
                    when (w.health) {
                        Health.GOOD -> ""
                        Health.FAIR -> " It's well used, so keep backups."
                        Health.POOR -> " It's near the end of its rated life, so back up your data."
                    }
            },
            "UFS health descriptor (life estimates A, B); f2fs lifetime_write_kbytes",
        )
    }
    Tile.CHARGING -> {
        val c = DeviceSpecs.charger(live)
        Detail(
            "Charging",
            when {
                c?.plugged == true && c.watts != null -> {
                    val agreed = c.contractWatts?.let {
                        "The charger agreed to ${volts(c.contractVolts)} V at up to ${amps(c.contractAmps)} A (${fmt0(Math.round(it).toFloat())} W). "
                    } ?: ""
                    agreed + "Coming in now: ${volts(c.volts)} V × ${amps(c.amps)} A. It drops as the battery fills."
                }
                c?.plugged == true && c.contractWatts != null ->
                    "The charger agreed to ${volts(c.contractVolts)} V at up to ${amps(c.contractAmps)} A. This port doesn't report what's coming in right now."
                c?.plugged == true -> "A charger is plugged in. This port doesn't report the voltage and current it agreed to."
                else -> "With a charger plugged in, PULSE shows what's coming in and the speed the charger agreed to."
            },
            "power_supply/usb voltage_now × current_now; USB-C controller's agreed contract",
        )
    }
    Tile.DISPLAY -> Detail(
        "Display",
        "The modes are every rate the panel offers; the number is what it runs right now. " +
            DeviceSpecs.panelMakerNote(fixed?.displays?.firstOrNull()),
        "Android display API",
    )
    Tile.COOLING -> Detail(
        "Cooling",
        if (live.fanRpm != null) {
            "Fan speed is its drive level, and RPM comes from the fan's own sensor."
        } else {
            "Fan speed is the duty on the fan controller. The RPM sensor on these devices is unreliable, so PULSE leaves it out."
        },
        if (live.fanRpm != null) "pwm-fan pwm1 ÷ 255, fan1_input" else "gpio5_pwm2 duty ÷ period",
    )
}

@Composable
private fun DetailStrip(d: Detail) {
    val s = LocalPulseStyle.current
    PCard(padding = PaddingValues(horizontal = 16.dp, vertical = 12.dp), spacing = 6.dp) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            if (maxWidth >= 560.dp) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(d.title.uppercase(), style = labelStyle(9.sp, s.accent, 0.24f), modifier = Modifier.width(128.dp), maxLines = 2)
                    Spacer(Modifier.width(12.dp))
                    Text(d.text, style = bodyStyle(12.5.sp, s.ink).copy(lineHeight = 17.sp), modifier = Modifier.weight(1f))
                    Spacer(Modifier.width(16.dp))
                    Text(d.source, style = metaStyle(11.sp), textAlign = TextAlign.End, modifier = Modifier.widthIn(max = 190.dp))
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(d.title.uppercase(), style = labelStyle(9.sp, s.accent, 0.24f))
                    Text(d.text, style = bodyStyle(12.5.sp, s.ink).copy(lineHeight = 17.sp))
                    Text(d.source, style = metaStyle(11.sp))
                }
            }
        }
    }
}

/** A button that shows its controller key ("Y  Spec sheet"). */
@Composable
private fun KeyButton(key: String, text: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val s = LocalPulseStyle.current
    val shape = s.controlShape
    Row(
        modifier = modifier
            .heightIn(min = 40.dp)
            .pulseFocusRing(shape)
            .clip(shape)
            .background(s.well.copy(alpha = 0.6f))
            .border(1.dp, s.accent.copy(alpha = 0.4f), shape)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(start = 10.dp, end = 16.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(9.dp),
    ) {
        KeyCap(key)
        Text(text, style = bodyStyle(13.5.sp, s.ink, FontWeight.SemiBold), maxLines = 1)
    }
}

/** A controller key glyph: a ring for a face button, a pill for a shoulder ("L1"). */
@Composable
private fun KeyCap(key: String) {
    val s = LocalPulseStyle.current
    val round = key.length == 1
    Box(
        Modifier
            .then(if (round) Modifier.size(22.dp) else Modifier.height(20.dp))
            .border(1.dp, s.accent.copy(alpha = 0.55f), if (round) CircleShape else RoundedCornerShape(4.dp))
            .padding(horizontal = if (round) 0.dp else 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(key, style = labelStyle(9.sp, s.accentBright, 0.04f), maxLines = 1)
    }
}

// ── The spec sheet ─────────────────────────────────────────────────────────────────────────────────────────────

@Composable
private fun SpecSheet(report: DeviceSpecs.Report?, state: DevicePageState, onClose: () -> Unit) {
    val s = LocalPulseStyle.current
    val sections = report?.sections.orEmpty()
    val section = sections.getOrNull(state.section.coerceIn(0, (sections.size - 1).coerceAtLeast(0)))
    var row by remember(state.section) { mutableIntStateOf(0) }
    val firstRow = remember { FocusRequester() }
    val inputModes = LocalInputModeManager.current
    LaunchedEffect(state.section, section != null) {
        if (section != null) focusForController(inputModes, state.keyDriven, firstRow)
    }
    Column(Modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = 18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            KeyButton("B", stringResource(R.string.device_title), {
                state.keyDriven = false
                onClose()
            })
            Spacer(Modifier.width(16.dp))
            Text(
                if (s.capsTitles) stringResource(R.string.device_spec_sheet).uppercase() else stringResource(R.string.device_spec_sheet),
                style = numStyle(24.sp, s.ink).copy(fontFamily = s.title, fontWeight = s.titleWeight),
                maxLines = 1,
            )
            Spacer(Modifier.weight(1f))
            if (report != null) {
                Text(
                    stringResource(R.string.device_spec_count_fmt, report.totalRead, report.totalRows),
                    style = labelStyle(9.sp, s.inkDim, 0.2f),
                    maxLines = 1,
                )
            }
        }
        Row(Modifier.fillMaxWidth().weight(1f), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Column(
                Modifier.width(176.dp).fillMaxHeight().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                ShoulderHint("L1", stringResource(R.string.device_previous))
                sections.forEachIndexed { i, sec ->
                    SectionTab(sec, i == state.section) {
                        state.keyDriven = false
                        state.section = i
                    }
                }
                ShoulderHint("R1", stringResource(R.string.device_next))
            }
            PCard(Modifier.weight(1f).fillMaxHeight(), padding = PaddingValues(horizontal = 16.dp, vertical = 12.dp), spacing = 8.dp, fillHeight = true) {
                if (section == null) {
                    Text(stringResource(R.string.device_reading), style = bodyStyle(13.sp, s.inkDim))
                } else {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            if (s.capsTitles) section.name.uppercase() else section.name,
                            style = numStyle(19.sp, s.accent).copy(fontFamily = s.title, fontWeight = s.titleWeight),
                            modifier = Modifier.weight(1f),
                            maxLines = 1,
                        )
                        Text(stringResource(R.string.device_section_count_fmt, section.read, section.rows.size), style = labelStyle(8.5.sp, s.inkDim, 0.2f), maxLines = 1)
                    }
                    Column(
                        // Room inside the scrolling part for the focus marks, which are drawn just outside a row.
                        Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()).padding(vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        section.rows.forEachIndexed { i, r ->
                            SpecRowItem(r, i == row, { row = i }, if (i == 0) Modifier.focusRequester(firstRow) else Modifier)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ShoulderHint(key: String, text: String) {
    val s = LocalPulseStyle.current
    Row(Modifier.padding(start = 10.dp, top = 2.dp, bottom = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        KeyCap(key)
        Spacer(Modifier.width(8.dp))
        Text(text.uppercase(), style = labelStyle(8.sp, s.inkDim, 0.24f))
    }
}

@Composable
private fun SectionTab(sec: DeviceSpecs.Section, on: Boolean, onSelect: () -> Unit) {
    val s = LocalPulseStyle.current
    val shape = s.controlShape
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(40.dp)
            .pulseFocusRing(shape)
            .clip(shape)
            .then(
                if (on) {
                    Modifier
                        .background(Brush.verticalGradient(listOf(s.accent.copy(alpha = 0.16f), s.accent.copy(alpha = 0.05f))))
                        .border(1.dp, s.accent.copy(alpha = 0.55f), shape)
                } else {
                    Modifier.background(s.cardBottom.copy(alpha = 0.45f))
                },
            )
            .selectable(selected = on, role = Role.Tab, onClick = onSelect)
            .padding(start = 12.dp, end = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            if (s.capsTitles) sec.name.uppercase() else sec.name,
            style = bodyStyle(13.5.sp, if (on) s.accentBright else s.ink, FontWeight.SemiBold),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Text("${sec.read}/${sec.rows.size}", style = labelStyle(8.5.sp, if (on) s.accent else s.inkDim, 0.08f), maxLines = 1)
    }
}

@Composable
private fun SpecRowItem(r: DeviceSpecs.Row, selected: Boolean, onSelect: () -> Unit, extra: Modifier) {
    val s = LocalPulseStyle.current
    val shape = s.controlShape
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .then(extra)
            .pulseFocusRing(shape)
            .onFocusChanged { if (it.isFocused) onSelect() }
            .clip(shape)
            .then(
                if (selected) {
                    Modifier.background(s.accent.copy(alpha = 0.06f)).border(1.dp, s.accent.copy(alpha = 0.45f), shape)
                } else {
                    Modifier
                },
            )
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                role = Role.Button,
                onClickLabel = stringResource(R.string.device_show_source),
                onClick = onSelect,
            )
            .padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(r.label, style = bodyStyle(12.5.sp, s.inkDim), modifier = Modifier.width(132.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
            DotLeader(Modifier.weight(1f).padding(horizontal = 10.dp))
            if (r.value != null) {
                Text(
                    r.value,
                    style = bodyStyle(13.sp, s.ink, FontWeight.Medium),
                    textAlign = TextAlign.End,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.widthIn(max = 360.dp),
                )
            } else {
                Text("—", style = bodyStyle(13.sp, s.ink))
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.device_not_reported).uppercase(), style = labelStyle(8.sp, s.warn, 0.22f), maxLines = 1)
            }
        }
        if (selected) {
            Row(Modifier.padding(top = 7.dp)) {
                Text(
                    if (r.value != null) stringResource(R.string.device_read_from) else stringResource(R.string.device_looked_in),
                    style = labelStyle(8.sp, s.accent, 0.22f),
                    modifier = Modifier.width(132.dp).padding(top = 2.dp),
                )
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(r.source, style = bodyStyle(11.5.sp, s.accentBright).copy(fontFamily = FontFamily.Monospace))
                    Text(r.note, style = bodyStyle(12.sp, s.inkDim).copy(lineHeight = 16.sp))
                }
            }
        }
    }
}

@Composable
private fun DotLeader(modifier: Modifier) {
    val s = LocalPulseStyle.current
    Canvas(modifier.height(1.dp)) {
        drawLine(
            if (s.crimson) s.hairline.copy(alpha = 0.42f) else s.hairline.copy(alpha = 1f).let { androidx.compose.ui.graphics.lerp(it, s.inkFaint, 0.4f) },
            Offset(0f, size.height / 2),
            Offset(size.width, size.height / 2),
            1.dp.toPx(),
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(1.5.dp.toPx(), 3.dp.toPx())),
        )
    }
}
