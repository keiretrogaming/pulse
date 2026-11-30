package com.kei.pulse.model

/**
 * What a per-app **"Stock — don't tune"** binding (`PerAppConfig.AUTO_OFF_BINDING`) does (C7, 2026-11-14,
 * user-chosen: "Stock clocks for that game").
 *
 * Under the global AutoTDP default the device is already untuned out of game, so Stock only has to keep
 * AutoTDP off — the original meaning. But under a global TIER that caps the clocks (Balanced, Power Saving,
 * Custom), "don't tune" used to change nothing: the binding did not engage, the game kept the global caps,
 * and the Quick Access bar snapped back to the tier a tick later. Now it engages: the game gets stock clocks
 * while it is in front, the pre-game snapshot is taken on entry as for any binding, and leaving restores the
 * global tier. Pure + truth-table-tested.
 */
object StockBinding {

    /** The tiers whose ambient application caps clocks — a Stock game must be released from them. */
    private val CAPPING_TIERS = setOf(PowerTier.BALANCED, PowerTier.POWER_SAVING, PowerTier.CUSTOM)

    /**
     * Does the out-of-game state cap the clocks? False under the global AutoTDP default (nothing is held
     * ambiently then — see FloorPlan.ambientHeld), for Max (full ceiling) and for an unknown label.
     */
    fun ambientCaps(autoTdpDefault: Boolean, activeTierLabel: String?): Boolean {
        if (autoTdpDefault) return false
        val tier = PowerTier.entries.firstOrNull { it.label == activeTierLabel } ?: return false
        return tier in CAPPING_TIERS
    }

    /** Does a Stock binding take the game over? With a fan/refresh extra always; otherwise only to undo ambient caps. */
    fun engages(hasExtras: Boolean, ambientCaps: Boolean): Boolean = hasExtras || ambientCaps

    /** Does entering the game apply stock clocks? Only where something ambient caps them. */
    fun appliesStockClocks(ambientCaps: Boolean): Boolean = ambientCaps
}
