package com.kei.pulse.data

import android.content.Context
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.kei.pulse.model.PerAppConfig
import com.kei.pulse.model.PerAppRestoreState
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

// corruptionHandler: a corrupted preferences_pb otherwise throws on EVERY read forever — the
// crash-on-open-until-data-wipe class (see SettingsStorage). Reset this store, log, keep the app alive.
private val Context.perAppDataStore by preferencesDataStore(
    name = "pulse_per_app",
    corruptionHandler = ReplaceFileCorruptionHandler {
        PulseStoreHealth.corrupted = true
        com.kei.pulse.data.PulseLog.e("PulseStore", "pulse_per_app corrupted — resetting to defaults", it)
        emptyPreferences()
    },
)

class PerAppConfigStorage(private val context: Context) {

    private val enabledKey = booleanPreferencesKey("per_app_enabled")
    private val configsKey = stringPreferencesKey("per_app_configs")
    private val restoreKey = stringPreferencesKey("per_app_restore")
    private val switchNoticesKey = booleanPreferencesKey("per_app_switch_notices")
    private val batteryWhKey = floatPreferencesKey("battery_capacity_wh")
    private val overlayOverridesKey = stringPreferencesKey("overlay_overrides")
    /** The raw profile list, set aside ONCE if it was ever unreadable as a whole (never overwritten). */
    private val unreadableConfigsKey = stringPreferencesKey("per_app_configs_unreadable")
    private val json = Json { ignoreUnknownKeys = true }
    @Volatile private var keptLogged = false

    /**
     * Read-modify-write of the profile list that can never lose an entry (see [PerAppConfigCodec]): entries
     * this build can't read are carried through, and a list unreadable as a whole is set aside under its own
     * key before anything new is written over it.
     */
    private suspend fun editConfigs(
        replacedPackages: Set<String>,
        transform: (List<PerAppConfig>) -> List<PerAppConfig>,
    ) {
        context.perAppDataStore.edit { preferences ->
            val decoded = PerAppConfigCodec.decode(json, preferences[configsKey])
            decoded.unreadable?.let { raw ->
                if (preferences[unreadableConfigsKey] == null) preferences[unreadableConfigsKey] = raw
                com.kei.pulse.data.PulseLog.e("PulseStore", "per-app profile list unreadable — set aside (${raw.length} chars) before writing")
            }
            if (decoded.kept.isNotEmpty() && !keptLogged) {
                keptLogged = true // once per process — the draw tracker writes this list every ~30 s in-game
                com.kei.pulse.data.PulseLog.w("PulseStore", "${decoded.kept.size} per-app profile(s) unreadable by this build — kept as-is")
            }
            preferences[configsKey] = PerAppConfigCodec.encode(
                json, transform(decoded.configs), decoded.kept, replacedPackages, decoded.extraFields,
            )
        }
    }

    /**
     * Per-app overlay choice (GitHub #20): package → true (always show over it) / false (never). An absent
     * package follows the global overlay switches. Deliberately stored APART from [PerAppConfig]: a config is
     * a TUNING binding — its mere existence makes PULSE bind the app and stops the global AutoTDP default
     * from engaging it — so "just hide the overlay over this app" must never create one.
     */
    val overlayOverrides: Flow<Map<String, Boolean>> = context.perAppDataStore.data.map { preferences ->
        preferences[overlayOverridesKey]
            ?.let { raw -> runCatching { json.decodeFromString<Map<String, Boolean>>(raw) }.getOrNull() }
            .orEmpty()
    }

    /** Set (true/false) or clear (null = follow the global switches) one app's overlay choice. */
    suspend fun setOverlayOverride(packageName: String, show: Boolean?) {
        context.perAppDataStore.edit { preferences ->
            val current = preferences[overlayOverridesKey]
                ?.let { raw -> runCatching { json.decodeFromString<Map<String, Boolean>>(raw) }.getOrNull() }
                .orEmpty()
            val updated = if (show == null) current - packageName else current + (packageName to show)
            preferences[overlayOverridesKey] = json.encodeToString(updated)
        }
    }

    /** Full-battery energy (Wh) captured from sysfs; 0 = not yet read. */
    val batteryCapacityWh: Flow<Float> = context.perAppDataStore.data.map { preferences ->
        preferences[batteryWhKey] ?: 0f
    }

