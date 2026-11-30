package com.kei.pulse.data

import com.kei.pulse.data.AutoTuneController.Action
import com.kei.pulse.model.AutoTdpBias
import com.kei.pulse.model.ControllerRail
import com.kei.pulse.model.CpuPolicyInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * B5 — KNEE_MEMORY (2026-11-21 plan). The learned knee (per-domain floors) and the last smooth caps survive the
 * session, a new session starts at or above them instead of re-digging for the cliff, and a floor comes down only on
 * EVIDENCE — a long, calm, lightly loaded stretch — instead of blindly every minute (which re-probed the cliff, i.e.
 * re-made the stutter, once a minute). A thermal or stutter-recovery end state is never remembered as "good".
 */
class AutoTuneKneeTest {

    private val main = cpu(0, 3_532_800, (0..5).toList())
    private val prime = cpu(6, 4_320_000, listOf(6, 7))
    private val gpu = gpu()
    private val policies = listOf(main, prime, gpu)

    private val all = setOf(ControllerRail.RAISE_WRITTEN_ONLY, ControllerRail.LATE_FRAME, ControllerRail.KNEE_MEMORY)
    private val noKnee = setOf(ControllerRail.RAISE_WRITTEN_ONLY, ControllerRail.LATE_FRAME)

    private fun controller(rails: Set<ControllerRail> = all) =
        AutoTuneController(writeCaps = { _, _ -> }, releaseCaps = { _ -> }, setCoresOnline = { _, _ -> }).apply {
            targetFps = 60
            bias = AutoTdpBias.EFFICIENT
            this.rails = rails
            unwrittenCpuIds = setOf(prime.id)
        }

    private fun AutoTuneController.feed(
        fps: Float = 60f, late: Int? = 0, jank: Int = 0, temp: Int = 50, cpuCorePeak: Int? = 40, gpuBusy: Int? = 50,
    ) = step(policies, fps, jank, null, temp, temp, 20, gpuBusy, 10, cpuCorePeak, null, false, late)

    @Test fun `a warm start seeds the learned floors and never starts below them`() {
        val c = controller()
        c.warmStart(policies, mapOf(main.id to 55, gpu.id to 60), floors = mapOf(main.id to 70, gpu.id to 50))
        assertEquals("start at the knee, not the old end caps", 70, c.capFor(main.id))
        assertEquals(60, c.capFor(gpu.id))
        repeat(60) { c.feed() }
        assertTrue("the harvest never digs under the remembered knee (${c.capFor(main.id)})", c.capFor(main.id) >= 70)
        assertTrue(c.capFor(gpu.id) >= 50)
        // floors alone (no saved caps) are seeded too
        val f = controller()
        f.warmStart(policies, emptyMap(), floors = mapOf(main.id to 65))
        assertEquals(65, f.kneeState()!!.floors[main.id])
    }

    @Test fun `the knee a session learned is what it hands back`() {
        val c = controller()
        c.warmStart(policies, mapOf(main.id to 60, gpu.id to 100))
        repeat(5) { c.feed() } // the game's own lateness is learned first
        assertEquals(Action.TRIM, c.feed().action) // cluster 0 -> 55
        c.feed(late = 5) // the trim made frames late: undone, knee + margin learned
        repeat(6) { c.feed() }
        val k = c.kneeState()
        assertNotNull(k)
        assertEquals(c.capFor(main.id).coerceAtMost(70), k!!.floors[main.id])
        assertNotNull("a calm end state is a good one", k.goodCaps)
    }

    @Test fun `a thermal or stutter-recovery end is never remembered as good`() {
        val hot = controller()
        hot.warmStart(policies, mapOf(main.id to 80, gpu.id to 80), floors = mapOf(main.id to 60))
        repeat(4) { hot.feed() }
        hot.feed(temp = 84) // the EFFICIENT ceiling trims
        assertNull("caps right after a ceiling trim are not 'good'", hot.kneeState()!!.goodCaps)
        assertEquals("the knee itself is still worth keeping", 60, hot.kneeState()!!.floors[main.id])
        val rough = controller()
        rough.warmStart(policies, mapOf(main.id to 80, gpu.id to 80), floors = mapOf(main.id to 60))
        repeat(4) { rough.feed() }
        repeat(3) { rough.feed(fps = 57f, jank = 8) } // the recovery lockout engages
        assertNull(rough.kneeState()!!.goodCaps)
    }

