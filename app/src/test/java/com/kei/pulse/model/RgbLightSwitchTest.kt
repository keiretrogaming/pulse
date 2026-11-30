package com.kei.pulse.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Picking a lit RGB mode in PULSE switches the joystick lights on (Odin 3, 2026-11-26: Battery was picked, the
 * system switch read "0,0", and the lights stayed dark). Picking Off puts the switch back, unless the user has
 * changed it with the system tile since.
 */
class RgbLightSwitchTest {

    @Test
    fun pickingALitModeTurnsBothSticksOn() {
        assertEquals("1,1", RgbLightSwitch.onPick("0,0"))
        assertEquals("1,1", RgbLightSwitch.onPick("1,0"))
        assertEquals("1,1", RgbLightSwitch.onPick("0,1"))
    }

    @Test
    fun alreadyOnNeedsNoWrite() {
        assertNull(RgbLightSwitch.onPick("1,1"))
    }

    @Test
    fun anUnknownSwitchIsNeverTouched() {
        // Absent key, no reply, or a format other than the AYN/Retroid "left,right" pair.
        assertNull(RgbLightSwitch.onPick(null))
        assertNull(RgbLightSwitch.onPick("null"))
        assertNull(RgbLightSwitch.onPick("1"))
        assertNull(RgbLightSwitch.onPick("true"))
        assertNull(RgbLightSwitch.onPick("1,1,1"))
    }

    @Test
    fun offPutsTheSwitchBack() {
        assertEquals("0,0", RgbLightSwitch.onOff(current = "1,1", pulseSet = "1,1", original = "0,0"))
        assertEquals("1,0", RgbLightSwitch.onOff(current = "1,1", pulseSet = "1,1", original = "1,0"))
    }

    @Test
    fun offLeavesASwitchTheUserChangedSince() {
        // Turned off with the system tile after PULSE turned them on: already as the user wants it.
        assertNull(RgbLightSwitch.onOff(current = "0,0", pulseSet = "1,1", original = "0,0"))
        assertNull(RgbLightSwitch.onOff(current = "0,1", pulseSet = "1,1", original = "0,0"))
    }

    @Test
    fun offDoesNothingWhenPulseNeverTurnedThemOn() {
        assertNull(RgbLightSwitch.onOff(current = "1,1", pulseSet = null, original = null))
        assertNull(RgbLightSwitch.onOff(current = "1,1", pulseSet = "1,1", original = null))
        assertNull(RgbLightSwitch.onOff(current = "1,1", pulseSet = "1,1", original = "1,1"))
    }
}
