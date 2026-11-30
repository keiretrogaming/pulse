package com.kei.pulse.overlay

import androidx.compose.ui.graphics.drawscope.inset
import androidx.compose.ui.graphics.drawscope.translate
import com.kei.pulse.ui.v2.FIT_MIN_SCALE
import com.kei.pulse.ui.v2.drawEclipseLine
import androidx.compose.foundation.Canvas
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Air
import androidx.compose.material.icons.rounded.ChevronLeft
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.rounded.Lightbulb
import androidx.compose.material.icons.rounded.MonitorHeart
import androidx.compose.material.icons.rounded.WebAsset
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import android.content.res.Resources
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import com.kei.pulse.R
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.kei.pulse.data.FanController
import com.kei.pulse.model.AppSettings
import com.kei.pulse.model.AutoTdpBias
import com.kei.pulse.model.OverlayPreset
import com.kei.pulse.model.OverlayScale
import com.kei.pulse.model.PerAppConfig
import com.kei.pulse.model.PowerTier
import com.kei.pulse.model.RgbMode
import com.kei.pulse.ui.theme.LocalPulseStyle
import com.kei.pulse.ui.v2.AppMark
import com.kei.pulse.ui.v2.FitText
import com.kei.pulse.ui.v2.GhostButton
import com.kei.pulse.ui.v2.ScrollMoreHint
import com.kei.pulse.ui.v2.bodyStyle
import com.kei.pulse.ui.v2.drawTicks
import com.kei.pulse.ui.v2.shrinkToFit
import com.kei.pulse.ui.v2.systemFontScale
import com.kei.pulse.ui.v2.fitLine
import com.kei.pulse.ui.v2.hasMoreBelow
import com.kei.pulse.ui.v2.labelStyle
import com.kei.pulse.ui.v2.metaStyle
import com.kei.pulse.ui.v2.numStyle
import com.kei.pulse.ui.v2.trimTracking
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow

private const val FLASH_MS = 1800L // how long an applied-feedback confirmation stays in the footer

/**
 * One controller-focusable control in a tab. [render] draws it (highlighted when it's the cursor); [onActivate]
 * /[onLeft]/[onRight] are what the A button / D-pad left-right do to it. Touch still works via the inner control's
 * own onClick — these just add the controller path on top.
 */
private class NavItem(
    val render: @Composable (focused: Boolean) -> Unit,
    val onActivate: () -> Unit = {},
    val onLeft: () -> Unit = {},
    val onRight: () -> Unit = {},
    /** True for the row holding the tab's current choice (the active mode): the cursor starts there. */
    val holdsSelection: Boolean = false,
)

/**
 * What the bar remembers between openings (the panel leaves composition when it closes): the last tab. Process
 * lifetime is enough — it is a convenience, not a setting.
 */
internal object QuickAccessMemory {
    var lastTab: Int = 0
}

/** Root of the Quick Access overlay content — a collapsed handle, or the expanded right-docked panel. */
@Composable
fun QuickAccessContent(
    statsFlow: StateFlow<OverlayStats>,
    settingsFlow: StateFlow<AppSettings>,
    perAppFlow: StateFlow<PerAppConfig?>,
    expandedFlow: StateFlow<Boolean>,
    showHandleFlow: StateFlow<Boolean>,
    navIntents: SharedFlow<QuickAccessNavIntent>,
    // This DEVICE's AutoTDP fps-target options (PerAppConfig.fpsTargetsFor) — the "Frame target" chips
    // must match the main UI exactly (Thor: 60 only; the old hardcoded list showed the Odin's 30 on
    // every device).
    fpsOptions: List<Int>,
    onExpand: () -> Unit,
    onClose: () -> Unit,
    onAction: (QuickAccessAction) -> Unit,
) {
    val expanded by expandedFlow.collectAsState()
    if (!expanded) {
        val showHandle by showHandleFlow.collectAsState()
        if (showHandle) QuickAccessHandle(onExpand) else Box(Modifier.size(1.dp)) // combo-only: invisible
        return
    }
    val stats by statsFlow.collectAsState()
    val settings by settingsFlow.collectAsState()
    val perApp by perAppFlow.collectAsState()
    // Like the overlay, its text follows Android's size up to 1.3: past that its fixed-width rows ran out of room ("120"
    // read "12" at the Pocket FIT's width at 1.5).
    com.kei.pulse.ui.v2.CappedTextScale {
        QuickAccessPanel(stats, settings, perApp, navIntents, fpsOptions, onClose, onAction)
    }
}

@Composable
private fun QuickAccessHandle(onExpand: () -> Unit) {
    val st = LocalPulseStyle.current
    if (st.eclipse || st.crimson) {
        Box(
            modifier = Modifier
                .size(width = 22.dp, height = 66.dp)
                .drawBehind { if (st.crimson) drawCrimsonHandle() else drawEclipseHandle(st.accentBright) }
                .clickable { onExpand() },
            contentAlignment = Alignment.CenterEnd,
        ) {
            Icon(Icons.Rounded.ChevronLeft, contentDescription = "Open Quick Access bar", tint = st.ink.copy(alpha = 0.8f), modifier = Modifier.size(13.dp))
        }
        return
    }
    Box(
        modifier = Modifier
            .size(width = 22.dp, height = 66.dp)
            .background(
                Brush.verticalGradient(listOf(st.accentBright, st.accent)),
                RoundedCornerShape(topStart = 12.dp, bottomStart = 12.dp),
            )
            .clickable { onExpand() },
        contentAlignment = Alignment.Center,
    ) {
        Icon(Icons.Rounded.ChevronLeft, contentDescription = "Open Quick Access bar", tint = st.screenBottom, modifier = Modifier.size(18.dp))
    }
}

