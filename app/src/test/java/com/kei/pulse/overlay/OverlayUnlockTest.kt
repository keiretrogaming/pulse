package com.kei.pulse.overlay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** "Move overlay" pressed in PULSE's Settings waits for the next game, but not forever. */
class OverlayUnlockTest {

    @Test fun `an unlock asked for in Settings is still on when the game opens soon after`() {
        assertFalse(OverlayUnlock.expired(waitingSinceMs = 1_000L, nowMs = 1_000L + 30_000L))
        assertFalse(OverlayUnlock.expired(waitingSinceMs = 1_000L, nowMs = 1_000L + OverlayUnlock.WAIT_MS))
    }

    @Test fun `one left waiting longer is dropped, so a later game starts locked`() {
        assertTrue(OverlayUnlock.expired(waitingSinceMs = 1_000L, nowMs = 1_000L + OverlayUnlock.WAIT_MS + 1))
        assertTrue(OverlayUnlock.expired(waitingSinceMs = 1_000L, nowMs = 1_000L + 3 * 60 * 60_000L))
    }

    @Test fun `an unlock made while the overlay was showing never expires this way`() {
        assertFalse(OverlayUnlock.expired(waitingSinceMs = 0L, nowMs = 99_000_000L))
    }

    @Test fun `hiding the overlay ends a move, but not an unlock waiting for the next game`() {
        // moving in a game, the game ends: lock
        assertTrue(OverlayUnlock.relockOnHide(locked = false, waitingSinceMs = 0L))
        // Move overlay pressed in PULSE's Settings while the overlay was still on its way out: keep it for the game
        assertFalse(OverlayUnlock.relockOnHide(locked = false, waitingSinceMs = 5_000L))
        assertFalse(OverlayUnlock.relockOnHide(locked = true, waitingSinceMs = 0L))
    }

    @Test fun `an unlock from Settings always waits for the next show, one from the game only when the overlay is hidden`() {
        assertEquals(7L, OverlayUnlock.waitingSince(locked = false, forNextShow = true, showing = true, nowMs = 7L))
        assertEquals(7L, OverlayUnlock.waitingSince(locked = false, forNextShow = false, showing = false, nowMs = 7L))
        assertEquals(0L, OverlayUnlock.waitingSince(locked = false, forNextShow = false, showing = true, nowMs = 7L))
        assertEquals(0L, OverlayUnlock.waitingSince(locked = true, forNextShow = true, showing = false, nowMs = 7L))
    }

    @Test fun `a move ends when the overlay starts showing over a different app`() {
        // moving over DroidDeck, then Loop Hero opens: end (Nova, 2026-12-05: the move bar kept the new game's controller)
        assertTrue(OverlayUnlock.moveTargetChanged(movingOver = "com.droiddeck.launcher", showingOver = "com.playdigious.loophero"))
        assertFalse(OverlayUnlock.moveTargetChanged(movingOver = "com.playdigious.loophero", showingOver = "com.playdigious.loophero"))
        // not yet over an app (asked for in Settings, the game not open yet), or no app known: nothing to end
        assertFalse(OverlayUnlock.moveTargetChanged(movingOver = null, showingOver = "com.playdigious.loophero"))
        assertFalse(OverlayUnlock.moveTargetChanged(movingOver = "com.droiddeck.launcher", showingOver = null))
    }
}
