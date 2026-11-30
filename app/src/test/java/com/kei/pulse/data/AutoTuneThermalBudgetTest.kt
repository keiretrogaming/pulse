package com.kei.pulse.data

import com.kei.pulse.model.AutoTdpBias
import com.kei.pulse.model.ControllerRail
import com.kei.pulse.model.CpuPolicyInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * THERMAL_BUDGET (2026-11-24, user-approved plan "heat-aware AutoTDP"): the bias watt limit HELD on a slow average with a
 * burst allowance ([com.kei.pulse.model.ThermalBudget]) and lowered while Android reports CRITICAL. Pins the controller
 * side: a sustained overload is trimmed back (free CPU first, then a binding GPU; never the prime, never under
 * MAIN_FLOOR), no raise may cross the limit (every raise path, caps and learned floors left as they were), the charger
 * means no limit, and CRITICAL lowers the limit while calm gives it back. Each case runs POWER_TARGET's soft rule as the
 * contrast: that rule never pulled the draw back, which is how a 17 W scene heat-soaked the Portal into CRITICAL.
 */
class AutoTuneThermalBudgetTest {

    private val main = cpu(0, 3_532_800, (0..5).toList())
    private val prime = cpu(6, 4_320_000, listOf(6, 7))
    private val gpu = gpu()
    private val policies = listOf(main, prime, gpu)

    private val base = setOf(
        ControllerRail.RAISE_WRITTEN_ONLY, ControllerRail.LATE_FRAME, ControllerRail.KNEE_MEMORY,
        ControllerRail.MAIN_FLOOR, ControllerRail.THERMAL_STANDDOWN, ControllerRail.ANDROID_THERMAL, ControllerRail.MAIN_CEILING,
    )
    private val budget = base + ControllerRail.THERMAL_BUDGET
    private val soft = base + ControllerRail.POWER_TARGET

    private fun controller(rails: Set<ControllerRail>) =
        AutoTuneController(writeCaps = { _, _ -> }, releaseCaps = { _ -> }, setCoresOnline = { _, _ -> }).apply {
            targetFps = 60
            bias = AutoTdpBias.EFFICIENT // 11 W
            this.rails = rails
            unwrittenCpuIds = setOf(prime.id)
        }

    /** At the target: [drawW] (null = charging), late frames [late], the main cluster's own cores [mainPeak] % busy. */
    private fun AutoTuneController.tick(
        drawW: Float?,
        late: Int = 0,
        mainPeak: Int = 40,
        gpuBusy: Int = 70,
        status: Int = 0,
    ): String {
        androidThermalStatus = status
        step(
            policies, 60f, 0, drawW, 60, 60, 30, gpuBusy, 40, maxOf(mainPeak, 50), null, false, late,
            clusterPeaks = mapOf(main.id to mainPeak, prime.id to 50),
            clockFrac = mapOf(main.id to 1f, CpuPolicyInfo.GPU_POLICY_ID to 1f),
        )
        return lastWhy
    }

    @Test fun `a sustained overload is trimmed back - free CPU first, then the GPU, never the prime or under MAIN_FLOOR`() {
        val c = controller(budget)
        c.warmStart(policies, mapOf(main.id to 70, gpu.id to 100))
        var mainLow = 100
        val whys = (0 until 60).map { c.tick(drawW = 15f).also { mainLow = minOf(mainLow, c.capFor(main.id)) } }
        assertTrue(whys.toString(), "budget" in whys)
        assertTrue("the main cluster (not carrying the game) is cut to MAIN_FLOOR first (${c.capFor(main.id)})", c.capFor(main.id) <= 55)
        assertTrue("never under MAIN_FLOOR (low $mainLow)", mainLow >= 55)
        assertTrue("then the GPU (${c.capFor(gpu.id)})", c.capFor(gpu.id) < 100)
        assertEquals("the pinned prime is never touched", AutoTuneController.CPU_MIN_PERCENT, c.capFor(prime.id))
        val s = controller(soft).apply { warmStart(policies, mapOf(main.id to 70, gpu.id to 100)) }
        val sw = (0 until 60).map { s.tick(drawW = 15f) }
        assertFalse("the soft rule never pulled the draw back: $sw", "budget" in sw)
        assertEquals("…the GPU kept its cap", 100, s.capFor(gpu.id))
    }