@Composable
private fun QuickAccessPanel(
    stats: OverlayStats,
    settings: AppSettings,
    perApp: PerAppConfig?,
    navIntents: SharedFlow<QuickAccessNavIntent>,
    fpsOptions: List<Int>,
    onClose: () -> Unit,
    onAction: (QuickAccessAction) -> Unit,
) {
    val accent = MaterialTheme.colorScheme.primary
    // No Lighting tab where PULSE cannot drive the joystick lights (AYANEO — see DeviceLights).
    val tabs = QuickAccessTab.entries.filter { it != QuickAccessTab.RGB || com.kei.pulse.model.DeviceLights.supported }
    var tabIndex by remember { mutableIntStateOf(QuickAccessMemory.lastTab.coerceIn(0, tabs.size - 1)) }
    var cursor by remember { mutableIntStateOf(0) }
    // Optimistic local values for the System sliders (brightness/volume) so ←/→/tap step instantly instead of
    // waiting a poll for the telemetry readback; re-synced from telemetry while not being touched. Keyed by id.
    val sliderLocal = remember { mutableStateMapOf<String, Int>() }
    // Applied-feedback flash: a short confirmation line in the footer after a commit ("Profile removed — following
    // Global"). Auto-clears; flashKey retriggers the timer when the same text flashes twice in a row.
    var flash by remember { mutableStateOf<String?>(null) }
    var flashKey by remember { mutableIntStateOf(0) }
    val showFlash: (String) -> Unit = { flash = it; flashKey++ }
    LaunchedEffect(flashKey) { if (flash != null) { kotlinx.coroutines.delay(FLASH_MS); flash = null } }
    // The scope control's UNCOMMITTED ←/→ selection (browsing must never apply — committing Global deletes the
    // game's profile, so it takes an explicit A press / tap). Cleared when the committed value catches up or on
    // tab change.
    var pendingScope by remember { mutableStateOf<Int?>(null) }
    LaunchedEffect(settings.quickAccessPerGameScope) { pendingScope = null }
    LaunchedEffect(tabIndex) {
        pendingScope = null
        QuickAccessMemory.lastTab = tabIndex
    }
    val tab = tabs[tabIndex]
    val res = LocalContext.current.resources
    // Every applied control flashes its confirmation in the footer (browsing==editing made a silent apply a
    // real incident; the flash makes each one visible). Sliders + scope flash their own way (null label).
    val dispatch: (QuickAccessAction) -> Unit = { a ->
        onAction(a)
        flashLabel(res, a)?.let(showFlash)
    }
    // The live control list for the active tab. Rebuilt each recomposition off the current settings/perApp, so
    // selections + visibility (e.g. AutoTDP sub-controls) are always current.
    val items: List<NavItem> = when (tab) {
        QuickAccessTab.PERFORMANCE ->
            performanceItems(res, stats, settings, perApp, fpsOptions, sliderLocal, pendingScope, { pendingScope = it }, showFlash, dispatch)
        QuickAccessTab.FAN -> fanItems(res, settings, dispatch)
        QuickAccessTab.RGB -> lightingItems(res, settings, dispatch)
        QuickAccessTab.OVERLAY -> overlayItems(res, settings, dispatch)
        QuickAccessTab.SYSTEM -> systemItems(res, stats, sliderLocal, dispatch)
    }
    // The intent collector is long-lived; rememberUpdatedState so it always sees the CURRENT list/tab (the
    // pointerInput/collector-captures-once gotcha).
    val curItems by rememberUpdatedState(items)
    val curTabIndex by rememberUpdatedState(tabIndex)
    LaunchedEffect(items.size) { cursor = QuickAccessNav.clampItem(cursor, items.size) }
    // Opening the bar (or switching tab) puts the focus on the row holding the current choice — the active mode
    // on Performance — so the highlight is visible at once and A/←/→ act on what you see.
    LaunchedEffect(tabIndex) {
        val sel = curItems.indexOfFirst { it.holdsSelection }
        cursor = QuickAccessNav.clampItem(if (sel >= 0) sel else 0, curItems.size)
    }
    // Reconcile the optimistic System-slider values: once telemetry reports the value the device actually
    // reached, drop the local override so the slider re-syncs to the live system value (e.g. an external
    // brightness/volume change is then reflected) instead of sticking to a stale optimistic value forever.
    LaunchedEffect(stats.brightnessPercent, stats.volumePercent, stats.gpuCapKhz) {
        if (sliderLocal["bri"] == stats.brightnessPercent) sliderLocal.remove("bri")
        if (sliderLocal["vol"] == stats.volumePercent) sliderLocal.remove("vol")
        if (sliderLocal["gpucap"] == stats.gpuCapKhz) sliderLocal.remove("gpucap")
    }
    // ...and if the device NEVER reaches the optimistic value (the apply failed or was skipped), drop it after a
    // few seconds so the row falls back to the real readback instead of showing a value that was never applied.
    // Keyed on the VALUES, so every new step restarts the wait (a long drag is never cut off mid-way).
    val optimistic = sliderLocal.toMap()
    LaunchedEffect(optimistic) {
        if (optimistic.isNotEmpty()) {
            kotlinx.coroutines.delay(OPTIMISTIC_HOLD_MS)
            optimistic.forEach { (key, value) -> if (sliderLocal[key] == value) sliderLocal.remove(key) }
        }
    }
    LaunchedEffect(Unit) {
        navIntents.collect { intent ->
            when (intent) {
                QuickAccessNavIntent.TAB_PREV -> { tabIndex = QuickAccessNav.moveTab(curTabIndex, -1, tabs.size); cursor = 0 }
                QuickAccessNavIntent.TAB_NEXT -> { tabIndex = QuickAccessNav.moveTab(curTabIndex, 1, tabs.size); cursor = 0 }
                QuickAccessNavIntent.UP -> cursor = QuickAccessNav.moveItem(cursor, -1, curItems.size)
                QuickAccessNavIntent.DOWN -> cursor = QuickAccessNav.moveItem(cursor, 1, curItems.size)
                QuickAccessNavIntent.LEFT -> curItems.getOrNull(cursor)?.onLeft?.invoke()
                QuickAccessNavIntent.RIGHT -> curItems.getOrNull(cursor)?.onRight?.invoke()
                QuickAccessNavIntent.ACTIVATE -> curItems.getOrNull(cursor)?.onActivate?.invoke()
            }
        }
    }

    // Entrance: a subtle slide-in + fade from the right edge (the panel is docked right). Reduced-motion → instant.
    val reduce = rememberReduceMotion()
    var entered by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { entered = true }
    val enter by animateFloatAsState(
        targetValue = if (entered) 1f else 0f,
        animationSpec = tween(if (reduce) 0 else 200, easing = FastOutSlowInEasing),
        label = "qaEnter",
    )

    val st = LocalPulseStyle.current
    BoxWithConstraints(Modifier.fillMaxHeight().fillMaxWidth()) {
    val compact = maxWidth < QA_COMPACT_WIDTH
    CompositionLocalProvider(LocalQaCompact provides compact) {
    Column(
        modifier = Modifier
            .fillMaxHeight()
            .fillMaxWidth()
            .graphicsLayer {
                alpha = enter
                translationX = (1f - enter) * 36.dp.toPx()
            }
            .then(
                if (st.eclipse) {
                    // Floats just off the screen's edges, so the star and the light along its own edge are whole.
                    Modifier
                        .padding(ECLIPSE_PANEL_MARGIN)
                        .eclipseEdge(ECLIPSE_PANEL_CORNER)
                        .clip(RoundedCornerShape(ECLIPSE_PANEL_CORNER))
                } else {
                    Modifier
                },
            )
            .background(
                Brush.verticalGradient(
                    if (st.crimson) {
                        listOf(CrimsonPanelTop, CrimsonPanelBottom)
                    } else if (st.eclipse) {
                        listOf(Color.Black.copy(alpha = 0.93f), Color.Black.copy(alpha = 0.95f))
                    } else {
                        listOf(
                            lerp(st.screenTop, Color.Black, 0.35f).copy(alpha = 0.96f),
                            lerp(st.screenBottom, Color.Black, 0.3f).copy(alpha = 0.97f),
                        )
                    },
                ),
            )
            .then(if (st.crimson) Modifier.crimsonQaPicture() else Modifier)
            .drawBehind {
                if (st.eclipse || st.crimson) return@drawBehind
                // The lit edge facing the game: a 2 dp accent line with a soft inner glow.
                drawRect(
                    Brush.horizontalGradient(listOf(accent.copy(alpha = 0.22f), Color.Transparent), endX = 14.dp.toPx()),
                    size = Size(14.dp.toPx(), size.height),
                )
                drawRect(color = accent.copy(alpha = 0.85f), topLeft = Offset(0f, 0f), size = Size(2.dp.toPx(), size.height))
            },
    ) {
        // Header: mark, title, the live readouts. Compact: the readouts sit under the title (the selected tab
        // names the page), because beside it they left the title three letters ("QUIC").
        // A large system font: less air in the footer (and between Eclipse's letters), so the words stay whole.
        val largeFont = systemFontScale() > 1.2f
        val tracking = if (largeFont) 0.10f else 0.24f
        val titleStyle = numStyle(17.sp, st.ink).copy(fontFamily = st.title, fontWeight = st.titleWeight, letterSpacing = if (st.eclipse) tracking.em else 0.06.em)
        val readouts: @Composable () -> Unit = {
            StatChip(stats.fps?.fps?.takeIf { it > 0f }?.roundToInt()?.toString() ?: "—", "fps")
            stats.powerDrawW?.let { StatChip(String.format(java.util.Locale.US, "%.1f", it), "W") }
            // "°C", not a bare "°" (which reads as Fahrenheit), as a small unit like "fps" and "W".
            // Eclipse: the same white / amber / red as its overlay panels, on screen beside it.
            stats.telemetry.cpuTempC?.let { StatChip("$it", "°C", if (st.eclipse || st.crimson) tempTone(it, st) else meterTempColor(it)) }
        }
        if (compact) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(start = if (st.eclipse) 18.dp else 16.dp, end = 12.dp, top = if (st.eclipse) 11.dp else 12.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                AppMark(size = 36.dp)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    FitText("QUICK ACCESS", titleStyle, modifier = if (st.eclipse) Modifier.trimTracking(17.sp, tracking).fitLine(st) else Modifier.fitLine(st))
                    Row(Modifier.shrinkToFit(), horizontalArrangement = Arrangement.spacedBy(6.dp)) { readouts() }
                }
            }
        } else {
            Row(
                modifier = Modifier.fillMaxWidth().padding(start = 18.dp, end = 14.dp, top = 14.dp, bottom = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                AppMark(size = 40.dp)
                Column(Modifier.weight(1f)) {
                    FitText(stringResource(R.string.qa_title), titleStyle)
                    Text(tabTitle(res, tab), style = metaStyle(12.sp), maxLines = 1)
                }
                readouts()
            }
        }
        // Tabs (L1 / R1 switch them on the controller).
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            KeyHint("L1")
            Row(
                modifier = Modifier
                    .weight(1f)
                    .clip(st.controlShape)
                    .background(st.well.copy(alpha = 0.6f))
                    .border(1.dp, st.hairline, st.controlShape)
                    .padding(3.dp),
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                tabs.forEachIndexed { i, t ->
                    val selectedTab = tab == t
                    // Compact: icons only, and the selected tab widens to carry its name (there is no room for
                    // five names side by side — "Overlay" was cut to "Overla").
                    val weight by animateFloatAsState(
                        targetValue = if (compact && selectedTab) (if (st.eclipse) SELECTED_TAB_WEIGHT_ECLIPSE else SELECTED_TAB_WEIGHT) else 1f,
                        animationSpec = tween(if (reduce) 0 else 180, easing = FastOutSlowInEasing),
                        label = "qaTabWeight",
                    )
                    TabButton(
                        icon = tabIcon(t),
                        label = if (compact) tabTitle(res, t) else tabShort(res, t),
                        selected = selectedTab,
                        showLabel = !compact || selectedTab,
                        modifier = Modifier.weight(weight),
                    ) { tabIndex = i; cursor = 0 }
                }
            }
            KeyHint("R1")
        }
        val listScroll = rememberScrollState()
        // The first and last rows scroll the list all the way (bringing a row "into view" can stop a few pixels
        // short, leaving the list neither at the top nor at the bottom).
        LaunchedEffect(cursor, items.size) {
            when (cursor) {
                0 -> listScroll.animateScrollTo(0)
                items.lastIndex -> listScroll.animateScrollTo(listScroll.maxValue)
            }
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .then(if (st.eclipse || st.crimson) Modifier.eclipseListFade(cursor < items.lastIndex && listScroll.hasMoreBelow()) else Modifier)
                    .verticalScroll(listScroll)
                    .padding(horizontal = if (st.eclipse) 9.dp else 14.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                items.forEachIndexed { i, item -> item.render(i == cursor) }
            }
            // "More below": fades the last rows into the panel, the chevron sits right above the Close button.
            ScrollMoreHint(
                // nothing more once the focus is on the last row, or the list is at its end
                more = cursor < items.lastIndex && listScroll.hasMoreBelow(),
                // inset past the panel's lit left edge, so the fade never cuts the accent line
                modifier = Modifier.padding(start = 3.dp),
                fadeColor = if (st.eclipse || st.crimson) null else lerp(st.screenBottom, Color.Black, 0.3f).copy(alpha = 0.97f),
                chevronAlignment = Alignment.BottomEnd,
                chevronPadding = PaddingValues(end = 42.dp, bottom = 2.dp),
                badge = false,
            )
        }
        // Footer: the applied-feedback line, then the controller legend + Close (touch).
        Column(
            modifier = Modifier.fillMaxWidth().padding(start = if (largeFont) 10.dp else 14.dp, end = if (largeFont) 10.dp else 14.dp, top = if (st.eclipse) 3.dp else 6.dp, bottom = if (st.eclipse) 10.dp else 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            val flashing = flash
            if (flashing != null) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(st.controlShape)
                        .background(st.good.copy(alpha = 0.10f))
                        .border(1.dp, st.good.copy(alpha = 0.4f), st.controlShape)
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Box(Modifier.size(7.dp).clip(CircleShape).background(st.good))
                    Text(flashing, style = bodyStyle(13.sp, st.ink, FontWeight.Medium), maxLines = 1)
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(if (largeFont) 6.dp else 12.dp)) {
                ButtonHint("A", st.good, stringResource(R.string.qa_hint_select))
                ButtonHint("B", st.hot, stringResource(R.string.qa_hint_close))
                // Compact: no room for the D-pad legend; the focus ring shows what ↑/↓ and ←/→ move.
                if (compact) {
                    Spacer(Modifier.weight(1f))
                } else {
                    Text(stringResource(R.string.qa_hint_dpad), style = metaStyle(12.sp), maxLines = 1, modifier = Modifier.weight(1f))
                }
                GhostButton(stringResource(R.string.qa_hint_close), onClose)
            }
        }
    }
    }
    }
}

