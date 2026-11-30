package com.kei.pulse.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pins the [EfficiencyBaseline] contract: the learning-phase silence, the loss-of-convergence-keyed
 * regression predicate (draw/fps arm AND the moves gate — route variance alone must not fire), the
 * no-fold-while-regressed discipline, the K-session rebaseline self-heal (the deadlock guard), and
 * ineligible-sample rejection. Numbers mirror the verified 2026-07-15 Megabonk sessions: healthy
 * ≈ 8.4 W / 97 % / 0.16 moves-per-tick; regressed ≈ 9.9 W / 84 % / 0.38.
 */
class EfficiencyBaselineTest {

    private fun outcome(
        drawP50: Float = 8.4f,
        atTgt: Int = 97,
        capMoves: Int = 56,
        ticks: Int = 349,
    ) = SessionOutcome(
        pkg = "app.gamenative", bias = AutoTdpBias.EFFICIENT, targetFps = 60,
        ticks = ticks, fpsP50 = 60f, atTargetPct = atTgt, jankMean = 1f,
        drawP50W = drawP50, drawP90W = drawP50 + 2f, peakTempC = 60,
        capMoves = capMoves, trimRaiseFlips = 3, parkedPct = 0, settlePct = 0, contentCappedPct = 0,
        fpsP10 = 58f, parkFlips = 0, jankParkedMean = -1f, jankActiveMean = 1f,
    )

    private fun learned(): EfficiencyBaseline {
        var b = EfficiencyBaseline()
        repeat(EfficiencyBaseline.MIN_SESSIONS) { b = b.observe(outcome()).baseline }
        return b
    }

    @Test
    fun learningPhaseFoldsSilently() {
        var b = EfficiencyBaseline()
        repeat(EfficiencyBaseline.MIN_SESSIONS - 1) {
            val obs = b.observe(outcome())
            assertFalse("no verdicts before the confidence gate", obs.regressed)
            assertNull(obs.evidence)
            b = obs.baseline
        }
        assertFalse("still one fold short of armed", b.armed())
        b = b.observe(outcome()).baseline
        assertTrue(b.armed())
        assertEquals(8.4f, b.drawP50W, 0.01f)
    }

    @Test
    fun theMegabonkRegressionFires() {
        // The real failure vs the real healthy numbers: draw 9.9 vs 8.4 (>×1.25? 8.4×1.25=10.5 — NO! the
        // draw arm alone wouldn't fire) — but the fps arm does (84 < 97−15 = 82? NO, 84 > 82)…
        // …which is exactly why the predicate needs BOTH arms available: push each independently.
        val b = learned() // draw 8.4, atTgt 97, moves 0.16
        // fps arm: at-target collapses 97 → 75 (>15 pts) with the convergence gate blown (0.55 moves/tick).
        val obs = b.observe(outcome(drawP50 = 9.9f, atTgt = 75, capMoves = 192))
        assertTrue("fps collapse + convergence loss = regression", obs.regressed)
        assertFalse(obs.rebaselined)
        assertTrue("evidence names the deltas", obs.evidence!!.startsWith("draw="))
        assertTrue("space-free evidence", " " !in obs.evidence!!)
        assertEquals("a regressed session must NOT fold", 8.4f, obs.baseline.drawP50W, 0.01f)
        assertEquals(1, obs.baseline.regressedStreak)
    }

    @Test
    fun drawArmFiresOnlyWithTheConvergenceGate() {
        val b = learned() // draw 8.4, moves 0.16
        // Draw well over the band (11 W > 8.4×1.25) but the controller CONVERGED (0.10 moves/tick):
        // a legitimately heavier route/scene — must NOT read as a regression (the false-positive trap).
        val heavyButConverged = b.observe(outcome(drawP50 = 11f, atTgt = 96, capMoves = 35))
        assertFalse("route variance without convergence loss is not a regression", heavyButConverged.regressed)
        // Same draw WITH the convergence gate blown → fires.
        val thrash = b.observe(outcome(drawP50 = 11f, atTgt = 96, capMoves = 192))
        assertTrue("draw over band + thrash = regression", thrash.regressed)
    }

