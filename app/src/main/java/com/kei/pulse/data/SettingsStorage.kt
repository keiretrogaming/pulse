package com.kei.pulse.data

import android.content.Context
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.kei.pulse.model.AppColorSource
import com.kei.pulse.model.AppSettings
import com.kei.pulse.model.CustomTuning
import com.kei.pulse.model.FanCurve
import com.kei.pulse.model.FanTempController
import com.kei.pulse.model.OverlayElement
import com.kei.pulse.model.OverlayPreset
import com.kei.pulse.model.OverlayAnchor
import com.kei.pulse.model.OverlayPlacement
import com.kei.pulse.model.OverlayScale
import com.kei.pulse.model.AutoTdpBias
import com.kei.pulse.model.RgbMode
import com.kei.pulse.model.RgbStick
import com.kei.pulse.model.PulseThemeId
import com.kei.pulse.model.TileInteractionBehavior
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

// corruptionHandler: without it, ONE corrupted preferences_pb (e.g. the process killed mid-write by a
// package update — MY_PACKAGE_REPLACED skips onDestroy) throws CorruptionException on EVERY read forever:
// deterministic crash-on-open in every component (MainActivity/.first() at onCreate, the watcher, the QS
// tile, the boot receiver) that only a data wipe cures — the 2026-07-06 field report. Resetting the one
// bad store to defaults and logging beats an unrecoverable crash loop.
private val Context.settingsDataStore by preferencesDataStore(
    name = "android_tuner_settings",
    corruptionHandler = ReplaceFileCorruptionHandler {
        PulseStoreHealth.corrupted = true
        com.kei.pulse.data.PulseLog.e("PulseStore", "android_tuner_settings corrupted — resetting to defaults", it)
        emptyPreferences()
    },
)

class SettingsStorage(private val context: Context) {

    private val tileTapBehaviorKey = stringPreferencesKey("tile_tap_behavior")
    private val pulseEnabledKey = booleanPreferencesKey("pulse_enabled")
    /**
     * True once PULSE has handed everything back to stock for the CURRENT master-OFF period. Cleared when the
     * master switch is turned on. Lets a service start while PULSE is already off stand down WITHOUT
     * re-reverting (2026-11-14: every app open / reboot / update re-ran the hand-back, forcing the fan to
     * Smart over a vendor-tile choice the user made while PULSE was off). Absent (upgrade) = not done: one
     * hand-back, then never again until the next ON→OFF.
     */
    private val stockHandBackDoneKey = booleanPreferencesKey("stock_hand_back_done")
    private val applyLastProfileOnBootKey = booleanPreferencesKey("apply_last_profile_on_boot")
    private val detailedLoggingKey = booleanPreferencesKey("detailed_logging_enabled")
    private val sleepProfileEnabledKey = booleanPreferencesKey("sleep_profile_enabled")
    private val sleepProfileIdKey = stringPreferencesKey("sleep_profile_id")
    private val quickSettingsTilePromptShownKey = booleanPreferencesKey("quick_settings_tile_prompt_shown")
    private val quickSettingsTileAddedKey = booleanPreferencesKey("quick_settings_tile_added")
    private val batteryOptPromptShownKey = booleanPreferencesKey("battery_opt_prompt_shown")
    private val dualRefreshGlobalsMigratedKey = booleanPreferencesKey("dual_refresh_globals_migrated")
    private val themeIdKey = stringPreferencesKey("theme_id")
    private val colorSourceKey = stringPreferencesKey("color_source")
    private val accentColorKey = intPreferencesKey("accent_color")
    private val powerTargetEnabledKey = booleanPreferencesKey("power_target_enabled")
    private val powerTargetPercentKey = intPreferencesKey("power_target_percent")
    private val powerTargetCpuOnlyKey = booleanPreferencesKey("power_target_cpu_only")
    private val gpuLockedKey = booleanPreferencesKey("gpu_locked")
    private val gpuFloorPercentKey = intPreferencesKey("gpu_floor_percent")
    private val cpuFloorPercentKey = intPreferencesKey("cpu_floor_percent")
    private val managedFanModeKey = intPreferencesKey("managed_fan_mode")
    private val fanModeBeforeOffKey = intPreferencesKey("fan_mode_before_master_off")
    private val activeTierKey = stringPreferencesKey("active_tier_label")
    private val primeCoreBoostKey = booleanPreferencesKey("prime_core_boost_limited")
    private val learnedPeakKey = floatPreferencesKey("learned_peak_w")
    private val autoTdpDefaultKey = booleanPreferencesKey("auto_tdp_default_enabled")
    private val autoTdpFpsTargetKey = intPreferencesKey("auto_tdp_fps_target")
    private val autoTdpAggressiveParkKey = booleanPreferencesKey("auto_tdp_aggressive_park")
    private val autoTdpBiasKey = stringPreferencesKey("auto_tdp_bias")
    // AutoTDP's learned per-SoC power model (CPU/GPU split), stored as JSON.
    private val powerModelKey = stringPreferencesKey("power_model_json")
    private val powerModelJson = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    // AutoTDP per-app warm-start memory: package → (policy id → cap %). Policy ids are stringified
    // because JSON object keys must be strings.
    private val autoTdpCapsKey = stringPreferencesKey("auto_tdp_caps_json")
    private val autoTdpKneesKey = stringPreferencesKey("autotdp_knees_json")
    private val efficiencyBaselinesKey = stringPreferencesKey("efficiency_baselines_json")

