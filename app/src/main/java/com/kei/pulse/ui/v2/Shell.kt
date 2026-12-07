package com.kei.pulse.ui.v2

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.SportsEsports
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kei.pulse.R
import com.kei.pulse.ui.theme.CardForm
import com.kei.pulse.ui.theme.HudBackground
import com.kei.pulse.ui.theme.LocalPulseStyle

/** The top-level screens on the 2.0 side rail. */
enum class NavDest(val label: String) { TUNE("Tune"), GAMES("Games"), SETTINGS("Settings"), DEVICE("Device") }

@Composable
fun NavDest.localizedLabel(): String = when (this) {
    NavDest.TUNE -> stringResource(R.string.nav_tune)
    NavDest.GAMES -> stringResource(R.string.nav_games)
    NavDest.SETTINGS -> stringResource(R.string.nav_settings)
    NavDest.DEVICE -> stringResource(R.string.nav_device)
}

/**
 * The 2.0 app frame: the theme's animated background, the side rail (Tune / Games / Settings / Device, the PULSE
 * mark and the PServer link state) and the screen's content to its right. [badges]: rail items that show "NEW".
 */
@Composable
fun PulseShell(
    selected: NavDest,
    onNavigate: (NavDest) -> Unit,
    linked: Boolean,
    /** Shown low on the rail, above the link state (Tune puts the battery there). */
    railFooter: (@Composable () -> Unit)? = null,
    badges: Set<NavDest> = emptySet(),
    content: @Composable () -> Unit,
) {
    HudBackground(modifier = Modifier.fillMaxSize()) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val compact = maxWidth < 600.dp
            val style = LocalPulseStyle.current
            if (style.eclipse && selected != NavDest.TUNE) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(Brush.verticalGradient(0f to Color.Black.copy(alpha = 0.66f), 0.17f to Color.Black.copy(alpha = 0.64f), 0.36f to Color.Black.copy(alpha = 0.48f), 1f to Color.Black.copy(alpha = 0.48f))),
                )
            }
            if (style.crimson && selected != NavDest.TUNE) {
                // The other pages put text straight on the picture: the ground is dimmed as much as the sky.
                Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to Color.Black.copy(alpha = 0.58f), 0.2f to Color.Black.copy(alpha = 0.62f), 1f to Color.Black.copy(alpha = 0.64f))))
            }
            Row(Modifier.fillMaxSize().systemBarsPadding()) {
                NavRail(selected, onNavigate, linked, width = if (compact) 72.dp else 92.dp, footer = railFooter, badges = badges)
                Box(Modifier.weight(1f).fillMaxHeight()) { PadRevealMargins(content) }
            }
        }
    }
}

/**
 * The three pages inside ONE app frame. Only the content to the right of the rail changes, so the rail, its
 * battery and the background stay put. Each page used to draw its own frame: picking Games threw away the rail
 * button just pressed, focus was lost and the next D-pad press started again from Tune (Portal, 2026-11-25),
 * and the battery showed on Tune only.
 */
@Composable
fun PulsePages(
    selected: NavDest,
    onNavigate: (NavDest) -> Unit,
    linked: Boolean,
    railFooter: (@Composable () -> Unit)? = null,
    tune: @Composable () -> Unit,
    games: @Composable () -> Unit,
    settings: @Composable () -> Unit,
    device: @Composable () -> Unit = {},
    badges: Set<NavDest> = emptySet(),
) {
    PulseShell(selected, onNavigate, linked, railFooter, badges) {
        when (selected) {
            NavDest.TUNE -> tune()
            NavDest.GAMES -> games()
            NavDest.SETTINGS -> settings()
            NavDest.DEVICE -> device()
        }
    }
}

/**
 * The rail fits ANY screen height. Its items are laid out at the boards' spacing first; when that is taller than the
 * screen (the Odin 3 / Portal with the status bar showing leaves ~444 dp for four items, the battery and the link
 * state), the rail redraws once with tighter spacing ([RailSpacing.COMPACT]); and if even that can't fit (a large
 * Android font size), the rail scrolls rather than cutting anything off. The battery and link state stay at the foot.
 */
