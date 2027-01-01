package com.kei.pulse.overlay

import com.kei.pulse.data.AutoTuneController
import com.kei.pulse.model.CpuPolicyInfo
import com.kei.pulse.model.DeviceProfiles
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The Full overlay's "Caps" line shows only limits AutoTDP really set. On the Nova it read "CPU 35% 35% 35%" while every CPU
 * limit file stood at the hardware's maximum (review, 2026-12-26): those were the controller's own numbers for clusters it
 * never writes.
 */
class OverlayCapsLineTest {

    private fun cluster(id: Int, top: Int) = CpuPolicyInfo(
        id = id, policyPath = "/cpu/policy$id", scalingMaxPath = "/cpu/policy$id/scaling_max_freq", currentMaxFreq = top,
        selectableMaxFreq = top, observedMaxFreq = top, minFreq = 300_000, supportedFrequencies = listOf(300_000, top),
    )

    private val snapdragon8Gen2 = listOf(cluster(0, 2_016_000), cluster(3, 2_803_200), cluster(7, 3_187_200))
    private val odin = listOf(cluster(0, 3_532_800), cluster(6, 4_320_000))

    private fun line(soc: String, policies: List<CpuPolicyInfo>, caps: Map<Int, Int>, gpu: Int): String {
        val written = AutoTuneController.autoTdpMaxWriteIds(policies, DeviceProfiles.forSoc(soc).autoTdpWritesCpuMax)
        return AutoTdpReadout(cappedClusters(policies, caps, written, emptyMap()), gpuCapPercent = gpu).capsText(" · ")
    }

    @Test
    fun `Thor and Nova - no CPU limit is written, so none is shown`() {
        assertEquals("GPU 100%", line("QCS8550", snapdragon8Gen2, mapOf(0 to 35, 3 to 35, 7 to 35), gpu = 100))
    }

    @Test
    fun `Odin - only the main cores' limit is written, so only that one is shown`() {
        assertEquals("CPU 55% · GPU 80%", line("CQ8725S", odin, mapOf(0 to 55, 6 to 35), gpu = 80))
    }

    @Test
    fun `every cluster written (a developer's test run) - all are shown, prime first`() {
        assertEquals(
            "CPU 35% 55% · GPU 80%",
            AutoTdpReadout(cappedClusters(odin, mapOf(0 to 55, 6 to 35), null, emptyMap()), gpuCapPercent = 80).capsText(" · "),
        )
    }
}
