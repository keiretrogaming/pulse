package com.kei.pulse.root

import com.kei.pulse.data.AutoTuneController
import com.kei.pulse.data.CpuFloorController
import com.kei.pulse.data.GovernorController
import com.kei.pulse.data.GpuFloorController
import com.kei.pulse.model.CpuPolicyInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Every multi-write root command, rendered for the REAL device layouts, must (a) write every node it means to and
 * (b) pack into inline chunks PServer runs in full. 2026-11-14: the `"; "`-joined commands were silently cut after
 * ~256 bytes — AutoTDP's perf + prime caps never reached the RP6, a governor pick changed only policy 0, the GPU
 * max was left unlocked (666).
 */
class InlineCommandBudgetTest {

    private fun cpu(id: Int, cpus: List<Int>, max: Int, freqs: List<Int>) = CpuPolicyInfo(
        id = id,
        policyPath = "/sys/devices/system/cpu/cpufreq/policy$id",
        scalingMaxPath = "/sys/devices/system/cpu/cpufreq/policy$id/scaling_max_freq",
        currentMaxFreq = max, selectableMaxFreq = max, observedMaxFreq = max,
        minFreq = freqs.first(), supportedFrequencies = freqs, cpuIds = cpus,
    )

    private fun gpu(freqs: List<Int>) = CpuPolicyInfo(
        id = CpuPolicyInfo.GPU_POLICY_ID,
        policyPath = "/sys/class/kgsl/kgsl-3d0",
        scalingMaxPath = "/sys/class/kgsl/kgsl-3d0/max_pwrlevel",
        currentMaxFreq = freqs.last(), selectableMaxFreq = freqs.last(), observedMaxFreq = freqs.last(),
        minFreq = freqs.first(), supportedFrequencies = freqs,
    )

    private val sd8g2 = listOf(
        cpu(0, listOf(0, 1, 2), 2_016_000, listOf(307_200, 672_000, 787_200, 902_400, 1_228_800, 2_016_000)),
        cpu(3, listOf(3, 4, 5, 6), 2_707_200, listOf(499_200, 940_800, 1_651_200, 2_054_400, 2_707_200)),
        cpu(7, listOf(7), 2_956_800, listOf(595_200, 1_036_800, 1_708_800, 2_956_800)),
        gpu(listOf(220_000, 295_000, 348_000, 401_000, 475_000, 550_000, 615_000, 680_000)),
    )

    private val odin = listOf(
        cpu(0, listOf(0, 1, 2, 3, 4, 5), 3_532_800, listOf(384_000, 1_152_000, 1_555_200, 3_532_800)),
        cpu(6, listOf(6, 7), 4_320_000, listOf(1_017_600, 1_512_000, 3_072_000, 4_320_000)),
        gpu(listOf(160_000, 220_000, 285_000, 350_000, 443_000, 525_000, 578_000, 660_000, 734_000, 1_100_000)),
    )

    private val caps = mapOf(0 to 35, 3 to 35, 6 to 35, 7 to 35, CpuPolicyInfo.GPU_POLICY_ID to 40)

    private fun fits(s: List<String>) = RootStatements.pack(s).all { it.length <= RootStatements.INLINE_BUDGET }
    private fun writes(s: List<String>, node: String) = s.any { it.startsWith("echo ") && it.endsWith(node) }

    // --- Task 3: every intended node is written, and every chunk fits ---

    @Test fun `AutoTDP apply on SD 8 Gen 2 writes every cluster max and every chunk fits`() {
        val s = AutoTuneController.applyStatements(sd8g2, caps)
        listOf("policy0", "policy3", "policy7").forEach { assertTrue(it, writes(s, "$it/scaling_max_freq")) }
        assertTrue(writes(s, "kgsl-3d0/max_pwrlevel"))
        assertTrue(fits(s))
    }

    @Test fun `release on SD 8 Gen 2 reopens all three clusters`() {
        val s = AutoTuneController.releaseStatements(sd8g2)
        assertTrue(s.contains("echo 2016000 > /sys/devices/system/cpu/cpufreq/policy0/scaling_max_freq"))
        assertTrue(s.contains("echo 2707200 > /sys/devices/system/cpu/cpufreq/policy3/scaling_max_freq"))
        assertTrue(s.contains("echo 2956800 > /sys/devices/system/cpu/cpufreq/policy7/scaling_max_freq"))
        assertTrue(fits(s))
    }

