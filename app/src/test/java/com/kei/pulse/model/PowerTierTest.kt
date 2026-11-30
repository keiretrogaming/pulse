package com.kei.pulse.model

import com.kei.pulse.data.GovernorController
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * AAA / Max keeps the Performance governor (every core at its top clock). Tried and reverted on 2026-11-22: AAA / Max on
 * walt ("Balanced") let Queen's Domain on the Odin 3 settle at a steady 40 fps (the 120 Hz panel's /3 step) — once the
 * game misses 60 it waits a vsync, the cores idle in the wait, walt reads spare capacity and never ramps out
 * (main ~2.4 GHz, prime at its 3.28 GHz floor, 6.8-7.6 W, 69 C). Performance pinned 3.53 / 4.32 GHz at 13.4 W / 95 C.
 * Someone who picks a mode called "AAA / Max" wants the most frames; the A/B's stock arm sets the governor to Balanced
 * (walt) itself.
 */
class PowerTierTest {

    @Test fun `AAA Max pins the Performance governor`() {
        assertEquals("Performance", PowerTier.MAX.governorLabel)
        val option = GovernorController.OPTIONS.first { it.label == PowerTier.MAX.governorLabel }
        assertEquals(listOf("performance"), option.candidates)
    }

    @Test fun `AAA Max still lifts every cap`() {
        assertEquals(1.0, PowerTier.MAX.cpuFactor, 0.0)
        assertEquals(1.0, PowerTier.MAX.gpuFactor, 0.0)
    }

    @Test fun `the other presets keep their governors and Custom remembers its own`() {
        assertEquals("Balanced", PowerTier.BALANCED.governorLabel)
        assertEquals("Power Save", PowerTier.POWER_SAVING.governorLabel)
        assertNull(PowerTier.CUSTOM.governorLabel)
    }

    @Test fun `Balanced is walt first - the stock governor the A-B stock arm uses`() {
        assertTrue(GovernorController.OPTIONS.any { it.label == "Balanced" && it.candidates.first() == "walt" })
    }
}
