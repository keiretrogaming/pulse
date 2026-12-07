package com.kei.pulse.ui.v2

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AllInclusive
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.MonitorHeart
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.PlayCircleOutline
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.ViewSidebar
import androidx.compose.material.icons.rounded.WebAsset
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.compose.ui.res.stringResource
import com.kei.pulse.R
import com.kei.pulse.data.FpsReader
import com.kei.pulse.data.TelemetrySnapshot
import com.kei.pulse.model.OverlayElement
import com.kei.pulse.model.OverlayPreset
import com.kei.pulse.model.PulseThemeId
import com.kei.pulse.overlay.AutoTdpReadout
import com.kei.pulse.overlay.ClusterReadout
import com.kei.pulse.overlay.OverlayBody
import com.kei.pulse.overlay.OverlayConfig
import com.kei.pulse.overlay.OverlayStats
import com.kei.pulse.ui.theme.LocalPulseStyle
import com.kei.pulse.ui.theme.pulseStyleFor

/**
 * The Settings pages (the left-hand list). Five, each holding several sections: twelve pages of one or two
 * controls each made every setting a trip into a sub-menu.
 */
enum class SettingsCategory(val title: String, val blurb: String) {
    GENERAL("General", "The master switch, startup, sleep and the Quick Settings tile."),
    PROFILES("Profiles", "Per-game profiles and your saved clock setups."),
    OVERLAY("Overlay & Quick Access", "Live stats over your games, and the in-game Quick Access bar."),
    APPEARANCE("Appearance", "Theme and joystick lighting."),
    DIAGNOSTICS("Diagnostics & About", "Logs for reporting a problem, the version and supported devices."),
}

@Composable
fun SettingsCategory.localizedTitle(): String = when (this) {
    SettingsCategory.GENERAL -> stringResource(R.string.settings_cat_general_title)
    SettingsCategory.PROFILES -> stringResource(R.string.settings_cat_profiles_title)
    SettingsCategory.OVERLAY -> stringResource(R.string.settings_cat_overlay_title)
    SettingsCategory.APPEARANCE -> stringResource(R.string.settings_cat_appearance_title)
    SettingsCategory.DIAGNOSTICS -> stringResource(R.string.settings_cat_diagnostics_title)
}

@Composable
fun SettingsCategory.localizedBlurb(): String = when (this) {
    SettingsCategory.GENERAL -> stringResource(R.string.settings_cat_general_blurb)
    SettingsCategory.PROFILES -> stringResource(R.string.settings_cat_profiles_blurb)
    SettingsCategory.OVERLAY -> stringResource(R.string.settings_cat_overlay_blurb)
    SettingsCategory.APPEARANCE -> stringResource(R.string.settings_cat_appearance_blurb)
    SettingsCategory.DIAGNOSTICS -> stringResource(R.string.settings_cat_diagnostics_blurb)
}

private fun SettingsCategory.icon(): ImageVector = when (this) {
    SettingsCategory.GENERAL -> Icons.Rounded.PowerSettingsNew
    SettingsCategory.PROFILES -> Icons.Rounded.Layers
    SettingsCategory.OVERLAY -> Icons.Rounded.WebAsset
    SettingsCategory.APPEARANCE -> Icons.Rounded.Palette
    SettingsCategory.DIAGNOSTICS -> Icons.Rounded.MonitorHeart
}

/** "Settings" + the category list. [showSelection] = false on a narrow screen (the list is its own page). */
@Composable
fun SettingsCategoryList(
    selected: SettingsCategory,
    onSelect: (SettingsCategory) -> Unit,
    modifier: Modifier = Modifier,
    showSelection: Boolean = true,
) {
    val s = LocalPulseStyle.current
    Column(
        modifier = modifier
            .fillMaxHeight()
            .verticalScroll(rememberScrollState())
            .padding(start = 18.dp, end = 14.dp, top = 22.dp, bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        ScreenTitle(stringResource(R.string.settings_title), null, Modifier.padding(start = 6.dp, bottom = 16.dp))
        SettingsCategory.entries.forEach { c ->
            val on = showSelection && c == selected
            val shape = s.controlShape
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .pulseFocusRing(shape)
                    .clip(shape)
                    .then(
                        if (on) {
                            Modifier
                                .background(Brush.horizontalGradient(listOf(s.accent.copy(alpha = 0.16f), s.accent.copy(alpha = 0.04f))))
                                .border(1.dp, s.accent.copy(alpha = 0.5f), shape)
                        } else {
                            Modifier
                        },
                    )
                    .selectable(selected = on, role = Role.Tab) { onSelect(c) }
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Icon(c.icon(), contentDescription = null, tint = if (on) s.accent else s.inkDim, modifier = Modifier.size(18.dp))
                Text(c.localizedTitle(), style = bodyStyle(15.sp, if (on) s.accentBright else s.ink, if (on) FontWeight.SemiBold else FontWeight.Medium))
            }
        }
    }
}

