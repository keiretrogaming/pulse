package com.kei.pulse.model

import org.junit.Assert.assertEquals
import org.junit.Test

/** Values chosen from the Odin 3 stress-test data (2026-11-12) — see [ThermalFanFloor]. */
class ThermalFanFloorTest {

    @Test fun `GitHub 27 - a quiet 25 percent fan under Android status SEVERE is raised to stock-Smart level`() {
        assertEquals(45, ThermalFanFloor.apply(targetPercent = 25, status = 3))
    }

    @Test fun `the stress-test case - a 39 percent quiet curve under SEVERE costs only 6 points, not 21`() {
        assertEquals(45, ThermalFanFloor.apply(targetPercent = 39, status = 3))
    }

    @Test fun `MODERATE no longer overrides the user's curve`() {
        assertEquals(25, ThermalFanFloor.apply(25, status = 2))
    }

    @Test fun `cool or lightly warm status leaves the fan alone`() {
        assertEquals(25, ThermalFanFloor.apply(25, status = 0))
        assertEquals(25, ThermalFanFloor.apply(25, status = 1))
    }

    @Test fun `each status step has its floor`() {
        assertEquals(0, ThermalFanFloor.floorFor(1))
        assertEquals(0, ThermalFanFloor.floorFor(2))
        assertEquals(45, ThermalFanFloor.floorFor(3))
        assertEquals(100, ThermalFanFloor.floorFor(4))
        assertEquals(100, ThermalFanFloor.floorFor(6))
    }

    @Test fun `a fan already above the floor is never lowered`() {
        assertEquals(85, ThermalFanFloor.apply(85, status = 3))
    }

    @Test fun `unknown or negative statuses mean no floor`() {
        assertEquals(30, ThermalFanFloor.apply(30, status = -1))
    }

    /** The Duo Lite Plus has the same heat rule as every handheld (owner, 2026-12-29), on Retroid's own fan scale. */
    @Test fun `the Duo's curve gives full fan at once when the chip reaches 90 degrees or Android reports critical heat`() {
        val duo = FanHardware.resolve("Moorechip", null, "Retroid Pocket Duo Lite Plus")
        val written = mutableListOf<Int>()
        val fan = com.kei.pulse.data.FanCurveController(writeDuty = { written += it }, readRpm = { null })
        fan.period = duo.fixedPeriod
        fan.curve = FanCurve.parse("30:40,63:54,82:67,100:72").shiftedBy(-18) // the owner's curve

        fan.setTarget(FanCurve.THERMAL_OVERRIDE_C)
        fan.slew(100)
        assertEquals("chip at 90", 30_000, written.last())

        fan.setTargetPercent(30)
        fan.slew(60_000)
        assertEquals("cool again", 9_000, written.last())
        fan.setTargetPercent(ThermalFanFloor.apply(30, status = 4))
        fan.slew(60_000)
        assertEquals("Android reports critical heat", 30_000, written.last())
    }
}
