package com.kei.pulse.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * B1 (2026-11-21): fps is read — and TimeStats cleared — every ~1 s poll, but the controller steps every other poll,
 * so it saw only half the frames. [LateFrameWindow] collects EVERY poll's late count and hands the step the total,
 * normalized to the controller's 2 s window. A held (stale) sample, an unknown count and a repeated cached sample
 * (the reader returns the same object inside its 500 ms cadence) never count twice.
 */
class LateFrameWindowTest {

    private fun s(late: Int?, held: Boolean = false) = FpsReader.FpsSample(
        fps = 60f, frameTimeMs = 16.7f, onePercentLowFps = null, avgFps = 60f, recentFps = emptyList(),
        isHeld = held, lateFrames = late,
    )

    @Test fun `sums every poll between two steps and normalizes to two seconds`() {
        val w = LateFrameWindow()
        w.drain(0) // the session's first step opens the window
        w.offer(s(2), 1_000)
        w.offer(s(3), 2_000)
        assertEquals(5, w.drain(2_000))
        // a 3 s gap (a slow tick) is scaled down to 2 s, never reported as more lateness
        w.offer(s(6), 5_000)
        assertEquals(4, w.drain(5_000))
    }

    @Test fun `held, unknown and repeated samples never count`() {
        val w = LateFrameWindow()
        w.drain(0)
        val cached = s(4)
        w.offer(cached, 1_000)
        w.offer(cached, 1_400) // the reader's cadence cache returned the same sample object
        w.offer(s(9, held = true), 1_700)
        w.offer(s(null), 1_900)
        assertEquals(4, w.drain(2_000))
    }

    @Test fun `no known sample in the window is unknown, not zero`() {
        val w = LateFrameWindow()
        w.drain(0)
        w.offer(s(null), 1_000)
        w.offer(null, 1_500)
        w.offer(s(3, held = true), 1_800)
        assertNull(w.drain(2_000))
        // a clean window is a real zero
        w.offer(s(0), 3_000)
        assertEquals(0, w.drain(4_000))
    }

    @Test fun `the first window and a very short one use the nominal two seconds`() {
        val w = LateFrameWindow()
        w.offer(s(3), 500) // before any drain: no window start known
        assertEquals(3, w.drain(1_000))
        w.offer(s(2), 1_100)
        assertEquals("a 200 ms gap is not scaled up 10x", 2, w.drain(1_200))
    }

    @Test fun `reset drops the old session's frames`() {
        val w = LateFrameWindow()
        w.drain(0)
        w.offer(s(7), 1_000)
        w.reset()
        assertNull(w.drain(2_000))
    }
}
