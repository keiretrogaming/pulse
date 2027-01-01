package com.kei.pulse.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * AYANEO's own performance modes, read from the file its apps keep them in, and the game-exit hand-back built on them
 * (2026-12-04, Pocket FIT Elite). The fixture is the real file from the device: the user's mode was Streaming.
 */
class AyaneoModesTest {

    private val fileText = javaClass.getResourceAsStream("/ayaneo/aya_performance_mode_20251218.json")!!
        .bufferedReader().use { it.readText() }

    // The Pocket FIT Elite's real tables (recon 2026-11-26): policy0 = 6 main cores, policy6 = 2 prime cores, kgsl 160-1100.
    private val mainSteps = listOf(384000, 748800, 1132800, 1497600, 1996800, 2227200, 2400000, 3072000, 3532800)
    private val primeSteps = listOf(1017600, 1401600, 2246400, 3072000, 3532800, 4320000)
    private val policies = listOf(
        policy(0, (0..5).toList(), mainSteps),
        policy(6, listOf(6, 7), primeSteps),
        CpuPolicyInfo(
            id = CpuPolicyInfo.GPU_POLICY_ID, policyPath = "/sys/class/kgsl/kgsl-3d0", scalingMaxPath = "/sys/class/kgsl/kgsl-3d0/max_pwrlevel",
            currentMaxFreq = 1_100_000, selectableMaxFreq = 1_100_000, observedMaxFreq = 1_100_000, minFreq = 160_000,
            supportedFrequencies = listOf(160_000, 222_000, 734_000, 1_100_000),
        ),
    )

    private fun policy(id: Int, cpus: List<Int>, steps: List<Int>) = CpuPolicyInfo(
        id = id, policyPath = "/sys/devices/system/cpu/cpufreq/policy$id",
        scalingMaxPath = "/sys/devices/system/cpu/cpufreq/policy$id/scaling_max_freq",
        currentMaxFreq = steps.last(), selectableMaxFreq = steps.last(), observedMaxFreq = steps.last(), minFreq = steps.first(),
        supportedFrequencies = steps, cpuIds = cpus,
    )

    private val snapshot = PerAppRestoreState(
        values = mapOf(0 to 3_532_800, 6 to 4_320_000, CpuPolicyInfo.GPU_POLICY_ID to 1_100_000),
        appliedDisplayProfileId = ProfileStateResolver.MANUAL_PROFILE_ID,
        activeTierLabel = PowerTier.BALANCED.label,
        fanMode = 1,
        refreshRateHz = 120,
        governor = "performance",
    )

    private val allGovernors = listOf("walt", "conservative", "powersave", "performance", "schedutil")

    @Test fun `the real file reads as the mode the device was in - Streaming`() {
        val mode = AyaneoModes.parse(fileText)!!
        assertEquals(2, mode.index)
        assertEquals("Streaming", mode.name)
        assertEquals("HIGH_PERFORMANCE", mode.scheduler)
        assertEquals(1_996_800, mode.cpuMaxKhz[0])
        assertEquals(3_072_000, mode.cpuMaxKhz[7])
        assertEquals(734_000_000L, mode.gpuMaxHz)
        assertFalse(mode.gpuFixed)
    }

    @Test fun `anything that is not the mode file reads as no mode`() {
        assertNull(AyaneoModes.parse(null))
        assertNull(AyaneoModes.parse(""))
        assertNull(AyaneoModes.parse("{"))
        assertNull(AyaneoModes.parse("""{"modeConfigurations":{}}"""))
        assertNull(AyaneoModes.parse("""{"currentMode":7,"modeConfigurations":{"0":{}}}"""))
    }

    @Test fun `each cluster gets the cap the mode sets for its cores`() {
        val caps = AyaneoModes.cpuCaps(AyaneoModes.parse(fileText)!!, policies)
        assertEquals(mapOf(0 to 1_996_800, 6 to 3_072_000), caps)
    }

    @Test fun `a mode value between two steps snaps down, and never above the cluster's top`() {
        val mode = AyaneoModes.Mode(index = 1, scheduler = "BALANCED", cpuMaxKhz = (0..5).associateWith { 2_000_000 } + mapOf(6 to 9_999_999, 7 to 9_999_999), gpuMaxHz = null, gpuFixed = false)
        assertEquals(mapOf(0 to 1_996_800, 6 to 4_320_000), AyaneoModes.cpuCaps(mode, policies))
    }