    // In-game overlay (OSD) preferences.
    private val overlayEnabledKey = booleanPreferencesKey("overlay_enabled")
    private val overlayProfiledOnlyKey = booleanPreferencesKey("overlay_profiled_apps_only")
    private val quickAccessEnabledKey = booleanPreferencesKey("quick_access_enabled")
    private val quickAccessShowHandleKey = booleanPreferencesKey("quick_access_show_handle")
    private val quickAccessComboKey = stringPreferencesKey("quick_access_combo")
    private val quickAccessPerGameScopeKey = booleanPreferencesKey("quick_access_per_game_scope")
    private val overlayPresetKey = stringPreferencesKey("overlay_preset")
    private val overlayElementsKey = stringPreferencesKey("overlay_elements")
    private val overlayOpacityKey = intPreferencesKey("overlay_opacity")
    private val overlayScaleDetailedKey = intPreferencesKey("overlay_scale_detailed")
    private val overlayScaleFullKey = intPreferencesKey("overlay_scale_full")
    private val overlayPosXKey = intPreferencesKey("overlay_pos_x")
    private val overlayPosYKey = intPreferencesKey("overlay_pos_y")
    private val overlayScaleCompactKey = intPreferencesKey("overlay_scale_compact")
    private val overlayPanelAnchorKey = stringPreferencesKey("overlay_panel_anchor")
    private val overlayCompactAnchorKey = stringPreferencesKey("overlay_compact_anchor")
    private val overlayCompactPosXKey = intPreferencesKey("overlay_compact_pos_x")
    private val overlayCompactPosYKey = intPreferencesKey("overlay_compact_pos_y")
    private val fanCurveKey = stringPreferencesKey("fan_curve")
    private val fanResponseKey = intPreferencesKey("fan_response_step")
    private val fanBiasKey = intPreferencesKey("fan_bias")
    private val fanSmartKey = booleanPreferencesKey("fan_smart_enabled")
    private val fanTargetTempKey = intPreferencesKey("fan_target_temp")
    private val rgbModeKey = stringPreferencesKey("rgb_mode")
    private val rgbManualTargetKey = stringPreferencesKey("rgb_manual_target")
    private val rgbManualLeftColorKey = intPreferencesKey("rgb_manual_left_color")
    private val rgbManualLeftBrightnessKey = floatPreferencesKey("rgb_manual_left_brightness")
    private val rgbManualRightColorKey = intPreferencesKey("rgb_manual_right_color")
    private val rgbManualRightBrightnessKey = floatPreferencesKey("rgb_manual_right_brightness")

    // Custom-mode snapshot: preserved across preset applies so cycling back to Custom restores it.
    private val customPtEnabledKey = booleanPreferencesKey("custom_pt_enabled")
    private val customPtPercentKey = intPreferencesKey("custom_pt_percent")
    private val customPtCpuOnlyKey = booleanPreferencesKey("custom_pt_cpu_only")
    private val customGpuLockedKey = booleanPreferencesKey("custom_gpu_locked")
    private val customGpuFloorKey = intPreferencesKey("custom_gpu_floor_percent")
    private val customCpuFloorKey = intPreferencesKey("custom_cpu_floor_percent")
    private val customPrimeBoostKey = booleanPreferencesKey("custom_prime_core_boost")
    private val customGovernorLabelKey = stringPreferencesKey("custom_governor_label")

