package com.kei.pulse.ui.shots

import com.kei.pulse.data.TelemetrySnapshot
import com.kei.pulse.model.CpuPolicyInfo
import com.kei.pulse.model.TunerState

/** Odin-3-like fake data for the 2.0 screenshot tests (two CPU clusters + the GPU). */
object ShotFixtures {
    private fun policy(id: Int, cores: List<Int>, maxKhz: Int) = CpuPolicyInfo(
        id = id, policyPath = "/sys/devices/system/cpu/cpufreq/policy$id", scalingMaxPath = "",
        currentMaxFreq = maxKhz, selectableMaxFreq = maxKhz, observedMaxFreq = maxKhz, minFreq = 384_000,
        supportedFrequencies = listOf(384_000, maxKhz / 2, maxKhz), cpuIds = cores,
    )

    val policies = listOf(
        policy(0, (0..5).toList(), 3_532_800),
        policy(6, listOf(6, 7), 4_320_000),
        policy(CpuPolicyInfo.GPU_POLICY_ID, listOf(), 1_100_000),
    )

    val state = TunerState(
        isLoading = false,
        isPServerAvailable = true,
        policies = policies,
        actualValues = mapOf(0 to 1_943_000, 6 to 4_320_000, CpuPolicyInfo.GPU_POLICY_ID to 1_100_000),
        currentValues = mapOf(0 to 1_943_000, 6 to 4_320_000, CpuPolicyInfo.GPU_POLICY_ID to 1_100_000),
    )

    val snap = TelemetrySnapshot(
        cpuClocksMhz = mapOf(0 to 1940, 6 to 4320),
        cpuLoadPercent = 33,
        cpuCoreLoadsPercent = listOf(30, 22, 41, 18, 35, 27, 88, 64),
        gpuMhz = 734,
        gpuLoadPercent = 75,
        batteryPercent = 78,
        cpuTempC = 66,
        gpuTempC = 58,
        batteryDrawW = 11.9f,
        isDischarging = true,
        ramUsedMb = 5200,
        ramTotalMb = 11800,
    )

    /** A believable two-minute draw history for the trace. */
    val drawHistory: List<Float> = List(80) { i ->
        val base = 11.4f + 0.5f * kotlin.math.sin(i / 6f)
        when (i) {
            28 -> 9.2f
            64 -> 7.9f
            66 -> 13.6f
            else -> base
        }
    }
}
