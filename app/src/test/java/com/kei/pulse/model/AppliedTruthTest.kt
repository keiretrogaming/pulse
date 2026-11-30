package com.kei.pulse.model

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * GitHub #25: after a restart the main screen showed Custom + Power Target ON while the device ran stock
 * clocks. The numbers below are the reporter's own (Odin 3): saved Custom 2227200 / 2841600, stock
 * 3532800 / 4320000.
 */
class AppliedTruthTest {

    private fun cluster(id: Int, max: Int) = CpuPolicyInfo(
        id = id,
        policyPath = "/p$id",
        scalingMaxPath = "/p$id/scaling_max_freq",
        currentMaxFreq = max,
        selectableMaxFreq = max,
        observedMaxFreq = max,
        minFreq = 300_000,
        supportedFrequencies = listOf(300_000, max / 2, max),
    )

    private val perf = cluster(0, 3_532_800)
    private val prime = cluster(6, 4_320_000)
    private val policies = listOf(perf, prime)

    private val savedCustom = mapOf(0 to 2_227_200, 6 to 2_841_600)
    private val stock = mapOf(0 to 3_532_800, 6 to 4_320_000)

    private fun notApplied(
        tier: PowerTier = PowerTier.CUSTOM,
        autoTdpDefault: Boolean = false,
        hasPendingEdits: Boolean = false,
        lastAppliedProfileId: String? = ProfileStateResolver.MANUAL_PROFILE_ID,
        policies: List<CpuPolicyInfo> = this.policies,
        expected: Map<Int, Int> = savedCustom,
        actual: Map<Int, Int> = stock,
    ) = AppliedTruth.tierNotApplied(tier, autoTdpDefault, hasPendingEdits, lastAppliedProfileId, policies, expected, actual)

    @Test fun `GitHub 25 - a saved Custom over stock clocks after a restart is flagged`() {
        assertTrue(notApplied())
    }

    @Test fun `the same Custom actually applied is not flagged`() {
        assertFalse(notApplied(actual = savedCustom))
    }

    @Test fun `a capping preset over stock clocks is flagged too`() {
        assertTrue(notApplied(tier = PowerTier.BALANCED))
    }

    // --- never cry wolf ---

    @Test fun `a mixed state is not 'not applied'`() {
        // The vendor daemon re-pinned the prime to full; the perf cap still holds.
        assertFalse(notApplied(actual = mapOf(0 to 2_227_200, 6 to 4_320_000)))
    }

    @Test fun `a cluster reading BELOW its cap is throttling, not staleness`() {
        assertFalse(notApplied(actual = mapOf(0 to 1_766_400, 6 to 4_320_000)))
    }

    @Test fun `Max has nothing to not-apply`() {
        assertFalse(notApplied(tier = PowerTier.MAX, expected = stock))
        assertFalse(notApplied(tier = PowerTier.MAX))
    }

    @Test fun `Stock as the last apply is a deliberate hand-back`() {
        assertFalse(notApplied(lastAppliedProfileId = ProfileStateResolver.STOCK_PROFILE_ID))
    }

    @Test fun `AutoTDP as the global default releases the manual tier on purpose`() {
        assertFalse(notApplied(autoTdpDefault = true))
    }

    @Test fun `an edit in progress is not a stale tier`() {
        assertFalse(notApplied(hasPendingEdits = true))
    }

    @Test fun `unknown is not stale`() {
        assertFalse("no policies", notApplied(policies = emptyList()))
        assertFalse("no live readback", notApplied(actual = emptyMap()))
        assertFalse("one cluster unreadable", notApplied(actual = mapOf(0 to 3_532_800)))
        assertFalse("nothing was ever applied", notApplied(expected = emptyMap()))
    }

    @Test fun `a tier that caps nothing is never flagged`() {
        assertFalse(notApplied(expected = stock))
    }

    @Test fun `a zero or garbage expected value is ignored rather than treated as a cap`() {
        assertFalse(notApplied(expected = mapOf(0 to 0, 6 to -1)))
    }
}