    val settings: Flow<AppSettings> = context.settingsDataStore.data.map { preferences ->
        AppSettings(
            themeId = preferences[themeIdKey]?.let(::parseThemeId) ?: PulseThemeId.SIGNAL,
            colorSource = preferences[colorSourceKey]
                ?.let(::parseColorSource)
                ?: AppColorSource.SYSTEM,
            accentColor = preferences[accentColorKey] ?: 0xFF3F51B5.toInt(),
            tileTapBehavior = preferences[tileTapBehaviorKey]
                ?.let(::parseBehavior)
                ?: TileInteractionBehavior.SHOW_DIALOG,
            pulseEnabled = preferences[pulseEnabledKey] ?: true,
            applyLastProfileOnBoot = preferences[applyLastProfileOnBootKey] ?: false,
            detailedLoggingEnabled = preferences[detailedLoggingKey] ?: false,
            sleepProfileEnabled = preferences[sleepProfileEnabledKey] ?: false,
            sleepProfileId = preferences[sleepProfileIdKey],
            hasPromptedQuickSettingsTile = preferences[quickSettingsTilePromptShownKey] ?: false,
            isQuickSettingsTileAdded = preferences[quickSettingsTileAddedKey] ?: false,
            batteryOptPromptShown = preferences[batteryOptPromptShownKey] ?: false,
            dualRefreshGlobalsMigrated = preferences[dualRefreshGlobalsMigratedKey] ?: false,
            powerTargetEnabled = preferences[powerTargetEnabledKey] ?: false,
            powerTargetPercent = preferences[powerTargetPercentKey] ?: 100,
            powerTargetCpuOnly = preferences[powerTargetCpuOnlyKey] ?: false,
            gpuLocked = preferences[gpuLockedKey] ?: false,
            gpuFloorPercent = preferences[gpuFloorPercentKey] ?: 0,
            cpuFloorPercent = preferences[cpuFloorPercentKey] ?: 0,
            managedFanMode = preferences[managedFanModeKey],
            activeTierLabel = preferences[activeTierKey] ?: "Custom",
            primeCoreBoostLimited = preferences[primeCoreBoostKey] ?: false,
            learnedPeakW = preferences[learnedPeakKey] ?: 0f,
            autoTdpDefaultEnabled = preferences[autoTdpDefaultKey] ?: false,
            autoTdpFpsTarget = preferences[autoTdpFpsTargetKey] ?: 60,
            autoTdpAggressivePark = preferences[autoTdpAggressiveParkKey] ?: true,
            autoTdpBias = preferences[autoTdpBiasKey]?.let(::parseAutoTdpBias) ?: AutoTdpBias.EFFICIENT,
            overlayEnabled = preferences[overlayEnabledKey] ?: false,
            overlayProfiledAppsOnly = preferences[overlayProfiledOnlyKey] ?: false,
            quickAccessEnabled = preferences[quickAccessEnabledKey] ?: false,
            quickAccessShowHandle = preferences[quickAccessShowHandleKey] ?: true,
            quickAccessCombo = preferences[quickAccessComboKey],
            quickAccessPerGameScope = preferences[quickAccessPerGameScopeKey] ?: true,
            overlayPreset = preferences[overlayPresetKey]?.let(::parseOverlayPreset) ?: OverlayPreset.COMPACT,
            // Existing users (no element key yet) inherit their saved preset's bundle — no migration logic needed.
            overlayElements = preferences[overlayElementsKey]?.let(::parseOverlayElements)
                ?: (preferences[overlayPresetKey]?.let(::parseOverlayPreset) ?: OverlayPreset.COMPACT).elements,
            overlayOpacity = preferences[overlayOpacityKey] ?: 90,
            overlayScaleDetailed = OverlayScale.clamp(preferences[overlayScaleDetailedKey] ?: OverlayScale.DEFAULT),
            overlayScaleFull = OverlayScale.clamp(preferences[overlayScaleFullKey] ?: OverlayScale.DEFAULT),
            overlayPosX = preferences[overlayPosXKey] ?: 24,
            overlayPosY = preferences[overlayPosYKey] ?: 48,
            overlayScaleCompact = OverlayScale.clamp(preferences[overlayScaleCompactKey] ?: OverlayScale.DEFAULT),
            // No key = a pre-hotfix install: the panels stay where they were dragged, Compact at the top centre.
            overlayPanelAnchor = OverlayAnchor.parse(preferences[overlayPanelAnchorKey]) ?: OverlayAnchor.CUSTOM,
            overlayCompactAnchor = OverlayAnchor.parse(preferences[overlayCompactAnchorKey]) ?: OverlayAnchor.TOP,
            overlayCompactPosX = preferences[overlayCompactPosXKey] ?: 0,
            overlayCompactPosY = preferences[overlayCompactPosYKey] ?: 0,
            rgbMode = preferences[rgbModeKey]?.let(::parseRgbMode) ?: RgbMode.OFF,
            rgbManualTarget = preferences[rgbManualTargetKey]?.let(::parseRgbStick) ?: RgbStick.BOTH,
            rgbManualLeftColor = preferences[rgbManualLeftColorKey] ?: 0xFF3F6BFF.toInt(),
            rgbManualLeftBrightness = preferences[rgbManualLeftBrightnessKey] ?: 1f,
            rgbManualRightColor = preferences[rgbManualRightColorKey] ?: 0xFF3F6BFF.toInt(),
            rgbManualRightBrightness = preferences[rgbManualRightBrightnessKey] ?: 1f,
            fanCurve = FanCurve.parse(preferences[fanCurveKey]),
            fanResponseStep = preferences[fanResponseKey] ?: FanCurve.DEFAULT_SLEW,
            fanBias = preferences[fanBiasKey] ?: 0,
            fanSmartEnabled = preferences[fanSmartKey] ?: true,
            fanTargetTempC = preferences[fanTargetTempKey] ?: FanTempController.DEFAULT_TARGET_C,
        )
    }

    suspend fun persistRgbMode(mode: RgbMode) {
        context.settingsDataStore.edit { preferences -> preferences[rgbModeKey] = mode.name }
    }

    suspend fun persistRgbManualTarget(target: RgbStick) {
        context.settingsDataStore.edit { preferences -> preferences[rgbManualTargetKey] = target.name }
    }