    suspend fun persistBatteryCapacityWh(wh: Float) {
        context.perAppDataStore.edit { preferences ->
            preferences[batteryWhKey] = wh
        }
    }

    /** Records measured draw (peak + smoothed average) for a configured app. */
    suspend fun updateMeasuredDraw(packageName: String, peakW: Float, avgW: Float) {
        editConfigs(replacedPackages = emptySet()) { current ->
            current.map {
                if (it.packageName == packageName) {
                    it.copy(measuredPeakW = peakW, measuredAvgW = avgW)
                } else {
                    it
                }
            }
        }
    }

    /**
     * "Use per-game profiles". Never touched = on as soon as a profile exists (an old version could save one without
     * turning it on, and it applied), so only the user's own Off is off.
     */
    val enabled: Flow<Boolean> = context.perAppDataStore.data.map(::perAppOn)

    private fun perAppOn(preferences: Preferences): Boolean =
        preferences[enabledKey] ?: PerAppConfigCodec.decode(json, preferences[configsKey]).configs.isNotEmpty()

    /** The user turned "Use per-game profiles" off. Not the opposite of [enabled]: with no profile yet, that is just false. */
    val switchedOff: Flow<Boolean> = context.perAppDataStore.data.map { preferences -> preferences[enabledKey] == false }

    /** Whether the watcher shows a toast + notification update on every profile switch. */
    val switchNotices: Flow<Boolean> = context.perAppDataStore.data.map { preferences ->
        preferences[switchNoticesKey] ?: true
    }

    suspend fun persistSwitchNotices(enabled: Boolean) {
        context.perAppDataStore.edit { preferences ->
            preferences[switchNoticesKey] = enabled
        }
    }

    val configs: Flow<List<PerAppConfig>> = context.perAppDataStore.data.map { preferences ->
        PerAppConfigCodec.decode(json, preferences[configsKey]).configs
    }

    /**
     * The profiles that APPLY: none while the switch is off. Off used to keep applying every saved one (and stopped
     * AutoTDP, the fan, the overlay and Quick Access instead); [configs] still has them all for the Games page.
     */
    val activeConfigs: Flow<List<PerAppConfig>> = context.perAppDataStore.data.map { preferences ->
        if (perAppOn(preferences)) PerAppConfigCodec.decode(json, preferences[configsKey]).configs else emptyList()
    }

    val restoreState: Flow<PerAppRestoreState?> = context.perAppDataStore.data.map(::restorePoint)

    private fun restorePoint(preferences: Preferences): PerAppRestoreState? = preferences[restoreKey]
        ?.let { raw -> runCatching { json.decodeFromString<PerAppRestoreState>(raw) }.getOrNull() }

    /** Back to "never touched". For tests. */
    @androidx.annotation.VisibleForTesting
    internal suspend fun forgetSwitch() {
        context.perAppDataStore.edit { preferences -> preferences.remove(enabledKey) }
    }

    suspend fun persistEnabled(enabled: Boolean) {
        context.perAppDataStore.edit { preferences ->
            preferences[enabledKey] = enabled
        }
    }

    /** Upserts by package name; a config with no bindings is treated as a removal. */
    suspend fun saveConfig(config: PerAppConfig) {
        editConfigs(replacedPackages = setOf(config.packageName)) { current ->
            val others = current.filterNot { it.packageName == config.packageName }
            if (config.hasAnyBinding) others + config else others
        }
    }

    suspend fun removeConfig(packageName: String) {
        editConfigs(replacedPackages = setOf(packageName)) { current -> current.filterNot { it.packageName == packageName } }
    }

    suspend fun persistRestoreState(state: PerAppRestoreState?) {
        context.perAppDataStore.edit { preferences ->
            if (state == null) {
                preferences.remove(restoreKey)
            } else {
                preferences[restoreKey] = json.encodeToString(state)
            }
        }
    }

    /**
     * Change where leaving the current game lands. Does nothing when no game is waiting to be left; true = it did. One edit,
     * so a game left meanwhile stays left: a landing written back after it would come back at the next start.
     */
    suspend fun retargetRestore(change: suspend (PerAppRestoreState) -> PerAppRestoreState): Boolean {
        var moved = false
        context.perAppDataStore.edit { preferences ->
            val before = restorePoint(preferences) ?: return@edit
            preferences[restoreKey] = json.encodeToString(change(before))
            moved = true
        }
        return moved
    }
}
