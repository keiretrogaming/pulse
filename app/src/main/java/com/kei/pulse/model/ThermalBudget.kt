package com.kei.pulse.model

/**
 * THERMAL_BUDGET (2026-11-24): the bias watt limit enforced the way laptop chips enforce theirs, plus a heat cut.
 *
 * Why: on the Portal (Queen's heavy city, 80 % render, true-stock A/B) the soft 11 W target let a 17 W scene run for
 * minutes; the chassis only sheds ~13-14 W, so it heat-soaked to Android CRITICAL ~70 % of the time, the fan floor ran
 * 100 % and the hot silicon leaked more — 17.05 W vs stock's 16.41 W. Heat is driven by AVERAGE power over the chassis'
 * thermal time constant, and that is what the PC chips limit: Intel holds an EWMA of power over Tau (recommended 28 s)
 * at PL1 and allows PL2 (default 1.25 x PL1) until that average reaches PL1; AMD's STAPM does the same against a skin
 * model (~200 s). Linux's power_allocator (IPA) turns temperature into a power budget the same way.
 *
 * So: [slowW] is a [TAU_SEC] EWMA of the draw; while it is under the budget the fast draw may burst to [BURST_FRAC] x
 * the budget ([limitW]), once it reaches it the budget itself holds. [thermalCutW] lowers the budget while Android
 * reports CRITICAL or forecasts heat past severe ([heat]) — at most [MAX_CUT_FRAC] of the bias limit — and gives it back
 * more slowly while it is at or under SEVERE: the setpoint is the edge of CRITICAL (where the fan floor runs 100 %), so the
 * budget hovers just under it instead of ratcheting down for good. No draw reading (the charger reverses the current) = no limit. Pure.
 */
class ThermalBudget {
    enum class Heat { HOT, HOLD, COOL }

    /** The draw averaged over [TAU_SEC] (W); -1 = no reading (charging/unknown). */
    var slowW: Float = -1f
        private set

    /** How much heat has taken off the budget (W), 0..[MAX_CUT_FRAC] x the bias limit. */
    var thermalCutW: Float = 0f
        private set

    /** One controller step (~[TICK_SEC] s): fold [drawW] (null/<= 0 = no reading) into the slow average and move the heat cut. */
    fun update(drawW: Float?, heat: Heat, sustainedW: Float) {
        slowW = when {
            drawW == null || drawW <= 0f -> -1f
            slowW < 0f -> drawW
            else -> slowW + (drawW - slowW) * ALPHA
        }
        val maxCut = sustainedW * MAX_CUT_FRAC
        ticksSinceHot = if (heat == Heat.HOT) 0 else ticksSinceHot + 1
        thermalCutW = when {
            heat == Heat.HOT -> (thermalCutW + CUT_W_PER_TICK).coerceAtMost(maxCut)
            // no give-back for a while after the heat: at CRITICAL the fan floor runs 100 % and cools the chip for a moment,
            // and giving the watts straight back climbs back into CRITICAL (sim, Smooth heavy city: 8 % of the time there)
            heat == Heat.COOL && ticksSinceHot >= RELEASE_DWELL_TICKS -> (thermalCutW - RELEASE_W_PER_TICK).coerceAtLeast(0f)
            else -> thermalCutW.coerceAtMost(maxCut)
        }
    }

    /** The sustained budget (W): the bias limit less what heat has taken off it. */
    fun budgetW(sustainedW: Float): Float = sustainedW - thermalCutW

    /**
     * The limit the fast draw is held under (W): the burst limit while the slow average is under the budget (PL2), the
     * budget itself once the slow average has reached it (PL1). -1 = no reading, no limit.
     */
    fun limitW(sustainedW: Float): Float {
        if (slowW < 0f) return -1f
        val budget = budgetW(sustainedW)
        return if (slowW < budget) budget * BURST_FRAC else budget
    }

    fun reset() {
        slowW = -1f
        thermalCutW = 0f
        ticksSinceHot = RELEASE_DWELL_TICKS
    }

    private var ticksSinceHot = RELEASE_DWELL_TICKS

    companion object {
        /** The controller's step (~2 s: AutoTDP steps every other 1 s poll). */
        const val TICK_SEC = 2f

        /** The slow average's time constant (s) — between Intel's 28 s and STAPM's ~200 s; tunable on device. */
        const val TAU_SEC = 45f

        /** The burst (PL2) a cool chassis allows, as a multiple of the budget. */
        const val BURST_FRAC = 1.3f

        /** The most heat may take off the bias limit (11 W -> 8.25 W). */
        const val MAX_CUT_FRAC = 0.25f

        /** Heat cut per hot step (W): 3 W a minute. */
        const val CUT_W_PER_TICK = 0.1f

        /** Give-back per calm step (W): 1.2 W a minute — slower than the cut, so it doesn't bounce back into the heat. */
        const val RELEASE_W_PER_TICK = 0.04f

        /** Calm steps after the last hot one before any give-back (~30 s: past the 100 % fan floor's short cool-down). */
        const val RELEASE_DWELL_TICKS = 15

        /**
         * A forecast ([android.os.PowerManager.getThermalHeadroom]) at or over this is hot. 1.0 = severe throttling; the goal
         * is staying out of CRITICAL (where the fan floor runs 100 %), so only a forecast PAST every steady-severe reading
         * counts. Odin field (2026-11-24, Queen's heavy city, every AutoTDP tick): SEVERE began at ~1.05 and held for minutes
         * at 1.05-1.31 without ever reaching CRITICAL (the provisional 1.1 cut the budget to its 25 % floor for nothing);
         * the only readings past it, 1.34-1.38, came at status EMERGENCY. CRITICAL itself is always hot.
         */
        const val HEADROOM_HOT = 1.35f

        /**
         * …and under this the cut is given back: the LOWER half of the Odin's severe (1.05-1.2) and anything cooler. Between
         * the two it is HELD — the upper severe (1.2-1.31) keeps a cut CRITICAL made instead of giving it back and climbing
         * straight back into CRITICAL (IPA-style: hover just under the edge). A cut can only exist after a hot step, so a
         * session that never touches CRITICAL is never held here.
         */
        const val HEADROOM_COOL = 1.2f

        const val STATUS_SEVERE = 3
        const val STATUS_CRITICAL = 4

        private const val ALPHA = TICK_SEC / TAU_SEC

        /**
         * The heat class from Android's own view — the thermal HAL decides CRITICAL (where the fan floor runs 100 %), so
         * it is the signal, not PULSE's two sensors (they read 85 C while the hottest zones read 101 C). HOT at CRITICAL+
         * or a forecast past severe; COOL at SEVERE or under with no forecast past severe; otherwise HOLD.
         * [headroom] null or NaN = no forecast (unsupported, or not read yet).
         */
        fun heat(androidStatus: Int, headroom: Float?): Heat {
            val forecast = headroom?.takeUnless { it.isNaN() }
            return when {
                androidStatus >= STATUS_CRITICAL || (forecast != null && forecast >= HEADROOM_HOT) -> Heat.HOT
                androidStatus <= STATUS_SEVERE && (forecast == null || forecast < HEADROOM_COOL) -> Heat.COOL
                else -> Heat.HOLD
            }
        }
    }
}
