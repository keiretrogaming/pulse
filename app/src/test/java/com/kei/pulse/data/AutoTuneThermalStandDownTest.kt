package com.kei.pulse.data

import com.kei.pulse.model.ControllerRail
import com.kei.pulse.model.CpuPolicyInfo
import com.kei.pulse.model.DeviceProfiles
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Thor field (2026-11-21, Queen's Domain): the heat was in the perf + prime clusters AutoTDP never caps; the bias ceiling
 * kept trimming the 3 LITTLE cores (672 MHz) and the GPU (295 MHz) for no cooling — 33.5 fps vs stock's 36 at the same
 * draw. THERMAL_STANDDOWN (the Thor only) gives those clocks back once a ceiling episode's trims never cooled the chip.
 */
class AutoTuneThermalStandDownTest {

    private val little = cpu(0, 2_016_000, listOf(0, 1, 2))
    private val perf = cpu(3, 2_707_200, listOf(3, 4, 5, 6))
    private val prime = cpu(7, 2_956_800, listOf(7))
    private val gpu = CpuPolicyInfo(
        id = CpuPolicyInfo.GPU_POLICY_ID, policyPath = "/sys/class/kgsl/kgsl-3d0",
        scalingMaxPath = "/sys/class/kgsl/kgsl-3d0/max_pwrlevel", currentMaxFreq = 680_000, selectableMaxFreq = 680_000,
        observedMaxFreq = 680_000, minFreq = 124_800, supportedFrequencies = listOf(124_800, 680_000), cpuIds = listOf(0),
    )
    private val policies = listOf(little, perf, prime, gpu)

    private fun controller(rails: Set<ControllerRail>) =
        AutoTuneController(writeCaps = { _, _ -> }, releaseCaps = { _ -> }, setCoresOnline = { _, _ -> }).apply {
            targetFps = 60
            this.rails = rails
            wattCapAndSettleEnabled = false // the Thor: no Odin watt cap / prime-walled settle (appliesOdinPowerTuning)
        }

    /** A CPU-bound heavy game on the Thor: ~30 fps, every cluster pegged, the chip held at [temp] whatever is trimmed. */
    private fun AutoTuneController.hot(temp: Int) =
        step(policies, 30f, 2, 10f, temp, temp - 15, 90, 63, 96, 98, null, false, null)

    @Test fun `trims that never cool the chip are given back and the ceiling stands down`() {
        val c = controller(setOf(ControllerRail.THERMAL_STANDDOWN))
        c.warmStart(policies, mapOf(little.id to 80, gpu.id to 90))
        val whys = (0 until 30).map { c.hot(85); "${c.lastWhy}:${c.capFor(little.id)}/${c.capFor(gpu.id)}" }
        assertTrue(whys.toString(), whys.any { it.startsWith("ceiling-standdown") })
        assertEquals("the LITTLE cores are back where they were", 80, c.capFor(little.id))
        assertEquals("and so is the GPU", 90, c.capFor(gpu.id))
        // for the stand-down the ceiling no longer trims at that same heat
        val after = (0 until 30).map { c.hot(85); c.lastWhy }
        assertFalse(after.toString(), "ceiling" in after)
        assertEquals("nothing re-starves the GPU meanwhile", 90, c.capFor(gpu.id))
    }

    /** A light game at the ceiling: nothing near its bound line, so every trim is free heat. */
    private fun AutoTuneController.warmLight(temp: Int) =
        step(policies, 60f, 0, 7f, temp, temp - 6, 35, 55, 50, 50, null, false, null)

    /** Thronefall on the Thor (2026-11-21): 60 fps, the GPU 86-96 % busy at 550 MHz, the LITTLE cores' thread ~74 %. */
    private fun AutoTuneController.thronefall(temp: Int, fps: Float = 60f) =
        step(policies, fps, 0, 9.5f, temp, temp - 7, 35, 90, 60, 74, null, false, null)

    @Test fun `trims that do cool the chip end the episode - no stand-down`() {
        val c = controller(setOf(ControllerRail.THERMAL_STANDDOWN))
        c.warmStart(policies, mapOf(little.id to 80, gpu.id to 90))
        val whys = mutableListOf<String>()
        repeat(5) { c.warmLight(85); whys += c.lastWhy } // a few trims…
        repeat(5) { c.warmLight(78); whys += c.lastWhy } // …and the chip cools out of the episode
        repeat(40) { c.warmLight(if (it % 6 < 3) 85 else 78); whys += c.lastWhy } // short episodes that each cool again
        assertTrue(whys.toString(), "ceiling" in whys)
        assertFalse(whys.toString(), "ceiling-standdown" in whys)
    }

    @Test fun `the ceiling never cuts the GPU a game is bound on - it stands down at once`() {
        val c = controller(setOf(ControllerRail.THERMAL_STANDDOWN))
        c.warmStart(policies, mapOf(little.id to 35, perf.id to 35, prime.id to 35, gpu.id to 85))
        val whys = (0 until 40).map { c.thronefall(83); c.lastWhy }
        assertEquals("the first tick at the ceiling stands down", "ceiling-standdown", whys.first())
        assertFalse(whys.toString(), "ceiling" in whys)
        assertTrue("the GPU keeps its clock (cap ${c.capFor(gpu.id)})", c.capFor(gpu.id) >= 85)
    }

    @Test fun `without the rail the ceiling still cuts that GPU - every other device as before`() {
        val c = controller(emptySet())
        c.warmStart(policies, mapOf(little.id to 35, perf.id to 35, prime.id to 35, gpu.id to 85))
        val whys = (0 until 10).map { c.thronefall(83); c.lastWhy }
        assertTrue(whys.toString(), whys.all { it == "ceiling" })
        assertTrue("the old cut (cap ${c.capFor(gpu.id)})", c.capFor(gpu.id) < 85)
    }

    @Test fun `a GPU-bound game below target while warm gets its GPU raised`() {
        val c = controller(setOf(ControllerRail.THERMAL_STANDDOWN))
        c.warmStart(policies, mapOf(little.id to 35, perf.id to 35, prime.id to 35, gpu.id to 60))
        // the GPU is what this frame waits on: every real GPU step lifts fps (stock runs it free and holds 60)
        val whys = (0 until 12).map { c.thronefall(81, fps = (50f + (c.capFor(gpu.id) - 60) * 2f).coerceAtMost(60f)); c.lastWhy }
        assertFalse(whys.toString(), "hot" in whys)
        assertTrue("the GPU climbed (cap ${c.capFor(gpu.id)}): $whys", c.capFor(gpu.id) > 60)
    }

    @Test fun `without the rail that warm GPU-bound game is held as before`() {
        val c = controller(emptySet())
        c.warmStart(policies, mapOf(little.id to 35, perf.id to 35, prime.id to 35, gpu.id to 60))
        val whys = (0 until 12).map { c.thronefall(81, fps = 50f); c.lastWhy }
        assertTrue(whys.toString(), "hot" in whys)
        assertTrue("no raise (cap ${c.capFor(gpu.id)})", c.capFor(gpu.id) <= 60)
    }

    @Test fun `the 90 C hard trip still trims during a stand-down`() {
        val c = controller(setOf(ControllerRail.THERMAL_STANDDOWN))
        c.warmStart(policies, mapOf(little.id to 80, gpu.id to 90))
        repeat(25) { c.hot(85) }
        c.hot(91)
        assertEquals("hard-thermal", c.lastWhy)
    }

    @Test fun `without the rail the ceiling keeps trimming as before`() {
        val c = controller(emptySet())
        c.warmStart(policies, mapOf(little.id to 80, gpu.id to 90))
        val whys = (0 until 30).map { c.hot(85); c.lastWhy }
        assertFalse(whys.toString(), "ceiling-standdown" in whys)
        assertTrue(whys.count { it == "ceiling" } >= 25)
    }

    @Test fun `only the Thor and the Nova get the rail - by model, never by SoC`() {
        assertEquals(setOf(ControllerRail.THERMAL_STANDDOWN), DeviceProfiles.modelRails("AYN Thor"))
        assertEquals(emptySet<ControllerRail>(), DeviceProfiles.modelRails("Retroid Pocket 6"))
        assertEquals("the Nova starves at the ceiling too", setOf(ControllerRail.THERMAL_STANDDOWN), DeviceProfiles.modelRails("Retroid Pocket Nova"))
        assertFalse("never a dual-panel device", DeviceProfiles.hasDualInternalDisplays("Retroid Pocket Nova"))
        assertEquals(emptySet<ControllerRail>(), DeviceProfiles.modelRails("Odin3"))
        assertEquals(emptySet<ControllerRail>(), DeviceProfiles.modelRails(null))
        assertFalse("the heat stand-down is never the shared row's", ControllerRail.THERMAL_STANDDOWN in DeviceProfiles.SD8GEN2.controllerRails)
    }

    private fun cpu(id: Int, maxKHz: Int, cores: List<Int>) = CpuPolicyInfo(
        id = id, policyPath = "/sys/devices/system/cpu/cpufreq/policy$id",
        scalingMaxPath = "/sys/devices/system/cpu/cpufreq/policy$id/scaling_max_freq", currentMaxFreq = maxKHz,
        selectableMaxFreq = maxKHz, observedMaxFreq = maxKHz, minFreq = 300_000,
        supportedFrequencies = listOf(300_000, maxKHz), cpuIds = cores,
    )
}
