package com.kei.pulse.data

import com.kei.pulse.model.ControllerRail
import com.kei.pulse.model.CpuPolicyInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Thor field (2026-11-21, Megabonk in DroidDeck): the Thor's GPU has 9 real levels, so PULSE's 5 % cap steps often round
 * to the SAME clock (40 % and 45 % are both 295 MHz). A GPU "raise" changed nothing on the hardware, the probe saw no fps
 * response, the stall latch called the GPU content-capped, and the game sat at 45 fps with the GPU 99 % busy at 295 MHz
 * (uncapped: 59 fps). Every step now lands on a different real clock when the policy knows its frequency table.
 */
class AutoTuneLevelStepTest {

    private val thorGpuLevels = listOf(124_800, 220_000, 295_000, 348_000, 401_000, 475_000, 550_000, 615_000, 680_000)

    private fun gpu(levels: List<Int>) = CpuPolicyInfo(
        id = CpuPolicyInfo.GPU_POLICY_ID,
        policyPath = "/sys/class/kgsl/kgsl-3d0",
        scalingMaxPath = "/sys/class/kgsl/kgsl-3d0/max_pwrlevel",
        currentMaxFreq = 680_000,
        selectableMaxFreq = 680_000,
        observedMaxFreq = 680_000,
        minFreq = levels.first(),
        supportedFrequencies = levels,
        cpuIds = listOf(0),
    )

    private fun cpu(id: Int, maxKHz: Int, cores: List<Int>) = CpuPolicyInfo(
        id = id,
        policyPath = "/sys/devices/system/cpu/cpufreq/policy$id",
        scalingMaxPath = "/sys/devices/system/cpu/cpufreq/policy$id/scaling_max_freq",
        currentMaxFreq = maxKHz,
        selectableMaxFreq = maxKHz,
        observedMaxFreq = maxKHz,
        minFreq = 300_000,
        supportedFrequencies = (300_000..maxKHz step 100_000).toList() + maxKHz,
        cpuIds = cores,
    )

    /** The clock a cap % lands on — the controller's own mapping (nearest supported frequency). */
    private fun clockOf(p: CpuPolicyInfo, pct: Int): Int {
        val target = p.selectableMaxFreq * pct / 100
        return p.supportedFrequencies.minByOrNull { kotlin.math.abs(it - target) }!!
    }

    /** A GPU-bound game on the Thor: 60 fps needs ~380 MHz; fps and busy follow the REAL clock the cap lands on. */
    private fun play(levels: List<Int>, steps: Int, rails: Set<ControllerRail> = setOf(ControllerRail.LEVEL_STEPS)): Pair<Int, Float> {
        val g = gpu(levels)
        val policies = listOf(cpu(0, 2_016_000, listOf(0, 1, 2)), cpu(3, 2_707_200, listOf(3, 4, 5, 6)), cpu(7, 2_956_800, listOf(7)), g)
        val c = AutoTuneController(writeCaps = { _, _ -> }, releaseCaps = { _ -> }, setCoresOnline = { _, _ -> })
            .apply { targetFps = 60; this.rails = rails } // the Thor: the 1.20 controller + its model rails
        c.warmStart(policies, mapOf(g.id to 40))
        var fps = 0f
        repeat(steps) {
            // the real GPU clock: the cap's level, or the 680 MHz max when uncapped
            val clock = clockOf(g, c.capFor(g.id))
            fps = (60f * clock / 380_000f).coerceAtMost(60f)
            val busy = if (clock < 380_000) 99 else (100 * 380_000 / clock)
            c.step(policies, fps, if (fps < 58f) 2 else 0, 7f, 60, 60, 30, busy, 20, 50, null, false, null)
        }
        return c.capFor(g.id) to fps
    }

    @Test fun `without the Thor's rail every other device behaves exactly as before`() {
        // the Odin, Portal and RP6 keep the plain 5 % steps — the same game stays where the old controller left it
        val g = gpu(thorGpuLevels)
        val (cap, _) = play(thorGpuLevels, steps = 60, rails = emptySet())
        assertEquals("plain steps: the old stuck point (cap $cap %)", 295_000, clockOf(g, cap))
    }

    @Test fun `a GPU raise always reaches a new real clock on a coarse level table`() {
        val g = gpu(thorGpuLevels)
        assertEquals(295_000, clockOf(g, 40))
        assertEquals("the bug: a 5 % step is the same clock", 295_000, clockOf(g, 45))
        val (cap, fps) = play(thorGpuLevels, steps = 60)
        assertTrue("the GPU climbed off 295 MHz (cap $cap % = ${clockOf(g, cap) / 1000} MHz)", clockOf(g, cap) >= 380_000)
        assertTrue("and the game reached its target ($fps fps)", fps >= 58f)
    }
}