    /** Persist one stick's color + brightness (or both when [stick] is BOTH). Color is ARGB at full value. */
    suspend fun persistRgbManualStick(stick: RgbStick, color: Int, brightness: Float) {
        context.settingsDataStore.edit { preferences ->
            if (stick != RgbStick.RIGHT) {
                preferences[rgbManualLeftColorKey] = color
                preferences[rgbManualLeftBrightnessKey] = brightness
            }
            if (stick != RgbStick.LEFT) {
                preferences[rgbManualRightColorKey] = color
                preferences[rgbManualRightBrightnessKey] = brightness
            }
        }
    }

    private fun parseRgbMode(raw: String): RgbMode =
        runCatching { RgbMode.valueOf(raw) }.getOrDefault(RgbMode.OFF)

    private fun parseRgbStick(raw: String): RgbStick =
        runCatching { RgbStick.valueOf(raw) }.getOrDefault(RgbStick.BOTH)

    suspend fun persistPulseEnabled(enabled: Boolean) {
        context.settingsDataStore.edit { preferences ->
            preferences[pulseEnabledKey] = enabled
            // Turning PULSE on starts a new managed period, so the next OFF must hand back again.
            if (enabled) preferences[stockHandBackDoneKey] = false
            // The fan mode the hand-back put aside comes back, unless another was picked meanwhile.
            if (enabled) {
                val kept = preferences[fanModeBeforeOffKey]
                if (kept != null && preferences[managedFanModeKey] == null) preferences[managedFanModeKey] = kept
                preferences.remove(fanModeBeforeOffKey)
            }
        }
    }

    /** Has the hand-back to stock already run for this master-OFF period? */
    suspend fun stockHandBackDone(): Boolean =
        context.settingsDataStore.data.first()[stockHandBackDoneKey] ?: false

    /**
     * Record the hand-back as done — only if PULSE is still off, checked in the same write. The hand-back takes seconds:
     * if PULSE was turned back on meanwhile, recording it made the NEXT master off skip the hand-back and leave PULSE's
     * tuning on the device (2.0.5; 2026-12-21 review). Absent = PULSE on (the default).
     */
    suspend fun persistStockHandBackDone() {
        context.settingsDataStore.edit { preferences ->
            if (preferences[pulseEnabledKey] == false) preferences[stockHandBackDoneKey] = true
        }
    }

    suspend fun persistOverlayEnabled(enabled: Boolean) {
        context.settingsDataStore.edit { preferences -> preferences[overlayEnabledKey] = enabled }
    }

    suspend fun persistOverlayProfiledAppsOnly(enabled: Boolean) {
        context.settingsDataStore.edit { preferences -> preferences[overlayProfiledOnlyKey] = enabled }
    }

    suspend fun persistQuickAccessEnabled(enabled: Boolean) {
        context.settingsDataStore.edit { preferences -> preferences[quickAccessEnabledKey] = enabled }
    }

    suspend fun persistQuickAccessShowHandle(show: Boolean) {
        context.settingsDataStore.edit { preferences -> preferences[quickAccessShowHandleKey] = show }
    }

    suspend fun persistQuickAccessCombo(combo: String?) {
        context.settingsDataStore.edit { preferences ->
            if (combo.isNullOrBlank()) preferences.remove(quickAccessComboKey) else preferences[quickAccessComboKey] = combo
        }
    }

    suspend fun persistQuickAccessPerGameScope(perGame: Boolean) {
        context.settingsDataStore.edit { preferences -> preferences[quickAccessPerGameScopeKey] = perGame }
    }

    suspend fun persistOverlayPreset(preset: OverlayPreset) {
        context.settingsDataStore.edit { preferences -> preferences[overlayPresetKey] = preset.name }
    }

    /** Persist the chosen overlay items as a comma-joined name list (empty string = nothing shown). */
    suspend fun persistOverlayElements(elements: Set<OverlayElement>) {
        context.settingsDataStore.edit { preferences ->
            preferences[overlayElementsKey] = elements.joinToString(",") { it.name }
        }
    }

    /** Persist the Custom fan curve as a "temp:percent,…" string (see [FanCurve.serialize]). */
    suspend fun persistFanCurve(curve: FanCurve) {
        context.settingsDataStore.edit { preferences -> preferences[fanCurveKey] = curve.serialize() }
    }

    /** Persist the fan slew rate (%/second the fan ramps toward the curve); clamped to the editor range. */
    suspend fun persistFanResponseStep(step: Int) {
        context.settingsDataStore.edit { preferences ->
            preferences[fanResponseKey] = step.coerceIn(FanCurve.MIN_SLEW, FanCurve.MAX_SLEW)
        }
    }

    /** Persist the Cooler/Quieter bias (% offset, ±[FanCurve.MAX_BIAS]); + = cooler/louder, − = quieter. */
    suspend fun persistFanBias(bias: Int) {
        context.settingsDataStore.edit { preferences ->
            preferences[fanBiasKey] = bias.coerceIn(-FanCurve.MAX_BIAS, FanCurve.MAX_BIAS)
        }
    }

