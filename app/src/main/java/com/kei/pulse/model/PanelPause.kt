package com.kei.pulse.model

/**
 * Whether the Quick Settings tile's panel is hiding the game from the frame counter. The panel is a screen of its own,
 * so Android pauses the game under it and the frames counted are the panel's: AutoTDP must read "no frames" then, not
 * those. [GRACE_MS] covers the counting window that straddles the closing (and the game's own restart hitch).
 * Written by the panel, read by the watcher's loop.
 */
class PanelPause {
    @Volatile private var open = false
    @Volatile private var closedAtMs = Long.MIN_VALUE

    fun opened() {
        open = true
    }

    /** [nowMs]: any clock, as long as [active] gets the same one. */
    fun closed(nowMs: Long) {
        if (open) closedAtMs = nowMs
        open = false
    }

    fun active(nowMs: Long): Boolean = open || (closedAtMs != Long.MIN_VALUE && nowMs - closedAtMs in 0 until GRACE_MS)

    companion object {
        const val GRACE_MS = 2_500L
    }
}
