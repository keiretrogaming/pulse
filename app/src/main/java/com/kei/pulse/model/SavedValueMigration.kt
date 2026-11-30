package com.kei.pulse.model

/**
 * One-time-per-start clean-up of saved values this panel can NEVER honor (C6, 2026-11-14 audit).
 *
 * 1.19.6 offered a 90 fps target and a 90 Hz refresh chip; no supported panel paces 90 (THE DIVISOR LAW) or
 * has a 90 Hz mode. The engine already snaps such a value at apply time, but the UI showed the raw saved
 * value — no chip selected, or "AutoTDP 90fps" on a game actually running 60 — a UI ≠ device split. This
 * rewrites the saved value to exactly what the engine runs, so the two agree.
 *
 * Deliberately measured against the panel's FULL grid, never the Thor's tile-bounded one: a saved 120 that
 * the vendor tile merely hides right now is a valid choice and must not be rewritten. Legacy `0` (= "Max") is
 * left alone — the engine and the label both still understand it. Pure + tested.
 */
object SavedValueMigration {

    class Result(
        /** Only the configs that changed, already rewritten. */
        val changed: List<PerAppConfig>,
        /** One human line per change, for the log. */
        val notes: List<String>,
    )

    fun migrateConfigs(configs: List<PerAppConfig>, fpsGrid: List<Int>, panelRates: List<Int>): Result {
        val changed = mutableListOf<PerAppConfig>()
        val notes = mutableListOf<String>()
        configs.forEach { config ->
            var updated = config
            config.fpsTarget?.let { saved ->
                migrateFps(saved, fpsGrid)?.let { snapped ->
                    updated = updated.copy(fpsTarget = snapped)
                    notes += "${config.packageName} fps $saved→$snapped"
                }
            }
            config.refreshRateHz?.let { saved ->
                if (panelRates.isNotEmpty() && saved !in panelRates) {
                    RefreshRatePlan.snapSaved(saved, panelRates)?.takeIf { it != saved }?.let { snapped ->
                        updated = updated.copy(refreshRateHz = snapped)
                        notes += "${config.packageName} refresh ${saved}Hz→${snapped}Hz"
                    }
                }
            }
            if (updated != config) changed += updated
        }
        return Result(changed, notes)
    }

    /** The value a saved fps target becomes, or null when it is already valid (or legacy Max `0`). */
    fun migrateFps(saved: Int, fpsGrid: List<Int>): Int? {
        if (saved <= 0 || fpsGrid.isEmpty() || saved in fpsGrid) return null
        return PerAppConfig.snapFpsTarget(saved, fpsGrid)
    }
}
