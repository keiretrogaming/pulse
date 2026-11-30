package com.kei.pulse.data

import com.kei.pulse.model.AutoTdpBias
import com.kei.pulse.model.ControllerRail
import com.kei.pulse.model.CpuPolicyInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * MAIN_CEILING (2026-11-23, Odin, Queen's Domain heavy city, dev sweep with the GPU free, host-graded): main cluster
 * 100 % (free up to 3.53 GHz) 75 % at 60 / 130 late/min; 70 % 100 % / 1.9; 63 % 100 % / 5.6; 55 % 100 % / 8.1 — at the
 * same ~12 W. Letting the main cluster reach its top clocks IS the stutter (stock's Queen's blocks: 78-81 %, 106-131
 * late/min), and the late rail's "raise it" answer to late frames walked right into it (the heavy watch ran at 100 %).
 * So the written main cluster stays at or under 70 % — every raise path stops there — unless its own cores are truly
 * maxed out (>= 90 % busy at the cap), when the work needs the clock. The GPU and the pinned prime are untouched.
 */
class AutoTuneMainCeilingTest {

    private val main = cpu(0, 3_532_800, (0..5).toList())
    private val prime = cpu(6, 4_320_000, listOf(6, 7))
    private val gpu = gpu()
    private val policies = listOf(main, prime, gpu)

    private val base = setOf(
        ControllerRail.RAISE_WRITTEN_ONLY, ControllerRail.LATE_FRAME, ControllerRail.KNEE_MEMORY, ControllerRail.MAIN_FLOOR,
    )
    private val ceiling = base + ControllerRail.MAIN_CEILING

    private fun controller(rails: Set<ControllerRail>) =
        AutoTuneController(writeCaps = { _, _ -> }, releaseCaps = { _ -> }, setCoresOnline = { _, _ -> }).apply {
            targetFps = 60
            bias = AutoTdpBias.EFFICIENT
            this.rails = rails
            unwrittenCpuIds = setOf(prime.id)
        }

    /** At the target; late frames from [late]; the main cluster's own cores [mainPeak] % busy; the GPU [gpuBusy]. */
    private fun AutoTuneController.tick(late: Int = 0, mainPeak: Int = 50, gpuBusy: Int = 70) {
        step(
            policies, 60f, 0, 8f, 60, 60, 40, gpuBusy, 80, maxOf(mainPeak, 80), null, false, late,
            clusterPeaks = mapOf(main.id to mainPeak, prime.id to 80),
            clockFrac = mapOf(main.id to 1f, CpuPolicyInfo.GPU_POLICY_ID to 1f),
        )
    }

    private fun highestMain(c: AutoTuneController, n: Int, tick: AutoTuneController.(Int) -> Unit): Int {
        var high = 0
        repeat(n) { c.tick(it); high = maxOf(high, c.capFor(main.id)) }
        return high
    }

    @Test fun `late frames never raise the main cluster past 70 percent`() {
        val c = controller(ceiling)
        c.warmStart(policies, mapOf(main.id to 60, gpu.id to 100))
        repeat(20) { c.tick() } // settle a lateness reference
        val high = highestMain(c, 120) { tick(late = 8) }
        assertTrue("main stays at or under the ceiling (highest $high)", high <= 70)
    }

    @Test fun `the field case - a fresh session sat at full clocks without the rail, at the ceiling with it`() {
        // the heavy watch: a fresh session opened at 100 %, its first trim drew late frames, the undo pinned 100 as the floor
        fun AutoTuneController.lateBelowFull() = tick(late = if (capFor(main.id) < 100) 8 else 0)
        val old = controller(base)
        val oldLow = (0 until 120).minOf { old.lateBelowFull(); old.capFor(main.id) }
        assertTrue("without the rail it never leaves the stutter zone for long (ends at ${old.capFor(main.id)}, low $oldLow)", old.capFor(main.id) > 70)
        val new = controller(ceiling)
        val newHigh = (0 until 120).maxOf { new.lateBelowFull(); new.capFor(main.id) }
        assertTrue("with the rail it is never above the ceiling after the first step (high $newHigh)", newHigh <= 70)
    }

    @Test fun `a fresh session and a remembered start above the ceiling begin at 70`() {
        val fresh = controller(ceiling)
        fresh.tick()
        assertEquals("a fresh session (caps at 100) comes down at the first step", 70, fresh.capFor(main.id))
        val warm = controller(ceiling)
        warm.warmStart(policies, mapOf(main.id to 90, gpu.id to 100))
        assertEquals(70, warm.capFor(main.id))
    }

    @Test fun `a truly maxed-out main cluster may still get more clock`() {
        val c = controller(ceiling)
        c.warmStart(policies, mapOf(main.id to 70, gpu.id to 100))
        repeat(20) { c.tick(mainPeak = 95) }
        val high = highestMain(c, 120) { tick(late = 8, mainPeak = 95) }
        assertTrue("its own cores at 95 % busy: the work needs the clock (highest $high)", high > 70)
    }

    @Test fun `the GPU and the pinned prime are untouched by the ceiling`() {
        val c = controller(ceiling)
        c.warmStart(policies, mapOf(main.id to 70, gpu.id to 60))
        repeat(20) { c.tick(gpuBusy = 95) }
        repeat(120) { c.tick(late = 8, gpuBusy = 95) }
        assertTrue("the busy GPU climbs past 70 (${c.capFor(gpu.id)})", c.capFor(gpu.id) > 70)
        assertEquals(AutoTuneController.CPU_MIN_PERCENT, c.capFor(prime.id))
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
