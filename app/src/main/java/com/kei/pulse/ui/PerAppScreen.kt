package com.kei.pulse.ui

import android.content.Intent
import android.content.pm.PackageManager
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toBitmap
import com.kei.pulse.data.FanController
import com.kei.pulse.model.AutoTdpBias
import com.kei.pulse.model.PerAppConfig
import com.kei.pulse.model.PerformanceProfile
import com.kei.pulse.model.PowerTier
import com.kei.pulse.model.ProfileSource
import com.kei.pulse.model.ProfileStateResolver
import com.kei.pulse.model.StockBinding
import com.kei.pulse.overlay.batteryMinutesLeft
import com.kei.pulse.ui.v2.ScrollMoreHint
import com.kei.pulse.ui.v2.fadeBelow
import com.kei.pulse.ui.v2.hasMoreBelow
import com.kei.pulse.ui.v2.padScroll
import com.kei.pulse.ui.v2.pulseFocusRing
import com.kei.pulse.ui.v2.scaled
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private data class InstalledApp(
    val packageName: String,
    val label: String,
    val icon: ImageBitmap?,
)

/** Settings sub-screen: bind a power tier / saved profile (+ system extras) to installed apps. */
@Composable
fun PerAppScreen(
    configs: List<PerAppConfig>,
    /** "Use per-game profiles" in Settings. Off: the saved ones are kept and none applies. */
    profilesOn: Boolean = true,
    learnedPackages: Set<String> = emptySet(),
    profiles: List<PerformanceProfile>,
    batteryCapacityWh: Float,
    fpsOptions: List<Int>,
    refreshRateOptions: List<Int> = emptyList(),
    /** Every real panel mode (not tile-bounded) — lets the dialog keep a saved rate the tile hides now. */
    refreshRateModes: List<Int> = emptyList(),
    defaultFpsTarget: Int,
    defaultAggressivePark: Boolean,
    onSaveConfig: (PerAppConfig) -> Unit,
    onRemoveConfig: (String) -> Unit,
    /** Per-app overlay choices: package → show (true) / hide (false); absent = follow the global switches. */
    overlayOverrides: Map<String, Boolean> = emptyMap(),
    onSetOverlayOverride: (String, Boolean?) -> Unit = { _, _ -> },
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    var apps by remember { mutableStateOf<List<InstalledApp>?>(null) }
    var editingApp by remember { mutableStateOf<InstalledApp?>(null) }
    var searchQuery by remember { mutableStateOf("") }

    LaunchedEffect(Unit) {
        apps = withContext(Dispatchers.IO) {
            val pm = context.packageManager
            val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            pm.queryIntentActivities(launcherIntent, PackageManager.MATCH_ALL)
                .asSequence()
                .map { it.activityInfo }
                .filter { it.packageName != context.packageName }
                .distinctBy { it.packageName }
                .map { info ->
                    InstalledApp(
                        packageName = info.packageName,
                        label = info.loadLabel(pm).toString(),
                        icon = runCatching {
                            info.loadIcon(pm).toBitmap(96, 96).asImageBitmap()
                        }.getOrNull(),
                    )
                }
                .sortedBy { it.label.lowercase() }
                .toList()
        }
    }

    val configsByPackage = configs.associateBy { it.packageName }
    // The ones listed below: a profile is kept for a game that was uninstalled, but it isn't there to be set up.
    val setUp = apps?.let { list -> InstalledGames.count(configs) { pkg -> list.any { it.packageName == pkg } } } ?: 0

    val gamesGrid = androidx.compose.foundation.lazy.grid.rememberLazyGridState()
    Box(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padScroll(gamesGrid)
                .navigationBarsPadding()
                .padding(start = 24.dp, top = 22.dp, end = 24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            com.kei.pulse.ui.v2.ScreenTitle(
                title = "Games",
                subtitle = if (setUp == 0) "Per-game profiles" else "Per-game profiles · $setUp set up",
            )
            Text(
                text = if (profilesOn || configs.isEmpty()) {
                    "Tap a game to give it its own mode, frame target, fan and overlay. Games you've set up are listed first."
                } else {
                    "Per-game profiles are off in Settings, so the ones you've set up aren't used. Saving one turns them back on."
                },
                style = com.kei.pulse.ui.v2.metaStyle(13.sp),
            )

            val loaded = apps
            if (loaded == null) {
                Text(
                    text = "Loading apps…",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                val st = com.kei.pulse.ui.theme.LocalPulseStyle.current
                com.kei.pulse.ui.v2.PadTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    placeholder = { Text("Search games and apps") },
                    leadingIcon = {
                        androidx.compose.material3.Icon(
                            androidx.compose.material.icons.Icons.Rounded.Search,
                            contentDescription = null,
                            tint = st.inkDim,
                        )
                    },
                    imeAction = androidx.compose.ui.text.input.ImeAction.Search,
                    shape = st.controlShape,
                    colors = androidx.compose.material3.OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = st.accent,
                        unfocusedBorderColor = st.hairline,
                        focusedContainerColor = st.well.copy(alpha = 0.7f),
                        unfocusedContainerColor = st.well.copy(alpha = 0.5f),
                        cursorColor = st.accent,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )
                val query = searchQuery.trim()
                val filtered = if (query.isEmpty()) {
                    loaded
                } else {
                    loaded.filter { it.label.contains(query, ignoreCase = true) }
                }
                val sorted = filtered.sortedByDescending { configsByPackage.containsKey(it.packageName) }
                Box(Modifier.fillMaxSize()) {
                    androidx.compose.foundation.lazy.grid.LazyVerticalGrid(
                        state = gamesGrid,
                        modifier = Modifier.fillMaxSize().fadeBelow(gamesGrid.canScrollForward),
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = 22.dp),
                        columns = androidx.compose.foundation.lazy.grid.GridCells.Adaptive(minSize = 380.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        items(sorted, key = { it.packageName }) { app ->
                            val rowConfig = configsByPackage[app.packageName]
                            PerAppRow(
                                app = app,
                                config = rowConfig,
                                profiles = profiles,
                                batteryCapacityWh = batteryCapacityWh,
                                // null = not an AutoTDP binding (no badge); true = learned warm-start exists; false = still learning.
                                tuned = if (PerAppConfig.isAuto(rowConfig?.profileBinding)) {
                                    app.packageName in learnedPackages
                                } else {
                                    null
                                },
                                onClick = { editingApp = app },
                            )
                        }
                    }
                    ScrollMoreHint(more = gamesGrid.canScrollForward)
                }
            }
        }
    }

    editingApp?.let { app ->
        PerAppConfigDialog(
            app = app,
            existing = configsByPackage[app.packageName],
            profiles = profiles,
            fpsOptions = fpsOptions,
            refreshRateOptions = refreshRateOptions,
            refreshRateModes = refreshRateModes,
            defaultFpsTarget = defaultFpsTarget,
            defaultAggressivePark = defaultAggressivePark,
            existingOverlay = overlayOverrides[app.packageName],
            onSave = { config, overlay ->
                if (config.hasAnyBinding) onSaveConfig(config) else onRemoveConfig(app.packageName)
                // Saved on its own: an app can hide the overlay without having (or creating) a tuning profile.
                if (overlay != overlayOverrides[app.packageName]) onSetOverlayOverride(app.packageName, overlay)
                editingApp = null
            },
            onRemove = {
                onRemoveConfig(app.packageName)
                editingApp = null
            },
            onDismiss = { editingApp = null },
        )
    }
}