    @Test fun `the CPU the game is bound on goes after the GPU`() {
        val c = controller(budget)
        c.warmStart(policies, mapOf(main.id to 70, gpu.id to 100))
        repeat(8) { c.tick(drawW = 15f, mainPeak = 80) } // the main cluster's own cores carry the game thread
        assertEquals("the bound main cluster is left while the GPU can give (${c.capFor(main.id)})", 70, c.capFor(main.id))
        assertTrue("the GPU is cut first (${c.capFor(gpu.id)})", c.capFor(gpu.id) < 100)
    }

    /** A reachable limit: the draw answers the GPU cap (main at its floor) — 80 % = 11.8 W, 60 % = 10.6 W. */
    private fun AutoTuneController.drawForGpu(): Float = 7f + 0.06f * capFor(gpu.id)

    @Test fun `no raise may cross the limit - caps and learned floors stay as they were`() {
        val c = controller(budget)
        c.warmStart(policies, mapOf(main.id to 55, gpu.id to 80))
        c.tick(drawW = 13f) // a heavy stretch: the slow average starts over the 11 W budget, so the limit is the budget (PL1)
        repeat(10) { c.tick(drawW = c.drawForGpu()) } // trims bring the fast draw under it (the slow one stays over a while)
        assertFalse("a limit the trims reach is no stand-aside", c.isBudgetExhausted)
        val capsBefore = c.caps
        // just under the limit, and the scene's frames turn late: every raise would cross the 11 W budget
        val whys = (0 until 12).map { c.tick(drawW = c.drawForGpu(), late = 8, gpuBusy = 92) }
        assertTrue(whys.toString(), "budget-hold" in whys)
        assertFalse("no raise landed: $whys", whys.any { it.contains("raise") || it == "late-undo" })
        assertTrue("no cap went up (${c.caps} vs $capsBefore)", c.caps.all { (id, pct) -> pct <= (capsBefore[id] ?: 100) })
        // well under the limit the same lateness is answered with a raise, as before
        val u = controller(budget).apply { warmStart(policies, mapOf(main.id to 55, gpu.id to 80)) }
        repeat(20) { u.tick(drawW = 7f) }
        val uw = (0 until 30).map { u.tick(drawW = 7f, late = 8, gpuBusy = 92) }
        assertTrue(uw.toString(), uw.any { it.contains("raise") })
    }

    @Test fun `a held budget that costs frames is reported, and stops being reported when frames recover`() {
        val c = controller(budget)
        c.warmStart(policies, mapOf(main.id to 55, gpu.id to 80))
        // a sustained overload held at the limit while the scene runs under its target
        repeat(40) { tickFps(c, drawW = 13f, fps = 50f) }
        assertTrue("held and short of the target: reported", c.isBudgetCapping)
        repeat(20) { tickFps(c, drawW = 9f, fps = 60f) }
        assertFalse("under the budget at the target again: not reported", c.isBudgetCapping)
        // held at the limit but still at the target: nothing to say
        val ok = controller(budget).apply { warmStart(policies, mapOf(main.id to 55, gpu.id to 80)) }
        repeat(40) { tickFps(ok, drawW = 13f, fps = 60f) }
        assertFalse("at the target: nothing to report", ok.isBudgetCapping)
        assertFalse("never without the rail", controller(soft).apply { repeat(40) { tickFps(this, drawW = 13f, fps = 50f) } }.isBudgetCapping)
    }

    private fun tickFps(c: AutoTuneController, drawW: Float, fps: Float) {
        c.step(
            policies, fps, 0, drawW, 60, 60, 30, 70, 40, 50, null, false, 0,
            clusterPeaks = mapOf(main.id to 40, prime.id to 50),
            clockFrac = mapOf(main.id to 1f, CpuPolicyInfo.GPU_POLICY_ID to 1f),
        )
    }

