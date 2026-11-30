package com.kei.pulse.ui.v2

import org.junit.Assert.assertEquals
import org.junit.Test

class PadRevealTest {
    /** A 400 px page with 16 px kept clear at the top and 56 px at the bottom. */
    private fun scroll(offset: Float, size: Float) = PadReveal.distance(offset, size, 400f, 16f, 56f)

    @Test fun aControlClearOfBothEdgesStaysPut() {
        assertEquals(0f, scroll(16f, 100f))
        assertEquals(0f, scroll(244f, 100f))
    }

    @Test fun aControlUnderTheBottomFadeIsLiftedClearOfIt() {
        assertEquals(56f, scroll(300f, 100f))
        assertEquals(256f, scroll(500f, 100f))
    }

    @Test fun aControlCutOffAtTheTopComesDown() {
        assertEquals(-16f, scroll(0f, 100f))
        assertEquals(-66f, scroll(-50f, 100f))
    }

    @Test fun aControlTooTallForTheMarginsUsesTheWholeScreen() {
        assertEquals(0f, scroll(0f, 400f))
        assertEquals(30f, scroll(50f, 380f))
        assertEquals(0f, scroll(-10f, 500f))
    }
}