/** The detail pane's title + one-line description (with a back arrow on narrow screens). */
@Composable
fun SettingsDetailHeader(category: SettingsCategory, onBack: (() -> Unit)?) {
    val s = LocalPulseStyle.current
    Row(verticalAlignment = Alignment.Top) {
        if (onBack != null) {
            Icon(
                Icons.Rounded.ArrowBack,
                contentDescription = stringResource(R.string.settings_back),
                tint = s.ink,
                modifier = Modifier
                    .padding(end = 12.dp, top = 4.dp)
                    .size(24.dp)
                    .pulseFocusRing(RoundedCornerShape(6.dp))
                    .clip(RoundedCornerShape(6.dp))
                    .clickable(onClick = onBack),
            )
        }
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                category.localizedTitle(),
                style = numStyle(24.sp, s.ink).copy(fontFamily = s.title, fontWeight = s.titleWeight),
                modifier = Modifier.fitLine(s),
            )
            Text(category.localizedBlurb(), style = metaStyle(13.sp))
        }
    }
}

/** A 2.0 filter chip — same parameters as Material's FilterChip so Settings swaps it in place. */
@Composable
fun PulseFilterChip(
    selected: Boolean,
    onClick: () -> Unit,
    label: @Composable () -> Unit,
    leadingIcon: (@Composable () -> Unit)? = null,
) {
    val s = LocalPulseStyle.current
    val shape = s.chipShape
    Row(
        modifier = Modifier
            .pulseFocusRing(shape)
            .clip(shape)
            .background(if (selected) s.accent.copy(alpha = 0.14f) else s.well.copy(alpha = 0.6f))
            .border(1.dp, if (selected) s.accent.copy(alpha = 0.7f) else s.hairline, shape)
            .selectable(selected = selected, role = Role.Checkbox, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (leadingIcon != null || selected) {
            Icon(Icons.Rounded.Check, contentDescription = null, tint = s.accent, modifier = Modifier.size(14.dp))
        }
        CompositionLocalProvider(
            androidx.compose.material3.LocalContentColor provides if (selected) s.ink else s.inkDim,
            androidx.compose.material3.LocalTextStyle provides bodyStyle(13.sp, if (selected) s.ink else s.inkDim, FontWeight.Medium),
        ) {
            label()
        }
    }
}

/** The overlay's three layouts as picture cards (Compact / Detailed / Full), each a small schematic. */
@Composable
fun OverlayLayoutCards(selected: OverlayPreset, onSelect: (OverlayPreset) -> Unit) {
    val s = LocalPulseStyle.current
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
        OverlayPreset.entries.forEach { p ->
            val on = p == selected
            SelectCard(on, Modifier.weight(1f), { onSelect(p) }) {
                Canvas(Modifier.size(width = 76.dp, height = 34.dp)) {
                    val ink = if (on) s.accent else s.inkDim
                    drawRoundRect(s.well, cornerRadius = CornerRadius(4.dp.toPx()))
                    when (p) {
                        OverlayPreset.COMPACT -> {
                            drawRoundRect(ink, Offset(6.dp.toPx(), 6.dp.toPx()), Size(14.dp.toPx(), 5.dp.toPx()), CornerRadius(2f))
                            for (i in 0 until 3) drawRoundRect(ink.copy(alpha = 0.5f), Offset((24 + i * 14).dp.toPx(), 7.dp.toPx()), Size(10.dp.toPx(), 3.dp.toPx()), CornerRadius(2f))
                        }
                        OverlayPreset.DETAILED -> {
                            drawRoundRect(ink, Offset(6.dp.toPx(), 5.dp.toPx()), Size(16.dp.toPx(), 7.dp.toPx()), CornerRadius(2f))
                            for (i in 0 until 3) drawRoundRect(ink.copy(alpha = 0.5f), Offset(6.dp.toPx(), (16 + i * 5).dp.toPx()), Size((40 - i * 8).dp.toPx(), 2.5.dp.toPx()), CornerRadius(2f))
                        }
                        OverlayPreset.FULL -> {
                            drawRoundRect(ink, Offset(6.dp.toPx(), 5.dp.toPx()), Size(16.dp.toPx(), 7.dp.toPx()), CornerRadius(2f))
                            val hs = listOf(5, 7, 4, 9, 6, 12, 10)
                            hs.forEachIndexed { i, h ->
                                drawRect(ink.copy(alpha = if (i >= 5) 1f else 0.55f), Offset((6 + i * 7).dp.toPx(), (30 - h).dp.toPx()), Size(5.dp.toPx(), h.dp.toPx()))
                            }
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                val pLabel = stringResource(
                    when (p) {
                        OverlayPreset.COMPACT -> R.string.overlay_preset_compact
                        OverlayPreset.DETAILED -> R.string.overlay_preset_detailed
                        OverlayPreset.FULL -> R.string.overlay_preset_full
                    },
                )
                Text(pLabel, style = bodyStyle(15.sp, if (on) s.accentBright else s.ink, FontWeight.SemiBold))
            }
        }
    }
}

/** A selectable picture card (the layout picker). */
@Composable
private fun SelectCard(on: Boolean, modifier: Modifier, onClick: () -> Unit, content: @Composable () -> Unit) {
    val s = LocalPulseStyle.current
    val shape = s.controlShape
    Column(
        modifier = modifier
            .heightIn(min = 92.dp)
            .pulseFocusRing(shape)
            .clip(shape)
            .background(
                if (on) {
                    Brush.radialGradient(listOf(s.accent.copy(alpha = 0.18f), s.cardBottom), center = Offset(0f, 0f), radius = 420f)
                } else {
                    Brush.verticalGradient(listOf(s.cardTop, s.cardBottom))
                },
            )
            .border(1.dp, if (on) s.accent.copy(alpha = 0.85f) else s.hairline, shape)
            .selectable(selected = on, role = Role.RadioButton, onClick = onClick)
            .padding(14.dp),
    ) { content() }
}

/**
 * The theme picker as cards, each drawn in ITS OWN theme (its card colours, accent and display face), so the
 * choice is visible before it is made.
 */
@OptIn(ExperimentalLayoutApi::class)
/**
 * The theme picker: every card the same size, in a grid that fills the width. Each card previews its theme
 * (the numeral and name in that theme's own fonts), so the contents differ — the slots they sit in do not:
 * sizing each card to its own text gave five different heights on the Odin 3.
 */
@Composable
fun ThemeCards(selected: PulseThemeId, onSelect: (PulseThemeId) -> Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val gap = 10.dp
        val columns = ((maxWidth + gap) / (THEME_CARD_MIN_WIDTH + gap)).toInt().coerceIn(1, PulseThemeId.entries.size)
        val cardWidth = (maxWidth - gap * (columns - 1)) / columns
        Column(verticalArrangement = Arrangement.spacedBy(gap)) {
            PulseThemeId.entries.chunked(columns).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
                    row.forEach { id ->
                        ThemeCard(id, id == selected, { onSelect(id) }, Modifier.width(cardWidth).height(THEME_CARD_HEIGHT))
                    }
                }
            }
        }
    }
}