    @Test fun `with every lever at its floor and the limit out of reach, lateness gets its raise back`() {
        // Odin field (2026-11-24, Queen's heavy city at 55 %): the never-capped prime kept the draw at ~13 W, over every limit;
        // the budget walked the GPU to its floor (443 MHz) for next to nothing and frames ran late (18.7 vs stock's 5.9/min,
        // host-graded). A limit no trim can reach must not cost frames: stand aside, let lateness raise again.
        val c = controller(budget)
        c.warmStart(policies, mapOf(main.id to 55, gpu.id to 40)) // both at their budget floors
        repeat(30) { c.tick(drawW = 13.5f) } // over 11 W with nothing left to trim: out of reach
        assertTrue("out of reach", c.isBudgetExhausted)
        // the GPU is the frames' bottleneck: late until it has 50 % of its cap again
        val whys = (0 until 40).map { c.tick(drawW = 13.5f, late = if (c.capFor(gpu.id) < 50) 8 else 0, gpuBusy = 92) }
        assertTrue("lateness raises the GPU again (${c.capFor(gpu.id)}): $whys", c.capFor(gpu.id) >= 50)
        assertFalse("no budget trim while the limit is out of reach: $whys", "budget" in whys)
        assertFalse("no budget hold either: $whys", "budget-hold" in whys)
    }

    @Test fun `the stand-aside ends once the draw is back under the limit`() {
        val c = controller(budget)
        c.warmStart(policies, mapOf(main.id to 55, gpu.id to 40))
        repeat(30) { c.tick(drawW = 13.5f) }
        repeat(40) { c.tick(drawW = 13.5f, late = if (c.capFor(gpu.id) < 50) 8 else 0, gpuBusy = 92) } // stands aside; the GPU climbs
        repeat(15) { c.tick(drawW = 8f) } // a lighter stretch: well under the limit again
        assertFalse("the stand-aside ended", c.isBudgetExhausted)
        val whys = (0 until 20).map { c.tick(drawW = 16f) }
        assertTrue("a new overload is trimmed again: $whys", "budget" in whys)
    }

    @Test fun `bursts are free while the slow average is under the budget`() {
        val c = controller(budget)
        c.warmStart(policies, mapOf(main.id to 55, gpu.id to 80))
        repeat(30) { c.tick(drawW = 8f) }
        // a short heavy moment over 11 W but under the 14.3 W burst limit
        val whys = (0 until 5).map { c.tick(drawW = 13.5f) }
        assertFalse("a burst under PL2 is not trimmed: $whys", "budget" in whys)
        assertEquals(55, c.capFor(main.id))
        assertEquals(80, c.capFor(gpu.id))
    }

    @Test fun `on the charger there is no limit - nothing is trimmed for watts`() {
        val c = controller(budget)
        c.warmStart(policies, mapOf(main.id to 70, gpu.id to 100))
        val whys = (0 until 40).map { c.tick(drawW = null) }
        assertFalse(whys.toString(), "budget" in whys || "budget-hold" in whys)
        assertEquals(-1f, c.budgetLimitW, 0f)
    }

    @Test fun `CRITICAL lowers the limit over time and calm gives it back more slowly`() {
        val c = controller(budget)
        c.warmStart(policies, mapOf(main.id to 55, gpu.id to 80))
        repeat(10) { c.tick(drawW = 8f) }
        assertEquals(11f, c.powerLimitW, 0.001f)
        repeat(20) { c.tick(drawW = 8f, status = 4) }
        val cut = c.powerLimitW
        assertTrue("CRITICAL cut the budget ($cut)", cut < 11f)
        assertTrue("never more than a quarter ($cut)", cut >= 11f * 0.75f - 0.001f)
        repeat(20) { c.tick(drawW = 8f, status = 2) }
        val back = c.powerLimitW
        assertTrue("calm gives it back ($back)", back > cut)
        assertTrue("…more slowly than it was taken ($back)", back < 11f)
        val s = controller(soft).apply { warmStart(policies, mapOf(main.id to 55, gpu.id to 80)) }
        repeat(20) { s.tick(drawW = 8f, status = 4) }
        assertEquals("the soft rule's limit never moved", 11f, s.powerLimitW, 0.001f)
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
