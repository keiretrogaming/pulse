package com.kei.pulse.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PerAppConfigTest {

    private val panel120 = listOf(60, 120) // the real mode list of all three devices' main panels

    @Test
    fun `the target grid is derived from the panel — a 120 Hz panel paces 30-40-60-120`() {
        assertEquals(listOf(30, 40, 60, 120), PerAppConfig.fpsTargetsFor("CQ8725S", panel120))
        // …and it does NOT depend on the Android version. THE RP6 FIX: the same panel yields the same grid,
        // because a cap is vsync division (panelMax ÷ n) and both firmwares expose a per-app cap — only the
        // syntax differs. The old table gave the RP6 {60,90,120}, of which 90 was not even a panel mode.
        assertEquals(listOf(30, 40, 60, 120), PerAppConfig.fpsTargetsFor("QCS8550", panel120))
    }

    @Test
    fun `unknown hardware offers only real panel modes — nothing enforces a cap there`() {
        assertEquals(listOf(60, 120), PerAppConfig.fpsTargetsFor(null, panel120))
        assertFalse("no cap mechanism ⇒ 40 is unenforceable", 40 in PerAppConfig.fpsTargetsFor(null, panel120))
    }

    @Test
    fun `an unreadable panel falls back to the profile rows rather than an empty chip row`() {
        assertEquals(listOf(30, 40, 60, 120), PerAppConfig.fpsTargetsFor("CQ8725S"))
        assertTrue(PerAppConfig.fpsTargetsFor(null).isNotEmpty())
    }

    @Test
    fun `the Thor is bounded by its TILE, supplied through the rate list — not by an SoC clamp`() {
        // The old `DUAL_INTERNAL_FPS_TARGETS` 60-only clamp is gone: the Thor frame-caps correctly
        // (30/40/60 measured pacing on hardware) and its refresh path did NOT work when the vendor tile sat
        // above the target. The bound now arrives as the rate list itself, narrowed by
        // RefreshRatePlan.effectiveRates — so the SAME call gives the Thor the full grid at tile 120 and a
        // safe {30,60} at tile 60, with PULSE still never writing a global.
        val tileAt120 = RefreshRatePlan.effectiveRates(panel120, dualInternal = true, tileCeilingHz = 120)
        val tileAt60 = RefreshRatePlan.effectiveRates(panel120, dualInternal = true, tileCeilingHz = 60)
        assertEquals(listOf(30, 40, 60, 120), PerAppConfig.fpsTargetsFor("QCS8550", tileAt120))
        assertEquals(listOf(30, 60), PerAppConfig.fpsTargetsFor("QCS8550", tileAt60))
        // With the tile at 60, a saved 120 or 90 snaps down to a rate that can actually pace there.
        assertEquals(60, PerAppConfig.snapFpsTarget(120, PerAppConfig.fpsTargetsFor("QCS8550", tileAt60)))
        assertEquals(60, PerAppConfig.snapFpsTarget(90, PerAppConfig.fpsTargetsFor("QCS8550", tileAt60)))
        assertEquals(60, PerAppConfig.snapFpsTarget(0, PerAppConfig.fpsTargetsFor("QCS8550", tileAt60)))
        // An unreadable tile keeps the historical safe ceiling rather than assuming the panel max.
        val tileUnknown = RefreshRatePlan.effectiveRates(panel120, dualInternal = true, tileCeilingHz = null)
        assertEquals(listOf(30, 60), PerAppConfig.fpsTargetsFor("QCS8550", tileUnknown))
    }

    @Test
    fun `SoC matching tolerates case and whitespace`() {
        assertEquals(DeviceProfiles.ODIN3, DeviceProfiles.forSoc(" cq8725s "))
    }

    @Test
    fun `no device ever offers 45 or 90 on a 120 Hz panel — they register in SF and do not pace`() {
        for (soc in listOf("CQ8725S", "QCS8550", null)) {
            val grid = PerAppConfig.fpsTargetsFor(soc, panel120)
            assertFalse("45 on $soc", 45 in grid)
            assertFalse("90 on $soc", 90 in grid)
        }
    }

    @Test
    fun `snapFpsTarget maps stale or out-of-range values to a valid option`() {
        val grid = PerAppConfig.fpsTargetsFor("CQ8725S", panel120) // [30,40,60,120]
        // Legacy 50 → equidistant from 40 and 60 now that 40 is a real rate; `minByOrNull` keeps the first,
        // so the lower (safer, cooler) one wins. Before 40 entered the grid this snapped to 60.
        assertEquals(40, PerAppConfig.snapFpsTarget(50, grid))
        // 40 is now a REAL rate on a 120 Hz panel (measured 40.6 fps), so it passes through unchanged —
        // the old "40 floors to 30" was a panel-60 artifact, not an Odin firmware limit.
        assertEquals(40, PerAppConfig.snapFpsTarget(40, grid))
        // A saved 90 (never offered — 120/90 = 1.33) snaps to a rate that actually paces. It is equidistant
        // from 60 and 120; `minByOrNull` keeps the first, so the safer/lower one wins.
        assertEquals(60, PerAppConfig.snapFpsTarget(90, grid))
        // Likewise a legacy 45 can never survive as itself.
        assertFalse(45 in grid)
        assertTrue(PerAppConfig.snapFpsTarget(45, grid) in grid)
        // Legacy Max(0) → the highest concrete rate, not the lowest.
        assertEquals(120, PerAppConfig.snapFpsTarget(0, grid))
        // A 120 Hz value carried onto a 60 Hz panel → nearest valid rate there.
        assertEquals(60, PerAppConfig.snapFpsTarget(120, listOf(30, 60)))
        // A valid value passes through unchanged.
        assertEquals(60, PerAppConfig.snapFpsTarget(60, grid))
    }

    @Test
    fun `idle draw samples are frozen out of the per-app peak and average`() {
        // Settle on a real ~7 W gameplay draw (peak rise-limits up over a few samples).
        var c = PerAppConfig("g")
        repeat(30) { c = c.foldMeasuredDraw(7f, active = true) }
        assertEquals(7f, c.measuredPeakW, 0.01f)
        assertEquals(7f, c.measuredAvgW, 0.1f)
        // A long idle/paused stretch at ~0.5 W must NOT drag either figure — the bug that made a 7 W game
        // read as ≈13 h of runtime.
        repeat(200) { c = c.foldMeasuredDraw(0.5f, active = false) }
        assertEquals("idle avg frozen out", 7f, c.measuredAvgW, 0.1f)
        assertEquals("idle peak frozen out", 7f, c.measuredPeakW, 0.01f)
    }

    @Test
    fun `the average reflects active play even with idle interleaved`() {
        var c = PerAppConfig("g")
        // Alternate real play (7 W) with idle/paused (0.5 W); only the play samples count. The old naive EMA
        // averaged both toward ~3.75 W and doubled the runtime estimate.
        repeat(100) {
            c = c.foldMeasuredDraw(7f, active = true)
            c = c.foldMeasuredDraw(0.5f, active = false)
        }
        assertEquals("avg ignores interleaved idle", 7f, c.measuredAvgW, 0.2f)
    }

    @Test
    fun `a single current_now spike cannot bake in a false peak`() {
        var c = PerAppConfig("g")
        repeat(20) { c = c.foldMeasuredDraw(7f, active = true) } // settle peak at 7
        val before = c.measuredPeakW
        c = c.foldMeasuredDraw(20f, active = true) // one noisy current_now reading
        assertTrue("peak rose by at most the rise limit", c.measuredPeakW <= before + PerAppConfig.PEAK_RISE_W + 1e-3f)
        assertTrue("didn't jump to the spike", c.measuredPeakW < 9f)
    }
}
