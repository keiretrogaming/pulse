package com.kei.pulse.model

import com.kei.pulse.model.OverlayPlacement.Group
import com.kei.pulse.model.OverlayPlacement.H
import com.kei.pulse.model.OverlayPlacement.Spot
import com.kei.pulse.model.OverlayPlacement.V
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class OverlayPlacementTest {

    @Test fun `an upgrade leaves Compact at the top centre and the panels where they were dragged`() {
        val s = AppSettings(overlayPosX = 300, overlayPosY = 120)
        assertEquals(Spot(OverlayAnchor.TOP, 0, 0), OverlayPlacement.of(s, OverlayPreset.COMPACT))
        assertEquals(Spot(OverlayAnchor.CUSTOM, 300, 120), OverlayPlacement.of(s, OverlayPreset.DETAILED))
        assertEquals(Spot(OverlayAnchor.CUSTOM, 300, 120), OverlayPlacement.of(s, OverlayPreset.FULL))
    }

    @Test fun `Compact and the panels keep separate places`() {
        val s = OverlayPlacement.with(AppSettings(), Group.COMPACT, Spot(OverlayAnchor.BOTTOM_RIGHT))
        assertEquals(OverlayAnchor.BOTTOM_RIGHT, OverlayPlacement.of(s, OverlayPreset.COMPACT).anchor)
        assertEquals(OverlayAnchor.CUSTOM, OverlayPlacement.of(s, OverlayPreset.DETAILED).anchor)
        val t = OverlayPlacement.with(s, Group.PANEL, Spot(OverlayAnchor.TOP_RIGHT))
        assertEquals(OverlayAnchor.TOP_RIGHT, OverlayPlacement.of(t, OverlayPreset.FULL).anchor)
        assertEquals(OverlayAnchor.BOTTOM_RIGHT, OverlayPlacement.of(t, OverlayPreset.COMPACT).anchor)
    }

    @Test fun `a picked spot keeps the last dragged position, a drag saves it`() {
        val dragged = OverlayPlacement.with(AppSettings(), Group.COMPACT, Spot(OverlayAnchor.CUSTOM, 40, 500))
        assertEquals(Spot(OverlayAnchor.CUSTOM, 40, 500), OverlayPlacement.of(dragged, Group.COMPACT))
        val picked = OverlayPlacement.with(dragged, Group.COMPACT, Spot(OverlayAnchor.TOP, 9, 9))
        assertEquals(Spot(OverlayAnchor.TOP, 40, 500), OverlayPlacement.of(picked, Group.COMPACT))
    }

    @Test fun `reset puts Compact back at the top centre and a panel in the top-left corner`() {
        assertEquals(OverlayAnchor.TOP, OverlayPlacement.defaultAnchor(Group.COMPACT))
        assertEquals(OverlayAnchor.TOP_LEFT, OverlayPlacement.defaultAnchor(Group.PANEL))
    }

    @Test fun `the stepper walks the six spots and stops at the ends`() {
        assertEquals(OverlayAnchor.TOP, OverlayPlacement.stepped(OverlayAnchor.TOP_LEFT, 1))
        assertEquals(OverlayAnchor.BOTTOM_LEFT, OverlayPlacement.stepped(OverlayAnchor.TOP_RIGHT, 1))
        assertEquals(OverlayAnchor.BOTTOM_RIGHT, OverlayPlacement.stepped(OverlayAnchor.BOTTOM_RIGHT, 1))
        assertEquals(OverlayAnchor.TOP_LEFT, OverlayPlacement.stepped(OverlayAnchor.TOP_LEFT, -1))
        // a dragged spot enters at an end
        assertEquals(OverlayAnchor.TOP_LEFT, OverlayPlacement.stepped(OverlayAnchor.CUSTOM, 1))
        assertEquals(OverlayAnchor.BOTTOM_RIGHT, OverlayPlacement.stepped(OverlayAnchor.CUSTOM, -1))
    }

    @Test fun `each spot is measured from its own edges`() {
        assertEquals(OverlayPlacement.Gravity(H.CENTER, V.TOP, 0, 0), OverlayPlacement.gravity(Spot(OverlayAnchor.TOP), 16))
        assertEquals(OverlayPlacement.Gravity(H.START, V.TOP, 16, 0), OverlayPlacement.gravity(Spot(OverlayAnchor.TOP_LEFT), 16))
        assertEquals(OverlayPlacement.Gravity(H.END, V.BOTTOM, 16, 0), OverlayPlacement.gravity(Spot(OverlayAnchor.BOTTOM_RIGHT), 16))
        assertEquals(OverlayPlacement.Gravity(H.CENTER, V.BOTTOM, 0, 0), OverlayPlacement.gravity(Spot(OverlayAnchor.BOTTOM), 16))
        assertEquals(OverlayPlacement.Gravity(H.START, V.TOP, 70, 80), OverlayPlacement.gravity(Spot(OverlayAnchor.CUSTOM, 70, 80), 16))
    }

    @Test fun `top-left on screen for each spot`() {
        // a 600 x 60 bar on a 1920 x 1080 screen, 16 px corner margin
        fun at(a: OverlayAnchor) = OverlayPlacement.topLeft(Spot(a), 600, 60, 1920, 1080, 16)
        assertEquals(660 to 0, at(OverlayAnchor.TOP))
        assertEquals(16 to 0, at(OverlayAnchor.TOP_LEFT))
        assertEquals(1304 to 0, at(OverlayAnchor.TOP_RIGHT))
        assertEquals(16 to 1020, at(OverlayAnchor.BOTTOM_LEFT))
        assertEquals(660 to 1020, at(OverlayAnchor.BOTTOM))
        assertEquals(1304 to 1020, at(OverlayAnchor.BOTTOM_RIGHT))
        assertEquals(100 to 200, OverlayPlacement.topLeft(Spot(OverlayAnchor.CUSTOM, 100, 200), 600, 60, 1920, 1080, 16))
    }

    @Test fun `a dragged spot can never leave the overlay off screen`() {
        assertEquals(1320 to 1020, OverlayPlacement.clamp(5000, 5000, 600, 60, 1920, 1080))
        assertEquals(0 to 0, OverlayPlacement.clamp(-50, -9, 600, 60, 1920, 1080))
        // bigger than the screen: pinned at the top-left
        assertEquals(0 to 0, OverlayPlacement.clamp(30, 30, 2000, 1200, 1920, 1080))
    }

    @Test fun `a showing overlay takes a picked spot at once but ignores its own drag coming back from storage`() {
        val dragging = Spot(OverlayAnchor.CUSTOM, 500, 300)
        val before = Spot(OverlayAnchor.TOP)
        val echo = Spot(OverlayAnchor.CUSTOM, 480, 290)
        assertSame(dragging, OverlayPlacement.adopt(dragging, before, echo))
        val picked = Spot(OverlayAnchor.BOTTOM)
        assertEquals(picked, OverlayPlacement.adopt(dragging, echo, picked))
        // a dragged place arriving while the overlay sits at a picked spot is taken (nothing of its own to protect)
        assertEquals(echo, OverlayPlacement.adopt(Spot(OverlayAnchor.TOP), before, echo))
    }

    @Test fun `a push for another reason never moves the overlay, even with an older place in it`() {
        // dragged off the top, then Done pressed before the drag reached storage: the lock push still says TOP
        val dragging = Spot(OverlayAnchor.CUSTOM, 500, 300)
        val stale = Spot(OverlayAnchor.TOP)
        assertSame(dragging, OverlayPlacement.adopt(dragging, stale, stale))
        // the first push after show has nothing before it: taken as is
        assertEquals(stale, OverlayPlacement.adopt(Spot(OverlayAnchor.BOTTOM), null, stale))
    }

    @Test fun `the anchor names round-trip and an unknown name reads as nothing`() {
        OverlayAnchor.entries.forEach { assertEquals(it, OverlayAnchor.parse(it.name)) }
        assertEquals(null, OverlayAnchor.parse("MIDDLE"))
        assertEquals(null, OverlayAnchor.parse(null))
        assertEquals(6, OverlayAnchor.SPOTS.size)
    }
}
