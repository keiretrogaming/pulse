package com.kei.pulse.overlay

import com.kei.pulse.model.AppSettings
import com.kei.pulse.model.OverlayPreset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * 2026-11-14 field bug (Odin): switching the overlay from Detailed to Full in Settings did nothing until
 * "Show overlay" was turned off and on — a showing overlay never received a settings change.
 */
class OverlayConfigSyncTest {

    private val detailed = AppSettings(overlayPreset = OverlayPreset.DETAILED, overlayElements = OverlayPreset.DETAILED.elements)

    @Test fun `a layout change in Settings reaches the showing overlay`() {
        val shown = OverlayConfig.fromSettings(detailed, locked = true)
        val full = detailed.copy(overlayPreset = OverlayPreset.FULL, overlayElements = OverlayPreset.FULL.elements)
        val push = OverlayConfigSync.toPush(lastPushed = shown, fromSettings = OverlayConfig.fromSettings(full, locked = true))
        assertEquals(OverlayPreset.FULL, push?.preset)
        assertEquals(OverlayPreset.FULL.elements, push?.elements)
    }

    @Test fun `an opacity change reaches it too`() {
        val shown = OverlayConfig.fromSettings(detailed, locked = true)
        val push = OverlayConfigSync.toPush(shown, OverlayConfig.fromSettings(detailed.copy(overlayOpacity = 55), locked = true))
        assertEquals(55, push?.opacityPercent)
    }

    @Test fun `a size change reaches it, and the overlay draws each layout at its own size`() {
        val shown = OverlayConfig.fromSettings(detailed, locked = true)
        val push = OverlayConfigSync.toPush(shown, OverlayConfig.fromSettings(detailed.copy(overlayScaleDetailed = 80, overlayScaleFull = 70), locked = true))
        assertEquals(80, push?.scalePercent)
        // The overlay's own LAYOUT tap switches preset before the save lands: Full must already draw at Full's size.
        assertEquals(70, push?.copy(preset = OverlayPreset.FULL)?.scalePercent)
        assertEquals(100, push?.copy(preset = OverlayPreset.COMPACT)?.scalePercent)
    }

    @Test fun `unchanged settings push nothing - no per-tick churn`() {
        val shown = OverlayConfig.fromSettings(detailed, locked = true)
        assertNull(OverlayConfigSync.toPush(shown, OverlayConfig.fromSettings(detailed, locked = true)))
    }

    @Test fun `a tap on the overlay's own layout button is never yanked back while it saves`() {
        // The overlay switches itself to Full at once; the saved preset is still Detailed for a beat.
        val lastPushed = OverlayConfig.fromSettings(detailed, locked = true)
        // Ticks before the save lands read the OLD settings: nothing is pushed, so the overlay keeps Full.
        assertNull(OverlayConfigSync.toPush(lastPushed, OverlayConfig.fromSettings(detailed, locked = true)))
        // The tap saves the preset only (its item set is kept), which is exactly what the overlay now shows.
        val overlayNow = lastPushed.copy(preset = OverlayPreset.FULL)
        val saved = detailed.copy(overlayPreset = OverlayPreset.FULL)
        assertEquals(overlayNow, OverlayConfigSync.toPush(lastPushed, OverlayConfig.fromSettings(saved, locked = true)))
    }
}
