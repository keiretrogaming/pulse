package com.kei.pulse.model

import com.kei.pulse.model.BannerPlacement.Anchor
import com.kei.pulse.model.BannerPlacement.Box
import com.kei.pulse.model.BannerPlacement.Spot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/** Where the game-start banner goes so it never covers the on-screen display (Odin 3, 2026-11-26). */
class BannerPlacementTest {
    // An Odin 3 screen in px (1920 wide), a banner up to 1014 x 138, a 32 px gap.
    private val screenW = 1920
    private val bannerW = 1014
    private val bannerH = 138
    private val gap = 32
    private val centreX = (screenW - bannerW) / 2

    private fun place(osd: Box?) = BannerPlacement.place(screenW, bannerW, bannerH, gap, osd)

    private fun Box.overlaps(o: Box) = left < o.right && o.left < right && top < o.bottom && o.top < bottom

    private fun Spot.box() = Box(x, y, x + bannerW, y + bannerH)

    @Test
    fun noOverlayIsTopCentre() {
        assertEquals(Spot(centreX, gap, Anchor.CENTRE), place(null))
    }

    @Test
    fun theCompactStripPushesItBelow() {
        // The docked strip spans the whole width: the banner goes under it, centred.
        assertEquals(Spot(centreX, 111 + gap, Anchor.CENTRE), place(Box(0, 0, screenW, 111)))
    }

    // Detailed / Full in a top corner: the banner takes the OPPOSITE top corner, level with the panel's top and
    // as far from its edge as the panel is from its own. Centring it in the space beside the panel put it at an
    // odd spot right of centre (user, 2026-11-26).
    @Test
    fun aPanelTopLeftPutsItTopRightMirrored() {
        val panel = Box(55, 110, 700, 640)
        val spot = place(panel)
        assertEquals(Spot(screenW - 55 - bannerW, 110, Anchor.END), spot)
        assertFalse(spot.box().overlaps(panel))
    }

    @Test
    fun aPanelTopRightPutsItTopLeftMirrored() {
        val panel = Box(1220, 60, 1880, 640)
        val spot = place(panel)
        assertEquals(Spot(1920 - 1880, 60, Anchor.START), spot)
        assertFalse(spot.box().overlaps(panel))
    }

    @Test
    fun aPanelHardAgainstTheEdgeStillLeavesTheGapOnTheOtherSide() {
        val spot = place(Box(0, 0, 640, 520))
        assertEquals(Spot(screenW - gap - bannerW, gap, Anchor.END), spot)
    }

    @Test
    fun aWidePanelInTheMiddleLeavesNoCornerSoItGoesBelow() {
        val panel = Box(500, 20, 1420, 400)
        assertEquals(Spot(centreX, 400 + gap, Anchor.CENTRE), place(panel))
    }

    // The Retroid Pocket Nova: 1280 px wide at density 2.0, the Detailed panel at 75 % top-left. Reserving the
    // banner's old widest (440 dp) left no room in the corner, so it dropped below the panel to mid-screen
    // (2026-11-26); the real banners are about 300 dp.
    @Test
    fun onTheNovaItStillFitsTheCornerBesideThePanel() {
        val density = 2f
        val reserved = (com.kei.pulse.overlay.SwitchBannerOverlay.MAX_WIDTH_DP * density).toInt()
        val panel = Box(33, 57, 420, 400)
        val spot = BannerPlacement.place(1280, reserved, (60 * density).toInt(), (14 * density).toInt(), panel)
        assertEquals(Anchor.END, spot.anchor)
        assertEquals(57, spot.y)
    }

    @Test
    fun aPanelLowerDownLeavesTheTopCentreAlone() {
        assertEquals(Spot(centreX, gap, Anchor.CENTRE), place(Box(40, 600, 700, 1040)))
    }
}
