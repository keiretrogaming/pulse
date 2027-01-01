package com.kei.pulse.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 2026-12-22, Retroid Pocket Duo Lite Plus: its performance mode 1 writes 1497 / 2073 / 2150 MHz and GPU 975 MHz when apps
 * switch, now and then in the middle of PULSE's own writes. A game exit left the GPU at 975 of 1150 MHz, the next game's
 * start recorded that as the user's limit, and every exit after wrote it back.
 */
class VendorModeLimitsTest {

    private fun policy(id: Int, max: Int, now: Int, vararg lower: Int) = CpuPolicyInfo(
        id = id, policyPath = "/p$id", scalingMaxPath = "/p$id/max", currentMaxFreq = now, selectableMaxFreq = max,
        observedMaxFreq = max, minFreq = 259_000, supportedFrequencies = (lower.toList() + max).sorted(),
    )

    private fun duo(little: Int = 1_843_200, mid: Int = 2_400_000, prime: Int = 2_803_200, gpu: Int = 1_150_000) = listOf(
        policy(0, 1_843_200, little, 1_497_600), policy(3, 2_400_000, mid, 2_073_600), policy(7, 2_803_200, prime, 2_150_400),
        policy(GPU, 1_150_000, gpu, 515_000, 975_000),
    )

    private val full = mapOf(0 to 1_843_200, 3 to 2_400_000, 7 to 2_803_200, GPU to 1_150_000)

    private fun record(live: List<CpuPolicyInfo>, vendorLowersLimits: Boolean, lastApplied: Map<Int, Int> = full) = SnapshotCaps.sanitize(
        captured = live.associate { it.id to it.currentMaxFreq },
        cpuMax = VendorModeLimits.hardwareMax(live, vendorLowersLimits),
        intents = SnapshotCaps.captureIntents(lastApplied, VendorModeLimits.hardwareMax(live, vendorLowersLimits), tierCaps = null),
    )

    @Test fun `only the Duo is marked, every other device keeps its rules`() {
        assertTrue(DeviceProfiles.DUO_LITE_PLUS.vendorModeLowersLimits)
        for (p in listOf(DeviceProfiles.ODIN3, DeviceProfiles.ODIN3_PORTAL, DeviceProfiles.SD8GEN2, DeviceProfiles.POCKET_FIT_ELITE, DeviceProfiles.UNKNOWN)) {
            assertFalse(p.name, p.vendorModeLowersLimits)
        }
    }

    @Test fun `on the Duo a game's start records the GPU limit PULSE set, not the maker's`() {
        val r = record(duo(gpu = 975_000), vendorLowersLimits = true)
        assertEquals(full, r.values)
        assertEquals(mapOf(GPU to (975_000 to 1_150_000)), r.raised)
    }

    @Test fun `a lower GPU limit the user set is still recorded as it is`() {
        val mine = full + (GPU to 515_000)
        assertEquals(mine, record(duo(gpu = 515_000), vendorLowersLimits = true, lastApplied = mine).values)
    }

    @Test fun `everywhere else the GPU reading is recorded as read`() {
        assertEquals(975_000, record(duo(gpu = 975_000), vendorLowersLimits = false).values[GPU])
    }

    /** The Duo's limits: [script] is PULSE's apply, and the maker's numbers in [races] each land inside one run of it. */
    private inner class Device(private val written: Map<Int, Int>, vararg races: Map<Int, Int>) {
        private val pending = ArrayDeque(races.toList())
        var limits = emptyMap<Int, Int>()
        var runs = 0
        fun script() { runs++; limits = written + pending.removeFirstOrNull().orEmpty() }
        fun settle(cpuLeftOpen: Boolean = false, superseded: () -> Boolean = { false }): VendorModeLimits.Settled {
            script()
            return VendorModeLimits.settle(written, cpuLeftOpen, superseded, read = { limits }, writeAgain = { script(); true })
        }
    }

    @Test fun `the maker's GPU limit caught in a game exit is written over`() {
        val duo = Device(full, mapOf(GPU to 975_000))
        val r = duo.settle()
        assertEquals(full, duo.limits)
        assertEquals(full, r.readings)
        assertEquals(mapOf(GPU to (975_000 to 1_150_000)), r.lowered)
        assertEquals(2, duo.runs)
    }

    @Test fun `also a CPU limit, and when it lands twice`() {
        // 2026-12-22: the prime stayed at 2150 MHz through a whole game
        val duo = Device(full, mapOf(7 to 2_150_400), mapOf(0 to 1_497_600, GPU to 975_000))
        duo.settle()
        assertEquals(full, duo.limits)
    }

    @Test fun `a mode picked in the meantime is not written over`() {
        // the main screen applies a mode on its own: its lower limits are read here, but they are newer than this apply
        val duo = Device(full, mapOf(GPU to 515_000))
        duo.settle(superseded = { true })
        assertEquals(1, duo.runs)
        assertEquals(515_000, duo.limits[GPU])
    }

    @Test fun `only writes that happened are counted, the log line needs one`() {
        val duo = Device(full, mapOf(GPU to 975_000))
        assertEquals(1, duo.settle().rewrites)
        assertEquals(0, Device(full, mapOf(GPU to 515_000)).settle(superseded = { true }).rewrites)
        val rootGone = VendorModeLimits.settle(full, false, { false }, { full + (GPU to 975_000) }, { false })
        assertEquals(0, rootGone.rewrites)
    }

    @Test fun `limits that landed right cost no second write`() {
        val duo = Device(full)
        assertEquals(emptyMap<Int, Pair<Int, Int>>(), duo.settle().lowered)
        assertEquals(1, duo.runs)
    }

    @Test fun `a hot chip that keeps reading low is not fought`() {
        val hot = mapOf(7 to 2_150_400)
        val duo = Device(full, hot, hot, hot, hot, hot, hot)
        assertEquals(mapOf(7 to (2_150_400 to 2_803_200)), duo.settle().lowered)
        assertTrue("${duo.runs} runs", duo.runs <= 1 + VendorModeLimits.TRIES)
    }

    @Test fun `where PULSE leaves the CPU to the maker, the maker's CPU limits stay and only the GPU is checked`() {
        // Stock hands the CPU files back writable; the GPU's are locked in every mode
        val duo = Device(full, mapOf(0 to 1_497_600, 3 to 2_073_600, 7 to 2_150_400))
        assertEquals(emptyMap<Int, Pair<Int, Int>>(), duo.settle(cpuLeftOpen = true).lowered)
        assertEquals(1, duo.runs)
        val gpuToo = Device(full, mapOf(0 to 1_497_600, GPU to 975_000))
        gpuToo.settle(cpuLeftOpen = true)
        assertEquals(1_150_000, gpuToo.limits[GPU])
    }

    @Test fun `a missing or unreadable reading is not taken for a lowered one`() {
        var again = 0
        for (readings in listOf(emptyMap(), full + (GPU to 0))) {
            assertEquals(emptyMap<Int, Pair<Int, Int>>(), VendorModeLimits.settle(full, false, { false }, { readings }, { again++; true }).lowered)
        }
        assertEquals(0, again)
    }

    @Test fun `nothing ever applied - the CPU's own maximum is the cap, the GPU stays as read`() {
        val live = duo(gpu = 975_000)
        assertEquals(975_000, record(live, vendorLowersLimits = true, lastApplied = emptyMap()).values[GPU])
        assertEquals(1_843_200, record(duo(little = 1_497_600), vendorLowersLimits = true, lastApplied = emptyMap()).values[0])
    }

    private companion object {
        const val GPU = CpuPolicyInfo.GPU_POLICY_ID
    }
}
