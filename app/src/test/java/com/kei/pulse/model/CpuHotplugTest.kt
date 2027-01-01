package com.kei.pulse.model

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 2026-11-15, Odin 3 Portal: PULSE was killed (an install) while AutoTDP had the prime cores 6-7 parked. The new
 * process loaded its cluster list with policy 6 MISSING (an all-offline cluster's cpufreq policy can't be read),
 * so the start-up anti-stranding net — which found "the prime" from that same list — re-onlined cores 1-5 and left
 * 6-7 offline for good. The net must work from the kernel's own `possible` / `online` lists instead.
 */
class CpuHotplugTest {

    @Test fun `the Portal's stranded prime is found from the kernel lists`() =
        assertEquals(listOf(6, 7), CpuHotplug.offlineCores(possible = "0-7", online = "0-5"))

    @Test fun `nothing is offline when every possible core is online`() =
        assertEquals(emptyList<Int>(), CpuHotplug.offlineCores("0-7", "0-7"))

    @Test fun `comma and range forms both parse`() =
        assertEquals(listOf(5, 6), CpuHotplug.offlineCores("0-7", "0-4,7"))

    @Test fun `cpu0 is never reported - it cannot be offlined and is never touched`() =
        assertEquals(listOf(1, 2), CpuHotplug.offlineCores("0-3", "3"))

    @Test fun `an unreadable list reports nothing rather than guessing`() {
        assertEquals(emptyList<Int>(), CpuHotplug.offlineCores(null, "0-5"))
        assertEquals(emptyList<Int>(), CpuHotplug.offlineCores("0-7", null))
        assertEquals(emptyList<Int>(), CpuHotplug.offlineCores("garbage", "0-5"))
    }

    @Test fun `the one-line root read splits into the two lists`() =
        assertEquals(listOf(6, 7), CpuHotplug.offlineCoresFromRead("0-7 0-5 "))

    @Test fun `a cluster's cores are counted in either form`() {
        assertEquals(6, CpuHotplug.coreCount("0 1 2 3 4 5"))
        assertEquals(6, CpuHotplug.coreCount("0-5"))
        assertEquals(5, CpuHotplug.coreCount("0-3,6"))
        assertEquals(0, CpuHotplug.coreCount(null))
    }

    @Test fun `a short or failed root read reports nothing`() {
        assertEquals(emptyList<Int>(), CpuHotplug.offlineCoresFromRead(null))
        assertEquals(emptyList<Int>(), CpuHotplug.offlineCoresFromRead("0-7"))
    }
}