    @Test fun `floors no longer decay blindly every minute`() {
        // a loaded game (hot core 70 %): 1.20 dropped the floor a notch every 30 steps regardless; the memory keeps it
        val legacy = controller(noKnee).apply { warmStart(policies, mapOf(main.id to 70), floors = mapOf(main.id to 70)) }
        val c = controller().apply { warmStart(policies, mapOf(main.id to 70), floors = mapOf(main.id to 70)) }
        repeat(70) { legacy.feed(cpuCorePeak = 70); c.feed(cpuCorePeak = 70) }
        assertTrue("1.20 decays it (${legacy.kneeState()?.floors})", (legacy.kneeState()?.floors?.get(main.id) ?: 0) < 70)
        assertEquals(70, c.kneeState()!!.floors[main.id])
    }

    @Test fun `a floor comes down a step after a long calm, light stretch`() {
        val c = controller().apply { warmStart(policies, mapOf(main.id to 70), floors = mapOf(main.id to 70)) }
        repeat(AutoTuneController.KNEE_DECAY_CALM_STEPS - 5) { c.feed(cpuCorePeak = 40) }
        assertEquals("not before the calm stretch is long enough", 70, c.kneeState()!!.floors[main.id])
        repeat(10) { c.feed(cpuCorePeak = 40) }
        assertEquals(65, c.kneeState()!!.floors[main.id])
        // the evidence is LEAKY: one noisy window costs a few steps, a late stretch drains it
        // (all of it inside the 10-min safety-net decay, pinned on its own below)
        repeat(AutoTuneController.KNEE_DECAY_CALM_STEPS - 70) { c.feed(cpuCorePeak = 40) }
        repeat(20) { c.feed(late = 6, cpuCorePeak = 40) }
        repeat(25) { c.feed(cpuCorePeak = 40) }
        assertEquals("the late stretch held the decay off", 65, c.kneeState()!!.floors[main.id])
    }

    @Test fun `a floor still comes down on a heavy game, just slowly`() {
        // a busy game never earns evidence decay; a floor learned from noise must not pin it forever: ~10 min net
        val c = controller().apply { warmStart(policies, mapOf(main.id to 70), floors = mapOf(main.id to 70)) }
        repeat(AutoTuneController.KNEE_BLIND_DECAY_TICKS - 5) { c.feed(cpuCorePeak = 75) }
        assertEquals(70, c.kneeState()!!.floors[main.id])
        repeat(10) { c.feed(cpuCorePeak = 75) }
        assertEquals(65, c.kneeState()!!.floors[main.id])
    }

    @Test fun `a load-screen stall keeps the knee`() {
        val legacy = controller(noKnee).apply { warmStart(policies, mapOf(main.id to 70), floors = mapOf(main.id to 70)) }
        val c = controller().apply { warmStart(policies, mapOf(main.id to 70), floors = mapOf(main.id to 70)) }
        legacy.feed(fps = 12f); c.feed(fps = 12f)
        assertTrue("1.20 wipes every floor on a stall", legacy.kneeState()?.floors.isNullOrEmpty())
        assertEquals(70, c.kneeState()!!.floors[main.id])
    }

    @Test fun `a live key change swaps the knees`() {
        val c = controller().apply { warmStart(policies, mapOf(main.id to 80), floors = mapOf(main.id to 80)) }
        c.reseedKnees(policies, mapOf(main.id to 50, gpu.id to 45))
        assertEquals(mapOf(main.id to 50, gpu.id to 45), c.kneeState()!!.floors)
        c.reseedKnees(policies, emptyMap())
        assertTrue(c.kneeState()?.floors.isNullOrEmpty())
    }

    @Test fun `a live key change never carries the old target's good caps, and writes the raised caps`() {
        // review fix: reseedKnees kept lastGoodCaps, so a 30 fps session's caps were saved under the 60 fps key
        val writes = mutableListOf<Map<Int, Int>>()
        val c = AutoTuneController(writeCaps = { _, caps -> writes += caps }, releaseCaps = { _ -> }, setCoresOnline = { _, _ -> })
            .apply { targetFps = 30; bias = AutoTdpBias.EFFICIENT; rails = all; unwrittenCpuIds = setOf(prime.id) }
        c.warmStart(policies, mapOf(main.id to 40, gpu.id to 40))
        repeat(12) { c.feed() } // a calm in-band stretch: good caps recorded at the 30 fps point
        assertNotNull(c.kneeState()?.goodCaps)
        c.targetFps = 60
        writes.clear()
        c.reseedKnees(policies, mapOf(main.id to 70))
        assertNull("the new key has no good point yet", c.kneeState()?.goodCaps)
        assertEquals(70, c.capFor(main.id))
        assertTrue("the raised cap reached the device writer", writes.any { (it[main.id] ?: 100) >= 70 })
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
