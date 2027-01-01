package com.kei.pulse.overlay

/**
 * "Move overlay" pressed while the overlay is hidden (in PULSE's own Settings, where it never draws) waits for the next
 * game to show it unlocked. Left waiting longer than [WAIT_MS] it is dropped, so a game opened hours later doesn't start
 * in move mode with its controller taken. Pure.
 */
object OverlayUnlock {
    const val WAIT_MS = 2 * 60_000L

    /** True when an unlock that has waited since [waitingSinceMs] (0 = not waiting) should be dropped at [nowMs]. */
    fun expired(waitingSinceMs: Long, nowMs: Long): Boolean = waitingSinceMs > 0L && nowMs - waitingSinceMs > WAIT_MS

    /**
     * When an unlock starts waiting for the next show (0 = it doesn't wait). One from PULSE's Settings always waits
     * ([forNextShow]): the overlay may still be on screen for a moment after PULSE opens, about to hide, and that hide must
     * not cancel it (Portal, 2026-12-05: Move overlay pressed 2 s after opening PULSE did nothing). One from the game
     * waits only if the overlay isn't showing.
     */
    fun waitingSince(locked: Boolean, forNextShow: Boolean, showing: Boolean, nowMs: Long): Long =
        if (!locked && (forNextShow || !showing)) nowMs else 0L

    /** Hiding the overlay ends a move (the game ended, the screen went off) but keeps an unlock waiting for the next game. */
    fun relockOnHide(locked: Boolean, waitingSinceMs: Long): Boolean = !locked && waitingSinceMs == 0L

    /**
     * A move belongs to the app it started over ([movingOver], the first app the unlocked overlay showed over). When the
     * overlay starts showing over a different app it ends: the move bar would otherwise keep the new game's controller until
     * Done or the idle lock (Nova, 2026-12-05: DroidDeck -> Loop Hero mid-move).
     */
    fun moveTargetChanged(movingOver: String?, showingOver: String?): Boolean =
        movingOver != null && showingOver != null && showingOver != movingOver
}
