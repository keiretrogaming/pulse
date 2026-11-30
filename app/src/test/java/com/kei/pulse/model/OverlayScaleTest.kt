package com.kei.pulse.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** The Detailed / Full overlay size: each floating layout keeps its own; the docked Compact bar has none. */
class OverlayScaleTest {

    @Test fun `only the floating layouts can be resized`() {
        assertFalse(OverlayScale.appliesTo(OverlayPreset.COMPACT))
        assertTrue(OverlayScale.appliesTo(OverlayPreset.DETAILED))
        assertTrue(OverlayScale.appliesTo(OverlayPreset.FULL))
    }

    @Test fun `each layout reads its own size and Compact is always full size`() {
        val s = AppSettings(overlayScaleDetailed = 90, overlayScaleFull = 75)
        assertEquals(90, OverlayScale.of(s, OverlayPreset.DETAILED))
        assertEquals(75, OverlayScale.of(s, OverlayPreset.FULL))
        assertEquals(100, OverlayScale.of(s, OverlayPreset.COMPACT))
    }

    @Test fun `setting one layout's size leaves the other alone`() {
        val s = AppSettings(overlayScaleDetailed = 90, overlayScaleFull = 100)
        val r = OverlayScale.with(s, OverlayPreset.FULL, 70)
        assertEquals(70, r.overlayScaleFull)
        assertEquals(90, r.overlayScaleDetailed)
    }

    @Test fun `Compact has no size to set`() {
        val s = AppSettings()
        assertSame(s, OverlayScale.with(s, OverlayPreset.COMPACT, 70))
    }

    @Test fun `sizes stay between 60 and 100 percent`() {
        assertEquals(60, OverlayScale.clamp(10))
        assertEquals(100, OverlayScale.clamp(140))
        assertEquals(60, OverlayScale.of(AppSettings(overlayScaleFull = 20), OverlayPreset.FULL))
        assertEquals(100, OverlayScale.with(AppSettings(), OverlayPreset.DETAILED, 130).overlayScaleDetailed)
    }

    @Test fun `a step moves 5 percent and stops at the ends`() {
        assertEquals(85, OverlayScale.stepped(90, -1))
        assertEquals(95, OverlayScale.stepped(90, 1))
        assertEquals(100, OverlayScale.stepped(100, 1))
        assertEquals(60, OverlayScale.stepped(60, -1))
    }
}