private val THEME_CARD_MIN_WIDTH = 150.dp
private val THEME_CARD_HEIGHT = 158.dp

@Composable
private fun ThemeCard(id: PulseThemeId, on: Boolean, onClick: () -> Unit, modifier: Modifier) {
    val current = LocalPulseStyle.current
    val t = pulseStyleFor(id)
    val shape = t.controlShape
    Column(
        modifier = modifier
            .testTag("theme-card")
            .pulseFocusRing(shape)
            .clip(shape)
            .background(Brush.verticalGradient(listOf(t.cardTop.copy(alpha = 1f), t.screenBottom)))
            .border(if (on) 2.dp else 1.dp, if (on) current.accent else if (t.crimson) t.hairline.copy(alpha = 0.42f) else t.hairline.copy(alpha = 1f).let { androidx.compose.ui.graphics.lerp(it, t.inkFaint, 0.3f) }, shape)
            .selectable(selected = on, role = Role.RadioButton, onClick = onClick)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            listOf(t.accent, t.accent2, t.warn).distinct().forEach { c ->
                Box(Modifier.size(width = 18.dp, height = 6.dp).background(c, RoundedCornerShape(2.dp)))
            }
        }
        // Fixed slots, so the numeral, name and tagline line up across cards whatever each font's height.
        // The text keeps its own line height inside the slot (Saira's is taller than the slot).
        Box(Modifier.height(40.dp), contentAlignment = Alignment.CenterStart) {
            Text(
                "60",
                style = androidx.compose.ui.text.TextStyle(fontFamily = t.display, fontWeight = t.displayWeight, fontSize = 30.sp, color = t.ink),
                maxLines = 1,
                modifier = Modifier.wrapContentHeight(unbounded = true),
            )
        }
        Box(Modifier.height(22.dp), contentAlignment = Alignment.CenterStart) {
            val labelText = stringResource(
                when (id) {
                    PulseThemeId.SIGNAL -> R.string.theme_signal_label
                    PulseThemeId.CRIMSON -> R.string.theme_crimson_label
                    PulseThemeId.CYBERPUNK -> R.string.theme_cyberpunk_label
                    PulseThemeId.RONIN -> R.string.theme_ronin_label
                    PulseThemeId.ADASTRA -> R.string.theme_adastra_label
                    PulseThemeId.ECLIPSE -> R.string.theme_eclipse_label
                },
            )
            FitText(
                modifier = Modifier.wrapContentHeight(unbounded = true),
                text = if (t.capsTitles) labelText.uppercase() else labelText,
                style = androidx.compose.ui.text.TextStyle(
                    fontFamily = t.title,
                    fontWeight = if (t.eclipse) FontWeight.Normal else FontWeight.Bold,
                    fontSize = 15.sp,
                    letterSpacing = if (t.eclipse) 0.2.em else androidx.compose.ui.unit.TextUnit.Unspecified,
                    color = if (on) t.accentBright else t.ink,
                ),
            )
        }
        Text(
            stringResource(
                when (id) {
                    PulseThemeId.SIGNAL -> R.string.theme_signal_tagline
                    PulseThemeId.CRIMSON -> R.string.theme_crimson_tagline
                    PulseThemeId.CYBERPUNK -> R.string.theme_cyberpunk_tagline
                    PulseThemeId.RONIN -> R.string.theme_ronin_tagline
                    PulseThemeId.ADASTRA -> R.string.theme_adastra_tagline
                    PulseThemeId.ECLIPSE -> R.string.theme_eclipse_tagline
                },
            ),
            // Two lines in the card's fixed slot: past 1.3 it needed three and ended in "…".
            style = androidx.compose.ui.text.TextStyle(fontFamily = t.body, fontSize = 11.5.sp, lineHeight = 15.sp, color = t.inkDim).let {
                val k = cappedTextScale()
                if (k < 1f) it.copy(fontSize = it.fontSize * k, lineHeight = it.lineHeight * k) else it
            },
            maxLines = 2,
            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
        )
    }
}

