package com.kei.pulse.model

import org.junit.Assert.assertEquals
import org.junit.Test

/** The overlay size: each layout (Compact, Detailed, Full) keeps its own. */
class OverlayScaleTest {

    @Test fun `each layout reads its own size`() {
        val s = AppSettings(overlayScaleDetailed = 90, overlayScaleFull = 75, overlayScaleCompact = 70)
        assertEquals(90, OverlayScale.of(s, OverlayPreset.DETAILED))
        assertEquals(75, OverlayScale.of(s, OverlayPreset.FULL))
        assertEquals(70, OverlayScale.of(s, OverlayPreset.COMPACT))
    }

    @Test fun `an upgrade draws Compact at full size as before`() {
        assertEquals(100, OverlayScale.of(AppSettings(), OverlayPreset.COMPACT))
    }

    @Test fun `setting one layout's size leaves the other alone`() {
        val s = AppSettings(overlayScaleDetailed = 90, overlayScaleFull = 100)
        val r = OverlayScale.with(s, OverlayPreset.FULL, 70)
        assertEquals(70, r.overlayScaleFull)
        assertEquals(90, r.overlayScaleDetailed)
    }

    @Test fun `Compact's size is set on its own`() {
        val s = AppSettings(overlayScaleDetailed = 90, overlayScaleFull = 80)
        val r = OverlayScale.with(s, OverlayPreset.COMPACT, 65)
        assertEquals(65, r.overlayScaleCompact)
        assertEquals(90, r.overlayScaleDetailed)
        assertEquals(80, r.overlayScaleFull)
        assertEquals(60, OverlayScale.with(s, OverlayPreset.COMPACT, 10).overlayScaleCompact)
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
