package com.kei.pulse.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The reusable edge-detection core of the self-diagnostics engine (port of the Desktop black box's
 * Debounced / Lingering / edge-diff primitives). Every rule composes these, so their exact counting
 * semantics are pinned here: blip-immunity (Debouncer), episode-smoothing (Linger), and the
 * "exactly one transition event" contract (EdgeDetector) that keeps anomalies from spamming per-tick.
 */
class DiagnosticsPrimitivesTest {

    // ── Debouncer: N consecutive trues to activate; any false resets ──

    @Test
    fun debouncerRequiresThresholdConsecutiveTruesToActivate() {
        val d = Debouncer(threshold = 3)
        assertFalse(d.update(true))  // streak 1
        assertFalse(d.update(true))  // streak 2
        assertTrue(d.update(true))   // streak 3 → active
    }

    @Test
    fun debouncerResetsStreakOnAnyFalse() {
        val d = Debouncer(threshold = 3)
        d.update(true); d.update(true)
        assertFalse(d.update(false)) // reset
        assertFalse(d.update(true))  // streak 1 again
        assertFalse(d.update(true))  // streak 2
        assertTrue(d.update(true))   // streak 3 → active
    }

    @Test
    fun debouncerStaysActiveWhileConditionHolds() {
        val d = Debouncer(threshold = 2)
        d.update(true)
        assertTrue(d.update(true))   // active
        assertTrue(d.update(true))   // stays active
    }

    // ── Linger: active for `window` ticks after the last occurrence ──

    @Test
    fun lingerStaysActiveForWindowTicksAfterOccurrence() {
        val l = Linger(window = 2)
        assertTrue(l.update(true))   // occurrence
        assertTrue(l.update(false))  // linger 1
        assertTrue(l.update(false))  // linger 2
        assertFalse(l.update(false)) // window exhausted
    }

    @Test
    fun lingerReArmsOnReoccurrence() {
        val l = Linger(window = 2)
        l.update(true)
        l.update(false)
        assertTrue(l.update(true))   // re-arm
        assertTrue(l.update(false))  // linger 1 of the new window
        assertTrue(l.update(false))  // linger 2
        assertFalse(l.update(false))
    }

    // ── EdgeDetector: one event per transition, silent while steady ──

    @Test
    fun edgeRisingOnFalseToTrue() {
        assertEquals(DiagEdge.RISING, EdgeDetector().update(true))
    }

    @Test
    fun edgeFallingOnTrueToFalse() {
        val e = EdgeDetector()
        e.update(true)
        assertEquals(DiagEdge.FALLING, e.update(false))
    }

    @Test
    fun edgeNullWhileSteady() {
        val e = EdgeDetector()
        assertNull(e.update(false))  // steady off from the start
        assertEquals(DiagEdge.RISING, e.update(true))
        assertNull(e.update(true))   // steady on — no repeat
    }

    // ── SlidingWindowCounter: count of events in the trailing `window` ticks (Desktop state-flap shape) ──

    @Test
    fun slidingWindowCountsEventsInTrailingWindow() {
        val c = SlidingWindowCounter(window = 3)
        assertEquals(1, c.update(true))
        assertEquals(2, c.update(true))
        assertEquals(2, c.update(false)) // window = [t0,t1,t2] = T,T,F
        assertEquals(2, c.update(true))  // window = [t1,t2,t3] = T,F,T (t0 evicted)
        assertEquals(1, c.update(false)) // window = [t2,t3,t4] = F,T,F (t1 evicted)
    }

    @Test
    fun slidingWindowEvictsEventsPastTheWindow() {
        val c = SlidingWindowCounter(window = 2)
        assertEquals(1, c.update(true))
        assertEquals(2, c.update(true))
        assertEquals(1, c.update(false)) // t0 evicted → [t1,t2] = T,F
        assertEquals(0, c.update(false)) // t1 evicted → [t2,t3] = F,F
    }

    @Test
    fun slidingWindowClearDropsEveryCountedEvent() {
        val c = SlidingWindowCounter(window = 5)
        c.update(true); c.update(true); c.update(true)
        c.clear()
        assertEquals(0, c.update(false)) // window reads empty after the clear
        assertEquals(1, c.update(true))  // and the ring keeps counting normally
        assertEquals(2, c.update(true))
    }
}