    /** Persist whether the Smart (closed-loop temp-target) Custom fan controller is enabled vs the manual curve. */
    suspend fun persistFanSmartEnabled(enabled: Boolean) {
        context.settingsDataStore.edit { preferences -> preferences[fanSmartKey] = enabled }
    }

    /** Persist the Smart-mode target SoC temperature (°C), clamped to the controller's selectable band. */
    suspend fun persistFanTargetTemp(tempC: Int) {
        context.settingsDataStore.edit { preferences ->
            preferences[fanTargetTempKey] = tempC.coerceIn(FanTempController.TARGET_MIN_C, FanTempController.TARGET_MAX_C)
        }
    }

    suspend fun persistOverlayOpacity(opacity: Int) {
        context.settingsDataStore.edit { preferences ->
            preferences[overlayOpacityKey] = opacity.coerceIn(40, 100)
        }
    }

    /** One overlay layout's size. */
    suspend fun persistOverlayScale(preset: OverlayPreset, percent: Int) {
        val key = when (preset) {
            OverlayPreset.COMPACT -> overlayScaleCompactKey
            OverlayPreset.DETAILED -> overlayScaleDetailedKey
            OverlayPreset.FULL -> overlayScaleFullKey
        }
        context.settingsDataStore.edit { preferences -> preferences[key] = OverlayScale.clamp(percent) }
    }

    /**
     * Where an overlay layout group sits ([OverlayPlacement]): a picked spot, or [OverlayAnchor.CUSTOM] with the dragged
     * top-left. A picked spot leaves the last dragged position saved.
     */
    suspend fun persistOverlaySpot(group: OverlayPlacement.Group, spot: OverlayPlacement.Spot) {
        context.settingsDataStore.edit { preferences ->
            val (anchorKey, xKey, yKey) = when (group) {
                OverlayPlacement.Group.COMPACT -> Triple(overlayCompactAnchorKey, overlayCompactPosXKey, overlayCompactPosYKey)
                OverlayPlacement.Group.PANEL -> Triple(overlayPanelAnchorKey, overlayPosXKey, overlayPosYKey)
            }
            preferences[anchorKey] = spot.anchor.name
            if (spot.anchor == OverlayAnchor.CUSTOM) {
                preferences[xKey] = spot.x
                preferences[yKey] = spot.y
            }
        }
    }

    suspend fun persistLearnedPeakW(watts: Float) {
        context.settingsDataStore.edit { preferences ->
            preferences[learnedPeakKey] = watts
        }
    }

    suspend fun persistAutoTdpDefaultEnabled(enabled: Boolean) {
        context.settingsDataStore.edit { preferences ->
            preferences[autoTdpDefaultKey] = enabled
        }
    }

    /**
     * The global mode in ONE write: AutoTDP on or off and, with it off, the tier ([tierLabel] null = keep the saved one).
     * Two writes let everything that follows the settings see AutoTDP off over the OLD tier for a moment.
     */
    suspend fun persistGlobalMode(autoTdp: Boolean, tierLabel: String?) {
        context.settingsDataStore.edit { preferences ->
            preferences[autoTdpDefaultKey] = autoTdp
            if (tierLabel != null) preferences[activeTierKey] = tierLabel
        }
    }

    suspend fun persistAutoTdpFpsTarget(target: Int) {
        context.settingsDataStore.edit { preferences ->
            preferences[autoTdpFpsTargetKey] = target
        }
    }

    suspend fun persistAutoTdpAggressivePark(enabled: Boolean) {
        context.settingsDataStore.edit { preferences ->
            preferences[autoTdpAggressiveParkKey] = enabled
        }
    }

    suspend fun persistAutoTdpBias(bias: AutoTdpBias) {
        context.settingsDataStore.edit { preferences -> preferences[autoTdpBiasKey] = bias.name }
    }

    private fun parseAutoTdpBias(raw: String): AutoTdpBias =
        runCatching { AutoTdpBias.valueOf(raw) }.getOrDefault(AutoTdpBias.EFFICIENT)

    /** The learned power model for [soc]; a fresh model when none is stored or the SoC changed. */
    suspend fun loadPowerModel(soc: String): PowerModel {
        val raw = context.settingsDataStore.data.first()[powerModelKey] ?: return PowerModel(soc = soc)
        val model = runCatching { powerModelJson.decodeFromString<PowerModel>(raw) }.getOrNull()
        return if (model != null && model.soc == soc) model else PowerModel(soc = soc)
    }

    suspend fun persistPowerModel(model: PowerModel) {
        withContext(NonCancellable) {
            context.settingsDataStore.edit { preferences ->
                preferences[powerModelKey] = powerModelJson.encodeToString(model)
            }
        }
    }

    /** A previous session's converged AutoTDP caps (policy id → percent) for [pkg]; null if none. */
    suspend fun loadAutoTdpCaps(pkg: String): Map<Int, Int>? {
        val raw = context.settingsDataStore.data.first()[autoTdpCapsKey] ?: return null
        val all = runCatching {
            powerModelJson.decodeFromString<Map<String, Map<String, Int>>>(raw)
        }.getOrNull() ?: return null
        return all[pkg]
            ?.mapNotNull { (k, v) -> k.toIntOrNull()?.let { it to v } }
            ?.toMap()
            ?.takeIf { it.isNotEmpty() }
    }

