package com.kei.pulse.model

import com.kei.pulse.model.ThermalBudget.Heat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * THERMAL_BUDGET (2026-11-24): the bias watt limit enforced the way laptop chips enforce theirs (Intel PL1/PL2/Tau,
 * AMD STAPM) — on a SLOW average of the draw, with a burst allowance while that average is under the limit — plus an
 * IPA-style heat cut that lowers the budget while Android says the device is (or is about to be) critically hot.
 * Portal, Queen's heavy city (80 % render, true-stock A/B): a soft 11 W target let a 17 W scene heat-soak to CRITICAL
 * 70 % of the time, where the fan floor ran 100 % and the leakage added watts (17.05 W vs stock 16.41 W).
 */
class ThermalBudgetTest {

    @Test fun `the slow average follows the draw over about 45 seconds, not one tick`() {
        val b = ThermalBudget()
        b.update(10f, Heat.HOLD, 11f)
        assertEquals(10f, b.slowW, 0.001f)
        b.update(20f, Heat.HOLD, 11f)
        assertTrue("one 2 s tick moves it a little (${b.slowW})", b.slowW in 10.1f..11.5f)
        repeat(21) { b.update(20f, Heat.HOLD, 11f) } // ~45 s of 20 W
        assertTrue("one time constant in: ~63 % of the way (${b.slowW})", b.slowW in 15.5f..17.2f)
    }

    @Test fun `bursts are allowed while the slow average is under the budget, the budget holds once it reaches it`() {
        val b = ThermalBudget()
        b.update(9f, Heat.HOLD, 11f)
        assertEquals("under budget: the burst limit (PL2)", 11f * ThermalBudget.BURST_FRAC, b.limitW(11f), 0.001f)
        repeat(60) { b.update(14f, Heat.HOLD, 11f) }
        assertTrue("sustained overload: the slow average is over the budget (${b.slowW})", b.slowW > 11f)
        assertEquals("then the budget itself (PL1)", 11f, b.limitW(11f), 0.001f)
    }

    @Test fun `no reading on the charger means no limit`() {
        val b = ThermalBudget()
        b.update(12f, Heat.HOLD, 11f)
        b.update(null, Heat.HOLD, 11f)
        assertEquals(-1f, b.slowW, 0f)
        assertEquals(-1f, b.limitW(11f), 0f)
        b.update(0f, Heat.HOLD, 11f)
        assertEquals(-1f, b.limitW(11f), 0f)
    }

    @Test fun `heat cuts the budget up to a quarter, holds it, and gives it back more slowly than it took it`() {
        val b = ThermalBudget()
        repeat(5) { b.update(11f, Heat.HOT, 11f) }
        val after5 = b.thermalCutW
        assertTrue("it cuts ($after5)", after5 > 0f)
        repeat(200) { b.update(11f, Heat.HOT, 11f) }
        assertEquals("never more than a quarter of the bias limit", 11f * ThermalBudget.MAX_CUT_FRAC, b.thermalCutW, 0.001f)
        assertEquals(11f * (1 - ThermalBudget.MAX_CUT_FRAC), b.budgetW(11f), 0.001f)
        val held = b.thermalCutW
        repeat(ThermalBudget.RELEASE_DWELL_TICKS) { b.update(11f, Heat.HOLD, 11f) }
        assertEquals("HOLD keeps the cut", held, b.thermalCutW, 0f)
        b.update(11f, Heat.COOL, 11f)
        val giveBack = held - b.thermalCutW
        assertTrue("COOL gives it back ($giveBack)", giveBack > 0f)
        assertTrue("…more slowly than HOT took it", giveBack < after5 / 5)
        // straight after the heat it waits: the 100 % fan floor cools the chip for a moment, and giving the watts back then
        // climbs straight back into CRITICAL
        b.update(11f, Heat.HOT, 11f)
        val afterHeat = b.thermalCutW
        repeat(ThermalBudget.RELEASE_DWELL_TICKS - 1) { b.update(11f, Heat.COOL, 11f) }
        assertEquals("no give-back for ~30 s after the heat", afterHeat, b.thermalCutW, 0f)
        b.update(11f, Heat.COOL, 11f)
        assertTrue("then it gives back", b.thermalCutW < afterHeat)
        repeat(500) { b.update(11f, Heat.COOL, 11f) }
        assertEquals(0f, b.thermalCutW, 0f)
        assertEquals(11f, b.budgetW(11f), 0f)
    }

    @Test fun `the heat class comes from Android's own view - critical or a forecast past severe is hot`() {
        assertEquals(Heat.HOT, ThermalBudget.heat(androidStatus = 4, headroom = null))
        assertEquals(Heat.HOT, ThermalBudget.heat(androidStatus = 5, headroom = 0.5f))
        assertEquals("a forecast past every steady severe is heading for critical", Heat.HOT, ThermalBudget.heat(androidStatus = 2, headroom = 1.36f))
        // the setpoint is the edge of CRITICAL (IPA-style), not "cool": SEVERE with no hot forecast gives watts back slowly,
        // so the budget hovers just under CRITICAL instead of ratcheting down for good (sim: Smooth fell to 42 % at target)
        assertEquals("severe, no forecast: give back", Heat.COOL, ThermalBudget.heat(androidStatus = 3, headroom = null))
        assertEquals("severe, forecast under severe: give back", Heat.COOL, ThermalBudget.heat(androidStatus = 3, headroom = 0.95f))
        // Odin field (2026-11-24, Queen's heavy city, every AutoTDP tick): SEVERE held for minutes at 1.05-1.31 and never
        // reached CRITICAL — the provisional 1.1 cut the budget to its 25 % floor (8.3 W) for nothing
        assertEquals("the Odin's lower steady severe (1.12) gives back", Heat.COOL, ThermalBudget.heat(androidStatus = 3, headroom = 1.12f))
        assertEquals("the Odin's upper steady severe (1.28) holds, never cuts", Heat.HOLD, ThermalBudget.heat(androidStatus = 3, headroom = 1.28f))
        assertEquals("the top steady-severe reading (1.31) never cuts", Heat.HOLD, ThermalBudget.heat(androidStatus = 3, headroom = 1.31f))
        assertEquals("the upper half of severe holds", Heat.HOLD, ThermalBudget.heat(androidStatus = 3, headroom = 1.2f))
        assertEquals(Heat.COOL, ThermalBudget.heat(androidStatus = 2, headroom = null))
        assertEquals(Heat.COOL, ThermalBudget.heat(androidStatus = 0, headroom = 0.4f))
        assertEquals("NaN = unsupported = no forecast", Heat.COOL, ThermalBudget.heat(androidStatus = 1, headroom = Float.NaN))
    }

    @Test fun `reset forgets the session`() {
        val b = ThermalBudget()
        repeat(30) { b.update(15f, Heat.HOT, 11f) }
        b.reset()
        assertEquals(-1f, b.slowW, 0f)
        assertEquals(0f, b.thermalCutW, 0f)
    }
}