/** How much wider the selected tab is than the others in the compact bar (room for its name). */
private const val SELECTED_TAB_WEIGHT = 2.5f

/** Eclipse's tabs are rounder, so the name needs a little more of the row. */
private const val SELECTED_TAB_WEIGHT_ECLIPSE = 3.2f

/** Eclipse's floating panel: its margin inside the window (room for the star) and its corner. */
private val ECLIPSE_PANEL_MARGIN = 6.dp
private val ECLIPSE_PANEL_CORNER = 26.dp

@Composable
private fun StatChip(value: String, unit: String?, color: Color = LocalPulseStyle.current.ink) {
    val st = LocalPulseStyle.current
    if (st.eclipse || st.crimson) {
        // Facts under the title, not boxes.
        Row(modifier = Modifier.padding(end = 6.dp)) {
            Text(value, style = numStyle(15.sp, color).copy(fontWeight = FontWeight.Medium), maxLines = 1, modifier = Modifier.alignByBaseline().fitLine(st))
            unit?.let {
                Spacer(Modifier.width(3.dp))
                Text(it, style = metaStyle(10.5.sp), modifier = Modifier.alignByBaseline(), maxLines = 1)
            }
        }
        return
    }
    Row(
        modifier = Modifier
            .clip(st.chipShape.let { androidx.compose.foundation.shape.RoundedCornerShape(6.dp) })
            .background(st.well.copy(alpha = 0.7f))
            .border(1.dp, st.hairline, androidx.compose.foundation.shape.RoundedCornerShape(6.dp))
            .padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.Bottom,
    ) {
        Text(value, style = numStyle(14.sp, color).copy(fontWeight = FontWeight.SemiBold))
        unit?.let {
            Spacer(Modifier.width(3.dp))
            Text(it, style = metaStyle(10.5.sp), modifier = Modifier.padding(bottom = 1.dp))
        }
    }
}

