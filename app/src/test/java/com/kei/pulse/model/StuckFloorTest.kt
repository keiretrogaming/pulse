package com.kei.pulse.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The AYANEO's stuck Qualcomm CPU floor (found 2026-11-30): the display service's perf-HAL request pins every core at (or one
 * step under) its top and is never released. The values below are the ones read on the Pocket FIT Elite.
 */
class StuckFloorTest {

    private fun policy(id: Int, cpus: List<Int>, top: Int) = CpuPolicyInfo(
        id = id, policyPath = "/sys/devices/system/cpu/cpufreq/policy$id",
        scalingMaxPath = "/sys/devices/system/cpu/cpufreq/policy$id/scaling_max_freq",
        currentMaxFreq = top, selectableMaxFreq = top, observedMaxFreq = top, minFreq = 384_000,
        supportedFrequencies = listOf(384_000, top), cpuIds = cpus,
    )

    private val policies = listOf(
        policy(0, (0..5).toList(), 3_532_800),
        policy(6, listOf(6, 7), 4_320_000),
        CpuPolicyInfo(
            id = CpuPolicyInfo.GPU_POLICY_ID, policyPath = "/sys/class/kgsl/kgsl-3d0", scalingMaxPath = "/sys/class/kgsl/kgsl-3d0/max_pwrlevel",
            currentMaxFreq = 1_100_000, selectableMaxFreq = 1_100_000, observedMaxFreq = 1_100_000, minFreq = 160_000,
            supportedFrequencies = listOf(160_000, 1_100_000),
        ),
    )

    private val stuckMin = "0:3532800 1:3532800 2:3532800 3:3532800 4:3532800 5:3532800 6:4204800 7:4204800 "
    private val clearMin = "0:0 1:0 2:0 3:0 4:0 5:0 6:0 7:0 "
    private val openMax = "0:2147483647 1:2147483647 2:2147483647 3:2147483647 4:2147483647 5:2147483647 6:2147483647 7:2147483647 "

    @Test fun `the reply reads as two per-core maps`() {
        val (min, max) = StuckFloor.parseReply("$stuckMin|$openMax")!!
        assertEquals(8, min.size)
        assertEquals(3_532_800L, min[0])
        assertEquals(4_204_800L, min[7])
        assertEquals(2_147_483_647L, max[3])
    }

    @Test fun `an unreadable reply is no reading`() {
        assertNull(StuckFloor.parseReply(null))
        assertNull(StuckFloor.parseReply(""))
        assertNull(StuckFloor.parseReply("cat: no such file|"))
    }

    @Test fun `the floor the display service leaves behind reads as stuck`() {
        val (min, max) = StuckFloor.parseReply("$stuckMin|$openMax")!!
        assertTrue(StuckFloor.isStuck(min, max, policies))
    }

    @Test fun `a clear floor is not stuck`() {
        val (min, max) = StuckFloor.parseReply("$clearMin|$openMax")!!
        assertFalse(StuckFloor.isStuck(min, max, policies))
    }

    @Test fun `one cluster held high is not the stuck floor`() {
        val (min, max) = StuckFloor.parseReply("0:3532800 1:3532800 2:3532800 3:3532800 4:3532800 5:3532800 6:0 7:0 |$openMax")!!
        assertFalse(StuckFloor.isStuck(min, max, policies))
    }

    @Test fun `a request that also caps the maximum is someone else's, not the leak`() {
        val (min, max) = StuckFloor.parseReply("$stuckMin|0:3532800 1:3532800 2:3532800 3:3532800 4:3532800 5:3532800 6:3072000 7:3072000 ")!!
        assertFalse(StuckFloor.isStuck(min, max, policies))
    }

    @Test fun `a core missing from the reply is not stuck`() {
        val (min, max) = StuckFloor.parseReply("0:3532800 1:3532800 6:4204800 7:4204800 |$openMax")!!
        assertFalse(StuckFloor.isStuck(min, max, policies))
    }

    @Test fun `a launch boost that ends within 10 seconds never restarts anything`() {
        var streak = 0
        for (stuck in listOf(true, true, false, true)) {
            val s = StuckFloor.step(streak, stuck, restartsThisBoot = 0)
            assertFalse(s.restart)
            streak = s.streak
        }
    }

    @Test fun `held for three checks five seconds apart restarts the service once`() {
        var s = StuckFloor.step(0, stuck = true, restartsThisBoot = 0)
        assertFalse(s.restart)
        s = StuckFloor.step(s.streak, stuck = true, restartsThisBoot = 0)
        assertFalse(s.restart)
        s = StuckFloor.step(s.streak, stuck = true, restartsThisBoot = 0)
        assertTrue(s.restart)
        assertEquals(0, s.streak)
    }

    @Test fun `never more than three restarts in one boot`() {
        val s = StuckFloor.step(StuckFloor.HELD_CHECKS - 1, stuck = true, restartsThisBoot = StuckFloor.MAX_RESTARTS_PER_BOOT)
        assertFalse(s.restart)
    }

    @Test fun `the restart count starts over on a new boot`() {
        assertEquals(2, StuckFloor.restartsThisBoot(storedBoot = 43, storedCount = 2, currentBoot = 43))
        assertEquals(0, StuckFloor.restartsThisBoot(storedBoot = 42, storedCount = 3, currentBoot = 43))
        assertEquals(0, StuckFloor.restartsThisBoot(storedBoot = null, storedCount = 3, currentBoot = 43))
        // an unreadable boot count can't tell boots apart: keep the stored count, so the cap still holds
        assertEquals(3, StuckFloor.restartsThisBoot(storedBoot = null, storedCount = 3, currentBoot = null))
    }

    @Test fun `the commands are the ones tested on the device`() {
        assertEquals("setprop ctl.restart perf2-hal-1-0", StuckFloor.RESTART_COMMAND)
        assertTrue(StuckFloor.READ_COMMAND.contains("/sys/kernel/msm_performance/parameters/cpu_min_freq"))
        assertTrue(StuckFloor.READ_COMMAND.contains("/sys/kernel/msm_performance/parameters/cpu_max_freq"))
    }
}
