package com.kei.pulse.model

/**
 * The main window's automatic interface scale. The 2.0 screens are laid out for at least [DESIGN_WIDTH_DP] ×
 * [DESIGN_HEIGHT_DP]; a smaller window draws everything at [factor] so the same layout fits instead of
 * collapsing to one column. The Odin 3 and Portal are 832 × 468 dp (1920 × 1080 px at 369 dpi), so they draw
 * at 0.87: the boards' two-column Tune screen, with type the size the Steam Deck uses at arm's length.
 *
 * Never scales up (a big screen just gets more room), and never below [MIN] — past that the type gets too
 * small to read on a 6-inch screen, and the responsive layouts take over instead.
 */
object UiScale {
    const val DESIGN_WIDTH_DP = 960f
    const val DESIGN_HEIGHT_DP = 540f
    const val MIN = 0.8f

    fun factor(widthDp: Float, heightDp: Float): Float {
        if (!(widthDp > 0f && heightDp > 0f) || widthDp.isInfinite() || heightDp.isInfinite()) return 1f
        return minOf(widthDp / DESIGN_WIDTH_DP, heightDp / DESIGN_HEIGHT_DP).coerceIn(MIN, 1f)
    }
}