/**
 * A preview of the overlay with the user's current layout, items and opacity over a dusk backdrop. Sample values
 * (it is labelled "Preview"): PULSE's own screen is in front, so there is no live game to read.
 */
@Composable
fun OverlayPreviewPane(
    preset: OverlayPreset,
    elements: Set<OverlayElement>,
    opacityPercent: Int,
    modifier: Modifier = Modifier,
    scalePercent: Int = com.kei.pulse.model.OverlayScale.DEFAULT,
) {
    val s = LocalPulseStyle.current
    Column(modifier, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SectionTitle(stringResource(R.string.overlay_preview_title))
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(340.dp)
                .clip(s.controlShape)
                .background(Brush.verticalGradient(listOf(Color(0xFF1F2B45), Color(0xFF4A3B52), Color(0xFF15121A))))
                .border(1.dp, s.hairline, s.controlShape),
        ) {
            Canvas(Modifier.fillMaxWidth().height(340.dp)) {
                // A dusk skyline, so the preview reads like a game behind the overlay.
                val base = size.height * 0.62f
                val blocks = listOf(0.08f to 0.10f, 0.20f to 0.16f, 0.36f to 0.08f, 0.47f to 0.13f, 0.63f to 0.06f, 0.74f to 0.15f, 0.88f to 0.09f)
                blocks.forEachIndexed { i, (x, h) ->
                    drawRect(Color(0xFF221D2C), Offset(size.width * x, base - size.height * h), Size(size.width * 0.12f, size.height * h))
                    if (i == 3) drawRect(Color(0xFF221D2C), Offset(0f, base), Size(size.width, size.height - base))
                }
                drawCircle(
                    Brush.radialGradient(listOf(Color(0x55FFB27A), Color.Transparent), center = Offset(size.width * 0.7f, base), radius = size.width * 0.35f),
                    radius = size.width * 0.35f, center = Offset(size.width * 0.7f, base),
                )
            }
            Box(Modifier.padding(top = 8.dp)) {
                // Full at 100 % is taller than the preview: shrink the whole overlay to fit rather than cut it.
                ScaleDownToFit {
                    OverlayBody(
                        stats = PreviewStats,
                        // The preview has one layout at a time, so its size stands in for both.
                        config = OverlayConfig(preset, opacityPercent, true, elements, scalePercent, scalePercent),
                    )
                }
            }
        }
        Text(
            stringResource(R.string.overlay_preview_hint),
            style = metaStyle(12.5.sp),
        )
    }
}

