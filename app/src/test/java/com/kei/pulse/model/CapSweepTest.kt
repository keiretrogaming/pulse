package com.kei.pulse.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CapSweepTest {
    @Test fun `parses steps, seconds and repetitions`() {
        val c = CapSweep.parse("steps=0:100,-100:100;0:68;0:35,-100:60 sec=45 reps=2")!!
        assertEquals(listOf(mapOf(0 to 100, -100 to 100), mapOf(0 to 68), mapOf(0 to 35, -100 to 60)), c.steps)
        assertEquals(45, c.stepSec)
        assertEquals(2, c.reps)
    }

    @Test fun `bad input is rejected or clamped, never trusted`() {
        assertNull(CapSweep.parse(null))
        assertNull(CapSweep.parse("sec=60"))
        assertNull(CapSweep.parse("steps=0:0;0:150;x:50")) // every pair out of range or unparseable
        val c = CapSweep.parse("steps=0:50 sec=5 reps=99")!!
        assertEquals(20, c.stepSec)
        assertEquals(6, c.reps)
    }

    @Test fun `odd repetitions run in reverse and the run ends after the last slot`() {
        val run = CapSweep.Run("g", CapSweep.parse("steps=0:100;0:68;0:35 sec=60 reps=2")!!, startMs = 1_000)
        assertEquals(listOf(0, 1, 2, 2, 1, 0), run.order)
        assertEquals(0, run.slotAt(1_000))
        assertEquals(1, run.slotAt(61_000))
        assertEquals("0:35", run.label(3))
        assertEquals(5, run.slotAt(1_000 + 5 * 60_000 + 59_999))
        assertNull(run.slotAt(1_000 + 6 * 60_000))
    }
}