    @Test fun `governor statements set every CPU policy`() {
        val s = GovernorController.governorStatements(sd8g2, "performance")
        assertEquals(3, s.count { it.startsWith("echo performance > ") })
        assertFalse(s.any { it.contains("kgsl") })
        assertTrue(fits(s))
    }

    @Test fun `the GPU lock ends with both bounds read-only`() {
        val s = GpuFloorController.lockStatements("/sys/class/kgsl/kgsl-3d0", 6)
        assertEquals(
            listOf("chmod 444 /sys/class/kgsl/kgsl-3d0/max_pwrlevel", "chmod 444 /sys/class/kgsl/kgsl-3d0/min_pwrlevel"),
            s.takeLast(2),
        )
        assertTrue(fits(s))
    }

    @Test fun `taking the CPU floor off covers every cluster it can raise, never the prime`() {
        val s = CpuFloorController.dropStatements(sd8g2)
        listOf("policy0", "policy3").forEach { assertTrue(it, writes(s, "$it/scaling_min_freq")) }
        assertFalse(s.any { "policy7" in it })
        assertTrue(fits(s))
    }

    // --- AutoTDP writes a CPU max ONLY to the first cluster — exactly what landed in 1.19.6 (2026-11-14 RP6 A/B:
    //     letting the perf + prime caps bite dropped at-target 99 % -> 57 % for no watt saving) ---

    @Test fun `AutoTDP's max-write set is the first CPU cluster on both SoCs`() {
        assertEquals(setOf(0), AutoTuneController.autoTdpMaxWriteIds(odin))
        assertEquals(setOf(0), AutoTuneController.autoTdpMaxWriteIds(sd8g2))
    }

    @Test fun `the Odin AutoTDP apply lowers the prime min but never writes its max`() {
        val s = AutoTuneController.applyStatements(odin, caps, maxWriteIds = setOf(0))
        assertTrue(s.contains("echo 1017600 > /sys/devices/system/cpu/cpufreq/policy6/scaling_min_freq"))
        assertFalse(s.any { it.endsWith("policy6/scaling_max_freq") })
        assertTrue(writes(s, "policy0/scaling_max_freq"))
        val gpuMax = s.indexOfLast { it.startsWith("echo ") && it.endsWith("kgsl-3d0/max_pwrlevel") }
        assertEquals("chmod 444 /sys/class/kgsl/kgsl-3d0/max_pwrlevel", s[gpuMax + 1])
    }

    @Test fun `the SD 8 Gen 2 AutoTDP apply writes only the little cluster max, the prime min and the GPU`() {
        val s = AutoTuneController.applyStatements(sd8g2, caps, maxWriteIds = setOf(0))
        assertTrue(writes(s, "policy0/scaling_max_freq"))
        assertFalse(s.any { it.endsWith("policy3/scaling_max_freq") })
        assertFalse(s.any { it.endsWith("policy7/scaling_max_freq") })
        assertTrue(s.contains("echo 595200 > /sys/devices/system/cpu/cpufreq/policy7/scaling_min_freq"))
        assertTrue(writes(s, "kgsl-3d0/max_pwrlevel"))
    }

    @Test fun `the per-tick non-prime re-assert on SD 8 Gen 2 writes only the little cluster`() {
        val s = AutoTuneController.nonPrimeStatements(sd8g2, caps, maxWriteIds = setOf(0))
        assertTrue(writes(s, "policy0/scaling_max_freq"))
        assertFalse(s.any { it.contains("policy3") })
    }

    @Test fun `release never writes a max outside the write set`() {
        val s = AutoTuneController.releaseStatements(odin, maxWriteIds = setOf(0))
        assertFalse(s.any { it.endsWith("policy6/scaling_max_freq") })
        assertTrue(s.contains("echo 3532800 > /sys/devices/system/cpu/cpufreq/policy0/scaling_max_freq"))
        val r = AutoTuneController.releaseStatements(sd8g2, maxWriteIds = setOf(0))
        assertFalse(r.any { it.endsWith("policy3/scaling_max_freq") || it.endsWith("policy7/scaling_max_freq") })
    }
}
