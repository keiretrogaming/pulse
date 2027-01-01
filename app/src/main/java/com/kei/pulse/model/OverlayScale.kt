package com.kei.pulse.model

/**
 * The size of each overlay layout (Compact, Detailed, Full), as a percent of its designed size. Each layout remembers
 * its own, so Full can run smaller than Detailed.
 *
 * Why it exists: the Odin 3 and Odin 3 Portal are 832 × 468 dp, and at 100 % Full covers about 37 % of the
 * width and 80–95 % of the height (it was designed on 1280 × 720 dp boards). Compact had no size until it could be
 * moved (2026-12-05: "compact covers too much", Discord).
 */
object OverlayScale {
    const val MIN = 60
    const val MAX = 100
    const val STEP = 5
    const val DEFAULT = 100

    fun clamp(percent: Int): Int = percent.coerceIn(MIN, MAX)

    /** The size [preset] is drawn at, from the three saved sizes. */
    fun of(preset: OverlayPreset, compact: Int, detailed: Int, full: Int): Int = when (preset) {
        OverlayPreset.COMPACT -> clamp(compact)
        OverlayPreset.DETAILED -> clamp(detailed)
        OverlayPreset.FULL -> clamp(full)
    }

    fun of(settings: AppSettings, preset: OverlayPreset): Int =
        of(preset, settings.overlayScaleCompact, settings.overlayScaleDetailed, settings.overlayScaleFull)

    /** [settings] with [preset]'s size set to [percent] (clamped). */
    fun with(settings: AppSettings, preset: OverlayPreset, percent: Int): AppSettings = when (preset) {
        OverlayPreset.COMPACT -> settings.copy(overlayScaleCompact = clamp(percent))
        OverlayPreset.DETAILED -> settings.copy(overlayScaleDetailed = clamp(percent))
        OverlayPreset.FULL -> settings.copy(overlayScaleFull = clamp(percent))
    }

    /** One controller step (±[STEP]) from [percent], stopping at the ends. */
    fun stepped(percent: Int, direction: Int): Int = clamp(percent + direction * STEP)
}
