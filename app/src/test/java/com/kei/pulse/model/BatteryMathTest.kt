package com.kei.pulse.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class BatteryMathTest {
    @Test fun `draw is current times voltage, whichever sign the device uses`() {
        assertEquals(2.0064f, BatteryMath.watts(-480_000, 4_180_000)!!, 0.0001f)
        assertEquals(2.0064f, BatteryMath.watts(480_000, 4_180_000)!!, 0.0001f)
    }

    @Test fun `a missing or empty reading is no reading`() {
        assertNull(BatteryMath.watts(null, 4_180_000))
        assertNull(BatteryMath.watts(-480_000, null))
        assertNull(BatteryMath.watts(-480_000, 0))
        assertNull(BatteryMath.watts(0, 4_180_000))
        assertEquals(480, BatteryMath.milliamps(-480_999))
        assertNull(BatteryMath.milliamps(999))
        assertNull(BatteryMath.milliamps(null))
    }

    @Test fun `only Discharging means on battery, and no status counts as on battery`() {
        assertTrue(BatteryMath.isDischarging("Discharging"))
        assertTrue(BatteryMath.isDischarging("discharging"))
        assertTrue(BatteryMath.isDischarging(null))
        listOf("Charging", "Full", "Not charging").forEach { assertFalse(it, BatteryMath.isDischarging(it)) }
    }

    // The Portal's chip says 10,546,000 uAh: over ten million is a big battery, not a unit to divide by ten.
    @Test fun `a battery over ten million uAh is not scaled down`() {
        assertEquals(40.60f, BatteryMath.capacityWh(null, 10_546_000, null)!!, 0.01f)
        assertEquals(32.34f, BatteryMath.capacityWh(32_340_000, null, null)!!, 0.01f)
    }

    // AutoTDP reads these watts: moving the formula here must not change a single bit of them.
    @Test fun `the watts are bit for bit what 2_0_5 calculated`() {
        val random = Random(205)
        repeat(20_000) {
            val ua = random.nextLong(-9_000_000, 9_000_000)
            val uv = random.nextLong(-1, 9_000_000)
            val before = if (uv > 0) {
                (kotlin.math.abs(ua) / 1_000_000.0 * (uv / 1_000_000.0)).toFloat().takeIf { it > 0f }
            } else {
                null
            }
            assertEquals(before?.toRawBits(), BatteryMath.watts(ua, uv)?.toRawBits())
        }
    }
}
