package com.kei.pulse.data

import com.kei.pulse.model.AutoTdpBias
import com.kei.pulse.model.ControllerRail
import com.kei.pulse.model.CpuPolicyInfo
import com.kei.pulse.model.DeviceProfiles
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Portal field (2026-11-22, Queen's Domain heavy city, EFFICIENT 60, 12 x 90 s host-graded): the bias thermal ceiling
 * (82 C) and the below-band power ceiling (11 W) both trimmed through thermalTrim -> the HARD min, past MAIN_FLOOR: the
 * main cluster sat at 35-45 % (1.15 GHz) with its own cores 66-83 % busy for ~90 % of the AUTO ticks, 68 % at target vs
 * 99 %, 125 vs 10 late/min — for -1.1 W and no cooling (the chip held 83-86 C on PULSE's sensors: the heat was the game
 * thread pegging the never-written prime and a ~80 %-busy GPU). The Odin row now carries THERMAL_STANDDOWN (never cut a
 * domain the game is bound on for sub-trip heat; stand down to the device's own protection), and the power ceiling obeys
 * the same rule under it. The 90 C hard trip is untouched.
 */
class AutoTuneOdinHeatTest {

    private val main = cpu(0, 3_532_800, (0..5).toList())
    private val prime = cpu(6, 4_320_000, listOf(6, 7))
    private val gpu = gpu()
    private val policies = listOf(main, prime, gpu)

    private val odinRails = DeviceProfiles.forSoc("CQ8725S").controllerRails

    private fun controller(rails: Set<ControllerRail>) =
        AutoTuneController(writeCaps = { _, _ -> }, releaseCaps = { _ -> }, setCoresOnline = { _, _ -> }).apply {
            targetFps = 60
            bias = AutoTdpBias.EFFICIENT
            this.rails = rails
            unwrittenCpuIds = setOf(prime.id)
            // the Odin chip: the watt cap + prime-walled settle are on (appliesOdinPowerTuning) — the default
        }

    /**
     * The heavy city: ~15.5 W on battery, the chip at [temp] whatever is trimmed, the GPU ~80 % busy, the prime's game
     * thread at 85 %, the main cluster's own cores at 78 % — it carries the game.
     */
    private fun AutoTuneController.heavy(temp: Int, fps: Float = 59f, late: Int = 2) =
        step(
            policies, fps, 1, 15.5f, temp, temp + 1, 36, 80, 85, 85, null, false, late,
            clusterPeaks = mapOf(main.id to 78, prime.id to 85),
        )

    /** A light game warm at the ceiling: nothing near its bound line, so every trim is free heat. */
    private fun AutoTuneController.warmLight(temp: Int) =
        step(policies, 61f, 0, 7f, temp, temp, 20, 35, 30, 30, null, false, 0, clusterPeaks = mapOf(main.id to 25, prime.id to 30))

    private fun run(c: AutoTuneController, n: Int, tick: AutoTuneController.() -> Unit): Pair<List<String>, Int> {
        var lowest = 100
        val whys = (0 until n).map {
            c.tick()
            lowest = minOf(lowest, c.capFor(main.id))
            c.lastWhy
        }
        return whys to lowest
    }

    @Test fun `the Odin row carries the stand-down rail`() {
        assertTrue(odinRails.toString(), ControllerRail.THERMAL_STANDDOWN in odinRails)
    }

    @Test fun `at the bias ceiling the main cluster a heavy game is bound on is not cut - the ceiling stands down`() {
        val c = controller(odinRails)
        c.warmStart(policies, mapOf(main.id to 65, gpu.id to 100))
        val (whys, lowest) = run(c, 40) { heavy(84) }
        // THERMAL_BUDGET (2026-11-24) acts ahead of the ceiling: this 15.5 W scene is trimmed for watts — the GPU first,
        // the main cluster it is bound on only down to MAIN_FLOOR — and the ceiling itself still never cuts it
        assertFalse(whys.toString(), "ceiling" in whys)
        assertTrue("main never below the 55 % floor (lowest $lowest): $whys", lowest >= 55)
        // the stand-down itself, on the row before the budget (the soft POWER_TARGET never trimmed for watts)
        val pre = controller(odinRails - ControllerRail.THERMAL_BUDGET + ControllerRail.POWER_TARGET)
        pre.warmStart(policies, mapOf(main.id to 65, gpu.id to 100))
        val (preWhys, preLowest) = run(pre, 40) { heavy(84) }
        assertEquals("the first tick at the ceiling stands down", "ceiling-standdown", preWhys.first())
        assertFalse(preWhys.toString(), "ceiling" in preWhys)
        assertTrue("main never below the 55 % floor (lowest $preLowest): $preWhys", preLowest >= 55)
    }

    @Test fun `below the target band over the power ceiling the main cluster is not cut either`() {
        val c = controller(odinRails)
        c.warmStart(policies, mapOf(main.id to 65, gpu.id to 100))
        // under the 82 C ceiling, so only the power rule can cut; fps below the band, draw 15.5 W > 11 W
        val (whys, lowest) = run(c, 40) { heavy(78, fps = 55f, late = 4) }
        assertFalse(whys.toString(), "power" in whys)
        assertTrue("main never below the 55 % floor (lowest $lowest): $whys", lowest >= 55)
    }

    @Test fun `free heat is still shed at the ceiling`() {
        val c = controller(odinRails)
        c.warmStart(policies, mapOf(main.id to 80, gpu.id to 100))
        val (whys, _) = run(c, 10) { warmLight(84) }
        assertTrue(whys.toString(), "ceiling" in whys)
    }

    @Test fun `the 90 C hard trip still cuts below the floor`() {
        val c = controller(odinRails)
        c.warmStart(policies, mapOf(main.id to 65, gpu.id to 100))
        val (whys, lowest) = run(c, 40) { heavy(92) }
        assertTrue(whys.toString(), "hard-thermal" in whys)
        assertTrue("hard thermal reached under 55 (lowest $lowest)", lowest < 55)
    }

    @Test fun `without the stand-down rail both ceilings cut that main cluster to the hard min - the field failure`() {
        // the Odin row before 2026-11-22: no stand-down, no power target (it replaces the old power rule), no Android alarm
        val old = odinRails - ControllerRail.THERMAL_STANDDOWN - ControllerRail.POWER_TARGET - ControllerRail.ANDROID_THERMAL -
            ControllerRail.MAIN_CEILING - ControllerRail.THERMAL_BUDGET
        val hot = controller(old).apply { warmStart(policies, mapOf(main.id to 65, gpu.id to 100)) }
        val (hotWhys, hotLowest) = run(hot, 40) { heavy(84) }
        assertTrue(hotWhys.toString(), "ceiling" in hotWhys)
        assertTrue("the ceiling dug past the floor (lowest $hotLowest)", hotLowest < 55)
        val watts = controller(old).apply { warmStart(policies, mapOf(main.id to 65, gpu.id to 100)) }
        val (wWhys, wLowest) = run(watts, 40) { heavy(78, fps = 55f, late = 4) }
        assertTrue(wWhys.toString(), "power" in wWhys)
        assertTrue("the power rule dug past the floor (lowest $wLowest)", wLowest < 55)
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