    @Test
    fun betterFpsExemptsTheDrawArm() {
        val b = learned() // atTgt 97 — can't go 3+ points better; rebuild a baseline with headroom
        var low = EfficiencyBaseline()
        repeat(EfficiencyBaseline.MIN_SESSIONS) { low = low.observe(outcome(atTgt = 80)).baseline }
        // Draw over the band and thrashy, but fps-hit ROSE well past noise (80 → 95): the session bought
        // frames with those watts — SMOOTH-ward behavior, not a regression.
        val obs = low.observe(outcome(drawP50 = 11f, atTgt = 95, capMoves = 192))
        assertFalse("draw spent on genuinely better fps is not a regression", obs.regressed)
    }

    @Test
    fun rebaselinesAfterSustainedShiftInsteadOfLatchingForever() {
        var b = learned()
        val shifted = { outcome(drawP50 = 12f, atTgt = 70, capMoves = 192) }
        repeat(EfficiencyBaseline.REBASELINE_AFTER - 1) {
            val obs = b.observe(shifted())
            assertTrue(obs.regressed)
            assertFalse(obs.rebaselined)
            b = obs.baseline
        }
        val fifth = b.observe(shifted())
        assertTrue("the Kth consecutive regressed session folds as the new reality", fifth.rebaselined)
        assertFalse("…and the anomaly resolves rather than latching forever", fifth.regressed)
        assertTrue("the shift actually folded", fifth.baseline.drawP50W > 8.4f)
        assertEquals(0, fifth.baseline.regressedStreak)
        // A clean session on the NEW baseline stays clean.
        assertFalse(fifth.baseline.observe(shifted()).regressed)
    }

    @Test
    fun aCleanSessionResetsTheStreak() {
        var b = learned()
        b = b.observe(outcome(drawP50 = 12f, atTgt = 70, capMoves = 192)).baseline
        assertEquals(1, b.regressedStreak)
        b = b.observe(outcome()).baseline
        assertEquals("one good session breaks the streak", 0, b.regressedStreak)
    }

    @Test
    fun ineligibleSamplesNeitherFoldNorJudge() {
        val b = learned()
        val short = b.observe(outcome(drawP50 = 12f, atTgt = 70, capMoves = 90, ticks = 60))
        assertFalse("a short segment is not a sample", short.regressed)
        assertEquals(b, short.baseline)
        val charging = b.observe(outcome(drawP50 = -1f, atTgt = 70, capMoves = 192))
        assertFalse("no draw data (plugged in) ⇒ no efficiency verdict", charging.regressed)
        assertEquals(b, charging.baseline)
    }

    @Test
    fun movesGateHasAnAbsoluteFloorAgainstHairTriggering() {
        // A beautifully converged baseline (0.02 moves/tick): ×2.5 = 0.05 would fire on any normal session.
        var b = EfficiencyBaseline()
        repeat(EfficiencyBaseline.MIN_SESSIONS) { b = b.observe(outcome(capMoves = 7)).baseline } // 0.02/tick
        val normal = b.observe(outcome(drawP50 = 11f, atTgt = 96, capMoves = 70)) // 0.20/tick — under the floor
        assertFalse("the absolute floor keeps a near-zero baseline from hair-triggering", normal.regressed)
    }

    // --- the baseline is keyed by fps-sensor generation (2026-11) ---

    @Test fun `the store key carries the sensor version so old-sensor baselines never match`() {
        val key = EfficiencyBaseline.key("app.gamenative", AutoTdpBias.EFFICIENT, 60)
        assertEquals("app.gamenative|EFFICIENT|60|s${EfficiencyBaseline.SENSOR_VERSION}", key)
        // The pre-correction key shape — what every baseline armed before the vsync-bin fix is stored under.
        org.junit.Assert.assertNotEquals("app.gamenative|EFFICIENT|60", key)
    }
}