internal fun bindingSummary(config: PerAppConfig?, profiles: List<PerformanceProfile>): String {
    if (config == null) return "Not configured"
    val parts = mutableListOf<String>()
    when {
        config.profileBinding == null -> {}
        PerAppConfig.isAuto(config.profileBinding) ->
            parts += "AutoTDP" + (config.fpsTarget?.let { " ${PerAppConfig.fpsTargetLabel(it)}" + if (it > 0) " fps" else "" } ?: "") +
                when (config.aggressivePark) { true -> " · Park"; false -> " · No-park"; null -> "" }
        StockBinding.isStock(config.profileBinding) -> parts += "Stock"
        else -> PerAppConfig.tierFromBinding(config.profileBinding)?.let { parts += it.label }
            ?: run { parts += profiles.firstOrNull { it.id == config.profileBinding }?.name ?: "Saved setup" }
    }
    config.fanMode?.let { parts += "Fan ${FanController.labelFor(it)}" }
    // Refresh rate only matters for non-AutoTDP bindings (AutoTDP forces max).
    if (!PerAppConfig.isAuto(config.profileBinding)) config.refreshRateHz?.let { parts += "${it}Hz" }
    return if (parts.isEmpty()) "Not configured" else parts.joinToString(" · ")
}

/** "3h 51m" style. */
private fun formatRuntime(totalMinutes: Int): String {
    val h = totalMinutes / 60
    val m = totalMinutes % 60
    return if (h > 0) "${h}h ${m}m" else "${m}m"
}

