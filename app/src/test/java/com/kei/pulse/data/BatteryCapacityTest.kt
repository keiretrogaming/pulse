package com.kei.pulse.data

import com.kei.pulse.model.BatteryMath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The battery size behind "time left" and the per-game battery estimate. */
class BatteryCapacityTest {
    private fun mah(wh: Float?) = Math.round(wh!! / 3.85f * 1000f)

    // AYANEO Pocket FIT Elite, 2026-12-22: the chip claims 9,681 mAh for an 8,400 mAh battery. Over 12 minutes its charge
    // counter fell 1.12x faster than the current sensor said, so time left read about that much too long.
    @Test fun `a battery never counts as bigger than it is rated`() {
        assertEquals(8400, mah(BatteryMath.capacityWh(null, 9_681_000, 8_400_000)))
        assertEquals(9281, mah(BatteryMath.capacityWh(null, 11_142_000, 9_281_000))) // Odin 3 Portal
    }

    @Test fun `a worn battery counts as what is left of it`() {
        assertEquals(7774, mah(BatteryMath.capacityWh(null, 7_774_000, 7_838_000))) // Odin 3
    }

    @Test fun `a rating that cannot be right is ignored`() {
        assertEquals("rated in mAh instead of uAh", 5000, mah(BatteryMath.capacityWh(null, 5_000_000, 5_000)))
        assertEquals(5000, mah(BatteryMath.capacityWh(null, 5_000_000, 0)))
        assertEquals(5000, mah(BatteryMath.capacityWh(null, 5_000_000, null)))
    }

    @Test fun `the rating stands in when the chip says nothing`() {
        assertEquals(8400, mah(BatteryMath.capacityWh(null, null, 8_400_000)))
        assertEquals(8400, mah(BatteryMath.capacityWh(null, 0, 8_400_000)))
        assertNull(BatteryMath.capacityWh(null, null, null))
    }

    @Test fun `a direct energy reading wins`() {
        assertEquals(31.5f, BatteryMath.capacityWh(31_500_000, 9_681_000, 8_400_000)!!, 0.01f)
    }
}
