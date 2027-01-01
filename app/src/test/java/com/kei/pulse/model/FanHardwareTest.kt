package com.kei.pulse.model

import com.kei.pulse.data.FanController
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FanHardwareTest {

    @Test
    fun `AYN hardware keeps exactly the paths PULSE always used`() {
        val h = FanHardware.AYN
        assertEquals("/sys/class/gpio5_pwm2/duty", h.dutyPath)
        assertEquals("/sys/class/gpio5_pwm2/period", h.periodPath)
        assertEquals("/sys/class/gpio5_pwm2/speed", h.speedPath)
        assertEquals("/sys/class/gpio5_pwm2/state", h.statePath)
        assertEquals("fan_mode", h.modeKey)
        assertTrue(h.hasVendorModes)
        assertEquals(listOf(FanController.SILENT, FanController.SMART, FanController.SPORT, FanController.CUSTOM), h.modes.map { it.value })
        assertEquals(listOf("Silent", "Smart", "Sport", "Custom"), h.modes.map { it.label })
    }

    @Test
    fun `AYANEO hardware - the hwmon pwm fan, 0-255, a real rpm sensor, no vendor mode setting`() {
        val h = FanHardware.ayaneo("hwmon3")
        assertEquals("/sys/devices/platform/soc/soc:pwm-fan/hwmon/hwmon3/pwm1", h.dutyPath)
        assertNull(h.periodPath)
        assertEquals(255, h.fixedPeriod)
        assertEquals("/sys/devices/platform/soc/soc:pwm-fan/hwmon/hwmon3/fan1_input", h.speedPath)
        assertNull("no power switch node — the screen-off sleep check does not apply", h.statePath)
        assertNull(h.modeKey)
        assertFalse(h.hasVendorModes)
        // AYANEO's own fan setting (whatever the user picked in AYANEO's app) + PULSE's Custom fan
        assertEquals(listOf(FanController.SMART, FanController.CUSTOM), h.modes.map { it.value })
        assertEquals(listOf("AYANEO", "Custom"), h.modes.map { it.label })
    }

    @Test
    fun `only AYANEO hardware resolves to the AYANEO fan - everything else, unknown included, stays AYN`() {
        assertEquals(FanHardware.ayaneo("hwmon0"), FanHardware.resolve("AYANEO", listOf("hwmon0")))
        assertEquals(FanHardware.ayaneo("hwmon2"), FanHardware.resolve("ayaneo", listOf("hwmon2")))
        assertEquals("missing listing falls back to hwmon0", FanHardware.ayaneo("hwmon0"), FanHardware.resolve("AYANEO", null))
        assertEquals(FanHardware.AYN, FanHardware.resolve("AYN", listOf("hwmon0")))
        assertEquals(FanHardware.AYN, FanHardware.resolve("Retroid", null))
        assertEquals(FanHardware.AYN, FanHardware.resolve(null, null))
    }

    @Test
    fun `a vendor-mode-less fan maps every pick to the vendor or Custom`() {
        val h = FanHardware.ayaneo("hwmon0")
        assertEquals(FanController.CUSTOM, h.normalizeMode(FanController.CUSTOM))
        for (m in listOf(FanController.SILENT, FanController.SMART, FanController.SPORT, 0, 99)) {
            assertEquals("mode $m", FanController.SMART, h.normalizeMode(m))
        }
        // AYN keeps every mode as is
        for (m in listOf(FanController.SILENT, FanController.SMART, FanController.SPORT, FanController.CUSTOM)) {
            assertEquals(m, FanHardware.AYN.normalizeMode(m))
        }
    }

    // ---- Retroid Pocket Duo Lite Plus (2026-12-26). Retroid's own fan page there reads "30 % (9000)": its full speed is
    // 30000. The node has no `period` file, and ONE write of 40000 or more locks the fan's driver until a restart.

    private val duo = FanHardware.resolve("Moorechip", null, "Retroid Pocket Duo Lite Plus")

    @Test
    fun `the Duo's full speed is Retroid's 30000, everything else as on the other Retroids`() {
        assertEquals(30_000, duo.fixedPeriod)
        assertNull("there is no period file to ask", duo.periodPath)
        assertEquals(FanHardware.AYN.dutyPath, duo.dutyPath)
        assertEquals(FanHardware.AYN.statePath, duo.statePath)
        assertEquals(FanHardware.AYN.modeKey, duo.modeKey)
        assertEquals(FanHardware.AYN.modes, duo.modes)
    }

    @Test
    fun `no fan speed PULSE can ask for reaches the point where the Duo's fan locks up`() {
        val written = mutableListOf<Int>()
        val fan = com.kei.pulse.data.FanCurveController(writeDuty = { written += it }, readRpm = { null })
        fan.period = duo.fixedPeriod
        for (percent in -5..130) { fan.setTargetPercent(percent); repeat(20) { fan.slew(1_000) } }
        fan.setTarget(FanCurve.THERMAL_OVERRIDE_C) // too hot: full speed at once
        fan.slew(100)
        fan.reassertCurrentDuty()
        assertEquals("full speed is Retroid's", 30_000, written.last())
        assertTrue("highest ${written.max()}", written.max() <= 30_000)
    }

    @Test
    fun `only the Duo gets the Duo's scale`() {
        for (model in listOf("Odin3", "Odin3 Portal", "AYN Thor", "Retroid Pocket Nova", "Retroid Pocket 6", "Retroid Pocket Duo", "", null)) {
            assertEquals("$model", FanHardware.AYN, FanHardware.resolve("AYN", null, model))
        }
        assertEquals(FanHardware.ayaneo("hwmon0"), FanHardware.resolve("AYANEO", listOf("hwmon0"), "Pocket FIT Elite"))
    }
}
