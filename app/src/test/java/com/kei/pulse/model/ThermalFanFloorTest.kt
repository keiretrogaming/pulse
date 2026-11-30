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
}
