package com.kei.pulse.model

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The COVERAGE MATRIX — the platinum acceptance test. For each documented historical PULSE bug class, it
 * drives the canonical scenario through the real [SelfDiagnostics] engine and asserts **exactly one** rule
 * fires: the right one, and no others (no cross-talk). This is what turns "we hope the black box catches
 * everything" into a factual, regression-guarded list — silence a rule and this fails; make a rule
 * trigger-happy (cross-fire) and this fails.
 *
 * COVERED here (a bug class → the rule that catches it):
 *   overheating heavy game            → thermal-storm
 *   controller can't settle           → autotdp-oscillation
 *   dead controls / parked-core strand→ stranded-park
 *   user config silently wiped        → store-corrupt
 *   audible fan-mode bounce           → fan-oscillation
 *   vendor perflock stomps the cap    → cap-not-biting
 *   fan stranded in manual (mode 6)   → fan-strand
 *   PServer lost / root failing       → root-failure
 *   QA combo producer died            → combo-wedge
 *   game-exit restore didn't land     → restore-miss (the #1 state-restoration bug class)
 *   game strangled by PULSE's own caps→ playability-collapse (the work-bound-settle class, 2026-07-15)
 *   settle latch stuck without cause  → settle-stuck (the latch-deadlock shape)
 *   prime park/unpark thrash          → park-flap
 *   prior process vanished            → PRIOR-EXIT (see ExitForensicsTest — a startup one-shot, not a tick rule)
 *
 * NOT YET COVERED by the in-app engine (intentionally host-side or future work — kept honest here so the
 * gap is visible, not hidden):
 *   refresh invalid-mode / Screen-2   → host-side grep in pulse-diagnose (framework `E/DisplayDevice` line,
 *                                       not a PULSE tag); the rrReq-vs-rrApplied in-app rule is future work.
 *   sleep-gate leak                   → host-side check in pulse-diagnose (activity after a screen-off edge).
 *   watcher-should-run-but-down       → host-side (a running watcher can't self-report its own death;
 *                                       pulse-diagnose flags a watcher-silence gap).
 *   Thor Screen-2 SecondaryHome misread→ a foreground-read bug, not a diagnostics class.
 */
class DiagnosticsCoverageTest {

    private val ctx = DiagDeviceContext(dualPanel = true, comboEnabled = true, customFanCapable = true)

    // NOTE: healthy's caps min (35) is BELOW SelfDiagnostics.CAPS_LOW_PCT — capsHeldLow is true on every
    // scenario here (an EFFICIENT session normally holds deep caps). Only the fps/jank conjuncts keep
    // playability-collapse silent; don't lower healthy's fps below 0.6*tgt without revisiting cross-fire.
    private val healthy = DiagnosticsSnapshot(
        pkg = "app.gamenative", neutral = false, mode = "AutoTDP", autoOn = true,
        tgt = 60, fps = 59.5f, jank = 1, act = "HOLD", bn = "GPU", parked = false, walled = false,
        stalled = 0, caps = "0:35,6:70,-100:45", capRead = "-",
        cT = 50, gT = 48, drawW = 6.5f,
        cpuB = 20, cpuPk = 60, gpuB = 80, gpuMhz = 500, gcap = 600,
        fanMode = 6, fanManaged = true, fanCustom = true, fanDuty = 25,
        rrReq = -1, rrApplied = -1, dualPanel = true,
        combo = true, rgb = "Battery", screenOn = true, storeOk = true,
    )

    /** Drive [ticks] cycles and return the set of rules that raised an ANOMALY (ignores RESOLVED). */
    private fun rulesFired(
        snap: (Int) -> DiagnosticsSnapshot,
        live: (Int) -> DiagLive = { DiagLive() },
        ticks: Int = 14,
    ): Set<String> {
        val engine = SelfDiagnostics(ctx)
        val fired = mutableSetOf<String>()
        repeat(ticks) { i ->
            engine.tick(snap(i), live(i), i.toLong()).filterNot { it.resolved }.forEach { fired += it.rule }
        }
        return fired
    }

    @Test
    fun healthySessionTripsNothing() {
        assertEquals(emptySet<String>(), rulesFired({ healthy }))
    }

