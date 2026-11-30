package com.kei.pulse.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 2026-11-23 (Portal, Queen's Domain): `scaling_max_freq` reads the kernel's EFFECTIVE max — the lowest of every
 * request, the thermal limit included — so a session that started on a hot chip recorded the throttle (main 2.23 GHz,
 * prime 3.51 GHz) as the user's caps and every exit wrote it back as a hard cap: the device stayed slowed after it
 * cooled while PULSE said AAA / Max. Heat can only LOWER a reading, so a CPU value below the cap PULSE itself set is a
 * throttle, not a cap.
 */
class SnapshotCapsTest {

    private val cpuMax = mapOf(0 to 3_532_800, 6 to 4_320_000)
    private val maxCaps = mapOf(0 to 3_532_800, 6 to 4_320_000, GPU to 1_100_000)

    @Test fun `a CPU cap read under a heat throttle is recorded as the cap PULSE set`() {
        val hot = mapOf(0 to 2_227_200, 6 to 3_513_600, GPU to 1_100_000)
        val r = SnapshotCaps.sanitize(hot, cpuMax, listOf(maxCaps))
        assertEquals(maxCaps, r.values)
        assertEquals(mapOf(0 to (2_227_200 to 3_532_800), 6 to (3_513_600 to 4_320_000)), r.raised)
    }

    @Test fun `a cap the user set is kept exactly`() {
        val custom = mapOf(0 to 2_400_000, 6 to 4_320_000, GPU to 700_000)
        val r = SnapshotCaps.sanitize(custom, cpuMax, listOf(custom))
        assertEquals(custom, r.values)
        assertTrue(r.raised.isEmpty())
    }

    @Test fun `a device running faster than PULSE's last apply keeps the reading`() {
        // a reboot lost the caps, or the vendor daemon stomped one back up: restore what was really there
        val r = SnapshotCaps.sanitize(mapOf(0 to 3_532_800), cpuMax, listOf(mapOf(0 to 2_400_000)))
        assertEquals(mapOf(0 to 3_532_800), r.values)
    }

    @Test fun `the GPU reading is never changed`() {
        // kgsl's thermal limit does not move max_pwrlevel; only the CPU readings carry the throttle
        val r = SnapshotCaps.sanitize(mapOf(GPU to 500_000), cpuMax, listOf(maxCaps))
        assertEquals(mapOf(GPU to 500_000), r.values)
    }

    @Test fun `an intent above the hardware max is clamped, and a policy no intent knows is left alone`() {
        val r = SnapshotCaps.sanitize(mapOf(0 to 2_000_000, 3 to 1_500_000), cpuMax, listOf(mapOf(0 to 9_999_999)))
        assertEquals(mapOf(0 to 3_532_800, 3 to 1_500_000), r.values)
    }

    @Test fun `the largest intent wins - a poisoned last apply is healed by the preset tier`() {
        // the Portal today: last_values already carried the throttle back from earlier exits, the label says AAA / Max
        val poisoned = mapOf(0 to 2_227_200, 6 to 3_513_600, GPU to 1_100_000)
        val intents = SnapshotCaps.captureIntents(lastApplied = poisoned, cpuMax = cpuMax, tierCaps = maxCaps)
        assertEquals(maxCaps, SnapshotCaps.sanitize(poisoned, cpuMax, intents).values)
    }

    @Test fun `nothing PULSE ever applied means the kernel's own max is the cap`() {
        val intents = SnapshotCaps.captureIntents(lastApplied = emptyMap(), cpuMax = cpuMax, tierCaps = null)
        assertEquals(listOf(cpuMax), intents)
        assertEquals(mapOf(0 to 3_532_800), SnapshotCaps.sanitize(mapOf(0 to 2_227_200), cpuMax, intents).values)
    }

    @Test fun `the ambient tier - the AutoTDP default holds nothing, Custom and unknown labels have no preset caps`() {
        assertEquals(PowerTier.MAX, SnapshotCaps.ambientTier(autoTdpDefault = true, activeTierLabel = "Custom"))
        assertEquals(PowerTier.MAX, SnapshotCaps.ambientTier(false, PowerTier.MAX.label))
        assertEquals(PowerTier.BALANCED, SnapshotCaps.ambientTier(false, PowerTier.BALANCED.label))
        assertEquals(PowerTier.POWER_SAVING, SnapshotCaps.ambientTier(false, PowerTier.POWER_SAVING.label))
        assertNull(SnapshotCaps.ambientTier(false, PowerTier.CUSTOM.label))
        assertNull(SnapshotCaps.ambientTier(false, "something else"))
        assertNull(SnapshotCaps.ambientTier(false, null))
    }

    private companion object {
        const val GPU = CpuPolicyInfo.GPU_POLICY_ID
    }
}
