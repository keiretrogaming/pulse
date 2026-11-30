package com.kei.pulse.model

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Android pauses the game while the tile's panel is open over it, so the frames counted then are the panel's own (Skul,
 * Portal 2026-11-29: 120 fps at a 60 target, and AutoTDP trimmed and raised on it).
 */
class PanelPauseTest {
    private val pause = PanelPause()

    @Test
    fun noPanelNoPause() {
        assertFalse(pause.active(0))
        assertFalse(pause.active(1_000_000))
    }

    @Test
    fun pausedForAsLongAsThePanelIsOpen() {
        pause.opened()
        assertTrue(pause.active(0))
        assertTrue(pause.active(600_000))
    }

    @Test
    fun andForTheWindowThatStraddlesItsClosing() {
        pause.opened()
        pause.closed(10_000)
        assertTrue(pause.active(10_000))
        assertTrue(pause.active(10_000 + PanelPause.GRACE_MS - 1))
        assertFalse(pause.active(10_000 + PanelPause.GRACE_MS))
    }

    @Test
    fun openingItAgainRightAwayKeepsThePause() {
        pause.opened()
        pause.closed(10_000)
        pause.opened()
        assertTrue(pause.active(60_000))
    }

    @Test
    fun aCloseWithoutAnOpenIsNothing() {
        pause.closed(10_000)
        assertFalse(pause.active(10_100))
    }
}
