package com.kei.pulse.overlay

import com.kei.pulse.model.PulseThemeId
import com.kei.pulse.ui.theme.pulseStyleFor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Eclipse's own overlay maths, and the one rule other code relies on: only Eclipse is Eclipse. */
class EclipseOverlayTest {

    @Test
    fun theRingIsFpsAgainstTheTarget() {
        assertEquals(1f, eclipseRingFraction(60f, 60), 0.001f)
        assertEquals(0.5f, eclipseRingFraction(30f, 60), 0.001f)
        assertEquals("over the target is a whole ring", 1f, eclipseRingFraction(118f, 60), 0.001f)
        assertEquals("no reading", 0f, eclipseRingFraction(null, 60), 0.001f)
    }

    @Test
    fun withoutATargetTheRingIsWhole() {
        // It must not guess 60 or 120: an uncapped game at 85 is not "behind".
        assertEquals(1f, eclipseRingFraction(85f, null), 0.001f)
        assertEquals("AutoTDP on Max has no number to reach", 1f, eclipseRingFraction(85f, 0), 0.001f)
        assertEquals(1f, eclipseRingFraction(null, null), 0.001f)
    }

    @Test
    fun aCoreIsNewAtRestHalfAtHalfAndFullAtAHundred() {
        assertEquals(MoonPhase(1f, gibbous = false), moonPhase(0))
        assertEquals(0f, moonPhase(50).ellipse, 0.001f)
        assertEquals(MoonPhase(1f, gibbous = true), moonPhase(100))
        assertFalse("a crescent under half", moonPhase(30).gibbous)
        assertTrue("gibbous over half", moonPhase(88).gibbous)
        assertEquals("a reading past 100 is a full moon", moonPhase(100), moonPhase(130))
    }

    @Test
    fun onlyEclipseDrawsAsEclipse() {
        PulseThemeId.entries.forEach { id -> assertEquals(id.name, id == PulseThemeId.ECLIPSE, pulseStyleFor(id).eclipse) }
    }
}
