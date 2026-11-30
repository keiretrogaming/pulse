package com.kei.pulse.model

/**
 * The words on the game-start / game-exit banner (the themed in-game notice that replaced the plain Android
 * toast, 2026-11-26): a [title] line and a [detail] line under it. The toast, still used when PULSE can't draw over
 * other apps, gets [toastText]. Pure.
 */
data class SwitchBanner(val title: String, val detail: String) {

    /** The one-line Android toast for when the banner can't be drawn (no overlay permission). */
    fun toastText(): String = if (detail == EXIT_DETAIL) "PULSE · $title" else "PULSE · $title: $detail"

    companion object {
        const val EXIT_DETAIL = "Your settings from before the game"

        /** A game bound to AutoTDP: its name, then the bias and target it runs at. */
        fun autoTdpEntry(app: String, bias: AutoTdpBias, targetFps: Int): SwitchBanner =
            SwitchBanner(app, "AutoTDP · ${bias.label} · $targetFps fps")

        /** A game bound to a mode, a saved profile and/or a fan or refresh rate: its name, then what was applied. */
        fun profileEntry(app: String, applied: List<String>): SwitchBanner = SwitchBanner(app, applied.joinToString(" · "))

        /**
         * Leaving a game: the mode the device is back on. With AutoTDP on for every game that is AutoTDP (what the
         * Tune screen shows between games), not the tier saved underneath it.
         */
        fun exit(globalAutoTdp: Boolean, tierLabel: String?): SwitchBanner {
            val mode = if (globalAutoTdp) "AutoTDP" else tierLabel?.trim()?.takeIf { it.isNotEmpty() }
            return SwitchBanner(mode?.let { "Back to $it" } ?: "Settings restored", EXIT_DETAIL)
        }

        /** The system fan tile changed the fan while PULSE manages it, and PULSE put the user's mode back. */
        fun fanReapplied(modeLabel: String): SwitchBanner =
            SwitchBanner("Fan kept on $modeLabel", "Put back after the fan tile changed it")
    }
}
