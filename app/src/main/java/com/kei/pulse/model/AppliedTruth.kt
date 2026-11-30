package com.kei.pulse.model

/**
 * Is the tier the main screen shows as selected actually IN FORCE on the device?
 *
 * The tier card and the Power Target switch are drawn from PERSISTED settings, but clock caps do not survive
 * a reboot — and PULSE re-applies them at boot only when "apply on boot" is enabled. So after a restart the
 * app showed *Custom, Power Target ON at 65 %* over a device running wide-open stock clocks, and one tap on
 * Custom was needed to make it true (GitHub #25, Odin 3: caps read 3532800 / 4320000 while the saved Custom
 * was 2227200 / 2841600). The UI now says so instead of implying a state the device is not in.
 *
 * Deliberately CONSERVATIVE — this must never cry wolf:
 *  - it fires only when EVERY cluster the tier caps reads fully uncapped (the reboot / stock signature). A
 *    mixed state (the vendor daemon re-pinning one cluster, thermal throttling lowering another) is not
 *    "not applied" and stays silent;
 *  - unknown is not stale: no policies, no live readback, or nothing capped ⇒ false;
 *  - Max and Stock are resets — there is nothing to "not apply" — and while AutoTDP is the global default
 *    the manual tier is intentionally released.
 *
 * Pure + truth-table-tested; the ViewModel feeds it the live values the screen already refreshes each second.
 */
object AppliedTruth {

    fun tierNotApplied(
        tier: PowerTier,
        autoTdpDefault: Boolean,
        hasPendingEdits: Boolean,
        lastAppliedProfileId: String?,
        policies: List<CpuPolicyInfo>,
        /** What PULSE last applied for the shown state (policy id → kHz). */
        expected: Map<Int, Int>,
        /** What the device holds right now (policy id → kHz). */
        actual: Map<Int, Int>,
    ): Boolean {
        if (autoTdpDefault || hasPendingEdits) return false
        if (tier == PowerTier.MAX) return false
        if (lastAppliedProfileId == ProfileStateResolver.STOCK_PROFILE_ID) return false
        if (policies.isEmpty() || actual.isEmpty()) return false
        val capped = policies.filter { policy ->
            val want = expected[policy.id] ?: return@filter false
            want in 1 until policy.selectableMaxFreq
        }
        if (capped.isEmpty()) return false
        return capped.all { policy ->
            val got = actual[policy.id] ?: return false // an unreadable cluster ⇒ unknown ⇒ not stale
            got >= policy.selectableMaxFreq
        }
    }
}