@Composable
private fun NavRail(
    selected: NavDest,
    onNavigate: (NavDest) -> Unit,
    linked: Boolean,
    width: Dp,
    footer: (@Composable () -> Unit)?,
    badges: Set<NavDest>,
) {
    val s = LocalPulseStyle.current
    val bars = androidx.compose.foundation.layout.WindowInsets.systemBars
    val density = androidx.compose.ui.platform.LocalDensity.current
    BoxWithConstraints(
        modifier = Modifier
            .width(width)
            .fillMaxHeight()
            // The panel runs on behind the status and gesture bars: ending at them left hard dark edges on the picture themes.
            .drawBehind {
                val top = -bars.getTop(density).toFloat()
                val bottom = size.height + bars.getBottom(density)
                drawRect(s.screenBottom.copy(alpha = if (s.eclipse) 0.72f else 0.55f), Offset(0f, top), androidx.compose.ui.geometry.Size(size.width, bottom - top))
                drawLine(s.hairline, Offset(size.width - 1f, top), Offset(size.width - 1f, bottom), 1.dp.toPx())
            },
    ) {
        val viewport = maxHeight
        // The rail's own text stops growing at 1.3: past that (the Odin 3 and Portal offer 1.5) its four items and the
        // battery no longer fit the screen's height, and the link state at its foot was cut off (2026-12-02).
        CappedTextScale {
        Box(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
            RailStack(viewport) { sp ->
                Column(
                    Modifier.padding(top = sp.edge),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    AppMark(sp.mark)
                    Spacer(Modifier.height(sp.afterMark))
                    Column(verticalArrangement = Arrangement.spacedBy(sp.gap), horizontalAlignment = Alignment.CenterHorizontally) {
                        NavDest.entries.forEach { dest ->
                            RailItem(dest, dest == selected, width - 20.dp, sp.itemPad, dest in badges) { onNavigate(dest) }
                        }
                    }
                }
                Column(
                    Modifier.padding(bottom = sp.edge),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    if (footer != null) {
                        footer()
                        Spacer(Modifier.height(sp.edge))
                    }
                    Box(
                        Modifier
                            .size(8.dp)
                            .background(if (linked) s.good else s.hot, CircleShape),
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        stringResource(if (linked) R.string.status_linked else R.string.status_no_link),
                        style = labelStyle(10.sp, s.inkDim, 0.16f),
                    )
                }
            }
        }
        }
    }
}

/** The rail's two spacings: the boards' own, and a tighter one for short screens. */
private enum class RailSpacing(val edge: Dp, val mark: Dp, val afterMark: Dp, val gap: Dp, val itemPad: Dp) {
    BOARD(edge = 16.dp, mark = 56.dp, afterMark = 22.dp, gap = 10.dp, itemPad = 12.dp),
    COMPACT(edge = 10.dp, mark = 46.dp, afterMark = 12.dp, gap = 4.dp, itemPad = 9.dp),
}

/** Least room kept between the last rail item and the battery. */
private val RAIL_MIN_GAP = 12.dp

/**
 * Lays out the rail's two blocks (items at the top, battery + link state at the foot) in [viewport]: the top block at
 * the top, the foot block at the bottom. When the two don't fit at the board spacing it switches to the compact one
 * (one extra frame, at most once per screen size); past that its height grows and the parent scrolls.
 */
@Composable
private fun RailStack(viewport: Dp, content: @Composable (RailSpacing) -> Unit) {
    var spacing by remember(viewport) { mutableStateOf(RailSpacing.BOARD) }
    Layout(content = { content(spacing) }) { measurables, constraints ->
        val loose = Constraints(maxWidth = constraints.maxWidth)
        val top = measurables[0].measure(loose)
        val foot = measurables[1].measure(loose)
        val vp = viewport.roundToPx()
        val needed = top.height + foot.height + RAIL_MIN_GAP.roundToPx()
        if (spacing == RailSpacing.BOARD && needed > vp) spacing = RailSpacing.COMPACT
        val h = maxOf(vp, needed)
        val w = constraints.maxWidth
        layout(w, h) {
            top.placeRelative((w - top.width) / 2, 0)
            foot.placeRelative((w - foot.width) / 2, h - foot.height)
        }
    }
}

/** The app mark in Crimson: its light and shade kept, its teal turned to ember. */
private val EmberMark = ColorFilter.colorMatrix(
    ColorMatrix(floatArrayOf(.45f, .75f, .25f, 0f, 0f, .10f, .42f, .10f, 0f, 0f, .06f, .18f, .06f, 0f, 0f, 0f, 0f, 0f, 1f, 0f)),
)

