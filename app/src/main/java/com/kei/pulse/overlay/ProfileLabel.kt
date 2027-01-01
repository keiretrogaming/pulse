package com.kei.pulse.overlay

import com.kei.pulse.model.PerAppConfig
import com.kei.pulse.model.StockBinding

/**
 * The mode name the overlay banner shows over a game. Pure + tested.
 *
 * Field bug 2026-11-12 (Odin 3): picking Stock in the Quick Access bar after Power Saving kept showing
 * "POWER SAVING". The Stock pick itself worked (the transition log recorded the re-bind to stock), but the
 * label code had no case for the Stock binding: it looked `auto:off` up as a saved profile, found nothing,
 * and fell back to the global tier label — which the earlier per-game Power Saving apply had just written.
 */
object ProfileLabel {

    const val STOCK = "Stock"
    const val AUTO_TDP = "AutoTDP"

    /**
     * @param autoTdpRunning an AutoTDP session is live on the game (its own readout replaces the banner).
     * @param binding the bound game's profile binding; null = the game follows the global tier.
     * @param globalTierLabel the persisted global tier label (the fallback).
     * @param savedProfileName name of a saved display profile by id, or null if none matches.
     */
    fun resolve(
        autoTdpRunning: Boolean,
        binding: String?,
        globalTierLabel: String,
        savedProfileName: (String) -> String?,
    ): String = when {
        autoTdpRunning -> AUTO_TDP
        binding == null -> globalTierLabel
        StockBinding.isStock(binding) -> STOCK
        else -> PerAppConfig.tierFromBinding(binding)?.label ?: savedProfileName(binding) ?: globalTierLabel
    }
}
