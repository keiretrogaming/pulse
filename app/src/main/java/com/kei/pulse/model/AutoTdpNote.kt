package com.kei.pulse.model

import java.util.Locale
import kotlin.math.roundToInt

/**
 * The AutoTDP overlay's honest status note (2026-11-23, user decision): say why the device is running hot or over the
 * mode's watt limit instead of silently drawing 19 W under an "11 W" label. Never changes anything — the fps target is
 * the user's; the note only points at the choice (40 fps in Quick Access, or a lower render scale). Pure + tested.
 */
object AutoTdpNote {
    fun text(
        thermalProtecting: Boolean,
        overPowerLimit: Boolean,
        drawW: Float,
        limitW: Float,
        targetFps: Int,
        budgetCapping: Boolean = false,
        budgetW: Float = limitW,
    ): String? = when {
        thermalProtecting -> "COOLING · DEVICE OVERHEATING"
        // THERMAL_BUDGET (2026-11-24): the draw is HELD at the limit, so the overshoot below can't fire — say what the cap
        // costs instead ([limitW] is the budget in force, lowered by heat when it is)
        budgetCapping -> buildString {
            // [limitW] is the mode's own limit; a heat-cut budget is named as heat, never passed off as the user's number
            if (budgetW < limitW - 0.05f) append("HOT · CAPPED AT ${watts(budgetW)} W") else append("CAPPED AT ${watts(limitW)} W")
            if (targetFps > TIP_FPS) append(" · TRY $TIP_FPS FPS")
        }
        // only an overshoot worth acting on: "needs 12 W, try 40 fps" at a solid 60 and 12.5 W on an 11 W limit was
        // nagging (user feedback 2026-11-23); the heavy city's 19 W still says it. The draw and the mode's limit as numbers
        // the user can check — "NEEDS 13 W · LIMIT 8.3 W" made no sense (user, 2026-11-24): "needs" was a guess and 8.3 a
        // heat-cut figure they never chose
        overPowerLimit && drawW >= limitW * NOTE_OVER_FRAC -> buildString {
            append("${drawW.roundToInt()} W · OVER ${watts(limitW)} W")
            if (targetFps > TIP_FPS) append(" · TRY $TIP_FPS FPS")
        }
        else -> null
    }

    /** 11 -> "11", 12.5 -> "12.5". */
    private fun watts(w: Float): String =
        if (w == w.roundToInt().toFloat()) w.roundToInt().toString() else String.format(Locale.US, "%.1f", w)

    /** The next smooth frame step on a 120 Hz panel (120 / 3). */
    private const val TIP_FPS = 40

    /** The watt note shows only at this share of the mode's limit or more (Efficient 11 W -> 13.75 W). */
    private const val NOTE_OVER_FRAC = 1.25f
}
