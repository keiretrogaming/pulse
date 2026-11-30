package com.kei.pulse.data

import com.kei.pulse.model.AutoTdpBias
import com.kei.pulse.model.ControllerRail
import com.kei.pulse.model.CpuPolicyInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * MAIN_FLOOR (2026-11-22, Odin chip): the harvest never takes the written main cluster below 55 %. Sweeps on three games
 * put the knee there — Thronefall (Odin) 55 % 5.18 W 0.6 late/min vs 45 % 5.07 W 8.1 and 35 % 4.99 W 30.0 (stock clocks
 * 5.41 W 5.0); Queen's Domain (Portal) 55 % 8.58 W 1.9 vs 45 % 8.53 W 5.0; Megabonk (Odin, 11-17) 51 -> 44 % = -0.19 W
 * for 82 -> 59 % at target. Below ~55 % the work spills to the never-written prime, so the last steps save ~0.1 W and
 * cost the late frames (the Thronefall A/B sat at ~1.26 GHz: 23 vs 3.3 late/min). It is the HARVEST's floor: the
 * thermal trims (ignoreFloor) still reach the hard min, and the prime stays pinned at its own floor (parking needs it).
 */
class AutoTuneMainFloorTest {

    private val main = cpu(0, 3_532_800, (0..5).toList())
    private val prime = cpu(6, 4_320_000, listOf(6, 7))
    private val gpu = gpu()
    private val policies = listOf(main, prime, gpu)

    private val base = setOf(ControllerRail.RAISE_WRITTEN_ONLY, ControllerRail.LATE_FRAME, ControllerRail.KNEE_MEMORY)
    private val floor = base + ControllerRail.MAIN_FLOOR

    private fun controller(rails: Set<ControllerRail>) =
        AutoTuneController(writeCaps = { _, _ -> }, releaseCaps = { _ -> }, setCoresOnline = { _, _ -> }).apply {
            targetFps = 60
            bias = AutoTdpBias.EFFICIENT
            this.rails = rails
            unwrittenCpuIds = setOf(prime.id)
        }

    /** A clean, light game at its target: nothing stops the harvest but the floors. */
    private fun AutoTuneController.clean(temp: Int = 50) =
        step(policies, 61f, 0, null, temp, temp, 20, 30, 20, 30, null, false, 0)

    private fun lowestMain(rails: Set<ControllerRail>): Int {
        val c = controller(rails)
        c.warmStart(policies, mapOf(main.id to 70, gpu.id to 100))
        var lowest = 100
        repeat(240) {
            c.clean()
            lowest = minOf(lowest, c.capFor(main.id))
        }
        return lowest
    }

    @Test fun `the harvest stops at 55 percent on the main cluster with the rail, and digs past it without`() {
        val with = lowestMain(floor)
        val without = lowestMain(base)
        assertEquals(55, with)
        assertTrue("without the rail the harvest goes deeper ($without)", without < 55)
    }

    @Test fun `the prime stays pinned at its own floor, so parking still has its precondition`() {
        val c = controller(floor)
        c.warmStart(policies, mapOf(main.id to 70, gpu.id to 100))
        repeat(20) { c.clean() }
        assertEquals(AutoTuneController.CPU_MIN_PERCENT, c.capFor(prime.id))
    }

    @Test fun `a remembered point below the floor starts at the floor`() {
        val c = controller(floor)
        c.warmStart(policies, mapOf(main.id to 40, gpu.id to 100))
        assertEquals(55, c.capFor(main.id))
    }

    @Test fun `the hard thermal trip still cuts below the floor`() {
        val c = controller(floor)
        c.warmStart(policies, mapOf(main.id to 55, gpu.id to 40))
        repeat(40) { c.clean(temp = 92) }
        assertTrue("hard thermal reached under 55 (${c.capFor(main.id)})", c.capFor(main.id) < 55)
    }

    private fun cpu(id: Int, maxKHz: Int, cores: List<Int>) = CpuPolicyInfo(
        id = id,
        policyPath = "/sys/devices/system/cpu/cpufreq/policy$id",
        scalingMaxPath = "/sys/devices/system/cpu/cpufreq/policy$id/scaling_max_freq",
        currentMaxFreq = maxKHz,
        selectableMaxFreq = maxKHz,
        observedMaxFreq = maxKHz,
        minFreq = 300_000,
        supportedFrequencies = listOf(300_000, maxKHz),
        cpuIds = cores,
    )

    private fun gpu() = CpuPolicyInfo(
        id = CpuPolicyInfo.GPU_POLICY_ID,
        policyPath = "/sys/class/kgsl/kgsl-3d0",
        scalingMaxPath = "/sys/class/kgsl/kgsl-3d0/max_pwrlevel",
        currentMaxFreq = 1_100_000,
        selectableMaxFreq = 1_100_000,
        observedMaxFreq = 1_100_000,
        minFreq = 160_000,
        supportedFrequencies = listOf(160_000, 1_100_000),
        cpuIds = listOf(0),
    )
}
