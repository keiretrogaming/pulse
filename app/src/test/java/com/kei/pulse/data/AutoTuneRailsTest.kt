package com.kei.pulse.data

import com.kei.pulse.data.AutoTuneController.Action
import com.kei.pulse.model.ControllerRail
import com.kei.pulse.model.CpuPolicyInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The Odin-gated controller rails (2026-11-21 AutoTDP plan), on the Odin's real layout: the main cluster
 * (policy 0, cores 0-5, 3.53 GHz) is the ONLY CPU cluster whose `scaling_max` AutoTDP writes; the prime (policy 6,
 * cores 6-7) is never max-written, so a "raise" on it changes nothing on the hardware.
 *
 * B3 — RAISE_WRITTEN_ONLY: the unwritten prime is pinned at its floor (which keeps its min lowered and keeps
 * parking available) and every raise goes to a domain that actually moves; a content-cap re-probe re-tests in ONE
 * probe instead of three. With the rail OFF every path is the 1.20 controller (the goldens pin that).
 */
class AutoTuneRailsTest {

    private val main = cpu(0, 3_532_800, (0..5).toList())
    private val prime = cpu(6, 4_320_000, listOf(6, 7))
    private val gpu = gpu()
    private val policies = listOf(main, prime, gpu)

    private val parked = mutableListOf<Pair<List<Int>, Boolean>>()

    private fun controller(rails: Set<ControllerRail>, target: Int = 60) =
        AutoTuneController(writeCaps = { _, _ -> }, releaseCaps = { _ -> }, setCoresOnline = { c, on -> parked += c to on })
            .apply {
                targetFps = target
                this.rails = rails
                unwrittenCpuIds = setOf(prime.id)
            }

    private val written = setOf(ControllerRail.RAISE_WRITTEN_ONLY)

    private fun AutoTuneController.feed(
        fps: Float,
        jank: Int = 0,
        cpuBusy: Int? = null,
        gpuBusy: Int? = null,
        cpuCorePeak: Int? = null,
        cpuPeak: Int? = null,
        temp: Int = 50,
        late: Int? = null,
    ) = step(policies, fps, jank, null, temp, temp, cpuBusy, gpuBusy, cpuPeak, cpuCorePeak, null, false, late)

    @Test fun `a dev hold freezes the controller at the held caps and decides nothing`() {
        val writes = mutableListOf<Map<Int, Int>>()
        val c = AutoTuneController(writeCaps = { _, caps -> writes += caps.toMap() }, releaseCaps = { _ -> }, setCoresOnline = { _, _ -> })
            .apply { targetFps = 60; rails = written; unwrittenCpuIds = setOf(prime.id) }
        c.devHoldCaps = mapOf(main.id to 50, gpu.id to 70)
        repeat(20) { c.feed(60f, cpuBusy = 20, gpuBusy = 30, cpuCorePeak = 30) } // light load: would normally harvest
        assertEquals(50, c.capFor(main.id))
        assertEquals(70, c.capFor(gpu.id))
        assertEquals("dev-hold", c.lastWhy)
        assertEquals(1, writes.size) // written once when the hold changed the caps, not every step
        c.devHoldCaps = null
        c.release(policies)
        assertEquals(null, c.devHoldCaps)
    }

    @Test fun `the unwritten prime is pinned at its floor from the first step`() {
        val c = controller(written)
        c.feed(60f)
        assertEquals(AutoTuneController.CPU_MIN_PERCENT, c.capFor(prime.id))
        // a warm start never seeds it above its floor either
        val w = controller(written)
        w.warmStart(policies, mapOf(main.id to 70, prime.id to 90, gpu.id to 80))
        assertEquals(AutoTuneController.CPU_MIN_PERCENT, w.capFor(prime.id))
        assertEquals(70, w.capFor(main.id))
    }