@Composable
private fun KeyHint(key: String) {
    val st = LocalPulseStyle.current
    Text(
        key,
        style = labelStyle(10.sp, st.inkDim, 0.04f),
        modifier = Modifier
            .clip(androidx.compose.foundation.shape.RoundedCornerShape(5.dp))
            .background(st.well.copy(alpha = 0.8f))
            .border(1.dp, st.hairline, androidx.compose.foundation.shape.RoundedCornerShape(5.dp))
            .padding(horizontal = 7.dp, vertical = 5.dp),
    )
}

@Composable
private fun ButtonHint(key: String, color: Color, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(
            Modifier
                .size(20.dp)
                .clip(CircleShape)
                .background(color.copy(alpha = 0.18f))
                .border(1.dp, color.copy(alpha = 0.7f), CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Text(key, style = bodyStyle(10.5.sp, color, FontWeight.Bold))
        }
        Text(label, style = metaStyle(12.sp, LocalPulseStyle.current.ink))
    }
}

@Composable
private fun TabButton(
    icon: ImageVector,
    label: String,
    selected: Boolean,
    showLabel: Boolean,
    modifier: Modifier,
    onClick: () -> Unit,
) {
    val st = LocalPulseStyle.current
    Column(
        modifier = modifier
            .clip(st.controlShape)
            .then(
                if (selected) {
                    Modifier
                        .background(Brush.verticalGradient(if (st.eclipse) listOf(st.accent.copy(alpha = 0.13f), st.accent.copy(alpha = 0.03f)) else listOf(st.accent.copy(alpha = 0.22f), st.accent.copy(alpha = 0.06f))))
                        .border(1.dp, st.accent.copy(alpha = 0.6f), st.controlShape)
                } else {
                    Modifier
                },
            )
            .clickable(onClick = onClick)
            .semantics { contentDescription = label }
            // A fixed height, so an icon-only tab lines up with the one that also shows its name.
            .height(48.dp)
            .padding(horizontal = 4.dp, vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterVertically),
    ) {
        Icon(icon, contentDescription = null, tint = if (selected) st.accent else st.inkDim, modifier = Modifier.size(16.dp))
        if (showLabel) {
            FitText(label, bodyStyle(11.sp, if (selected) st.accentBright else st.inkDim, FontWeight.SemiBold), minScale = FIT_MIN_SCALE / systemFontScale())
        }
    }
}

private fun tabIcon(tab: QuickAccessTab): ImageVector = when (tab) {
    QuickAccessTab.PERFORMANCE -> Icons.Rounded.MonitorHeart
    QuickAccessTab.FAN -> Icons.Rounded.Air
    QuickAccessTab.RGB -> Icons.Rounded.Lightbulb
    QuickAccessTab.OVERLAY -> Icons.Rounded.WebAsset
    QuickAccessTab.SYSTEM -> Icons.Rounded.LightMode
}