private val PreviewStats = OverlayStats(
    telemetry = TelemetrySnapshot(
        cpuClocksMhz = mapOf(0 to 1940, 6 to 3100),
        cpuLoadPercent = 33,
        cpuCoreLoadsPercent = listOf(30, 22, 41, 18, 35, 27, 88, 64),
        gpuMhz = 734,
        gpuLoadPercent = 75,
        cpuTempC = 66,
        gpuTempC = 58,
        ramUsedMb = 5220,
        ramUsedPercent = 44,
        isDischarging = true,
    ),
    fps = FpsReader.FpsSample(fps = 60f, frameTimeMs = 16.7f, onePercentLowFps = 57f, avgFps = 59.8f, recentFps = List(30) { if (it == 12) 52f else 59.5f + (it % 3) * 0.5f }),
    sessionElapsedMs = 2_533_000L,
    socModel = "Dragonwing Q8",
    profileLabel = "AutoTDP",
    powerDrawW = 11.9f,
    minutesLeft = 122,
    autoTdp = AutoTdpReadout(
        cpuClusters = listOf(ClusterReadout(100, 3100), ClusterReadout(55, 1940)),
        gpuCapPercent = 100,
        gpuMhz = 734,
        targetFps = 60,
        learned = true,
        learningPercent = 100,
        biasLabel = "Efficient",
    ),
)

/** Lays [content] out at its natural size, then shrinks it (anchored top-left) until it fits the space it has. */
@Composable
private fun ScaleDownToFit(content: @Composable () -> Unit) {
    androidx.compose.ui.layout.Layout(content) { measurables, constraints ->
        val placeable = measurables.first().measure(
            androidx.compose.ui.unit.Constraints(maxWidth = constraints.maxWidth, maxHeight = androidx.compose.ui.unit.Constraints.Infinity),
        )
        val fitH = if (constraints.hasBoundedHeight && placeable.height > 0) constraints.maxHeight.toFloat() / placeable.height else 1f
        val fitW = if (constraints.hasBoundedWidth && placeable.width > 0) constraints.maxWidth.toFloat() / placeable.width else 1f
        val scale = minOf(1f, fitH, fitW)
        val w = (placeable.width * scale).toInt().coerceIn(constraints.minWidth, constraints.maxWidth)
        val h = (placeable.height * scale).toInt().coerceIn(constraints.minHeight, constraints.maxHeight)
        layout(w, h) {
            placeable.placeWithLayer(0, 0) {
                scaleX = scale
                scaleY = scale
                transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0f, 0f)
            }
        }
    }
}
