package com.kei.pulse.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GovSweepTest {
    @Test fun `parses governors, seconds and rounds`() {
        val c = GovSweep.parse("govs=walt,schedutil,performance sec=90 rounds=4")!!
        assertEquals(listOf("walt", "schedutil", "performance"), c.governors)
        assertEquals(90, c.slotSec)
        assertEquals(4, c.rounds)
    }

    @Test fun `names are lowercased and de-duplicated`() {
        assertEquals(listOf("walt", "performance"), GovSweep.parse("govs=WALT,performance,walt")!!.governors)
    }

    @Test fun `a comparison needs two governors`() {
        assertNull(GovSweep.parse(null))
        assertNull(GovSweep.parse("sec=90"))
        assertNull(GovSweep.parse("govs=walt"))
    }

    @Test fun `a name that could break out of the root shell command is dropped`() {
        // the governor is written with `echo <name> > scaling_governor` in a root shell
        val c = GovSweep.parse("govs=walt,performance;reboot,\$(id),../x,schedutil")!!
        assertEquals(listOf("walt", "schedutil"), c.governors)
        assertNull(GovSweep.parse("govs=walt;reboot,a`b`"))
    }

    @Test fun `seconds and rounds are clamped`() {
        val c = GovSweep.parse("govs=walt,performance sec=5 rounds=99")!!
        assertEquals(30, c.slotSec)
        assertEquals(8, c.rounds)
        val d = GovSweep.parse("govs=walt,performance")!!
        assertEquals(90, d.slotSec)
        assertEquals(2, d.rounds)
    }

    @Test fun `two governors run ABBA then BAAB`() {
        val run = GovSweep.Run("g", GovSweep.parse("govs=walt,performance rounds=4")!!, startMs = 0, restoreGovernor = "walt")
        assertEquals(listOf(0, 1, 1, 0, 1, 0, 0, 1), run.order)
    }

    @Test fun `with three governors every one runs in every position equally often`() {
        val run = GovSweep.Run("g", GovSweep.parse("govs=walt,schedutil,performance rounds=6")!!, 0, "walt")
        assertEquals(18, run.order.size)
        for (pos in 0 until 3) {
            val atPos = (0 until 6).map { r -> run.order[r * 3 + pos] }
            for (g in 0 until 3) assertEquals("governor $g at position $pos: $atPos", 2, atPos.count { it == g })
        }
    }

    @Test fun `slots advance with time and the run ends after the last one`() {
        val run = GovSweep.Run("g", GovSweep.parse("govs=walt,performance sec=90 rounds=2")!!, startMs = 1_000, restoreGovernor = "walt")
        assertEquals(0, run.slotAt(1_000))
        assertEquals("walt", run.governorAt(0))
        assertEquals(1, run.slotAt(91_000))
        assertEquals("performance", run.governorAt(1))
        assertEquals(3, run.slotAt(1_000 + 4 * 90_000 - 1))
        assertNull(run.slotAt(1_000 + 4 * 90_000))
    }

    @Test fun `governors the kernel doesn't offer are reported`() {
        val c = GovSweep.parse("govs=walt,schedutil,interactive")!!
        assertEquals(listOf("interactive"), GovSweep.missing(c, listOf("walt", "conservative", "powersave", "performance", "schedutil")))
        assertTrue(GovSweep.missing(c, listOf("walt", "schedutil", "interactive")).isEmpty())
    }
}
