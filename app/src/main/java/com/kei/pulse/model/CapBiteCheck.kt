package com.kei.pulse.model

/** One CPU policy's cap intent vs the hardware readback (all frequencies in kHz, the raw cpufreq unit). */
data class PolicyCap(
    val id: Int,
    val intentPercent: Int,     // what PULSE capped scaling_max to (autoTune.caps[id] ?: 100)
    val actualMaxKhz: Int,      // the scaling_max_freq readback (-1 = unreadable this tick)
    val selectableMaxKhz: Int,  // the policy's ceiling
    val exempt: Boolean,        // the vendor-floored prime (Odin only) — excluded
)

/**
 * The cap-not-biting comparison (Android's analog of Desktop's `CapSlipDetector`): PULSE trims a CPU
 * cluster's `scaling_max`, but the vendor perflock/game-boost daemon re-pins it to full as root — so the
 * cap the UI shows is silently a no-op and heat/power run uncontrolled. Pure + unit-tested; the service
 * gathers the per-policy readback and the [SelfDiagnostics] engine debounces/edges the result.
 *
 * Fires when a non-exempt cluster PULSE is actively capping ([INTENT_MAX]) reads back at least [SLACK_PCT]
 * points ABOVE the request. Relative, not "near full": 2026-11-14 on the RP6 a 35 % cap that never landed read
 * back at the previous Custom 60 %, which the old ">= 95 %" rule could not see. Readbacks BELOW the request
 * (thermal limits, OPP snapping down) never fire. Only the Odin's vendor-floored prime is exempt; the
 * SD 8 Gen 2 prime scales, so a prime cap that does not land there is a real fault.
 */
object CapBiteCheck {
    const val INTENT_MAX = 90  // <= this = PULSE is genuinely trying to cap (not just at full)
    const val SLACK_PCT = 15   // readback this many points above the request = the cap is not holding

    data class Result(
        val stomp: Boolean,
        val evidence: String,        // e.g. "6:want40,got98" (the first stomped cluster)
        val readbackPercent: String, // e.g. "0:100,6:40" — the raw truth for the snapshot's capRead
    )

    fun evaluate(policies: List<PolicyCap>): Result {
        val readback = policies.joinToString(",") { "${it.id}:${actualPercent(it)}" }
        val stomped = policies.firstOrNull { p ->
            !p.exempt && p.actualMaxKhz > 0 && p.intentPercent <= INTENT_MAX &&
                actualPercent(p) >= p.intentPercent + SLACK_PCT
        }
        return Result(
            stomp = stomped != null,
            evidence = stomped?.let { "${it.id}:want${it.intentPercent},got${actualPercent(it)}" } ?: "",
            readbackPercent = readback,
        )
    }

    private fun actualPercent(p: PolicyCap): Int =
        if (p.selectableMaxKhz > 0 && p.actualMaxKhz > 0) p.actualMaxKhz * 100 / p.selectableMaxKhz else -1
}