    @Test fun `a mode that leaves a cluster out hands back nothing`() {
        val mode = AyaneoModes.Mode(index = 1, scheduler = "BALANCED", cpuMaxKhz = mapOf(0 to 1_996_800), gpuMaxHz = null, gpuFixed = false)
        assertNull(AyaneoModes.cpuCaps(mode, policies))
    }

    @Test fun `the scheduler names the governor AYANEO's own apps write`() {
        fun gov(s: String?) = AyaneoModes.governor(AyaneoModes.Mode(0, s, emptyMap(), null, false), allGovernors)
        assertEquals("performance", gov("HIGH_PERFORMANCE"))
        assertEquals("powersave", gov("POWER_SAVING"))
        assertEquals("schedutil", gov("BALANCED"))
        assertNull(gov("SOMETHING_NEW"))
        assertNull(gov(null))
    }

    @Test fun `a governor the kernel does not offer is never asked for`() {
        val mode = AyaneoModes.Mode(0, "HIGH_PERFORMANCE", emptyMap(), null, false)
        assertNull(AyaneoModes.governor(mode, available = listOf("walt", "schedutil")))
    }

    @Test fun `the exit hands back the mode's CPU caps and governor and keeps everything else`() {
        val back = AyaneoModes.handBack(snapshot, AyaneoModes.parse(fileText)!!, policies, allGovernors)!!
        assertEquals(mapOf(0 to 1_996_800, 6 to 3_072_000, CpuPolicyInfo.GPU_POLICY_ID to 1_100_000), back.values)
        assertEquals("performance", back.governor)
        assertEquals(snapshot.fanMode, back.fanMode)
        assertEquals(snapshot.refreshRateHz, back.refreshRateHz)
        assertEquals(snapshot.activeTierLabel, back.activeTierLabel)
        assertNull(back.reapplyTierOrNull)
    }

    @Test fun `a snapshot with no clocks or governor still hands back the mode's caps`() {
        val back = AyaneoModes.handBack(snapshot.copy(values = emptyMap(), governor = null), AyaneoModes.parse(fileText)!!, policies, allGovernors)!!
        assertEquals(mapOf(0 to 1_996_800, 6 to 3_072_000), back.values)
        assertEquals("performance", back.governor)
    }

    @Test fun `a captured walt is PULSE's own and never handed back as AYANEO's Balanced`() {
        // No AYANEO mode names walt; PULSE runs it between games, so every capture there finds it (2026-12-21).
        val balanced = AyaneoModes.Mode(1, "BALANCED", (0..7).associateWith { 3_072_000 }, null, false)
        for (captured in listOf("walt", "performance", "schedutil")) {
            assertEquals("schedutil", AyaneoModes.handBack(snapshot.copy(governor = captured), balanced, policies, allGovernors)!!.governor)
        }
    }

    @Test fun `an unknown scheduler keeps the captured governor`() {
        val mode = AyaneoModes.Mode(0, "SOMETHING_NEW", (0..7).associateWith { 3_072_000 }, null, false)
        assertEquals("performance", AyaneoModes.handBack(snapshot, mode, policies, allGovernors)!!.governor)
    }

    @Test fun `no hand-back when the mode cannot cover every cluster`() {
        val mode = AyaneoModes.Mode(0, "BALANCED", mapOf(0 to 1_996_800), null, false)
        assertNull(AyaneoModes.handBack(snapshot, mode, policies, allGovernors))
    }

    @Test fun `the GPU limit shows only when AYANEO's mode is below PULSE's own cap`() {
        assertEquals(734, AyaneoModes.gpuLimitMhz(734_000_000L, pulseCapMhz = 1100))
        assertNull(AyaneoModes.gpuLimitMhz(1_100_000_000L, pulseCapMhz = 1100))
        assertNull(AyaneoModes.gpuLimitMhz(734_000_000L, pulseCapMhz = 734))
        assertNull(AyaneoModes.gpuLimitMhz(null, pulseCapMhz = 1100))
        assertNull(AyaneoModes.gpuLimitMhz(0L, pulseCapMhz = 1100))
    }

    @Test fun `the read command prints the newest mode file on one line`() {
        assertTrue(AyaneoModes.READ_COMMAND.contains("/data/system/aya/aya_performance_mode"))
        assertTrue(AyaneoModes.READ_COMMAND.contains("ls -t"))
        assertTrue(AyaneoModes.READ_COMMAND.contains("tr -d"))
        assertTrue("short enough for every AYANEO root helper", AyaneoModes.READ_COMMAND.length < 200)
    }
}