/** The PULSE app mark: the launcher icon's two layers, in the theme's control shape. */
@Composable
fun AppMark(size: Dp = 56.dp) {
    val s = LocalPulseStyle.current
    val shape = if (s.eclipse) CircleShape else s.controlShape
    Box(
        modifier = Modifier
            .size(size)
            .clip(shape)
            .border(1.dp, s.accent.copy(alpha = 0.45f), shape),
        contentAlignment = Alignment.Center,
    ) {
        if (s.eclipse || s.crimson) {
            // Eclipse: the mark in silver on black. Crimson: in ember.
            Box(Modifier.fillMaxSize().background(Color.Black))
        } else {
            Image(painterResource(R.drawable.ic_launcher_background), contentDescription = null, modifier = Modifier.fillMaxSize())
        }
        Image(
            painterResource(R.drawable.ic_pulse_foreground),
            contentDescription = "PULSE",
            colorFilter = when {
                s.eclipse -> ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(0f) })
                s.crimson -> EmberMark
                else -> null
            },
            modifier = Modifier.size(size * 1.5f),
        )
    }
}

@Composable
private fun RailItem(dest: NavDest, selected: Boolean, width: Dp, padV: Dp, badge: Boolean, onClick: () -> Unit) {
    val s = LocalPulseStyle.current
    val shape = s.controlShape
    Box(
        Modifier
            .width(width + 10.dp)
            .drawBehind {
                if (selected) {
                    // The accent edge indicator at the rail's left.
                    drawRect(s.accent, Offset(-10.dp.toPx(), size.height * 0.3f), androidx.compose.ui.geometry.Size(3.dp.toPx(), size.height * 0.4f))
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier
                .width(width)
                .pulseFocusRing(shape)
                .clip(shape)
                .then(
                    if (selected) {
                        Modifier
                            .background(Brush.verticalGradient(if (s.eclipse) listOf(Color.White.copy(alpha = 0.07f), Color.White.copy(alpha = 0.02f)) else listOf(s.accent.copy(alpha = 0.16f), s.accent.copy(alpha = 0.05f))))
                            .border(1.dp, s.accent.copy(alpha = 0.55f), shape)
                    } else {
                        Modifier
                    },
                )
                .selectable(selected = selected, role = Role.Tab, onClick = onClick)
                .padding(vertical = padV),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            val tint = if (selected) s.accent else s.inkDim
            when (dest) {
                NavDest.TUNE -> PulseWaveGlyph(tint, Modifier.size(20.dp))
                NavDest.GAMES -> Icon(Icons.Rounded.SportsEsports, null, tint = tint, modifier = Modifier.size(20.dp))
                NavDest.SETTINGS -> Icon(Icons.Rounded.Settings, null, tint = tint, modifier = Modifier.size(20.dp))
                NavDest.DEVICE -> Icon(Icons.Rounded.Memory, null, tint = tint, modifier = Modifier.size(20.dp))
            }
            // One line, shrunk a little if it must: at Android's largest text (1.5 on the Odin 3) "Settings" broke as
            // "Setting" / "s" (2026-12-02).
            FitText(
                dest.localizedLabel(),
                bodyStyle(12.5.sp, if (selected) s.accentBright else s.inkDim, FontWeight.SemiBold),
                modifier = Modifier.padding(horizontal = 4.dp),
            )
        }
        if (badge) NewBadge(Modifier.align(Alignment.TopEnd).padding(top = 2.dp, end = 4.dp))
    }
}

/** The small "NEW" tag on a rail item the user hasn't opened yet. */
@Composable
private fun NewBadge(modifier: Modifier = Modifier) {
    val s = LocalPulseStyle.current
    Text(
        stringResource(R.string.badge_new),
        style = labelStyle(7.5.sp, s.screenBottom, 0.12f),
        modifier = modifier
            .clip(s.chipShape)
            .background(s.accent)
            .padding(horizontal = 4.dp, vertical = 1.dp),
    )
}

/**
 * A screen's title block: "Tune" (Ronin: "/ TUNE", Ad Astra: "TUNE") over the device line
 * ("ODIN 3 · DRAGONWING Q8"), with the small accent rule the boards draw before it.
 */
@Composable
fun ScreenTitle(title: String, subtitle: String?, modifier: Modifier = Modifier) {
    val s = LocalPulseStyle.current
    Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (s.labelMark == com.kei.pulse.ui.theme.LabelMark.SLASH) {
                Text("/ ", style = numStyle(30.sp, s.accent))
            }
            Text(
                if (s.capsTitles) title.uppercase() else title,
                style = numStyle(30.sp, s.ink).copy(
                    fontFamily = s.title,
                    fontWeight = s.titleWeight,
                    letterSpacing = if (s.capsTitles) androidx.compose.ui.unit.TextUnit(if (s.eclipse) 0.26f else 0.06f, androidx.compose.ui.unit.TextUnitType.Em) else androidx.compose.ui.unit.TextUnit.Unspecified,
                ),
                maxLines = 1,
                modifier = if (s.eclipse) Modifier.trimTracking(30.sp, 0.26f).fitLine(s) else Modifier.fitLine(s),
            )
        }
        if (subtitle != null) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (s.cardForm != CardForm.GLASS && !s.eclipse && !s.crimson) {
                    Box(
                        Modifier
                            .size(width = 26.dp, height = 2.dp)
                            .background(Brush.horizontalGradient(listOf(s.accent, Color.Transparent)), RoundedCornerShape(1.dp)),
                    )
                    Spacer(Modifier.width(10.dp))
                }
                Text(subtitle.uppercase(), style = labelStyle(10.5.sp, s.inkDim, 0.2f), maxLines = 1, modifier = Modifier.fitLine(s))
            }
        }
    }
}

