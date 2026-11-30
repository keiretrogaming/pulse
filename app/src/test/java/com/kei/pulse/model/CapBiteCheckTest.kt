package com.kei.pulse.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The cap-not-biting comparison — PULSE trims a CPU cluster's scaling_max, but the vendor perflock can
 * re-pin it to full and the tuning is silently a no-op. This pins the exact intent-vs-hardware call:
 * only a NON-prime cluster (the prime is vendor-floored by design), only when PULSE is actually trying
 * to cap it, only when the hardware genuinely reads back near-full.
 */
class CapBiteCheckTest {

    private fun cap(id: Int, intent: Int, actualKhz: Int, exempt: Boolean = false, selKhz: Int = 3_187_000) =
        PolicyCap(id = id, intentPercent = intent, actualMaxKhz = actualKhz, selectableMaxKhz = selKhz, exempt = exempt)

    @Test
    fun stompWhenNonPrimeCappedButHardwareReadsFull() {
        val r = CapBiteCheck.evaluate(listOf(cap(0, intent = 40, actualKhz = 3_187_000)))
        assertTrue(r.stomp)
        assertEquals("0:want40,got100", r.evidence)
    }

    @Test
    fun noStompWhenCapIsActuallyBiting() {
        val r = CapBiteCheck.evaluate(listOf(cap(0, intent = 40, actualKhz = 1_300_000))) // ~41% of ceiling
        assertFalse(r.stomp)
    }

    @Test
    fun primeClusterIsExcludedEvenWhenReadingFull() {
        // The Odin prime is vendor-floored ~3.5 GHz — a "not biting" prime is EXPECTED, never an anomaly.
        val r = CapBiteCheck.evaluate(listOf(cap(7, intent = 40, actualKhz = 3_187_000, exempt = true)))
        assertFalse(r.stomp)
    }

    @Test
    fun noStompWhenNotEvenCapping() {
        val r = CapBiteCheck.evaluate(listOf(cap(0, intent = 100, actualKhz = 3_187_000)))
        assertFalse(r.stomp)
    }

    @Test
    fun unreadableActualIsNeverStomp() {
        val r = CapBiteCheck.evaluate(listOf(cap(0, intent = 40, actualKhz = -1)))
        assertFalse(r.stomp)
    }

    @Test
    fun readbackPercentListsEveryPolicyForTheSnapshot() {
        val r = CapBiteCheck.evaluate(
            listOf(
                cap(0, intent = 100, actualKhz = 3_187_000),
                cap(6, intent = 40, actualKhz = 1_300_000),
            ),
        )
        assertEquals("0:100,6:40", r.readbackPercent)
    }

    // --- 2026-11-14: caps that never landed went unseen (RP6 perf stuck at Custom's 60 %, the SD8G2 prime) ---

    @Test fun `a cap stuck at an older lower value still fires`() {
        // RP6 155519: AutoTDP asked policy 3 for 35 %, the readback stayed at Custom's 1651200 (60 %).
        val r = CapBiteCheck.evaluate(listOf(cap(3, intent = 35, actualKhz = 1_651_200, selKhz = 2_707_200)))
        assertTrue(r.stomp)
        assertEquals("3:want35,got60", r.evidence)
    }

    @Test fun `a readback one OPP under the request is silent`() =
        assertFalse(CapBiteCheck.evaluate(listOf(cap(3, intent = 35, actualKhz = 893_376, selKhz = 2_707_200))).stomp)

    @Test fun `a readback within the slack above the request is silent`() =
        assertFalse(CapBiteCheck.evaluate(listOf(cap(3, intent = 35, actualKhz = 1_218_240, selKhz = 2_707_200))).stomp)

    @Test fun `a non-exempt prime that reads full fires`() {
        // SD 8 Gen 2: the prime genuinely scales, so a prime cap that never lands is a real fault.
        val r = CapBiteCheck.evaluate(listOf(cap(7, intent = 35, actualKhz = 3_187_200, selKhz = 2_956_800)))
        assertTrue(r.stomp)
        assertEquals("7:want35,got107", r.evidence)
    }
}
