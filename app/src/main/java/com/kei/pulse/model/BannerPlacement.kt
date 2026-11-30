package com.kei.pulse.model

/**
 * Where the game-start / exit banner goes so it never covers the on-screen display, and still looks placed on
 * purpose. The service passes where the overlay is or is about to be ([osd]; a game starting shows both at once,
 * before the overlay is measured — the banner once sat on the Compact strip, Odin 3, 2026-11-26):
 *
 * 1. top-centre when that is clear of the overlay;
 * 2. a Detailed/Full panel in a top corner: the OPPOSITE top corner, level with the panel's top and as far from the
 *    screen edge as the panel is from its own (a mirrored pair, like a console's notifications). Centring it in the
 *    space beside the panel put it at an odd spot right of centre (user, 2026-11-26);
 * 3. otherwise just below the overlay, centred (always the case for the full-width Compact strip).
 *
 * [Spot.anchor] says which edge of the banner's reserved width ([place]'s bannerW, its widest) the card sits on, so
 * a narrower card still hugs the corner. All in px. Pure.
 */
object BannerPlacement {

    data class Box(val left: Int, val top: Int, val right: Int, val bottom: Int)

    enum class Anchor { START, CENTRE, END }

    data class Spot(val x: Int, val y: Int, val anchor: Anchor = Anchor.CENTRE)

    fun place(screenW: Int, bannerW: Int, bannerH: Int, gap: Int, osd: Box?): Spot {
        val centreX = ((screenW - bannerW) / 2).coerceAtLeast(0)
        val top = Spot(centreX, gap, Anchor.CENTRE)
        if (osd == null) return top
        // The overlay plus a gap around it, so the banner never touches it either.
        val keepOut = Box(osd.left - gap, osd.top - gap, osd.right + gap, osd.bottom + gap)
        if (!overlaps(Box(centreX, gap, centreX + bannerW, gap + bannerH), keepOut)) return top

        val y = osd.top.coerceAtLeast(gap)
        val panelOnLeft = (osd.left + osd.right) / 2 < screenW / 2
        if (panelOnLeft) {
            val margin = osd.left.coerceAtLeast(gap)
            val x = screenW - margin - bannerW
            if (x >= keepOut.right) return Spot(x, y, Anchor.END)
        } else {
            val margin = (screenW - osd.right).coerceAtLeast(gap)
            if (margin + bannerW <= keepOut.left) return Spot(margin, y, Anchor.START)
        }
        return Spot(centreX, osd.bottom + gap, Anchor.CENTRE)
    }

    private fun overlaps(a: Box, b: Box) = a.left < b.right && b.left < a.right && a.top < b.bottom && b.top < a.bottom
}