    /** Packages with a persisted AutoTDP operating point (warm-start available) — drives the per-app "tuned" badge. */
    val autoTdpLearnedPackages: Flow<Set<String>> =
        context.settingsDataStore.data.map { prefs ->
            prefs[autoTdpCapsKey]?.let { raw ->
                runCatching {
                    powerModelJson.decodeFromString<Map<String, Map<String, Int>>>(raw).keys
                }.getOrNull()
            }.orEmpty()
        }

    /** The per-game efficiency baseline for [key] ([com.kei.pulse.model.EfficiencyBaseline.key] —
     *  pkg|bias|target); a fresh empty baseline when none is stored yet. */
    suspend fun loadEfficiencyBaseline(key: String): com.kei.pulse.model.EfficiencyBaseline {
        val raw = context.settingsDataStore.data.first()[efficiencyBaselinesKey]
            ?: return com.kei.pulse.model.EfficiencyBaseline()
        val all = runCatching {
            powerModelJson.decodeFromString<Map<String, com.kei.pulse.model.EfficiencyBaseline>>(raw)
        }.getOrNull()
        return all?.get(key) ?: com.kei.pulse.model.EfficiencyBaseline()
    }

    /** Persist the folded [baseline] for [key] (read-modify-write of the whole nested map). */
    suspend fun persistEfficiencyBaseline(key: String, baseline: com.kei.pulse.model.EfficiencyBaseline) {
        withContext(NonCancellable) {
            context.settingsDataStore.edit { preferences ->
                val current = preferences[efficiencyBaselinesKey]?.let { raw ->
                    runCatching {
                        powerModelJson.decodeFromString<Map<String, com.kei.pulse.model.EfficiencyBaseline>>(raw)
                    }.getOrNull()
                }.orEmpty().toMutableMap()
                current[key] = baseline
                preferences[efficiencyBaselinesKey] = powerModelJson.encodeToString(current)
            }
        }
    }

    /** B5: the remembered knee for [key] ([com.kei.pulse.model.KneeMemory.key]); null when none (or unreadable). */
    suspend fun loadKneeMemory(key: String): com.kei.pulse.model.KneeMemory? {
        val raw = context.settingsDataStore.data.first()[autoTdpKneesKey] ?: return null
        return runCatching {
            powerModelJson.decodeFromString<Map<String, com.kei.pulse.model.KneeMemory>>(raw)
        }.getOrNull()?.get(key)
    }

    /** B5: remember [memory] under [key] (read-modify-write; the newest [com.kei.pulse.model.KneeMemory.MAX_KEYS] kept). */
    suspend fun persistKneeMemory(key: String, memory: com.kei.pulse.model.KneeMemory) {
        withContext(NonCancellable) {
            context.settingsDataStore.edit { preferences ->
                val current = preferences[autoTdpKneesKey]?.let { raw ->
                    runCatching {
                        powerModelJson.decodeFromString<Map<String, com.kei.pulse.model.KneeMemory>>(raw)
                    }.getOrNull()
                }.orEmpty()
                preferences[autoTdpKneesKey] =
                    powerModelJson.encodeToString(com.kei.pulse.model.KneeMemory.put(current, key, memory))
            }
        }
    }

    /** DEV-ONLY: drop every remembered knee whose key starts with [keyPrefix] (a test's poisoned memory). Returns how many. */
    suspend fun forgetKneeMemory(keyPrefix: String): Int {
        var dropped = 0
        withContext(NonCancellable) {
            context.settingsDataStore.edit { preferences ->
                val current = preferences[autoTdpKneesKey]?.let { raw ->
                    runCatching {
                        powerModelJson.decodeFromString<Map<String, com.kei.pulse.model.KneeMemory>>(raw)
                    }.getOrNull()
                } ?: return@edit
                val kept = current.filterKeys { !it.startsWith(keyPrefix) }
                dropped = current.size - kept.size
                preferences[autoTdpKneesKey] = powerModelJson.encodeToString(kept)
            }
        }
        return dropped
    }

    /** Remember [caps] (policy id → percent) as [pkg]'s AutoTDP warm-start point for next launch. */
    suspend fun persistAutoTdpCaps(pkg: String, caps: Map<Int, Int>) {
        withContext(NonCancellable) {
            context.settingsDataStore.edit { preferences ->
                val current = preferences[autoTdpCapsKey]?.let { raw ->
                    runCatching {
                        powerModelJson.decodeFromString<Map<String, Map<String, Int>>>(raw)
                    }.getOrNull()
                }.orEmpty().toMutableMap()
                current[pkg] = caps.mapKeys { it.key.toString() }
                preferences[autoTdpCapsKey] = powerModelJson.encodeToString(current)
            }
        }
    }

