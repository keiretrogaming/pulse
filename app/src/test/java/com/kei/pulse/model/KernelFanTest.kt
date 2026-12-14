package com.kei.pulse.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class KernelFanTest {

    private val dir = "/sys/class/thermal/cooling_device7"

    @Test
    fun `a discovered cooling device is driven through cur_state`() {
        val fan = FanHardware.fromDiscovery("$dir 8\n")
        assertEquals("$dir/cur_state", fan.dutyPath)
        assertEquals(8, fan.fixedPeriod)
        assertEquals("echo 6 > $dir/cur_state", fan.releaseCommand)
    }

    @Test
    fun `the AYN node, nothing or junk keep the AYN layout`() {
        for (reply in listOf("gpio", null, "", dir, "$dir x", "$dir 0")) {
            assertEquals(FanHardware.AYN, FanHardware.fromDiscovery(reply))
        }
        assertNull(FanHardware.AYN.releaseCommand)
    }
}