    @Test
    fun overheatingHeavyGameTripsOnlyThermalStorm() {
        assertEquals(setOf("thermal-storm"), rulesFired({ healthy.copy(cT = 92) }))
    }

    @Test
    fun controllerCantSettleTripsOnlyOscillation() {
        val acts = listOf("TRIM", "RAISE")
        assertEquals(setOf("autotdp-oscillation"), rulesFired({ i -> healthy.copy(act = acts[i % 2]) }))
    }

    @Test
    fun deadControlsParkStrandTripsOnlyStrandedPark() {
        assertEquals(setOf("stranded-park"), rulesFired({ healthy.copy(parked = true, fps = -1f) }))
    }

    @Test
    fun configWipedTripsOnlyStoreCorrupt() {
        assertEquals(setOf("store-corrupt"), rulesFired({ healthy.copy(storeOk = false) }))
    }

    @Test
    fun audibleFanBounceTripsOnlyFanOscillation() {
        val modes = listOf(1, 4)
        assertEquals(setOf("fan-oscillation"), rulesFired({ i -> healthy.copy(fanMode = modes[i % 2]) }))
    }

    @Test
    fun vendorStompedCapTripsOnlyCapNotBiting() {
        assertEquals(
            setOf("cap-not-biting"),
            rulesFired({ healthy }, { DiagLive(capStomp = true, capStompEvidence = "6:want40,got98") }),
        )
    }

    @Test
    fun strandedFanMode6TripsOnlyFanStrand() {
        assertEquals(
            setOf("fan-strand"),
            rulesFired({ healthy }, { DiagLive(fanStrand = true, fanStrandEvidence = "mode=6,custom=false") }),
        )
    }

    @Test
    fun pserverDownTripsOnlyRootFailure() {
        assertEquals(
            setOf("root-failure"),
            rulesFired({ healthy }, { DiagLive(rootFail = true, rootFailCount = 12) }),
        )
    }

    @Test
    fun comboProducerDiedTripsOnlyComboWedge() {
        assertEquals(setOf("combo-wedge"), rulesFired({ healthy }, { DiagLive(comboWedge = true) }))
    }

    @Test
    fun gameExitRestoreDidNotLandTripsOnlyRestoreMiss() {
        assertEquals(
            setOf("restore-miss"),
            rulesFired({ healthy }, { DiagLive(restoreMiss = true, restoreMissEvidence = "gov:schedutil!=walt") }),
        )
    }

    @Test
    fun strangledGameTripsOnlyPlayabilityCollapse() {
        // The work-bound-settle shape at the OUTCOME level: fps collapsed, janky, caps held at the floor.
        // walled=false keeps it disjoint from settle-stuck here (a REAL strangle may legitimately fire
        // both — the disjointness is a test-design choice, not a product contract). Explicit ticks: the
        // window rule fires at 8 qualifying; the default 14 would work but be explicit about sustain math.
        assertEquals(
            setOf("playability-collapse"),
            rulesFired({ healthy.copy(fps = 25f, jank = 22, caps = "0:40,6:55,-100:40") }, ticks = 14),
        )
    }

    @Test
    fun stuckLatchTripsOnlySettleStuck() {
        // Latch held with no pegged core. fps=50 sits ABOVE 0.6*60=36 so playability stays silent —
        // the scenarios are disjoint by construction. Needs 20 qualifying ticks → explicit ticks=35.
        assertEquals(
            setOf("settle-stuck"),
            rulesFired({ healthy.copy(walled = true, fps = 50f, cpuPk = 55) }, ticks = 35),
        )
    }

    @Test
    fun parkThrashTripsOnlyParkFlap() {
        // Park state alternating every tick while frames flow (fps healthy → stranded-park stays silent).
        assertEquals(
            setOf("park-flap"),
            rulesFired({ i -> healthy.copy(parked = i % 2 == 0) }, ticks = 14),
        )
    }

    @Test
    fun sessionOutsideItsBaselineTripsOnlyEfficiencyRegression() {
        assertEquals(
            setOf("efficiency-regression"),
            rulesFired(
                { healthy },
                { DiagLive(efficiencyReg = true, efficiencyRegEvidence = "draw=9.9v6.8,atTgt=84v97,moves=0.38v0.15") },
            ),
        )
    }
}
