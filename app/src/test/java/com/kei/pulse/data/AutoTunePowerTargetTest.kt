package com.kei.pulse.data

import com.kei.pulse.model.AutoTdpBias
import com.kei.pulse.model.ControllerRail
import com.kei.pulse.model.CpuPolicyInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * POWER_TARGET + ANDROID_THERMAL (2026-11-23, user decision after the Odin's heavy-city run: 18-20 W on Efficient,
 * hottest zones 103-105 C, Android THERMAL_STATUS_EMERGENCY while PULSE's own sensors read 81-86 C).
 *  - smooth first: the harvest already takes every watt it can without late frames, so over the watt limit AutoTDP adds
 *    none on its own (no pre-emptive headroom raises, no chase-raises) while real lateness still raises; after ~30 s over
 *    it reports the overshoot ([AutoTuneController.isOverPowerLimit] -> the overlay note). It never changes the fps
 *    target. (Judged "power trims" past the harvest were tried and rejected in ClosedLoopSimTest: <= 0.04 W, +3-13
 *    late/min.)
 *  - Android's own thermal status at CRITICAL or worse makes AutoTDP HOLD (no cut, no raise) and say so — a first
 *    version cut like the 90 C trip and the draw rose 3 W (the work moved onto the never-capped, hottest prime).
 */
class AutoTunePowerTargetTest {

    private val main = cpu(0, 3_532_800, (0..5).toList())
    private val prime = cpu(6, 4_320_000, listOf(6, 7))
    private val gpu = gpu()
    private val policies = listOf(main, prime, gpu)

    private val base = setOf(
        ControllerRail.RAISE_WRITTEN_ONLY, ControllerRail.LATE_FRAME, ControllerRail.KNEE_MEMORY,
        ControllerRail.MAIN_FLOOR, ControllerRail.THERMAL_STANDDOWN,
    )
    private val power = base + ControllerRail.POWER_TARGET
    private val thermal = base + ControllerRail.ANDROID_THERMAL

    private fun controller(rails: Set<ControllerRail>) =
        AutoTuneController(writeCaps = { _, _ -> }, releaseCaps = { _ -> }, setCoresOnline = { _, _ -> }).apply {
            targetFps = 60
            bias = AutoTdpBias.EFFICIENT // 11 W
            this.rails = rails
            unwrittenCpuIds = setOf(prime.id)
        }

    /** At the target on battery: [drawW], late frames from [late], the GPU at [gpuBusy] / [gpuClockFrac] of its cap. */
    private fun AutoTuneController.tick(
        drawW: Float?,
        late: Int = 0,
        temp: Int = 60,
        gpuBusy: Int = 70,
        gpuClockFrac: Float = 1f,
    ): String {
        step(
            policies, 60f, 0, drawW, temp, temp, 30, gpuBusy, 40, 50, null, false, late,
            clusterPeaks = mapOf(main.id to 40, prime.id to 50),
            clockFrac = mapOf(main.id to 1f, CpuPolicyInfo.GPU_POLICY_ID to gpuClockFrac),
        )
        return lastWhy
    }

    @Test fun `over the watt limit it adds no watts on its own - no early raise of a busy GPU`() {
        val c = controller(power)
        c.warmStart(policies, mapOf(main.id to 55, gpu.id to 85))
        // the GPU 92 % busy at its cap: over the bias's headroom line, where the late rail raises ahead of lateness
        val whys = (0 until 30).map { c.tick(drawW = 13.5f, gpuBusy = 92) }
        assertFalse(whys.toString(), "headroom-raise" in whys)
        assertTrue("the GPU keeps its cap (${c.capFor(gpu.id)})", c.capFor(gpu.id) <= 85)
        assertEquals("the pinned prime is never touched", AutoTuneController.CPU_MIN_PERCENT, c.capFor(prime.id))
        // under the limit the same busy GPU is raised ahead of lateness, as before
        val under = controller(power).apply { warmStart(policies, mapOf(main.id to 55, gpu.id to 85)) }
        val u = (0 until 30).map { under.tick(drawW = 8f, gpuBusy = 92) }
        assertTrue(u.toString(), "headroom-raise" in u)
    }

    @Test fun `over the watt limit real late frames still get their raise - frames first`() {
        val c = controller(power)
        c.warmStart(policies, mapOf(main.id to 55, gpu.id to 80))
        repeat(20) { c.tick(drawW = 13.5f, gpuBusy = 92) } // settle a lateness reference
        // a GPU-bound scene got heavier: frames run late until the GPU has 90 % of its cap again
        val whys = (0 until 60).map { c.tick(drawW = 13.5f, late = if (c.capFor(gpu.id) < 90) 8 else 0, gpuBusy = 92) }
        assertTrue(whys.toString(), "late-raise" in whys)
        assertTrue("frames outrank the watt limit: the GPU got its clock back (${c.capFor(gpu.id)})", c.capFor(gpu.id) >= 90)
    }

    @Test fun `held over the limit for about 30 s it says so, and never touches the fps target`() {
        val c = controller(power)
        c.warmStart(policies, mapOf(main.id to 55, gpu.id to 100))
        repeat(10) { c.tick(drawW = 19f) }
        assertFalse("not after ~20 s — the harvest gets its go first", c.isOverPowerLimit)
        repeat(30) { c.tick(drawW = 19f) }
        assertTrue("over the limit", c.isOverPowerLimit)
        assertEquals(60, c.targetFps)
        assertEquals(11f, c.powerLimitW, 0.01f)
        assertTrue("the smoothed draw is what the overlay shows (${c.smoothedDrawW})", c.smoothedDrawW > 18f)
        repeat(3) { c.tick(drawW = 7f) }
        assertFalse("the note clears as soon as the draw is back under", c.isOverPowerLimit)
    }

    @Test fun `under the limit, or charging, the power target does nothing`() {
        val under = controller(power).apply { warmStart(policies, mapOf(main.id to 70, gpu.id to 100)) }
        val u = (0 until 60).map { under.tick(drawW = 8f) }
        assertFalse(under.isOverPowerLimit)
        val charging = controller(power).apply { warmStart(policies, mapOf(main.id to 70, gpu.id to 100)) }
        val ch = (0 until 60).map { charging.tick(drawW = null) }
        assertFalse(charging.isOverPowerLimit)
    }

    @Test fun `without the rail the watt limit stays as before - nothing trims at the target`() {
        val c = controller(base)
        c.warmStart(policies, mapOf(main.id to 55, gpu.id to 100))
        val whys = (0 until 60).map { c.tick(drawW = 13.5f) }
        assertFalse(whys.toString(), "power" in whys) // the late rail's at-target exemption (Field 2)
        assertFalse(c.isOverPowerLimit)
    }

    @Test fun `Android CRITICAL or worse holds - no cut, no raise - and SEVERE leaves it to the other rules`() {
        // Odin field (2026-11-23, Queen's normal city): the first version CUT at CRITICAL (main 55 -> 35 %, GPU 100 -> 40 %)
        // and the draw ROSE 12-13 -> 14.5-16.7 W — the work moved onto the never-capped prime, whose cores were already the
        // hottest zones (92-95 C). Holding is what stock's own throttling needs from us: add no heat, move no work.
        val c = controller(thermal)
        c.warmStart(policies, mapOf(main.id to 55, gpu.id to 100))
        c.androidThermalStatus = 3 // SEVERE
        val severe = (0 until 10).map { c.tick(drawW = 8f) }
        assertFalse(severe.toString(), "android-thermal" in severe)
        c.androidThermalStatus = 5 // EMERGENCY — what the Odin hit in the heavy city
        val mainBefore = c.capFor(main.id)
        val gpuBefore = c.capFor(gpu.id)
        // late frames and a busy GPU would normally raise; at CRITICAL+ nothing moves
        val hot = (0 until 10).map { c.tick(drawW = 8f, late = 8, gpuBusy = 95) }
        assertTrue(hot.toString(), hot.all { it == "android-thermal" })
        assertEquals("no cut onto the prime's side of the chip", mainBefore, c.capFor(main.id))
        assertEquals("and no heat added", gpuBefore, c.capFor(gpu.id))
        assertTrue(c.isThermalProtecting)
        c.androidThermalStatus = 0
        repeat(40) { c.tick(drawW = 8f) }
        assertFalse("the overlay note clears once the alarm has been quiet a while", c.isThermalProtecting)
    }

    @Test fun `during the alarm the smooth harvest still goes on down to the floor - never below it`() {
        // Odin field (2026-11-23): a session restarted mid-descent (main 70 %), the alarm froze it at 65 % — the plain hold
        // stopped the harvest too. Down to MAIN_FLOOR the work stays on the main cluster, so those judged trims are safe.
        val c = controller(thermal)
        c.warmStart(policies, mapOf(main.id to 70, gpu.id to 100))
        c.androidThermalStatus = 4 // CRITICAL
        var lowest = 100
        val whys = (0 until 120).map { c.tick(drawW = 8f).also { lowest = minOf(lowest, c.capFor(main.id)) } }
        assertEquals("down to the floor ($whys)", 55, c.capFor(main.id))
        assertEquals("and never below it", 55, lowest)
        assertTrue(whys.toString(), whys.all { it == "android-thermal" || it == "android-harvest" })
    }

    @Test fun `without the rail Android's thermal status is ignored`() {
        val c = controller(base)
        c.warmStart(policies, mapOf(main.id to 55, gpu.id to 100))
        c.androidThermalStatus = 5
        val whys = (0 until 10).map { c.tick(drawW = 8f) }
        assertFalse(whys.toString(), "android-thermal" in whys)
        assertFalse(c.isThermalProtecting)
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
