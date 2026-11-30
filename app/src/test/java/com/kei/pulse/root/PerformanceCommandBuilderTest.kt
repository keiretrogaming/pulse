package com.kei.pulse.root

import com.kei.pulse.model.CpuPolicyInfo
import com.kei.pulse.model.FloorPlan
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The apply-script builder is the single chokepoint that writes CPU `scaling_max/min_freq`. A non-positive
 * frequency (e.g. a malformed `selectableMaxFreq=0` from detection, or a reset/uninstall edge) must NEVER be
 * echoed to a sysfs freq node — the kernel rejects it / the result is undefined. Guard: skip the write for any
 * value ≤ 0; valid values are emitted unchanged.
 */
class PerformanceCommandBuilderTest {

    private fun cpu(
        id: Int = 0,
        supported: List<Int> = listOf(300_000, 1_500_000, 3_000_000),
        minFreq: Int = 300_000,
    ) = CpuPolicyInfo(
        id = id,
        policyPath = "/p$id",
        scalingMaxPath = "/p$id/scaling_max_freq",
        currentMaxFreq = 3_000_000,
        selectableMaxFreq = 3_000_000,
        observedMaxFreq = 3_000_000,
        minFreq = minFreq,
        supportedFrequencies = supported,
    )

    private val builder = PerformanceCommandBuilder()

    @Test fun `emits the scaling_max write for a valid value`() {
        val script = builder.buildApplyScript(listOf(cpu()), mapOf(0 to 1_500_000), isReset = false)
        assertTrue(script.contains("echo 1500000 > /p0/scaling_max_freq"))
    }

    @Test fun `never echoes a zero frequency`() {
        val script = builder.buildApplyScript(listOf(cpu()), mapOf(0 to 0), isReset = true)
        assertFalse("a 0 freq must never be written", script.contains("echo 0 > /p0/scaling_max_freq"))
    }

    @Test fun `never echoes a negative frequency`() {
        val script = builder.buildApplyScript(listOf(cpu()), mapOf(0 to -1), isReset = false)
        assertFalse(script.contains("echo -1 > /p0/scaling_max_freq"))
    }

    @Test fun `skips a non-positive scaling_min floor`() {
        // floor = supportedFrequencies.min ?: minFreq → 0 here; must not be echoed to scaling_min_freq.
        val policy = cpu(supported = emptyList(), minFreq = 0)
        val script = builder.buildApplyScript(
            listOf(policy), mapOf(0 to 1_500_000), isReset = true, lowerMinPolicyIds = setOf(0),
        )
        assertFalse(script.contains("echo 0 > /p0/scaling_min_freq"))
        // the valid max write still happens
        assertTrue(script.contains("echo 1500000 > /p0/scaling_max_freq"))
    }
    // ------------------------------------------------------------------------------------------------
    // The GPU floor pin (GitHub #24). Every apply WIDENS min_pwrlevel to set the ceiling; a floor the
    // user set must be written back in the SAME script, after the ceiling, clamped to it.
    // ------------------------------------------------------------------------------------------------

    /** 14 Adreno levels: index 13 = 160 MHz (slowest) … 0 = 1100 MHz; level 8 = 525 MHz. */
    private val gpu = CpuPolicyInfo(
        id = CpuPolicyInfo.GPU_POLICY_ID,
        policyPath = "/gpu",
        scalingMaxPath = "/gpu/max_pwrlevel",
        currentMaxFreq = 1_100_000,
        selectableMaxFreq = 1_100_000,
        observedMaxFreq = 1_100_000,
        minFreq = 160_000,
        supportedFrequencies = listOf(
            160_000, 220_000, 285_000, 350_000, 443_000, 525_000, 578_000,
            660_000, 734_000, 800_000, 890_000, 960_000, 1_050_000, 1_100_000,
        ),
    )

    /** The echo lines that touch the GPU nodes, in script order, as "node=value". */
    private fun gpuWrites(script: String): List<String> = script.lines()
        .filter { it.startsWith("echo ") && it.contains("/gpu/") }
        .map { line -> line.substringAfter("/gpu/") + "=" + line.substringAfter("echo ").substringBefore(" >") }

    private fun gpuScript(capKhz: Int, pin: FloorPlan.GpuPin? = null): String =
        if (pin == null) {
            builder.buildApplyScript(listOf(gpu), mapOf(gpu.id to capKhz), isReset = false)
        } else {
            builder.buildApplyScript(listOf(gpu), mapOf(gpu.id to capKhz), isReset = false, gpuPin = pin)
        }

    @Test fun `with no pin the GPU script is the historical widen-then-cap pair`() {
        // AutoTDP and every preset rely on this exact shape — the GPU stays free to idle all the way down.
        assertEquals(listOf("min_pwrlevel=13", "max_pwrlevel=0"), gpuWrites(gpuScript(1_100_000)))
        assertEquals(
            "an explicit None must emit the same script as the default",
            gpuScript(1_100_000),
            gpuScript(1_100_000, FloorPlan.GpuPin.None),
        )
    }

    @Test fun `GitHub 24 - a floor is re-pinned after the ceiling in the same script`() {
        // The reporter's case: floor 50 % (level 8), an apply leaves the GPU at full range (level 0).
        val writes = gpuWrites(gpuScript(1_100_000, FloorPlan.GpuPin.Floor(8)))
        assertEquals(listOf("min_pwrlevel=13", "max_pwrlevel=0", "min_pwrlevel=8"), writes)
    }

    @Test fun `the floor is clamped so it is never faster than the ceiling`() {
        // Cap at 525 MHz (level 8); a floor asking for level 4 would make the kernel raise the cap.
        val writes = gpuWrites(gpuScript(525_000, FloorPlan.GpuPin.Floor(4)))
        assertEquals(listOf("min_pwrlevel=13", "max_pwrlevel=8", "min_pwrlevel=8"), writes)
    }

    @Test fun `a lock pins the floor exactly onto the ceiling`() {
        val writes = gpuWrites(gpuScript(734_000, FloorPlan.GpuPin.LockToCap))
        assertEquals(listOf("min_pwrlevel=13", "max_pwrlevel=5", "min_pwrlevel=5"), writes)
    }

    @Test fun `a floor at the slowest level emits no extra write`() {
        assertEquals(
            listOf("min_pwrlevel=13", "max_pwrlevel=0"),
            gpuWrites(gpuScript(1_100_000, FloorPlan.GpuPin.Floor(13))),
        )
    }

    @Test fun `the pinned floor is locked read-only like the other GPU bounds`() {
        val script = gpuScript(1_100_000, FloorPlan.GpuPin.Floor(8))
        val lines = script.lines()
        val pinAt = lines.indexOfLast { it == "echo 8 > /gpu/min_pwrlevel" }
        assertTrue("the pin write must be present", pinAt >= 0)
        assertEquals("chmod 444 /gpu/min_pwrlevel", lines[pinAt + 1])
    }

    @Test fun `a pin never touches a script that does not write the GPU`() {
        val script = builder.buildApplyScript(
            listOf(cpu(), gpu), mapOf(0 to 1_500_000), isReset = false, gpuPin = FloorPlan.GpuPin.Floor(8),
        )
        assertFalse("a CPU-only apply must leave min_pwrlevel alone", script.contains("min_pwrlevel"))
    }
}