private fun tabShort(res: Resources, tab: QuickAccessTab): String = when (tab) {
    QuickAccessTab.PERFORMANCE -> res.getString(R.string.qa_tab_perf_short)
    QuickAccessTab.FAN -> res.getString(R.string.qa_tab_fan_short)
    QuickAccessTab.RGB -> res.getString(R.string.qa_tab_rgb_short)
    QuickAccessTab.OVERLAY -> res.getString(R.string.qa_tab_overlay_short)
    QuickAccessTab.SYSTEM -> res.getString(R.string.qa_tab_system_short)
}

// ---- Per-tab control lists (pure builders; each NavItem carries its render + controller actions) ----

private fun performanceItems(
    res: Resources,
    stats: OverlayStats,
    settings: AppSettings,
    perApp: PerAppConfig?,
    fpsOptions: List<Int>,
    sliderLocal: MutableMap<String, Int>,
    pendingScope: Int?,
    onPendingScope: (Int?) -> Unit,
    onFlash: (String) -> Unit,
    onAction: (QuickAccessAction) -> Unit,
): List<NavItem> {
    val perGame = settings.quickAccessPerGameScope
    val autoOn = if (perGame) QuickAccessPerApp.effectiveAutoTdpOn(perApp, settings.autoTdpDefaultEnabled)
    else settings.autoTdpDefaultEnabled
    val tier = if (perGame) QuickAccessPerApp.effectiveTier(perApp, settings.activeTierLabel)
    else PowerTier.entries.firstOrNull { it.label == settings.activeTierLabel }
    val selectedMode = when {
        autoOn -> 0
        tier != null -> 1 + PowerTier.entries.indexOf(tier)
        else -> -1
    }
    val items = mutableListOf<NavItem>()
    items += scopeNavItem(
        res = res,
        committedIndex = if (perGame) 0 else 1,
        pending = pendingScope,
        hasProfile = perApp != null,
        onPending = onPendingScope,
        onCommit = { i ->
            val toPerGame = i == 0
            if (toPerGame != perGame) {
                onAction(QuickAccessAction.SetScope(toPerGame))
                onFlash(
                    when {
                        toPerGame && perApp == null -> res.getString(R.string.qa_flash_profile_created)
                        toPerGame -> res.getString(R.string.qa_flash_editing_game)
                        perApp != null -> res.getString(R.string.qa_flash_profile_removed)
                        else -> res.getString(R.string.qa_flash_following_global)
                    },
                )
            }
            onPendingScope(null)
        },
    )
    val autoFps = if (perGame) QuickAccessPerApp.effectiveFps(perApp, settings.autoTdpFpsTarget) else settings.autoTdpFpsTarget
    val autoBias = if (perGame) QuickAccessPerApp.effectiveBias(perApp, settings.autoTdpBias) else settings.autoTdpBias
    val autoTag = if (selectedMode == 0) "${biasLabel(res, autoBias)} · ${if (autoFps <= 0) res.getString(R.string.tune_fps_max) else autoFps}" else res.getString(R.string.qa_autotdp_holds)
    items += modeRadioItem("AutoTDP", autoTag, selectedMode == 0) {
        if (!autoOn) onAction(QuickAccessAction.ToggleAutoTdp)
    }
    PowerTier.entries.forEachIndexed { i, t ->
        items += modeRadioItem(tierLabel(res, t), tierTagline(res, t), selectedMode == i + 1) { onAction(QuickAccessAction.SetTier(t)) }
    }
    val stockSelected = if (perGame) PerAppConfig.isAutoOff(perApp?.profileBinding) else !autoOn && tier == null
    items += modeRadioItem(
        res.getString(R.string.qa_stock),
        if (perGame) res.getString(R.string.qa_stock_game_sub) else res.getString(R.string.qa_stock_global_sub),
        stockSelected,
    ) { if (!stockSelected) onAction(QuickAccessAction.SetStockMode) }
    val autoTdpOwnsClocks = stats.autoTdp != null
    if (!autoOn && tier == PowerTier.CUSTOM && autoTdpOwnsClocks) {
        val pt = if (settings.powerTargetEnabled) settings.powerTargetPercent else 100
        items += lockedNavItem(res.getString(R.string.qa_power_target), "$pt%", AUTOTDP_OWNS_CLOCKS)
        stats.gpuCapKhz?.let { items += lockedNavItem(res.getString(R.string.qa_gpu_cap), "${it / 1000} MHz", AUTOTDP_OWNS_CLOCKS) }
    } else if (!autoOn && tier == PowerTier.CUSTOM) {
        val pt = if (settings.powerTargetEnabled) settings.powerTargetPercent else 100
        items += sliderNavItem(res.getString(R.string.qa_power_target), pt) { v ->
            onAction(QuickAccessAction.SetPowerTarget(v.coerceIn(QuickAccess.POWER_TARGET_MIN, QuickAccess.POWER_TARGET_MAX)))
        }
        val levels = stats.gpuLevels?.sorted()
        if (!levels.isNullOrEmpty()) {
            val cap = sliderLocal["gpucap"] ?: stats.gpuCapKhz ?: levels.last()
            val idx = levels.indices.minByOrNull { kotlin.math.abs(levels[it] - cap) } ?: levels.lastIndex
            items += stepperNavItem(res.getString(R.string.qa_gpu_cap), "${levels[idx] / 1000} MHz") { d ->
                val next = levels[(idx + d).coerceIn(0, levels.lastIndex)]
                if (next != levels[idx]) {
                    sliderLocal["gpucap"] = next
                    onAction(QuickAccessAction.SetGpuCap(next))
                }
            }
        }
    }
    if (autoOn) {
        val fps = if (perGame) QuickAccessPerApp.effectiveFps(perApp, settings.autoTdpFpsTarget) else settings.autoTdpFpsTarget
        items += chipNavItem(res.getString(R.string.tune_target), fpsOptions.map { if (it <= 0) res.getString(R.string.tune_fps_max) else it.toString() }, fpsOptions.indexOf(fps)) { i ->
            onAction(QuickAccessAction.SetFpsTarget(fpsOptions[i]))
        }
        val bias = if (perGame) QuickAccessPerApp.effectiveBias(perApp, settings.autoTdpBias) else settings.autoTdpBias
        items += chipNavItem(res.getString(R.string.tune_bias), AutoTdpBias.entries.map { biasLabel(res, it) }, AutoTdpBias.entries.indexOf(bias), filled = false) { i ->
            onAction(QuickAccessAction.SetBias(AutoTdpBias.entries[i]))
        }
        val park = if (perGame) QuickAccessPerApp.effectiveAggressivePark(perApp, settings.autoTdpAggressivePark) else settings.autoTdpAggressivePark
        items += toggleNavItem(res.getString(R.string.tune_aggressive_park), park) { onAction(QuickAccessAction.SetAggressivePark(!park)) }
    }
    return items
}

