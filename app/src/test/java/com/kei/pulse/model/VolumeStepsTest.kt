package com.kei.pulse.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Quick Access moves the volume in 5 % presses, and these handhelds have 15 volume steps: one press up did nothing. */
class VolumeStepsTest {
    @Test fun `every press moves the volume, up and down`() {
        for (max in listOf(7, 15, 25, 30)) {
            for (i in 0..max) {
                val shown = VolumeSteps.toPercent(i, max)
                if (i < max) assertTrue("up from $i of $max", VolumeSteps.toIndex(shown + 5, max, i) > i)
                if (i > 0) assertTrue("down from $i of $max", VolumeSteps.toIndex(shown - 5, max, i) < i)
            }
        }
    }

    @Test fun `the ends and a tap on the bar land where they say`() {
        assertEquals(0, VolumeSteps.toIndex(0, 15, 8))
        assertEquals(15, VolumeSteps.toIndex(100, 15, 8))
        assertEquals(8, VolumeSteps.toIndex(50, 15, 2))
        assertEquals("setting what is already set changes nothing", 6, VolumeSteps.toIndex(VolumeSteps.toPercent(6, 15), 15, 6))
    }
}
