package com.kei.pulse.model

import com.kei.pulse.appwatch.PretendOdin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The AYANEO's prime cores ran at their limit all the time (2026-12-29, Queen's Domain, 60 fps): 12.9 W unlimited, 10.7 at
 * 3.07 GHz, 10.1 at 2.65, every step still 60 fps. Start near 3.1 GHz, go lower while frames are on time, give clock back
 * when they are not. One [step] is 2 s of play.
 */
class PrimeLimiterTest {

    private val top = 4_320_000
    private val start = 3_072_000
    private val floor = 2_649_600
    private val limiter = PrimeLimiter(PretendOdin.PRIME_STEPS, startPercent = 71, floorPercent = 61)

    private fun play(
        steps: Int = 1, fps: Float? = 60f, late: Int? = 0, busy: Int? = 55, gpu: Int? = 75, clock: Int? = null, target: Int = 60,
        hot: Boolean = false, quiet: Boolean = true, held: Boolean = false, parked: Boolean = false,
    ) = (1..steps).map {
        limiter.step(PrimeLimiter.Input(fps, held, target, late, busy, clock ?: limiter.limitKhz ?: top, gpu, hot, quiet, parked))
        limiter.limitKhz
    }

    private fun playUntil(khz: Int) {
        repeat(100) { if (limiter.limitKhz != khz) play() }
        assertEquals("never got there", khz, limiter.limitKhz)
    }

    private fun settleAtTheFloor() {
        play(60)
        assertEquals(floor, limiter.limitKhz)
    }

    @Test fun `the first 20 seconds, while a game loads, have no limit`() = assertTrue(play(9).all { it == null })

    @Test fun `then it starts near 3_1 GHz and goes no lower than the lowest speed that was measured`() {
        val seen = play(120).filterNotNull()
        assertEquals(start, seen.first())
        assertEquals("every step on the way down", listOf(start, 2_841_600, floor), seen.distinct())
        assertEquals(floor, seen.last())
    }

    @Test fun `late frames right after a step down take that step back`() {
        play(9)
        playUntil(2_841_600)
        play(late = 5)
        assertEquals(start, limiter.limitKhz)
        assertTrue("not tried again within a minute", play(28).all { it == start })
        assertTrue("tried again later", play(20).any { it == 2_841_600 })
    }

    @Test fun `frames that keep coming late give clock back, and more if that was not enough`() {
        settleAtTheFloor()
        val seen = play(8, late = 6)
        assertTrue("raised: $seen", seen.any { it != null && it > floor })
        assertNull("still late: no limit at all: $seen", seen.last())
    }

    @Test fun `a fight that starves the prime cores gets the whole clock at the first slow reading`() {
        settleAtTheFloor()
        assertNull(play(fps = 44f, busy = 100).last())
    }

    @Test fun `a game that would choke at the first speed starts higher, or not at all`() {
        assertEquals(3_801_600, play(10, busy = 69).last())
        val other = PrimeLimiter(PretendOdin.PRIME_STEPS, 71, 61)
        repeat(100) { other.step(PrimeLimiter.Input(60f, false, 60, 0, 78, top, 75, false, true, false)) }
        assertNull(other.limitKhz)
    }

    @Test fun `one hitch is not a reason to raise`() {
        settleAtTheFloor()
        play(late = 6)
        assertTrue(play(10).all { it == floor })
    }

    @Test fun `prime cores working flat out get clock before frames are late`() {
        settleAtTheFloor()
        play(busy = 92)
        assertTrue(limiter.limitKhz!! > floor)
        play(3, busy = 92)
        assertNull(limiter.limitKhz)
    }

    @Test fun `a game that falls under its target gets the whole clock at once, and keeps it if that helped`() {
        settleAtTheFloor()
        val seen = play(3, fps = 48f)
        assertNull("$seen", seen.last())
        assertTrue("kept while they are that busy", play(20, fps = 60f, busy = 78).all { it == null })
        assertEquals("only what they need after that", 3_801_600, play(20, fps = 60f, busy = 69).first { it != null })
    }