private fun fanItems(res: Resources, settings: AppSettings, onAction: (QuickAccessAction) -> Unit): List<NavItem> {
    val items = mutableListOf<NavItem>()
    val modes = FanController.MODES
    items += chipNavItem(res.getString(R.string.qa_fan_mode), modes.map { fanLabel(res, it.value) }, modes.indexOfFirst { it.value == settings.managedFanMode }) { i ->
        onAction(QuickAccessAction.SetFanMode(modes[i].value))
    }
    if (settings.managedFanMode == FanController.CUSTOM) {
        items += toggleNavItem(res.getString(R.string.qa_hold_target_temp), settings.fanSmartEnabled) { onAction(QuickAccessAction.SetFanSmart(!settings.fanSmartEnabled)) }
        if (settings.fanSmartEnabled) {
            items += stepperNavItem(res.getString(R.string.qa_target_temp), "${settings.fanTargetTempC}°C") { d ->
                onAction(QuickAccessAction.SetFanTargetTemp(settings.fanTargetTempC + d))
            }
        } else {
            items += stepperNavItem(res.getString(R.string.qa_curve_offset), fanBiasValue(settings.fanBias), res.getString(R.string.qa_curve_offset_sub)) { d ->
                val next = (settings.fanBias + d * 5)
                    .coerceIn(-com.kei.pulse.model.FanCurve.MAX_BIAS, com.kei.pulse.model.FanCurve.MAX_BIAS)
                if (next != settings.fanBias) onAction(QuickAccessAction.SetFanBias(next))
            }
        }
    }
    return items
}

private fun fanBiasValue(bias: Int): String = if (bias > 0) "+$bias" else "$bias"

private fun fanBiasLabel(res: Resources, bias: Int): String = when {
    bias > 0 -> res.getString(R.string.fan_offset_cooler_fmt, bias)
    bias < 0 -> res.getString(R.string.fan_offset_quieter_fmt, bias)
    else -> "0"
}

private fun lightingItems(res: Resources, settings: AppSettings, onAction: (QuickAccessAction) -> Unit): List<NavItem> {
    val items = mutableListOf<NavItem>()
    items += chipNavItem(res.getString(R.string.qa_rgb_mode), RgbMode.entries.map { rgbLabel(res, it) }, RgbMode.entries.indexOf(settings.rgbMode)) { i ->
        onAction(QuickAccessAction.SetRgbMode(RgbMode.entries[i]))
    }
    if (settings.rgbMode == RgbMode.MANUAL) {
        items += swatchNavItem(RGB_SWATCHES, settings.rgbManualLeftColor) { c -> onAction(QuickAccessAction.SetRgbColor(c)) }
    }
    return items
}

private fun overlayItems(res: Resources, settings: AppSettings, onAction: (QuickAccessAction) -> Unit): List<NavItem> = buildList {
    add(toggleNavItem(res.getString(R.string.qa_show_overlay), settings.overlayEnabled) { onAction(QuickAccessAction.SetOverlayEnabled(!settings.overlayEnabled)) })
    add(chipNavItem(res.getString(R.string.qa_layout), OverlayPreset.entries.map { presetLabel(res, it) }, OverlayPreset.entries.indexOf(settings.overlayPreset)) { i ->
        onAction(QuickAccessAction.SetOverlayPreset(OverlayPreset.entries[i]))
    })
    val preset = settings.overlayPreset
    if (OverlayScale.appliesTo(preset)) {
        val size = OverlayScale.of(settings, preset)
        add(stepperNavItem(res.getString(R.string.qa_size), "$size%") { d ->
            val next = OverlayScale.stepped(size, d)
            if (next != size) onAction(QuickAccessAction.SetOverlayScale(preset, next))
        })
    }
}

private fun systemItems(
    res: Resources,
    stats: OverlayStats,
    local: MutableMap<String, Int>,
    onAction: (QuickAccessAction) -> Unit,
): List<NavItem> = buildList {
    val bri = local["bri"] ?: stats.brightnessPercent ?: 50
    add(sliderNavItem(res.getString(R.string.qa_brightness), bri) { v -> local["bri"] = v; onAction(QuickAccessAction.SetBrightness(v)) })
    val vol = local["vol"] ?: stats.volumePercent ?: 50
    add(sliderNavItem(res.getString(R.string.qa_volume), vol) { v -> local["vol"] = v; onAction(QuickAccessAction.SetVolume(v)) })
}

// ---- NavItem builders: a segmented selector adjusts with D-pad ←/→; modes/toggles activate with A. ----

private fun modeRadioItem(label: String, tagline: String, selected: Boolean, onSelect: () -> Unit) = NavItem(
    render = { focused -> QaFocusRow(focused) { QaModeRow(label, tagline, selected, onSelect) } },
    onActivate = onSelect,
    holdsSelection = selected,
)

/**
 * The "PROFILE: Per-Game | Global" control. Unlike [chipNavItem], ←/→ only moves a PENDING highlight and the
 * switch happens on A (or a direct tap — touch is deliberate, no browse hazard): committing Global DELETES the
 * game's per-app profile, and a destructive edit must never fire from D-pad browsing (the bias=SMOOTH incident
 * class). While pending differs from committed, a hint line spells out exactly what A will do.
 */
