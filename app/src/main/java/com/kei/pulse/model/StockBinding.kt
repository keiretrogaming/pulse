package com.kei.pulse.model

/**
 * What a game set to **Stock** gets: the device's own settings, for as long as it is in front. There are two ways to pick it
 * and one meaning: Quick Access's "Stock — don't tune" ([PerAppConfig.AUTO_OFF_BINDING]) and the Games page's Stock
 * ([ProfileStateResolver.STOCK_PROFILE_ID]).
 *
 * PULSE always takes such a game over, like any other profile: the mode outside games is recorded on entry and comes back on
 * exit, and the overlay, Quick Access and the play time know what the game runs on. It used to do so only while a mode
 * outside games tuned something, so under the AutoTDP default the overlay named the mode saved underneath (Custom), and Quick
 * Access showed AutoTDP as picked and ignored a tap on it (2026-12-26 review).
 */
object StockBinding {

    /** The tiers whose ambient application caps clocks — a Stock game must be released from them. */
    private val CAPPING_TIERS = setOf(PowerTier.BALANCED, PowerTier.POWER_SAVING, PowerTier.CUSTOM)

    fun isStock(binding: String?): Boolean =
        PerAppConfig.isAutoOff(binding) || binding == ProfileStateResolver.STOCK_PROFILE_ID

    /**
     * Does the out-of-game state cap the clocks? False under the global AutoTDP default (nothing is held
     * ambiently then — see FloorPlan.ambientHeld), for Max (full ceiling) and for an unknown label.
     */
    fun ambientCaps(autoTdpDefault: Boolean, activeTierLabel: String?): Boolean {
        if (autoTdpDefault) return false
        val tier = PowerTier.entries.firstOrNull { it.label == activeTierLabel } ?: return false
        return tier in CAPPING_TIERS
    }

    /**
     * Is a game the user set to Stock in front? Where PULSE runs WALT between games ([DeviceProfile.waltBetweenGames]) such a
     * game is not "between games", also in the moment before PULSE has taken it over.
     */
    fun inFront(foreground: String?, profiles: List<PerAppConfig>): Boolean =
        profiles.any { it.packageName == foreground && isStock(it.profileBinding) }

    /**
     * Does entering the game open the clocks and hand them back writable? Always for the Games page's Stock. For Quick
     * Access's only where PULSE holds a limit: a capping mode outside games, a device whose limits PULSE keeps locked
     * ([DeviceProfile.fullSpeedLocksCpu]: the maker's mode couldn't set its own), or a lock still on the files
     * ([lockedByPulse]). Elsewhere the clocks are left alone: opening them also drops every minimum, and the maker raises
     * those for games.
     */
    fun appliesStockClocks(binding: String?, ambientCaps: Boolean, pulseLocksLimits: Boolean): Boolean =
        binding == ProfileStateResolver.STOCK_PROFILE_ID || ambientCaps || pulseLocksLimits

    /**
     * Is a CPU limit file (its [modes]: every cluster's maximum and minimum) under PULSE's read-only lock (444)? Android
     * makes them writable, so read-only is PULSE's: leaving a game puts the limits from before it back, locked, and a Stock
     * game opened after any other game ran under that lock (the prime's minimum at its lowest, 2026-12-26). A mode that
     * can't be read counts as locked: a limit left on is worse than clocks opened once too often.
     */
    fun lockedByPulse(modes: List<Int?>): Boolean = modes.any { it == null || it and ANY_WRITE == 0 }

    private val ANY_WRITE = "222".toInt(8)
}
