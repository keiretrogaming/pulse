package com.kei.pulse.appwatch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The AYANEO in Power Saving, 2026-12-26: a game opened during a slow first round was never seen (`pkg=-` for 35 s). */
class ForegroundLooksTest {

    private val start = 1_800_000_000_000L
    private fun ForegroundLooks.sees(opened: Long, at: Long) = at - windowMs(at) <= opened

    @Test fun `a game opened during a slow round is seen in the next two looks`() {
        val looks = ForegroundLooks()
        repeat(5) { looks.windowMs(start + it * 1_000L) }
        val opened = start + 6_000 // the round that began at 4 s takes until 24 s
        assertTrue("first look after it", looks.sees(opened, at = start + 24_000))
        assertTrue("the look that confirms it", looks.sees(opened, at = start + 26_000))
    }

    @Test fun `two slow rounds in a row still confirm it`() {
        val looks = ForegroundLooks()
        repeat(3) { looks.windowMs(start + it * 1_000L) }
        val opened = start + 3_000
        assertTrue(looks.sees(opened, at = start + 20_000))
        assertTrue(looks.sees(opened, at = start + 38_000))
    }

    @Test fun `a game already in front when PULSE starts is seen, twice`() {
        val looks = ForegroundLooks()
        val opened = start - 3 * 60 * 60 * 1000L
        assertTrue(looks.sees(opened, at = start + 15_000))
        assertTrue(looks.sees(opened, at = start + 30_000))
    }

    @Test fun `with normal rounds the look-back is the usual ten seconds`() {
        val looks = ForegroundLooks()
        repeat(3) { looks.windowMs(start + it * 1_000L) }
        repeat(20) { assertEquals(ForegroundLooks.USUAL_MS, looks.windowMs(start + 3_000 + it * 1_000L)) }
    }

    @Test fun `a night asleep is not looked back over`() {
        val looks = ForegroundLooks()
        repeat(3) { looks.windowMs(start + it * 1_000L) }
        val woke = start + 8 * 60 * 60 * 1000L
        looks.screenOff(woke - 1_000)
        assertEquals(ForegroundLooks.USUAL_MS, looks.windowMs(woke))
        assertEquals(ForegroundLooks.USUAL_MS, looks.windowMs(woke + 1_000))
    }

    @Test fun `a clock set back or forward never gives a window outside its bounds`() {
        val looks = ForegroundLooks()
        for (now in listOf(start, start + 1_000, start - 5_000_000, start - 4_999_000, start + 900_000_000_000L)) {
            assertTrue(looks.windowMs(now) in ForegroundLooks.USUAL_MS..ForegroundLooks.LONGEST_MS)
        }
    }
}
