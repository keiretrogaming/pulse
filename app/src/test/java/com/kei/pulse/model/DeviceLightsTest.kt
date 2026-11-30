package com.kei.pulse.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DeviceLightsTest {
    @Test
    fun `every known maker gets light controls - AYANEO through its own light settings, one color for both sticks`() {
        for (m in listOf("AYN", "Retroid", null, "AYANEO")) assertTrue("$m", DeviceLights.pulseDrives(m))
        assertTrue(DeviceLights.isAyaneo("AYANEO"))
        assertTrue(DeviceLights.isAyaneo(" ayaneo "))
        assertFalse(DeviceLights.isAyaneo("AYN"))
        assertFalse(DeviceLights.isAyaneo(null))
        assertTrue(DeviceLights.perStick("AYN"))
        assertFalse(DeviceLights.perStick("AYANEO"))
    }

    @Test
    fun `one-color devices edit both sticks at once, per-stick devices keep the stored choice`() {
        for (stored in RgbStick.entries) {
            assertEquals(stored, DeviceLights.manualTarget(stored, perStick = true))
            assertEquals(RgbStick.BOTH, DeviceLights.manualTarget(stored, perStick = false))
        }
    }

    @Test
    fun `one-color devices show the left stick's color on both swatches`() {
        assertEquals(0x11 to 0x22, DeviceLights.shownColors(0x11, 0x22, perStick = true))
        assertEquals(0x11 to 0x11, DeviceLights.shownColors(0x11, 0x22, perStick = false))
    }
}
