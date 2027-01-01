package com.kei.pulse.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Loop Hero on the Thor, 2026-12-21: 40 fps picked, Android accepted the cap, and the game ran at 59.7 because it asks for a
 * 60 Hz screen (40 does not divide 60). PULSE showed 40 and said nothing.
 */
class FpsHoldWatchTest {
    private fun FpsHoldWatch.feed(target: Int, vararg fps: Float?): Int? {
        var out: Int? = null
        for (f in fps) out = sample(target, f)
        return out
    }

    @Test fun `a game that keeps running above the chosen fps is reported with the fps it runs at`() {
        assertEquals(60, FpsHoldWatch().feed(40, 60f, 59.7f, 60f, 60f, 59.8f, 60f))
    }

    @Test fun `a short burst says nothing - opening the Quick Access bar runs a game fast for a second or three`() {
        assertNull(FpsHoldWatch().feed(60, 60f, 96f, 90f, 74f, 60f, 60f, 60f))
    }

    // Queen's Domain on the Odin 3, 2026-12-22: a steady 60 until the bar opened, 85-120 for the ten seconds it stayed open, 60
    // again when it closed. The overlay said "60 FPS NOT HOLDING" over a cap that was holding.
    @Test fun `readings taken while the Quick Access bar is open never start the note`() {
        val w = FpsHoldWatch()
        w.feed(60, 60f, 59f, 60f)
        for (f in listOf(88.8f, 102.3f, 110f, 120f, 111f, 98.2f, 104f, 90f, 95f, 85.3f)) assertNull(w.sample(60, f, barOpen = true))
        assertNull(w.feed(60, 85f, 59f, 60f))
    }

    @Test fun `fast readings before the bar opened do not add up with those after it closed`() {
        val w = FpsHoldWatch()
        w.feed(60, 90f, 90f, 90f)
        w.sample(60, 110f, barOpen = true)
        assertNull(w.feed(60, 90f, 90f, 90f))
    }

    @Test fun `a note that was already up stays while the bar is open - the bar's own line needs it`() {
        val w = FpsHoldWatch()
        w.feed(40, 60f, 60f, 60f, 60f, 60f, 60f)
        for (f in listOf<Float?>(60f, 40f, 40f, 40f, 40f, null, null, null, null, null, null)) {
            assertEquals(60, w.sample(40, f, barOpen = true))
        }
        assertNull("another target picked in the bar starts over", w.sample(60, 60f, barOpen = true))
    }

    @Test fun `a held cap says nothing`() {
        assertNull(FpsHoldWatch().feed(40, 40.6f, 39f, 40f, 41f, 40f, 40f, 40f, 42f))
        assertNull(FpsHoldWatch().feed(60, 60f, 62.5f, 60f, 63f, 60f, 60f, 61f, 60f))
    }

    @Test fun `a game too heavy to reach the target is not this note's business`() {
        assertNull(FpsHoldWatch().feed(60, 45f, 44f, 46f, 45f, 44f, 43f, 45f, 45f))
    }

    @Test fun `the note goes away once the game holds the target`() {
        val w = FpsHoldWatch()
        w.feed(40, 60f, 60f, 60f, 60f, 60f, 60f)
        assertEquals("one good second is not enough", 60, w.sample(40, 40f))
        assertNull(w.feed(40, 40f, 40f))
    }

    @Test fun `picking another target starts over at once`() {
        val w = FpsHoldWatch()
        w.feed(40, 60f, 60f, 60f, 60f, 60f, 60f)
        assertNull(w.sample(60, 60f))
    }

    @Test fun `a missing reading changes nothing`() {
        val w = FpsHoldWatch()
        w.feed(40, 60f, 60f, 60f, null, 60f, 60f)
        assertEquals(60, w.sample(40, 60f))
        assertEquals(60, w.sample(40, null))
    }

    @Test fun `no target means nothing to hold`() {
        assertNull(FpsHoldWatch().feed(0, 118f, 120f, 119f, 120f, 120f, 120f, 120f))
    }

    @Test fun `another game starts over at once`() {
        val w = FpsHoldWatch()
        repeat(6) { w.sample(40, 60f, game = "a") }
        assertEquals(60, w.sample(40, 60f, game = "a"))
        assertNull(w.sample(40, 60f, game = "b"))
    }

    @Test fun `a note does not outlive the picture - a still screen reports no fps at all`() {
        val w = FpsHoldWatch()
        w.feed(40, 60f, 60f, 60f, 60f, 60f, 60f)
        assertNull(w.feed(40, null, null, null, null, null))
    }

    // DroidDeck's app list on the AYANEO, 2026-12-21: 60 picked, the list drew at 120, and it is not a game.
    @Test fun `a container app speaks only while a game runs inside it`() {
        val deck = "com.droiddeck.launcher"
        assertFalse(FpsHoldWatch.speaksFor(deck, isHome = true, gameId = null, isGame = true, hasProfile = true))
        assertTrue(FpsHoldWatch.speaksFor(deck, isHome = true, gameId = "steam:1799840", isGame = true, hasProfile = true))
        assertFalse("not only as the home app", FpsHoldWatch.speaksFor(deck, isHome = false, gameId = null, isGame = true, hasProfile = true))
        assertFalse(FpsHoldWatch.speaksFor("app.gamenative", isHome = false, gameId = null, isGame = true, hasProfile = true))
        assertFalse(FpsHoldWatch.speaksFor("com.winlator", isHome = false, gameId = null, isGame = false, hasProfile = true))
    }

    @Test fun `an Android game speaks, and so does any app the user tuned`() {
        assertTrue(FpsHoldWatch.speaksFor("com.playdigious.loophero", isHome = false, gameId = null, isGame = true, hasProfile = false))
        assertTrue(FpsHoldWatch.speaksFor("org.dolphinemu.dolphinemu", isHome = false, gameId = null, isGame = false, hasProfile = true))
    }

    @Test fun `a browser under the global default says nothing`() {
        assertFalse(FpsHoldWatch.speaksFor("com.android.chrome", isHome = false, gameId = null, isGame = false, hasProfile = false))
    }
}