    @Test fun `a game that stays slow with the whole clock goes back to the limit`() {
        settleAtTheFloor() // its own 40 fps, say: the prime cores are not what holds it back
        val seen = play(12, fps = 40f)
        assertTrue("tried without a limit: $seen", null in seen)
        assertEquals("back: $seen", floor, seen.last())
        assertTrue("and left there for a minute", play(25, fps = 40f).all { it == floor })
    }

    @Test fun `after a slow stretch it could not help, a fight that needs the clock still gets it at once`() {
        settleAtTheFloor()
        play(150, fps = 40f)
        assertNull(play(2, fps = 44f, busy = 85).last())
    }

    @Test fun `after a slow stretch it could not help, late frames in the next scene count again`() {
        settleAtTheFloor()
        play(150, fps = 40f)
        play(5)
        val before = limiter.limitKhz!!
        val seen = play(4, late = 5)
        assertTrue("$seen", seen.any { it == null || it > before })
    }

    @Test fun `a few late frames in every reading add up`() {
        settleAtTheFloor()
        val seen = play(12, late = 2)
        assertTrue("60 late frames a minute and no more clock: $seen", seen.any { it == null || it > floor })
    }

    @Test fun `a game held back by the GPU is limited too, from the start`() {
        val seen = play(60, fps = 45f, gpu = 97)
        assertEquals(start, seen.last())
        assertTrue("never opened for it: $seen", seen.dropWhile { it == null }.all { it == start })
    }

    @Test fun `heat blocks a raise`() {
        settleAtTheFloor()
        assertTrue(play(10, late = 6, hot = true).all { it == floor })
    }

    @Test fun `a loading screen that draws nothing gets the whole clock, the limit is back afterwards`() {
        settleAtTheFloor()
        assertEquals("one missed reading changes nothing", floor, play(fps = null).last())
        assertNull(play(2, fps = null).last())
        assertTrue(play(9).all { it == null })
        assertEquals(floor, play(2).last())
    }

    @Test fun `no fps target means no limit`() {
        settleAtTheFloor()
        assertNull(play(target = 0).last())
    }

    @Test fun `without a count of late frames it stays where it starts`() = assertEquals(start, play(100, late = null).last())

    @Test fun `it does not step down while AutoTDP is trying something itself`() {
        play(9)
        playUntil(start)
        play(4)
        assertTrue(play(20, quiet = false).all { it == start })
    }

    @Test fun `a frozen reading or parked cores change nothing`() {
        settleAtTheFloor()
        assertTrue(play(10, fps = 20f, late = 9, held = true).all { it == floor })
        assertTrue(play(10, fps = 20f, late = 9, parked = true).all { it == floor })
    }

    /** Android had the cores at 3.28 GHz for heat when the limit was off: the way down starts there, not at 4.32. */
    @Test fun `the way back down starts at the speed the cores really run at`() {
        settleAtTheFloor()
        play(8, late = 6)
        assertNull(limiter.limitKhz)
        val seen = play(80, clock = 3_283_200).filterNotNull()
        assertEquals(start, seen.first())
    }

    /** Each time a lower speed proves too low the next try waits longer, so a game on the edge is not poked all evening. */
    @Test fun `a game that needs a little more is tried ever more rarely`() {
        play(9)
        var tries = 0
        var before: Int? = null
        repeat(1800) { // an hour
            play(late = if ((limiter.limitKhz ?: top) < start) 5 else 0)
            if (limiter.limitKhz == 2_841_600 && before != 2_841_600) tries++
            before = limiter.limitKhz
        }
        assertTrue("$tries tries in an hour", tries in 2..12)
        assertEquals(start, limiter.limitKhz)
    }

    @Test fun `a chip whose steps are unknown is left alone`() {
        val two = PrimeLimiter(listOf(300_000, top), 71, 61)
        repeat(100) { two.step(PrimeLimiter.Input(60f, false, 60, 0, 60, top, 75, false, true, false)) }
        assertNull(two.limitKhz)
        assertNotNull(limiter.also { play(40) }.limitKhz)
    }
}