@Composable
private fun PerAppRow(
    app: InstalledApp,
    config: PerAppConfig?,
    profiles: List<PerformanceProfile>,
    batteryCapacityWh: Float,
    tuned: Boolean?,
    onClick: () -> Unit,
) {
    val configured = config != null
    // Crimson: its amber, the red is heavy at caption size.
    val accent = if (com.kei.pulse.ui.theme.LocalPulseStyle.current.crimson) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.primary
    val st = com.kei.pulse.ui.theme.LocalPulseStyle.current
    val shape = st.controlShape
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .pulseFocusRing(shape)
            .clip(shape)
            // Eclipse's rows lie over a bright picture: black first, then the row's own tint.
            .then(if (st.eclipse || st.crimson) Modifier.background(androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.55f)) else Modifier)
            .background(
                if (configured) {
                    androidx.compose.ui.graphics.Brush.horizontalGradient(listOf(st.accent.copy(alpha = 0.14f), st.cardBottom.copy(alpha = if (st.eclipse || st.crimson) 0.4f else 0.9f)))
                } else {
                    androidx.compose.ui.graphics.Brush.verticalGradient(listOf(st.cardTop, st.cardBottom))
                },
            )
            .border(1.dp, if (configured) st.accent.copy(alpha = 0.6f) else st.hairline, shape)
            .clickable(onClick = onClick),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            app.icon?.let { icon ->
                Image(bitmap = icon, contentDescription = null, modifier = Modifier.size(38.dp))
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = app.label,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                )
                Text(
                    text = bindingSummary(config, profiles),
                    // Past 1.3 its text stops growing: "AutoTDP 60 fps · Park" was cut in Cyberpunk at 1.5.
                    style = MaterialTheme.typography.bodySmall.scaled(com.kei.pulse.ui.v2.cappedTextScale()),
                    color = if (configured) accent else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                )
                // AutoTDP learning status: once a session converges, this app's operating point is saved and
                // warm-started next launch — so it starts already tuned instead of re-discovering from scratch.
                tuned?.let {
                    Text(
                        text = if (it) "✓ tuned" else "learning…",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = if (it) accent else MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                    )
                }
            }
            val peakW = config?.measuredPeakW ?: 0f
            val avgW = config?.measuredAvgW ?: 0f
            // Headline the realistic AVERAGE draw (falls back to peak until an average accrues) so the number
            // matches the basis of the battery-life estimate shown right below it.
            val drawW = if (avgW > 0f) avgW else peakW
            if (drawW > 0f) {
                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        text = String.format(java.util.Locale.US, "%.1f W avg", drawW),
                        style = com.kei.pulse.ui.v2.numStyle(15.sp, st.ink).copy(fontWeight = FontWeight.SemiBold),
                        maxLines = 1,
                    )
                    // Runtime from a full battery at that draw, by the side rail's and overlay's own rule (none below 0.5 W).
                    val minutes = batteryMinutesLeft(batteryCapacityWh, batteryPercent = 100, smoothedWatts = drawW, discharging = true)
                    if (minutes != null) {
                        Text(
                            text = "≈ ${formatRuntime(minutes)}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PerAppConfigDialog(
    app: InstalledApp,
    existing: PerAppConfig?,
    profiles: List<PerformanceProfile>,
    fpsOptions: List<Int>,
    refreshRateOptions: List<Int>,
    refreshRateModes: List<Int>,
    defaultFpsTarget: Int,
    defaultAggressivePark: Boolean,
    existingOverlay: Boolean?,
    onSave: (PerAppConfig, Boolean?) -> Unit,
    onRemove: () -> Unit,
    onDismiss: () -> Unit,
) {
    var overlay by remember { mutableStateOf(existingOverlay) }
    var profileBinding by remember { mutableStateOf(existing?.profileBinding) }
    var fanMode by remember { mutableStateOf(existing?.fanMode) }
    // A rate saved by an older build (e.g. 90 Hz, which no supported panel has) shows as the real mode it
    // will actually run at, and is saved as that. A REAL mode the Thor's tile merely hides right now keeps
    // its own chip, so editing something else can't rewrite it (C9).
    val refreshChips = com.kei.pulse.model.RefreshRatePlan.dialogRates(refreshRateOptions, existing?.refreshRateHz, refreshRateModes)
    var refreshRate by remember {
        mutableStateOf(com.kei.pulse.model.RefreshRatePlan.dialogInitial(existing?.refreshRateHz, refreshChips))
    }
    // No "Default" chips: pre-fill from the global setting (snapped to this SoC's options) and always save
    // a concrete value. Old null bindings still inherit via the service until re-saved here.
    var fpsTarget by remember {
        mutableStateOf(PerAppConfig.snapFpsTarget(existing?.fpsTarget ?: defaultFpsTarget, fpsOptions))
    }
    var aggressivePark by remember { mutableStateOf(existing?.aggressivePark ?: defaultAggressivePark) }
    var bias by remember { mutableStateOf(existing?.bias) } // null = inherit the global default

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(app.label, maxLines = 1) },
        text = {
            // The options scroll; on a short screen (the Retroid Pocket Nova) the window used to end at a heading with
            // nothing showing there's more, which looked broken. The same "more below" hint as the app's pages.
            val dialogScroll = rememberScrollState()
            Box {
            Column(
                modifier = Modifier.padScroll(dialogScroll, leavesAtEnds = true).verticalScroll(dialogScroll),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                DialogGroupLabel("PROFILE")
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    DialogChip("None", profileBinding == null) { profileBinding = null }
                    DialogChip("AutoTDP", PerAppConfig.isAuto(profileBinding)) {
                        profileBinding = PerAppConfig.AUTO_BINDING
                    }
                    PowerTier.entries.forEach { tier ->
                        val binding = PerAppConfig.tierBinding(tier)
                        DialogChip(tier.label, profileBinding == binding) { profileBinding = binding }
                    }
                    profiles
                        .filter { it.source != ProfileSource.VIRTUAL || it.id == ProfileStateResolver.STOCK_PROFILE_ID }
                        .forEach { profile ->
                            val picked = profileBinding == profile.id ||
                                (profile.id == ProfileStateResolver.STOCK_PROFILE_ID && StockBinding.isStock(profileBinding))
                            DialogChip(profile.name, picked) {
                                profileBinding = profile.id
                            }
                        }
                }

                // AutoTDP uses the global fan choice; the per-app fan picker is hidden for it until the
                // service layer supports per-app fan overrides during AutoTDP.
                if (!PerAppConfig.isAuto(profileBinding)) {
                    DialogGroupLabel("FAN")
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        DialogChip("Default", fanMode == null) { fanMode = null }
                        FanController.MODES.forEach { mode ->
                            DialogChip(mode.label, fanMode == mode.value) { fanMode = mode.value }
                        }
                    }
                }

                if (PerAppConfig.isAuto(profileBinding)) {
                    // AutoTDP owns the refresh rate (pins the panel to max), so the user picks an FPS
                    // target instead — AutoTDP trims clocks to hold it.
                    DialogGroupLabel("FPS TARGET")
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        fpsOptions.forEach { target ->
                            DialogChip(PerAppConfig.fpsTargetLabel(target), fpsTarget == target) {
                                fpsTarget = target
                            }
                        }
                    }
                    // Aggressive core parking is part of the AutoTDP algorithm, so it's set per app here.
                    DialogGroupLabel("AGGRESSIVE PARK")
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        DialogChip("On", aggressivePark) { aggressivePark = true }
                        DialogChip("Off", !aggressivePark) { aggressivePark = false }
                    }
                    DialogGroupLabel("BIAS")
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        DialogChip("Inherit", bias == null) { bias = null }
                        AutoTdpBias.entries.forEach { b ->
                            DialogChip(b.label, bias == b) { bias = b }
                        }
                    }
                } else {
                    DialogGroupLabel("REFRESH RATE")
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        DialogChip("Default", refreshRate == null) { refreshRate = null }
                        refreshChips.forEach { hz ->
                            DialogChip("$hz Hz", refreshRate == hz) { refreshRate = hz }
                        }
                    }
                }

                DialogGroupLabel("OVERLAY")
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    DialogChip("Default", overlay == null) { overlay = null }
                    DialogChip("Show", overlay == true) { overlay = true }
                    DialogChip("Hide", overlay == false) { overlay = false }
                }
                Text(
                    text = "Whether the in-game overlay draws over this app. Default follows your overlay settings; " +
                        "it never turns the overlay on if it is switched off in Settings.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                Text(
                    text = "Applied when you open this app, and your settings come back when you leave it. \"Default\" leaves that control alone. " +
                        "AutoTDP runs the panel at its highest refresh rate and trims clocks your FPS target doesn't need, " +
                        "with the fan mode you pick on the Tune page. Custom uses your own limits; for limits only this " +
                        "app uses, save a setup under Custom on the Tune page and pick it here.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            ScrollMoreHint(
                more = dialogScroll.hasMoreBelow(),
                fadeColor = androidx.compose.material3.AlertDialogDefaults.containerColor,
                fadeHeight = 40.dp,
                chevronPadding = androidx.compose.foundation.layout.PaddingValues(bottom = 2.dp),
            )
            }
        },
        confirmButton = {
            TextButton(onClick = {
                onSave(
                    // Edit the EXISTING profile, don't rebuild it: a fresh PerAppConfig dropped the measured
                    // draw (measuredPeakW / measuredAvgW), resetting the battery-life estimate on every save.
                    (existing ?: PerAppConfig(packageName = app.packageName)).copy(
                        appLabel = app.label,
                        profileBinding = profileBinding,
                        fanMode = fanMode,
                        refreshRateHz = refreshRate,
                        fpsTarget = fpsTarget,
                        aggressivePark = aggressivePark,
                        bias = bias,
                    ),
                    overlay,
                )
            }) {
                Text("Save")
            }
        },
        dismissButton = {
            Row {
                if (existing != null) {
                    TextButton(onClick = onRemove) {
                        Text("Remove")
                    }
                }
                TextButton(onClick = onDismiss) {
                    Text("Cancel")
                }
            }
        },
    )
}

@Composable
private fun DialogGroupLabel(text: String) {
    com.kei.pulse.ui.v2.SectionTitle(text)
}

@Composable
private fun DialogChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val st = com.kei.pulse.ui.theme.LocalPulseStyle.current
    val shape = st.controlShape
    Text(
        text = label,
        style = com.kei.pulse.ui.v2.bodyStyle(14.sp, if (selected) st.accentBright else st.ink, FontWeight.SemiBold),
        maxLines = 1,
        modifier = Modifier
            .pulseFocusRing(shape)
            .clip(shape)
            .background(if (selected) st.accent.copy(alpha = 0.14f) else st.well.copy(alpha = 0.7f))
            .border(1.dp, if (selected) st.accent.copy(alpha = 0.8f) else st.hairline, shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 7.dp),
    )
}
