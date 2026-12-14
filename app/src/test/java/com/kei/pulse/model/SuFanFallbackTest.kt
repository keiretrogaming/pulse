package com.kei.pulse.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SuFanFallbackTest {

    @Test
    fun `an AYN fan is powered on at two thirds speed`() {
        assertEquals(
            "echo 1 > /sys/class/gpio5_pwm2/state; echo 33334 > /sys/class/gpio5_pwm2/duty",
            FanHardware.AYN.suReleaseCommand,
        )
        assertNull(FanHardware.coolingDevice("/sys/class/thermal/cooling_device7", 8).suReleaseCommand)
    }

    @Test
    fun `the deadman sets the safe speed before handing to the vendor`() {
        val line = Deadman.restoreCommands(
            Deadman.Held(customFanRunning = true, parkedCores = emptyList(), cappedPackages = emptySet()),
            releaseFanMode = 4,
            bounceFanMode = 1,
            clearCapCommands = { emptyList() },
            beforeVendorRelease = FanHardware.AYN.suReleaseCommand,
        ).single()
        assertTrue(line.indexOf("echo 33334") in 0 until line.indexOf("settings put system fan_mode 1"))
    }
}