    /** Reactive learned model for the EST PK readout (null when none stored yet). */
    val powerModel: Flow<PowerModel?> = context.settingsDataStore.data.map { preferences ->
        preferences[powerModelKey]?.let { raw ->
            runCatching { powerModelJson.decodeFromString<PowerModel>(raw) }.getOrNull()
        }
    }

    val customTuning: Flow<CustomTuning> = context.settingsDataStore.data.map { preferences ->
        CustomTuning(
            powerTargetEnabled = preferences[customPtEnabledKey] ?: false,
            powerTargetPercent = preferences[customPtPercentKey] ?: 100,
            powerTargetCpuOnly = preferences[customPtCpuOnlyKey] ?: false,
            gpuLocked = preferences[customGpuLockedKey] ?: false,
            gpuFloorPercent = preferences[customGpuFloorKey] ?: 0,
            cpuFloorPercent = preferences[customCpuFloorKey] ?: 0,
            primeCoreBoostLimited = preferences[customPrimeBoostKey] ?: false,
            governorLabel = preferences[customGovernorLabelKey],
        )
    }

    suspend fun persistCustomTuning(tuning: CustomTuning) {
        withContext(NonCancellable) { context.settingsDataStore.edit { preferences ->
            preferences[customPtEnabledKey] = tuning.powerTargetEnabled
            preferences[customPtPercentKey] = tuning.powerTargetPercent
            preferences[customPtCpuOnlyKey] = tuning.powerTargetCpuOnly
            preferences[customGpuLockedKey] = tuning.gpuLocked
            preferences[customGpuFloorKey] = tuning.gpuFloorPercent
            preferences[customCpuFloorKey] = tuning.cpuFloorPercent
            preferences[customPrimeBoostKey] = tuning.primeCoreBoostLimited
            // Preferences DataStore can't hold null — remove the key when no governor is remembered.
            tuning.governorLabel
                ?.let { preferences[customGovernorLabelKey] = it }
                ?: preferences.remove(customGovernorLabelKey)
        } }
    }

    suspend fun persistActiveTierLabel(label: String) {
        context.settingsDataStore.edit { preferences ->
            preferences[activeTierKey] = label
        }
    }

    /**
     * An AMBIENT tier change made OUTSIDE the ViewModel (the QS tile, the Quick Access bar's All-games
     * mode): persist the tier label AND the side-control flags that tier implies, through the same tested
     * resolver the in-app path uses ([com.kei.pulse.model.TierTransition]). Those paths used to write only
     * the label, so the app later showed a Power Target / GPU-floor chip as set under a preset that had
     * released it on the device (GitHub #26's class: UI says one thing, sysfs another).
     *
     * NOT for a per-app session apply — that is temporary and must leave the ambient flags alone, because
     * the game-exit restore re-pins the device FROM them.
     */
    suspend fun persistAmbientTier(tier: com.kei.pulse.model.PowerTier) {
        val current = settings.first()
        val after = if (tier == com.kei.pulse.model.PowerTier.CUSTOM) {
            com.kei.pulse.model.TierTransition.afterCustomRestore(customTuning.first())
        } else {
            com.kei.pulse.model.TierTransition.afterPreset(
                com.kei.pulse.model.SideControlState(
                    powerTargetEnabled = current.powerTargetEnabled,
                    powerTargetPercent = current.powerTargetPercent,
                    powerTargetCpuOnly = current.powerTargetCpuOnly,
                    gpuLocked = current.gpuLocked,
                    gpuFloorPercent = current.gpuFloorPercent,
                    cpuFloorPercent = current.cpuFloorPercent,
                    primeCoreBoostLimited = current.primeCoreBoostLimited,
                ),
            )
        }
        persistTuningState(
            powerTargetEnabled = after.powerTargetEnabled,
            powerTargetPercent = after.powerTargetPercent,
            powerTargetCpuOnly = after.powerTargetCpuOnly,
            gpuLocked = after.gpuLocked,
            gpuFloorPercent = after.gpuFloorPercent,
            cpuFloorPercent = after.cpuFloorPercent,
            activeTierLabel = tier.label,
            primeCoreBoostLimited = after.primeCoreBoostLimited,
        )
    }

    /** The fan mode PULSE holds globally (vs the system Fan tile). null clears it (PULSE releases the fan). */
    suspend fun persistManagedFanMode(mode: Int?) {
        context.settingsDataStore.edit { preferences ->
            if (mode == null) preferences.remove(managedFanModeKey) else preferences[managedFanModeKey] = mode
        }
    }

    /**
     * Master off: PULSE lets go of the fan but remembers the user's pick for the next ON. It used to be erased, so after
     * off and on again no fan mode was selected and PULSE left the fan alone (2.0.5 and before). Only while PULSE is really
     * off, checked in the same write: a hand-back finishing after PULSE was turned back on must not touch the pick.
     */
    suspend fun releaseFanForMasterOff() {
        context.settingsDataStore.edit { preferences ->
            if (preferences[pulseEnabledKey] != false) return@edit
            preferences[managedFanModeKey]?.let { preferences[fanModeBeforeOffKey] = it }
            preferences.remove(managedFanModeKey)
        }
    }

