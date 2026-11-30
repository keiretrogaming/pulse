package com.kei.pulse.ui.v2

import androidx.compose.ui.text.font.FontWeight
import com.kei.pulse.overlay.eclipseEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kei.pulse.R
import com.kei.pulse.data.AutoTuneController
import com.kei.pulse.model.AutoTdpBias
import com.kei.pulse.model.PerAppConfig
import com.kei.pulse.model.PowerTier
import com.kei.pulse.model.TilePlan
import com.kei.pulse.ui.theme.LocalPulseStyle

/**
 * What the Quick Settings tile opens: the modes of the main screen and, under AutoTDP, its frame target and bias, on a
 * sheet over whatever is in front. A pick applies at once and the sheet stays open; B, Back or a tap outside closes it.
 */
@Composable
fun TilePanel(
    mode: TilePlan.Mode,
    fpsTarget: Int,
    fpsOptions: List<Int>,
    bias: AutoTdpBias,
    showWattCaps: Boolean,
    /** What the last pick did, shown for a moment in the header. */
    note: String?,
    onMode: (TilePlan.Mode) -> Unit,
    onFpsTarget: (Int) -> Unit,
    onBias: (AutoTdpBias) -> Unit,
    onOpenApp: () -> Unit,
    onDismiss: () -> Unit,
) {
    val s = LocalPulseStyle.current
    val current = remember { FocusRequester() }
    Box(
        Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.scrim.copy(alpha = 0.45f))
            .pointerInput(onDismiss) { detectTapGestures { onDismiss() } },
    ) {
        Box(
            Modifier
                .align(Alignment.BottomCenter)
                .systemBarsPadding()
                .padding(12.dp)
                .widthIn(max = 920.dp)
                .fillMaxWidth()
                .then(if (s.eclipse) Modifier.eclipseEdge(s.cardRadius) else if (s.crimson) Modifier.emberRim(s.cardRadius) else Modifier)
                .clip(s.cardShape)
                .background(MaterialTheme.colorScheme.surface)
                .pointerInput(Unit) { detectTapGestures { } },
        ) {
            PCard(hero = true, spacing = 12.dp) {
                BoxWithConstraints(Modifier.fillMaxWidth()) {
                    val columns = if (maxWidth >= 560.dp) 5 else 3
                    // A controller starts on the current mode. By touch nothing holds focus, so this waits for a controller's
                    // first press. In here because the tiles are only composed once this box is measured.
                    val inputMode = LocalInputModeManager.current.inputMode
                    LaunchedEffect(inputMode) { if (inputMode == InputMode.Keyboard) runCatching { current.requestFocus() } }
                    Column(
                        Modifier.verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Row(
                            Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(16.dp),
                        ) {
                            Text(
                                "PULSE",
                                style = if (s.eclipse) labelStyle(15.sp, s.ink, 0.34f).copy(fontWeight = FontWeight.Light) else labelStyle(12.sp, s.accentBright, 0.24f),
                                maxLines = 1,
                            )
                            Text(
                                note.orEmpty(),
                                style = bodyStyle(13.sp, s.ink).copy(lineHeight = 16.sp),
                                textAlign = TextAlign.End,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            GhostButton(stringResource(R.string.tile_open_pulse), onOpenApp)
                        }
                        ModeTiles(
                            autoTdpOn = mode == TilePlan.Mode.AUTO_TDP,
                            activeTier = mode.tier ?: PowerTier.CUSTOM,
                            onAutoTdp = { onMode(TilePlan.Mode.AUTO_TDP) },
                            onSelectTier = { onMode(TilePlan.Mode.of(it)) },
                            onLeaveAutoTdpForTier = { onMode(TilePlan.Mode.of(it)) },
                            columns = columns,
                            selectedFocus = current,
                        )
                        AutoTdpRow(
                            shown = mode == TilePlan.Mode.AUTO_TDP,
                            stacked = columns == 3,
                            fpsTarget = fpsTarget,
                            fpsOptions = fpsOptions,
                            bias = bias,
                            showWattCaps = showWattCaps,
                            onFpsTarget = onFpsTarget,
                            onBias = onBias,
                        )
                    }
                }
            }
        }
    }
}

/** AutoTDP's frame target and bias, side by side or stacked; the same height under a tier, so the modes never move. */
@Composable
private fun AutoTdpRow(
    shown: Boolean,
    stacked: Boolean,
    fpsTarget: Int,
    fpsOptions: List<Int>,
    bias: AutoTdpBias,
    showWattCaps: Boolean,
    onFpsTarget: (Int) -> Unit,
    onBias: (AutoTdpBias) -> Unit,
) {
    val height = if (stacked) CONTROL_HEIGHT * 2 + ROW_GAP else CONTROL_HEIGHT
    Box(Modifier.fillMaxWidth().heightIn(min = height), contentAlignment = Alignment.CenterStart) {
        if (!shown) {
            Text(stringResource(R.string.tile_pick_autotdp_hint), style = metaStyle(12.5.sp))
            return@Box
        }
        val target: @Composable (Modifier) -> Unit = { m ->
            Labelled(stringResource(R.string.tune_target), m) {
                PSegmented(
                    options = fpsOptions.map { Seg(PerAppConfig.fpsTargetLabel(it).removeSuffix(" fps").let { l -> if (l == "Max") stringResource(R.string.tune_fps_max) else l }) },
                    selected = fpsOptions.indexOf(fpsTarget),
                    onSelect = { onFpsTarget(fpsOptions[it]) },
                    fill = true,
                )
            }
        }
        val lean: @Composable (Modifier) -> Unit = { m ->
            Labelled(stringResource(R.string.tune_bias), m) {
                PSegmented(
                    options = AutoTdpBias.entries.map {
                        Seg(autoTdpBiasLabel(it), if (showWattCaps && !stacked) "${fmt0(AutoTuneController.powerCeilingW(it).toFloat())} W" else null)
                    },
                    selected = AutoTdpBias.entries.indexOf(bias),
                    onSelect = { onBias(AutoTdpBias.entries[it]) },
                    filled = false,
                    fill = true,
                )
            }
        }
        if (stacked) {
            Column(verticalArrangement = Arrangement.spacedBy(ROW_GAP)) {
                target(Modifier.fillMaxWidth())
                lean(Modifier.fillMaxWidth())
            }
        } else {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(22.dp)) {
                target(Modifier.weight(0.42f))
                lean(Modifier.weight(0.58f))
            }
        }
    }
}

private val CONTROL_HEIGHT = 46.dp
private val ROW_GAP = 12.dp

@Composable
private fun Labelled(label: String, modifier: Modifier, control: @Composable () -> Unit) {
    Row(
        modifier.height(CONTROL_HEIGHT),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text(label, style = bodyStyle(13.5.sp, LocalPulseStyle.current.inkDim), maxLines = 1)
        Box(Modifier.weight(1f)) { control() }
    }
}