private fun scopeNavItem(
    res: Resources,
    committedIndex: Int,
    pending: Int?,
    hasProfile: Boolean,
    onPending: (Int?) -> Unit,
    onCommit: (Int) -> Unit,
): NavItem {
    val options = listOf(res.getString(R.string.qa_scope_per_game), res.getString(R.string.qa_scope_global))
    val shown = pending ?: committedIndex
    val dirty = pending != null && pending != committedIndex
    fun moveTo(target: Int) = onPending(if (target == committedIndex) null else target)
    return NavItem(
        render = { focused ->
            QaFocusRow(focused) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    QaSegmentedRow(res.getString(R.string.qa_scope_profile), options, shown) { i -> onCommit(i) }
                    if (dirty) {
                        Text(
                            if (shown == 1 && hasProfile) {
                                res.getString(R.string.qa_scope_apply_remove)
                            } else if (shown == 0) {
                                res.getString(R.string.qa_scope_apply_create)
                            } else {
                                res.getString(R.string.qa_scope_apply)
                            },
                            color = MaterialTheme.colorScheme.primary,
                            fontSize = 10.sp,
                        )
                    }
                }
            }
        },
        onActivate = { if (dirty) onCommit(shown) },
        onLeft = { moveTo((shown - 1).coerceAtLeast(0)) },
        onRight = { moveTo((shown + 1).coerceAtMost(options.size - 1)) },
    )
}

private fun chipNavItem(label: String, options: List<String>, selectedIndex: Int, filled: Boolean = true, onPick: (Int) -> Unit) = NavItem(
    render = { focused -> QaFocusRow(focused) { QaSegmentedRow(label, options, selectedIndex, filled, onPick) } },
    // A is reserved for modes/toggles/buttons; a segmented selector is adjusted with D-pad LEFT/RIGHT. Touch
    // still taps a chip directly.
    onActivate = {},
    // No-op at the edges (don't re-dispatch the same value, which would re-fire a DataStore write + device
    // apply on every press at the boundary); an unselected row (-1) lands on the first option once.
    onLeft = { if (selectedIndex > 0) onPick(selectedIndex - 1) else if (selectedIndex < 0 && options.isNotEmpty()) onPick(0) },
    onRight = { if (selectedIndex in 0 until options.size - 1) onPick(selectedIndex + 1) else if (selectedIndex < 0 && options.isNotEmpty()) onPick(0) },
)

private fun toggleNavItem(label: String, checked: Boolean, onToggle: () -> Unit) = NavItem(
    render = { focused -> QaFocusRow(focused) { QaToggleRow(label, checked) { onToggle() } } },
    onActivate = onToggle,
    onLeft = onToggle,
    onRight = onToggle,
)

/** A row that shows a value but cannot be changed right now, with the reason underneath. No actions. */
private fun lockedNavItem(label: String, value: String, note: String) = NavItem(
    render = { focused ->
        QaFocusRow(focused) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(label, style = bodyStyle(15.sp, QaColors.Muted, FontWeight.Medium), modifier = Modifier.weight(1f))
                    Text(value, style = bodyStyle(15.sp, QaColors.Muted, FontWeight.SemiBold))
                }
                Text(note, style = metaStyle(11.5.sp))
            }
        }
    },
)

private const val AUTOTDP_OWNS_CLOCKS = "AutoTDP is managing clocks"

/** How long an optimistic slider/stepper value may wait for the device readback before it is dropped. */
private const val OPTIMISTIC_HOLD_MS = 3_000L

private fun stepperNavItem(label: String, value: String, caption: String? = null, onStep: (Int) -> Unit) = NavItem(
    render = { focused -> QaFocusRow(focused) { QaStepperRow(label, value, caption) { onStep(it) } } },
    onLeft = { onStep(-1) },
    onRight = { onStep(1) },
)

private fun swatchNavItem(colors: List<Int>, selected: Int, onPick: (Int) -> Unit): NavItem {
    val idx = colors.indexOfFirst { (it or 0xFF000000.toInt()) == (selected or 0xFF000000.toInt()) }.coerceAtLeast(0)
    return NavItem(
        render = { focused -> QaFocusRow(focused) { ColorSwatchRow(colors, selected, onPick) } },
        onLeft = { onPick(colors[(idx - 1).coerceAtLeast(0)]) },
        onRight = { onPick(colors[(idx + 1).coerceAtMost(colors.size - 1)]) },
    )
}

private fun sliderNavItem(label: String, percent: Int, step: Int = 5, onSet: (Int) -> Unit) = NavItem(
    render = { focused -> QaFocusRow(focused) { QaSlider(label, percent, onSet) } },
    onLeft = { onSet((percent - step).coerceIn(0, 100)) },
    onRight = { onSet((percent + step).coerceIn(0, 100)) },
)

// ---- Slider (controller ←/→ in 5% steps + tap-to-set; the % readout updates optimistically) ----

@Composable
private fun QaSlider(label: String, percent: Int, onSet: (Int) -> Unit) {
    val accent = MaterialTheme.colorScheme.primary
    val onSetState = rememberUpdatedState(onSet) // pointerInput captures once — read the latest via state
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(label, style = bodyStyle(15.sp, QaColors.Text, FontWeight.Medium), modifier = Modifier.weight(1f))
            Text("$percent%", style = numStyle(15.sp, accent).copy(fontWeight = FontWeight.SemiBold))
        }
        val s = LocalPulseStyle.current
        if (s.eclipse || s.crimson) {
            Canvas(
                Modifier
                    .fillMaxWidth()
                    .height(16.dp)
                    .pointerInput(Unit) {
                        detectTapGestures { offset -> onSetState.value((offset.x / size.width * 100f).roundToInt().coerceIn(0, 100)) }
                    },
            ) {
                if (s.crimson) {
                    val h = 7.dp.toPx()
                    translate(0f, (size.height - h) / 2) { inset(0f, 0f, 0f, size.height - h) { drawTicks(percent / 100f) } }
                } else {
                    drawEclipseLine(percent / 100f, beadScale = 1.1f, light = s.accentBright)
                }
            }
            return@Column
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(10.dp)
                .clip(RoundedCornerShape(5.dp))
                .background(QaColors.TrackBg)
                .pointerInput(Unit) {
                    detectTapGestures { offset ->
                        onSetState.value((offset.x / size.width * 100f).roundToInt().coerceIn(0, 100))
                    }
                },
        ) {
            Box(
                Modifier
                    .fillMaxHeight()
                    .fillMaxWidth((percent.coerceIn(0, 100)) / 100f)
                    .background(
                        Brush.horizontalGradient(listOf(accent.copy(alpha = 0.55f), accent)),
                        RoundedCornerShape(5.dp),
                    ),
            )
        }
    }
}

