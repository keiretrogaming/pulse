package com.kei.pulse.model

/** Where the overlay sits: one of six spots on the screen's edges, or wherever the user dragged it ([CUSTOM]). */
enum class OverlayAnchor(val label: String) {
    TOP_LEFT("Top left"),
    TOP("Top"),
    TOP_RIGHT("Top right"),
    BOTTOM_LEFT("Bottom left"),
    BOTTOM("Bottom"),
    BOTTOM_RIGHT("Bottom right"),
    CUSTOM("Custom"),
    ;

    val isBottom: Boolean get() = this == BOTTOM_LEFT || this == BOTTOM || this == BOTTOM_RIGHT

    companion object {
        /** The six spots a user can pick, in reading order (the Quick Access stepper walks them in this order). */
        val SPOTS: List<OverlayAnchor> = entries.filter { it != CUSTOM }

        fun parse(name: String?): OverlayAnchor? = entries.firstOrNull { it.name == name }
    }
}

/**
 * Where the overlay is placed (2026-12-05 hotfix; field request: Compact covered the top of the game and could not be
 * moved or made smaller). Pure, so the decisions are tested off-device.
 *
 * - Compact and the two panels (Detailed, Full) keep SEPARATE places: a wide bar and a tall panel want different spots,
 *   and an upgrade must leave both where they were (Compact at the top centre, the panels at their dragged spot).
 * - A spot is a picked [OverlayAnchor] or [OverlayAnchor.CUSTOM] with the dragged top-left (px).
 */
object OverlayPlacement {

    enum class Group { COMPACT, PANEL }

    data class Spot(val anchor: OverlayAnchor, val x: Int = 0, val y: Int = 0)

    enum class H { START, CENTER, END }
    enum class V { TOP, BOTTOM }

    /** A window placement: the screen edges it is measured from and its offsets from them (px). */
    data class Gravity(val h: H, val v: V, val x: Int, val y: Int)

    fun groupOf(preset: OverlayPreset): Group = if (preset == OverlayPreset.COMPACT) Group.COMPACT else Group.PANEL

    /** "Reset position": Compact goes back to the top centre (as before this update), a panel to the top-left corner. */
    fun defaultAnchor(group: Group): OverlayAnchor = if (group == Group.COMPACT) OverlayAnchor.TOP else OverlayAnchor.TOP_LEFT

    fun of(settings: AppSettings, group: Group): Spot = when (group) {
        Group.COMPACT -> Spot(settings.overlayCompactAnchor, settings.overlayCompactPosX, settings.overlayCompactPosY)
        Group.PANEL -> Spot(settings.overlayPanelAnchor, settings.overlayPosX, settings.overlayPosY)
    }

    fun of(settings: AppSettings, preset: OverlayPreset): Spot = of(settings, groupOf(preset))

    /** [settings] with [group]'s place set to [spot]. A picked spot keeps the last dragged position for later. */
    fun with(settings: AppSettings, group: Group, spot: Spot): AppSettings = when (group) {
        Group.COMPACT -> if (spot.anchor == OverlayAnchor.CUSTOM) {
            settings.copy(overlayCompactAnchor = spot.anchor, overlayCompactPosX = spot.x, overlayCompactPosY = spot.y)
        } else {
            settings.copy(overlayCompactAnchor = spot.anchor)
        }
        Group.PANEL -> if (spot.anchor == OverlayAnchor.CUSTOM) {
            settings.copy(overlayPanelAnchor = spot.anchor, overlayPosX = spot.x, overlayPosY = spot.y)
        } else {
            settings.copy(overlayPanelAnchor = spot.anchor)
        }
    }

    /** One controller step (±1) through the six spots, stopping at the ends; from a dragged spot it enters at an end. */
    fun stepped(anchor: OverlayAnchor, direction: Int): OverlayAnchor {
        val spots = OverlayAnchor.SPOTS
        if (anchor == OverlayAnchor.CUSTOM) return if (direction > 0) spots.first() else spots.last()
        val i = (spots.indexOf(anchor) + direction).coerceIn(0, spots.lastIndex)
        return spots[i]
    }

    /**
     * The window placement for [spot]. A picked spot is measured from its own edges, so it stays put whatever size the
     * overlay is (Compact at the top centre is exactly where it was). The corners keep [edgeMarginPx] from the side
     * edges; top and bottom need none (the overlay's window already has a few dp of room around it). A dragged spot is
     * measured from the top-left, as before.
     */
    fun gravity(spot: Spot, edgeMarginPx: Int): Gravity = when (spot.anchor) {
        OverlayAnchor.TOP_LEFT -> Gravity(H.START, V.TOP, edgeMarginPx, 0)
        OverlayAnchor.TOP -> Gravity(H.CENTER, V.TOP, 0, 0)
        OverlayAnchor.TOP_RIGHT -> Gravity(H.END, V.TOP, edgeMarginPx, 0)
        OverlayAnchor.BOTTOM_LEFT -> Gravity(H.START, V.BOTTOM, edgeMarginPx, 0)
        OverlayAnchor.BOTTOM -> Gravity(H.CENTER, V.BOTTOM, 0, 0)
        OverlayAnchor.BOTTOM_RIGHT -> Gravity(H.END, V.BOTTOM, edgeMarginPx, 0)
        OverlayAnchor.CUSTOM -> Gravity(H.START, V.TOP, spot.x, spot.y)
    }

    /** The top-left on screen (px) of a [w] × [h] window placed at [spot] on a [screenW] × [screenH] screen. */
    fun topLeft(spot: Spot, w: Int, h: Int, screenW: Int, screenH: Int, edgeMarginPx: Int): Pair<Int, Int> {
        val g = gravity(spot, edgeMarginPx)
        val x = when (g.h) {
            H.START -> g.x
            H.CENTER -> (screenW - w) / 2
            H.END -> screenW - w - g.x
        }
        val y = when (g.v) {
            V.TOP -> g.y
            V.BOTTOM -> screenH - h - g.y
        }
        return clamp(x, y, w, h, screenW, screenH)
    }

    /** [x], [y] kept so the whole [w] × [h] window stays on the screen (a window bigger than the screen sits at 0). */
    fun clamp(x: Int, y: Int, w: Int, h: Int, screenW: Int, screenH: Int): Pair<Int, Int> =
        x.coerceIn(0, (screenW - w).coerceAtLeast(0)) to y.coerceIn(0, (screenH - h).coerceAtLeast(0))

    /**
     * What a SHOWING overlay does with the place in a config pushed from the saved settings ([incoming]; [previous] is
     * the place in the push before it). Only a CHANGED saved place moves it: a push for another reason (opacity, the
     * lock) carries a place that may be older than the overlay's own drag, and taking it pulled the window back. A
     * changed picked spot (Settings, Quick Access, Reset) is taken at once. A changed dragged spot is the overlay's own
     * drag coming back from storage a moment later: the overlay is already there, or further along, so it keeps its own.
     */
    fun adopt(current: Spot, previous: Spot?, incoming: Spot): Spot = when {
        incoming == previous -> current
        incoming.anchor == OverlayAnchor.CUSTOM && current.anchor == OverlayAnchor.CUSTOM -> current
        else -> incoming
    }
}