    suspend fun persistTileTapBehavior(behavior: TileInteractionBehavior) {
        context.settingsDataStore.edit { preferences ->
            preferences[tileTapBehaviorKey] = behavior.name
        }
    }

    suspend fun persistApplyLastProfileOnBoot(enabled: Boolean) {
        context.settingsDataStore.edit { preferences ->
            preferences[applyLastProfileOnBootKey] = enabled
        }
    }

    suspend fun persistDetailedLogging(enabled: Boolean) {
        context.settingsDataStore.edit { preferences ->
            preferences[detailedLoggingKey] = enabled
        }
    }

    suspend fun persistSleepProfileEnabled(enabled: Boolean) {
        context.settingsDataStore.edit { preferences ->
            preferences[sleepProfileEnabledKey] = enabled
        }
    }

    suspend fun persistSleepProfileId(profileId: String?) {
        context.settingsDataStore.edit { preferences ->
            if (profileId == null) {
                preferences.remove(sleepProfileIdKey)
            } else {
                preferences[sleepProfileIdKey] = profileId
            }
        }
    }

    suspend fun persistSleepProfile(enabled: Boolean, profileId: String?) {
        context.settingsDataStore.edit { preferences ->
            preferences[sleepProfileEnabledKey] = enabled
            if (profileId == null) {
                preferences.remove(sleepProfileIdKey)
            } else {
                preferences[sleepProfileIdKey] = profileId
            }
        }
    }

    suspend fun persistQuickSettingsTilePromptShown() {
        context.settingsDataStore.edit { preferences ->
            preferences[quickSettingsTilePromptShownKey] = true
        }
    }

    suspend fun persistBatteryOptPromptShown() {
        context.settingsDataStore.edit { preferences ->
            preferences[batteryOptPromptShownKey] = true
        }
    }

    /** One-way latch: the one-time dual-display refresh-globals migration has run (never reset). */
    suspend fun persistDualRefreshGlobalsMigrated() {
        context.settingsDataStore.edit { preferences ->
            preferences[dualRefreshGlobalsMigratedKey] = true
        }
    }

    suspend fun persistQuickSettingsTileAdded(isAdded: Boolean) {
        context.settingsDataStore.edit { preferences ->
            preferences[quickSettingsTileAddedKey] = isAdded
        }
    }

    suspend fun persistThemeId(themeId: PulseThemeId) {
        context.settingsDataStore.edit { preferences ->
            preferences[themeIdKey] = themeId.name
        }
    }

    suspend fun persistColorSource(colorSource: AppColorSource) {
        context.settingsDataStore.edit { preferences ->
            preferences[colorSourceKey] = colorSource.name
        }
    }

    suspend fun persistAccentColor(accentColor: Int) {
        context.settingsDataStore.edit { preferences ->
            preferences[accentColorKey] = accentColor
        }
    }

    suspend fun persistTuningState(
        powerTargetEnabled: Boolean,
        powerTargetPercent: Int,
        powerTargetCpuOnly: Boolean,
        gpuLocked: Boolean,
        gpuFloorPercent: Int,
        cpuFloorPercent: Int,
        activeTierLabel: String,
        primeCoreBoostLimited: Boolean,
    ) {
        withContext(NonCancellable) { context.settingsDataStore.edit { preferences ->
            preferences[powerTargetEnabledKey] = powerTargetEnabled
            preferences[powerTargetPercentKey] = powerTargetPercent
            preferences[powerTargetCpuOnlyKey] = powerTargetCpuOnly
            preferences[gpuLockedKey] = gpuLocked
            preferences[gpuFloorPercentKey] = gpuFloorPercent
            preferences[cpuFloorPercentKey] = cpuFloorPercent
            preferences[activeTierKey] = activeTierLabel
            preferences[primeCoreBoostKey] = primeCoreBoostLimited
        } }
    }

    private fun parseBehavior(raw: String): TileInteractionBehavior {
        return runCatching { TileInteractionBehavior.valueOf(raw) }
            .getOrDefault(TileInteractionBehavior.SHOW_DIALOG)
    }

    private fun parseThemeId(raw: String): PulseThemeId =
        when (raw) {
            // "The Grid" was replaced by Ad Astra — keep anyone who had it selected on the successor.
            "GRID" -> PulseThemeId.ADASTRA
            else -> runCatching { PulseThemeId.valueOf(raw) }.getOrDefault(PulseThemeId.SIGNAL)
        }

    private fun parseColorSource(raw: String): AppColorSource {
        return runCatching { AppColorSource.valueOf(raw) }
            .getOrDefault(AppColorSource.SYSTEM)
    }

    private fun parseOverlayPreset(raw: String): OverlayPreset =
        runCatching { OverlayPreset.valueOf(raw) }.getOrDefault(OverlayPreset.COMPACT)

    /** Comma-joined names → element set, skipping any name a newer build renamed/removed (never throws). */
    private fun parseOverlayElements(raw: String): Set<OverlayElement> =
        raw.split(",")
            .mapNotNull { name -> runCatching { OverlayElement.valueOf(name.trim()) }.getOrNull() }
            .toSet()
}