/** Header chip with the PULSE master switch ("PULSE ◯"). */
@Composable
fun MasterSwitchChip(enabled: Boolean, onChange: (Boolean) -> Unit) {
    val s = LocalPulseStyle.current
    Row(
        modifier = Modifier
            .height(44.dp)
            .pulseFocusRing(s.controlShape)
            .clip(s.controlShape)
            .background(
                Brush.radialGradient(
                    if (s.eclipse) listOf(Color.Black.copy(alpha = 0.55f), Color.Black.copy(alpha = 0.55f)) else listOf(s.accent.copy(alpha = if (enabled) 0.2f else 0.06f), s.cardBottom.copy(alpha = 0.8f)),
                    center = Offset(60f, 120f), radius = 260f,
                ),
            )
            .border(1.dp, if (enabled) s.accent.copy(alpha = 0.55f) else s.hairline, s.controlShape)
            .clickable(role = Role.Switch) { onChange(!enabled) }
            .padding(start = 16.dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("PULSE", style = if (s.eclipse) labelStyle(14.sp, s.ink, 0.30f).copy(fontWeight = FontWeight.Normal) else labelStyle(12.sp, if (enabled) s.accentBright else s.inkDim, 0.24f))
        PulseSwitch(checked = enabled, onCheckedChange = null)
    }
}

/**
 * The battery on the rail: a small cell glyph, the percent and the time left (or "charging") stacked to fit the
 * rail. It used to be a header chip, which pushed the PULSE switch onto its own line in themes with wide labels.
 */
@Composable
fun RailBattery(percent: Int?, minutesLeft: Int?, charging: Boolean) {
    val s = LocalPulseStyle.current
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Box(
            Modifier
                .size(width = 24.dp, height = 12.dp)
                .border(1.2.dp, s.inkDim, RoundedCornerShape(2.5.dp))
                .padding(2.dp),
        ) {
            val f = ((percent ?: 0) / 100f).coerceIn(0f, 1f)
            Box(
                Modifier
                    .fillMaxHeight()
                    .fillMaxWidth(f)
                    .background(if ((percent ?: 100) <= 15) s.hot else s.good, RoundedCornerShape(1.dp)),
            )
        }
        Text(percent?.let { "$it%" } ?: "—", style = numStyle(15.sp).copy(fontWeight = FontWeight.SemiBold), maxLines = 1)
        // Always a line here, so the rail doesn't shift when the time-left arrives (it waits for a few seconds of
        // readings, see TimeLeftDisplay.MIN_SAMPLES).
        val tail = when {
            charging -> "charging"
            minutesLeft != null -> if (minutesLeft >= 60) "${minutesLeft / 60}h ${"%02d".format(minutesLeft % 60)}m" else "${minutesLeft}m"
            else -> "—"
        }
        FitText(tail, metaStyle(11.sp))
    }
}

fun formatMinutes(min: Int): String = if (min >= 60) "${min / 60} h ${"%02d".format(min % 60)} m" else "$min m"