    @Test fun `a CPU-bound raise goes to the main cluster, never the prime`() {
        // the 1.20 controller raises the prime first on bn=CPU (its cap is the first CPU in trim order)
        val legacy = controller(emptySet())
        legacy.warmStart(policies, mapOf(main.id to 50, prime.id to 50, gpu.id to 60))
        assertEquals(Action.RAISE, legacy.feed(50f, cpuBusy = 40, cpuCorePeak = 80, gpuBusy = 50).action)
        assertEquals("legacy: the no-op prime raise", 55, legacy.capFor(prime.id))
        assertEquals(50, legacy.capFor(main.id))

        val c = controller(written)
        c.warmStart(policies, mapOf(main.id to 50, prime.id to 50, gpu.id to 60))
        val before = c.capFor(main.id)
        assertEquals(Action.RAISE, c.feed(50f, cpuBusy = 40, cpuCorePeak = 80, gpuBusy = 50).action)
        assertTrue("the raise lands on cluster 0", c.capFor(main.id) > before)
        repeat(30) { c.feed(50f, cpuBusy = 40, cpuCorePeak = 80, gpuBusy = 50) }
        assertEquals(AutoTuneController.CPU_MIN_PERCENT, c.capFor(prime.id))
    }

    @Test fun `stutter recovery never climbs the prime`() {
        val c = controller(written)
        c.warmStart(policies, mapOf(main.id to 40, prime.id to 35, gpu.id to 50))
        repeat(2) { c.feed(60f) }
        // sustained roughness at near-target fps: the recovery lockout engages and raises the limiter
        val actions = (0 until 20).map { c.feed(57f, jank = 8, cpuBusy = 40, cpuCorePeak = 80, gpuBusy = 50).action }
        assertTrue(actions.count { it == Action.RAISE } >= 5)
        assertEquals(AutoTuneController.CPU_MIN_PERCENT, c.capFor(prime.id))
        assertTrue("recovery raised the main cluster", c.capFor(main.id) > 40)
    }

    @Test fun `the harvest trims the main cluster, then the GPU`() {
        val c = controller(written)
        c.feed(90f)
        val trims = (0 until 30).mapNotNull {
            val m0 = c.capFor(main.id)
            val g0 = c.capFor(gpu.id)
            if (c.feed(90f).action != Action.TRIM) null
            else if (c.capFor(main.id) < m0) "main" else if (c.capFor(gpu.id) < g0) "gpu" else "other"
        }
        assertTrue(trims.isNotEmpty())
        assertTrue("no trim is spent on the pinned prime", "other" !in trims)
        assertEquals("main first", "main", trims.first())
        val firstGpu = trims.indexOf("gpu")
        assertTrue("the GPU only after the main cluster reached its floor", firstGpu < 0 || trims.take(firstGpu).all { it == "main" })
        assertEquals(AutoTuneController.CPU_MIN_PERCENT, c.capFor(prime.id))
    }

    @Test fun `parking still engages with the prime pinned`() {
        val c = controller(written).apply { aggressivePark = true }
        repeat(20) { c.feed(60f, cpuPeak = 10) }
        assertTrue("the pinned prime is at its floor, so parking is earned", c.isPrimeParked)
        assertEquals(listOf(6, 7) to false, parked.last())
    }

    @Test fun `a content-cap re-probe re-latches in one probe`() {
        // fps stuck at 40 whatever the clocks do (an engine cap): every raise is a no-response probe
        fun raisesIn(c: AutoTuneController, ticks: IntRange): Int {
            var n = 0
            for (t in 0..ticks.last) {
                val a = c.feed(40f, cpuBusy = 30, gpuBusy = 50).action
                if (t in ticks && a == Action.RAISE) n++
            }
            return n
        }
        val legacy = controller(emptySet()).apply { warmStart(policies, mapOf(main.id to 60, prime.id to 35, gpu.id to 60)) }
        val c = controller(written).apply { warmStart(policies, mapOf(main.id to 60, prime.id to 35, gpu.id to 60)) }
        // after the initial confirm, measure two whole re-probe periods
        val window = 60 until 120
        val legacyRaises = raisesIn(legacy, window)
        val railRaises = raisesIn(c, window)
        // legacy: 3 domains (the no-op prime included) x 3 probes x 2 re-probes; the rail: 2 written domains x 1 x 2
        assertEquals("legacy re-pays the 3-probe confirm every minute", 18, legacyRaises)
        assertEquals("the rail re-tests each written domain once per re-probe", 4, railRaises)
    }

    @Test fun `the max target keeps today's behaviour`() {
        val c = controller(written, target = 0)
        repeat(10) { c.feed(120f) }
        assertEquals("Max opens everything, the prime included", 100, c.capFor(prime.id))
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