private val RGB_SWATCHES = listOf(
    0xFFFF3B30, 0xFFFF9500, 0xFFFFCC00, 0xFF34C759, 0xFF32ADE6, 0xFF5856D6, 0xFFFF2D55, 0xFFFFFFFF,
).map { it.toInt() }

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ColorSwatchRow(colors: List<Int>, selected: Int, onPick: (Int) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(stringResource(R.string.qa_color_label), style = labelStyle(10.sp, QaColors.Muted, 0.14f))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            colors.forEach { c ->
                val isSel = (c or 0xFF000000.toInt()) == (selected or 0xFF000000.toInt())
                Box(
                    modifier = Modifier
                        .size(26.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(Color(c))
                        .border(if (isSel) 2.dp else 1.dp, if (isSel) QaColors.Text else QaColors.Outline, RoundedCornerShape(6.dp))
                        .clickable { onPick(c) },
                )
            }
        }
    }
}

private fun tabTitle(res: Resources, tab: QuickAccessTab): String = when (tab) {
    QuickAccessTab.PERFORMANCE -> res.getString(R.string.qa_tab_perf)
    QuickAccessTab.FAN -> res.getString(R.string.qa_tab_fan)
    QuickAccessTab.RGB -> res.getString(R.string.qa_tab_rgb)
    QuickAccessTab.OVERLAY -> res.getString(R.string.qa_tab_overlay)
    QuickAccessTab.SYSTEM -> res.getString(R.string.qa_tab_system)
}

private fun biasLabel(res: Resources, b: AutoTdpBias): String = when (b) {
    AutoTdpBias.EFFICIENT -> res.getString(R.string.bias_efficient)
    AutoTdpBias.BALANCED -> res.getString(R.string.bias_balanced)
    AutoTdpBias.SMOOTH -> res.getString(R.string.bias_smooth)
}

private fun tierLabel(res: Resources, t: PowerTier): String = when (t) {
    PowerTier.MAX -> res.getString(R.string.tier_max)
    PowerTier.BALANCED -> res.getString(R.string.tier_balanced)
    PowerTier.POWER_SAVING -> res.getString(R.string.tier_power_saving)
    PowerTier.CUSTOM -> res.getString(R.string.tier_custom)
}

private fun tierTagline(res: Resources, t: PowerTier): String = when (t) {
    PowerTier.MAX -> res.getString(R.string.tier_max_tagline)
    PowerTier.BALANCED -> res.getString(R.string.tier_balanced_tagline)
    PowerTier.POWER_SAVING -> res.getString(R.string.tier_power_saving_tagline)
    PowerTier.CUSTOM -> res.getString(R.string.tier_custom_tagline)
}

private fun fanLabel(res: Resources, mode: Int): String = when (mode) {
    FanController.SILENT -> res.getString(R.string.fan_mode_silent)
    FanController.SMART -> if (FanController.hardware.hasVendorModes) res.getString(R.string.fan_mode_smart) else res.getString(R.string.fan_mode_ayaneo)
    FanController.SPORT -> res.getString(R.string.fan_mode_sport)
    FanController.CUSTOM -> res.getString(R.string.fan_mode_custom)
    else -> FanController.labelFor(mode)
}

private fun rgbLabel(res: Resources, mode: RgbMode): String = when (mode) {
    RgbMode.OFF -> res.getString(R.string.rgb_mode_off)
    RgbMode.BATTERY -> res.getString(R.string.rgb_mode_battery)
    RgbMode.HEAT -> res.getString(R.string.rgb_mode_heat)
    RgbMode.MANUAL -> res.getString(R.string.rgb_mode_manual)
}

private fun presetLabel(res: Resources, preset: OverlayPreset): String = when (preset) {
    OverlayPreset.COMPACT -> res.getString(R.string.overlay_preset_compact)
    OverlayPreset.DETAILED -> res.getString(R.string.overlay_preset_detailed)
    OverlayPreset.FULL -> res.getString(R.string.overlay_preset_full)
}

private fun onOff(res: Resources, enabled: Boolean): String =
    res.getString(if (enabled) R.string.qa_state_on else R.string.qa_state_off)

private fun flashLabel(res: Resources, a: QuickAccessAction): String? = when (a) {
    QuickAccessAction.ToggleAutoTdp -> res.getString(R.string.qa_flash_mode_fmt, "AutoTDP")
    is QuickAccessAction.SetTier -> res.getString(R.string.qa_flash_mode_fmt, tierLabel(res, a.tier))
    QuickAccessAction.SetStockMode -> res.getString(R.string.qa_flash_mode_fmt, res.getString(R.string.qa_stock))
    is QuickAccessAction.SetFpsTarget -> res.getString(R.string.qa_flash_fps_fmt, a.fps)
    is QuickAccessAction.SetBias -> res.getString(R.string.qa_flash_bias_fmt, biasLabel(res, a.bias))
    is QuickAccessAction.SetAggressivePark -> res.getString(R.string.qa_flash_park_fmt, onOff(res, a.enabled))
    is QuickAccessAction.SetFanMode -> res.getString(R.string.qa_flash_fan_fmt, fanLabel(res, a.mode))
    is QuickAccessAction.SetFanSmart -> res.getString(R.string.qa_flash_hold_temp_fmt, onOff(res, a.enabled))
    is QuickAccessAction.SetFanTargetTemp -> res.getString(R.string.qa_flash_target_temp_fmt, a.tempC)
    is QuickAccessAction.SetFanBias -> res.getString(R.string.qa_flash_curve_offset_fmt, fanBiasLabel(res, a.bias))
    is QuickAccessAction.SetPowerTarget -> res.getString(R.string.qa_flash_power_target_fmt, a.percent)
    is QuickAccessAction.SetGpuCap -> res.getString(R.string.qa_flash_gpu_cap_fmt, a.freqKhz / 1000)
    is QuickAccessAction.SetRgbMode -> res.getString(R.string.qa_flash_rgb_fmt, rgbLabel(res, a.mode))
    is QuickAccessAction.SetRgbColor -> res.getString(R.string.qa_flash_color_applied)
    is QuickAccessAction.SetOverlayEnabled -> res.getString(R.string.qa_flash_overlay_toggle_fmt, onOff(res, a.enabled))
    is QuickAccessAction.SetOverlayPreset -> res.getString(R.string.qa_flash_overlay_preset_fmt, presetLabel(res, a.preset))
    is QuickAccessAction.SetOverlayScale -> res.getString(R.string.qa_flash_overlay_size_fmt, presetLabel(res, a.preset), a.percent)
    is QuickAccessAction.SetBrightness, is QuickAccessAction.SetVolume -> null
    is QuickAccessAction.SetScope -> null
}
