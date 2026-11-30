package com.kei.pulse.data

import com.kei.pulse.model.CpuPolicyInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Master plan Phase 1.3 (2026-11-17): AutoTDP's per-tick re-assert sent the prime, the non-prime clusters and the
 * GPU as three separate packed inline writes (~6 root calls per step — one chmod/echo/chmod node is 207 chars, over
 * the 200-char inline budget). It now runs as ONE script file. The statements must be EXACTLY what the three
 * writes sent, in the same order — the change is how they are delivered, never what they write.
 */
class ReassertStatementsTest {

    private fun cpu(id: Int, maxKHz: Int, cores: List<Int>) = CpuPolicyInfo(
        id = id,
        policyPath = "/sys/devices/system/cpu/cpufreq/policy$id",
        scalingMaxPath = "/sys/devices/system/cpu/cpufreq/policy$id/scaling_max_freq",
        currentMaxFreq = maxKHz,
        selectableMaxFreq = maxKHz,
        observedMaxFreq = maxKHz,
        minFreq = 384_000,
        supportedFrequencies = listOf(384_000, 1_555_200, 2_227_200, maxKHz),
        cpuIds = cores,
    )

    private val gpu = CpuPolicyInfo(
        id = CpuPolicyInfo.GPU_POLICY_ID,
        policyPath = "/sys/class/kgsl/kgsl-3d0",
        scalingMaxPath = "/sys/class/kgsl/kgsl-3d0/max_pwrlevel",
        currentMaxFreq = 1_100_000,
        selectableMaxFreq = 1_100_000,
        observedMaxFreq = 1_100_000,
        minFreq = 160_000,
        supportedFrequencies = listOf(160_000, 443_000, 734_000, 1_100_000),
        cpuIds = listOf(0),
    )

    /** Odin-shaped: main cluster 0-5, prime 6-7, Adreno. */
    private val main = cpu(0, 3_532_800, (0..5).toList())
    private val prime = cpu(6, 4_320_000, listOf(6, 7))
    private val policies = listOf(main, prime, gpu)
    private val maxWrites = AutoTuneController.autoTdpMaxWriteIds(policies)

    /** What the service's three separate calls sent before. */
    private fun legacy(caps: Map<Int, Int>, primeParked: Boolean): List<String> = buildList {
        if (!primeParked && (caps[prime.id] ?: 100) < 100) {
            addAll(AutoTuneController.applyStatements(listOf(prime), caps, maxWrites))
        }
        addAll(AutoTuneController.nonPrimeStatements(policies, caps, maxWrites))
        if ((caps[gpu.id] ?: 100) < 100) addAll(AutoTuneController.applyStatements(listOf(gpu), caps))
    }

    private val capped = mapOf(main.id to 45, prime.id to 35, gpu.id to 40)

    @Test fun `the combined re-assert is exactly the three old writes, in order`() =
        assertEquals(
            legacy(capped, primeParked = false),
            AutoTuneController.reassertStatements(policies, capped, maxWrites, primeParked = false),
        )

    @Test fun `while the prime is parked its part is skipped, as before`() {
        val parked = AutoTuneController.reassertStatements(policies, capped, maxWrites, primeParked = true)
        assertEquals(legacy(capped, primeParked = true), parked)
        assertTrue(parked.none { "policy6" in it })
    }

    @Test fun `uncapped domains write nothing`() {
        val none = mapOf(main.id to 100, prime.id to 100, gpu.id to 100)
        assertEquals(emptyList<String>(), AutoTuneController.reassertStatements(policies, none, maxWrites, false))
        assertEquals(legacy(none, false), AutoTuneController.reassertStatements(policies, none, maxWrites, false))
    }

    @Test fun `only the GPU capped writes only the GPU`() {
        val gpuOnly = mapOf(main.id to 100, prime.id to 100, gpu.id to 40)
        val s = AutoTuneController.reassertStatements(policies, gpuOnly, maxWrites, false)
        assertEquals(legacy(gpuOnly, false), s)
        assertTrue(s.isNotEmpty() && s.all { "kgsl" in it })
    }

    // 2026-11-22 (Thor A/Bs vs stock clocks): on the SD 8 Gen 2 AutoTDP writes NO CPU cluster's max — capping the
    // LITTLE cluster doubled Coffee Talk's late frames (11.8 vs 5.1/min) for no watt saving. The write set is empty
    // there: the re-assert must then write no CPU scaling_max at all, while the prime's min lower (parking's
    // precondition) and the GPU ceiling stay exactly as before.
    @Test fun `with no CPU cluster written, the re-assert writes no CPU max but keeps the prime min and the GPU`() {
        val none = AutoTuneController.autoTdpMaxWriteIds(policies, writesCpuMax = false)
        assertEquals(emptySet<Int>(), none)
        val lines = AutoTuneController.reassertStatements(policies, capped, none, primeParked = false)
        assertTrue(lines.toString(), lines.none { "scaling_max_freq" in it })
        assertTrue(lines.toString(), lines.any { "policy6/scaling_min_freq" in it })
        assertTrue(lines.toString(), lines.any { "max_pwrlevel" in it })
        // the default (every other device) is unchanged: the first cluster only
        assertEquals(setOf(main.id), AutoTuneController.autoTdpMaxWriteIds(policies))
    }
}
