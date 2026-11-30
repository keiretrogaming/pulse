package com.kei.pulse.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The in-app anomaly engine (port of Desktop `SelfDiagnostics`). The contract every rule must obey —
 * and the reason this can be the platinum debugging channel — is edge-triggered honesty:
 *  - fires EXACTLY ONCE on a sustained/real condition (one ANOMALY),
 *  - a one-tick blip NEVER fires (debounce immunity),
 *  - it does NOT spam across a noisy episode (silent while latched),
 *  - it RESOLVES exactly once when the condition clears (one RESOLVED),
 *  - a by-design-absent condition on this device stays silent (expectation table).
 * A healthy session must produce an empty emit list on every tick.
 */
class SelfDiagnosticsTest {

    private val ctx = DiagDeviceContext(dualPanel = true, comboEnabled = true, customFanCapable = true)

    /** A nominal, healthy whole-device snapshot — every rule inactive. */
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

    private fun engine() = SelfDiagnostics(ctx)

    @Test
    fun healthySessionEmitsNothingEverTick() {
        val d = engine()
        repeat(40) { i -> assertTrue(d.tick(healthy, i.toLong()).isEmpty()) }
    }

    // ── thermal-storm: sustained >= 90C ──

    @Test
    fun thermalStormFiresOnceAfterSustainedHeatThenResolvesOnce() {
        val d = engine()
        val hot = healthy.copy(cT = 91)
        repeat(4) { i -> assertTrue(d.tick(hot, i.toLong()).isEmpty()) } // debouncer building (sustain=5)
        val rising = d.tick(hot, 4)
        assertEquals(1, rising.size)
        assertFalse(rising[0].resolved)
        assertEquals("thermal-storm", rising[0].rule)
        assertEquals(DiagSeverity.SAFETY, rising[0].severity)
        repeat(3) { i -> assertTrue(d.tick(hot, (5 + i).toLong()).isEmpty()) } // latched → silent
        val falling = d.tick(healthy, 8)
        assertEquals(1, falling.size)
        assertTrue(falling[0].resolved)
        assertEquals("thermal-storm", falling[0].rule)
    }

    @Test
    fun thermalOneTickBlipNeverFires() {
        val d = engine()
        assertTrue(d.tick(healthy.copy(cT = 95), 0).isEmpty()) // single hot tick
        assertTrue(d.tick(healthy, 1).isEmpty())               // cooled — never reached sustain
    }

    // ── autotdp-oscillation: >= 6 raise<->trim flips within 20 ticks ──

    @Test
    fun oscillationFiresWhenActionFlapsThenResolvesWhenItSettles() {
        val d = engine()
        // 7 alternating non-HOLD actions = 6 direction flips → crosses the threshold on the 7th tick.
        val acts = listOf("TRIM", "RAISE", "TRIM", "RAISE", "TRIM", "RAISE", "TRIM")
        var last = emptyList<DiagEmit>()
        acts.forEachIndexed { i, a -> last = d.tick(healthy.copy(act = a), i.toLong()) }
        assertEquals(1, last.size)
        assertFalse(last[0].resolved)
        assertEquals("autotdp-oscillation", last[0].rule)
        // Settle: HOLD ticks age the flips out of the window → exactly one RESOLVED, no spam.
        var resolved = 0
        var extras = 0
        repeat(25) { i ->
            val e = d.tick(healthy.copy(act = "HOLD"), (7 + i).toLong())
            resolved += e.count { it.resolved }
            extras += e.count { !it.resolved }
        }
        assertEquals(1, resolved)
        assertEquals(0, extras)
    }

    // ── autotdp-oscillation warm-start grace: session-start / wake convergence is NOT oscillation ──
    // Calibrated on the two live false fires (evidence frozen verbatim in resources/diag/):
    //   2026-07-19 07:03:34 (warmstart_entry_odin3_20260719.log) — fired ~20 diag ticks (~40s) after game
    //     entry (autoOn rising), RESOLVED 22s later; the session then held 87% at-target. Convergence.
    //   2026-07-16 19:28:32 (warmstart_wake_odin3_20260716.log) — fired 5.5s (~2-3 ticks) after a wake:
    //     the tick-indexed window FROZE across sleep, so pre-off flips + 1-2 wake re-harvest flips crossed
    //     the bar. The engine never sees screenOn=false (SleepGate stops diag ticks) — hence noteWake().
    // The REAL 2026-07-15 oscillation episodes fired MID-session, minutes past any edge — the grace must
    // not touch them (pinned below at the unchanged threshold). First-observation convention matches
    // registerParkFlip: an engine whose FIRST snapshot has autoOn=true sees no edge and gets no grace
    // (pinned by oscillationFiresWhenActionFlapsThenResolvesWhenItSettles above).

    @Test
    fun sessionStartConvergenceBurstIsSilencedByGrace() {
        val d = engine()
        // Launcher tick: the engine SEES autoOn=false, so the entry below is a rising edge.
        assertTrue(d.tick(healthy.copy(autoOn = false, act = "-"), 0).isEmpty())
        // The 07-19 shape: an entry burst of alternating probes inside the grace window (7 flips >= 6).
        val acts = listOf("TRIM", "RAISE", "TRIM", "RAISE", "TRIM", "RAISE", "TRIM", "RAISE")
        var total = 0
        acts.forEachIndexed { i, a -> total += d.tick(healthy.copy(act = a), (1 + i).toLong()).size }
        // Convergence settles to HOLD; nothing may ever have fired.
        repeat(20) { i -> total += d.tick(healthy, (9 + i).toLong()).size }
        assertEquals("a session-start convergence burst must not read as oscillation", 0, total)
    }

    @Test
    fun aDirectGameToGameSwitchUnderAutoTdpGetsTheSameGrace() {
        // 2026-11-14 soak (Odin): AutoTDP stayed on across direct game switches every ~30 s, so no autoOn
        // edge ever opened the grace and each new game's convergence burst false-fired the rule.
        val d = engine()
        assertTrue(d.tick(healthy.copy(pkg = "game.a"), 0).isEmpty()) // first observation: already on, no edge
        repeat(25) { i -> assertTrue(d.tick(healthy.copy(pkg = "game.a"), (1 + i).toLong()).isEmpty()) }
        // Switch straight to game.b — a convergence burst of 8 alternating probes.
        val acts = listOf("TRIM", "RAISE", "TRIM", "RAISE", "TRIM", "RAISE", "TRIM", "RAISE")
        var total = 0
        acts.forEachIndexed { i, a -> total += d.tick(healthy.copy(pkg = "game.b", act = a), (26 + i).toLong()).size }
        repeat(20) { i -> total += d.tick(healthy.copy(pkg = "game.b"), (34 + i).toLong()).size }
        assertEquals("a new game's convergence after a direct switch is not oscillation", 0, total)
    }

    @Test
    fun aFlapThatOutlastsTheSwitchGraceStillFires() {
        val d = engine()
        repeat(5) { i -> d.tick(healthy.copy(pkg = "game.a"), i.toLong()) }
        var risings = 0
        val acts = listOf("TRIM", "RAISE")
        repeat(40) { i -> risings += d.tick(healthy.copy(pkg = "game.b", act = acts[i % 2]), (5 + i).toLong()).count { !it.resolved } }
        assertEquals(1, risings)
    }

    @Test
    fun oscillationPersistingPastGraceStillFires() {
        val d = engine()
        assertTrue(d.tick(healthy.copy(autoOn = false, act = "-"), 0).isEmpty())
        // Flapping starts at entry and NEVER stops: the grace delays the verdict, then counting resumes
        // and the rule fires — a delay, not a blind spot.
        var risings = 0
        val acts = listOf("TRIM", "RAISE")
        repeat(40) { i ->
            risings += d.tick(healthy.copy(act = acts[i % 2]), (1 + i).toLong()).count { !it.resolved }
        }
        assertEquals(1, risings)
    }

    @Test
    fun wakeResumeBurstOnAStraddledWindowIsSilencedByNoteWake() {
        val d = engine()
        // Pre-sleep: 5 flips in-window — one short of the bar (the 07-16 pre-off state).
        val acts = listOf("TRIM", "RAISE", "TRIM", "RAISE", "TRIM", "RAISE")
        acts.forEachIndexed { i, a -> assertTrue(d.tick(healthy.copy(act = a), i.toLong()).isEmpty()) }
        // Sleep: NO ticks happen (SleepGate); the service reports the wake explicitly.
        d.noteWake()
        // Wake re-harvest: two more flips — 5+2=7 would fire without the clear+grace.
        var total = 0
        listOf("TRIM", "RAISE", "TRIM").forEachIndexed { i, a ->
            total += d.tick(healthy.copy(act = a), (6 + i).toLong()).size
        }
        repeat(20) { i -> total += d.tick(healthy, (9 + i).toLong()).size }
        assertEquals("pre-off flips must not straddle sleep into a wake fire", 0, total)
    }

    @Test
    fun midSessionOscillationDetectionIsUnchangedAfterGraceExpires() {
        val d = engine()
        assertTrue(d.tick(healthy.copy(autoOn = false, act = "-"), 0).isEmpty())
        // Entry + a quiet converged stretch that outlives the grace window.
        repeat(25) { i -> assertTrue(d.tick(healthy, (1 + i).toLong()).isEmpty()) }
        // The REAL mid-session flap (the 07-15 class): fires at the unchanged 6-flip threshold.
        val acts = listOf("TRIM", "RAISE", "TRIM", "RAISE", "TRIM", "RAISE", "TRIM")
        var last = emptyList<DiagEmit>()
        acts.forEachIndexed { i, a -> last = d.tick(healthy.copy(act = a), (26 + i).toLong()) }
        assertEquals(1, last.size)
        assertEquals("autotdp-oscillation", last[0].rule)
    }

    // ── stranded-park: prime parked while not rendering (fps<=0) ──

    @Test
    fun strandedParkFiresWhenParkedWhileNotRendering() {
        val d = engine()
        val stranded = healthy.copy(parked = true, fps = -1f)
        repeat(2) { i -> assertTrue(d.tick(stranded, i.toLong()).isEmpty()) } // sustain=3
        val rising = d.tick(stranded, 2)
        assertEquals(1, rising.size)
        assertEquals("stranded-park", rising[0].rule)
        assertEquals(DiagSeverity.SAFETY, rising[0].severity)
        val falling = d.tick(healthy, 3)
        assertEquals(1, falling.size)
        assertTrue(falling[0].resolved)
    }

    @Test
    fun parkedWhileRenderingIsNotStranded() {
        val d = engine()
        val parkedRendering = healthy.copy(parked = true, fps = 60f) // parked but frames flowing = fine
        repeat(10) { i -> assertTrue(d.tick(parkedRendering, i.toLong()).isEmpty()) }
    }

    // ── store-corrupt: a DataStore reset (storeOk=false) ──

    @Test
    fun storeCorruptFiresImmediatelyThenResolves() {
        val d = engine()
        val rising = d.tick(healthy.copy(storeOk = false), 0)
        assertEquals(1, rising.size)
        assertFalse(rising[0].resolved)
        assertEquals("store-corrupt", rising[0].rule)
        val falling = d.tick(healthy, 1)
        assertEquals(1, falling.size)
        assertTrue(falling[0].resolved)
    }

    // ── fan-oscillation: rapid fan-mode changes (needs fanMode wired; silenced without a custom fan) ──

    @Test
    fun fanOscillationFiresWhenFanModeFlapsOnCapableDevice() {
        val d = engine()
        val modes = listOf(1, 4, 1, 4, 1) // 4 changes within the window → crosses on the 5th tick
        var last = emptyList<DiagEmit>()
        modes.forEachIndexed { i, m -> last = d.tick(healthy.copy(fanMode = m), i.toLong()) }
        assertEquals(1, last.size)
        assertEquals("fan-oscillation", last[0].rule)
    }

    @Test
    fun fanOscillationSilencedOnDeviceWithNoCustomFan() {
        val noFan = SelfDiagnostics(DiagDeviceContext(dualPanel = false, comboEnabled = false, customFanCapable = false))
        val modes = listOf(1, 4, 1, 4, 1, 4, 1, 4)
        var total = 0
        modes.forEachIndexed { i, m -> total += noFan.tick(healthy.copy(fanMode = m), i.toLong()).size }
        assertEquals(0, total) // expectation table keeps it silent by design
    }

    @Test
    fun fanSentinelModeNeverCountsAsOscillation() {
        // fanMode = -1 is the "not wired / unknown" sentinel — an unknown mode can't be an oscillation.
        val d = engine()
        var total = 0
        repeat(12) { i -> total += d.tick(healthy.copy(fanMode = -1), i.toLong()).size }
        assertEquals(0, total)
    }

    // ── playability-collapse: fps collapsed far below target while PULSE's own caps hold clocks down ──
    // Calibrated on the 2026-07-15 work-bound-settle strangle (the RED fixture): fps 19-31 @ tgt 60,
    // jank 18-32, caps floored 35-40 — while the healthy warm-start climb bottoms at 39 fps and must stay
    // silent (real data separates at 36 vs 39).

    /** The strangle tick shape from the real incident (fps 25 < 0.6x60=36, janky, caps held low). */
    private val strangled = healthy.copy(fps = 25f, jank = 22, act = "HOLD", caps = "0:40,6:55,-100:40")

    @Test
    fun playabilityCollapseFiresOnceOnSustainedStrangleThenResolvesOnRecovery() {
        val d = engine()
        repeat(7) { i -> assertTrue(d.tick(strangled, i.toLong()).isEmpty()) } // window building (8 of 10)
        val rising = d.tick(strangled, 7)
        assertEquals(1, rising.size)
        assertFalse(rising[0].resolved)
        assertEquals("playability-collapse", rising[0].rule)
        assertEquals(DiagSeverity.SAFETY, rising[0].severity)
        assertTrue("evidence carries fps + the withheld cap", rising[0].evidence.contains("minCap="))
        repeat(4) { i -> assertTrue(d.tick(strangled, (8 + i).toLong()).isEmpty()) } // latched → silent
        // Recovery: healthy ticks drain the window → exactly one RESOLVED, no spam.
        var resolved = 0
        var extras = 0
        repeat(12) { i ->
            val e = d.tick(healthy, (12 + i).toLong())
            resolved += e.count { it.resolved }
            extras += e.count { !it.resolved }
        }
        assertEquals(1, resolved)
        assertEquals(0, extras)
    }

    @Test
    fun playabilityToleratesLoneAtTargetBlips() {
        // The real incident interleaved single 60fps ticks between drops — a consecutive-streak debouncer
        // would reset and never fire; the window counter must ride through the blip.
        val d = engine()
        var risings = 0
        val pattern = List(4) { strangled } + listOf(healthy) + List(5) { strangled }
        pattern.forEachIndexed { i, s -> risings += d.tick(s, i.toLong()).count { !it.resolved } }
        assertEquals("fires despite the mid-run at-target blip", 1, risings)
    }

    @Test
    fun playabilitySilentOnMenuOrHeavySceneWithCapsFree() {
        // 30fps + janky at tgt 60 but caps near-full: the controller has given everything (a heavy scene)
        // or was never holding (a menu after rails raised) — physics/content, not a PULSE strangle.
        val d = engine()
        val heavy = healthy.copy(fps = 30f, jank = 25, caps = "0:95,6:100,-100:90")
        repeat(15) { i -> assertTrue(d.tick(heavy, i.toLong()).isEmpty()) }
    }

    @Test
    fun playabilitySilentOnSmoothLowFpsMedia() {
        // A 24fps video with the GPU harvested: low rate but ZERO roughness — media, not a strangle.
        val d = engine()
        val video = healthy.copy(fps = 24f, jank = 0, caps = "0:40,6:40,-100:40")
        repeat(15) { i -> assertTrue(d.tick(video, i.toLong()).isEmpty()) }
    }

    @Test
    fun playabilitySilentOnALoadingScreenWithNothingBusy() {
        // 2026-11-14 soak, Odin: Subnautica's load screen at 20-30 fps, jank 1-3, caps 35-45 %, GPU 0-4 %,
        // hottest core 22-34 % — the content pacing itself, not PULSE strangling it. Used to false-fire SAFETY.
        val d = engine()
        val loading = healthy.copy(fps = 20f, jank = 2, caps = "0:45,6:35,-100:45", cpuB = 4, cpuPk = 30, gpuB = 4)
        repeat(15) { i -> assertTrue(d.tick(loading, i.toLong()).isEmpty()) }
    }

    @Test
    fun playabilityStillFiresWhenLoadIsUnreadable() {
        // Missing evidence must never silence a SAFETY rule.
        val d = engine()
        val blind = strangled.copy(cpuPk = -1, gpuB = -1)
        var risings = 0
        repeat(10) { i -> risings += d.tick(blind, i.toLong()).count { !it.resolved && it.rule == "playability-collapse" } }
        assertEquals(1, risings)
    }

    @Test
    fun playabilitySilentWhenNotAutoTuning() {
        val d = engine()
        val untuned = healthy.copy(autoOn = false, fps = 20f, jank = 20, caps = "-")
        repeat(15) { i -> assertTrue(d.tick(untuned, i.toLong()).isEmpty()) }
    }

    // ── settle-stuck: the settle latch held WITHOUT its engage evidence (no pegged core) ──

    /** Latch held, fps below target, but the hottest core (55) is far under the 90 engage wall. */
    private val stuckLatch = healthy.copy(walled = true, fps = 45f, jank = 1, cpuPk = 55)

    @Test
    fun settleStuckFiresWhenLatchHeldWithoutEngageEvidenceThenResolves() {
        val d = engine()
        repeat(19) { i -> assertTrue(d.tick(stuckLatch, i.toLong()).isEmpty()) } // 20 of 30 window
        val rising = d.tick(stuckLatch, 19)
        assertEquals(1, rising.size)
        assertFalse(rising[0].resolved)
        assertEquals("settle-stuck", rising[0].rule)
        assertEquals(DiagSeverity.CORRECTNESS, rising[0].severity)
        assertTrue("evidence carries the unpegged core", rising[0].evidence.contains("cpuPk=55"))
        repeat(5) { i -> assertTrue(d.tick(stuckLatch, (20 + i).toLong()).isEmpty()) } // latched → silent
        var resolved = 0
        var extras = 0
        repeat(35) { i ->
            val e = d.tick(healthy, (25 + i).toLong())
            resolved += e.count { it.resolved }
            extras += e.count { !it.resolved }
        }
        assertEquals(1, resolved)
        assertEquals(0, extras)
    }

    @Test
    fun settleStuckToleratesAtTargetBlips() {
        // The incident's walled stretch touched 60fps between drops for its whole 10 minutes — 2/3 window
        // density must still accumulate through the blips (2 stuck ticks per 1 at-target tick).
        val d = engine()
        var risings = 0
        repeat(31) { i ->
            val s = if (i % 3 == 2) healthy.copy(walled = true, cpuPk = 55) else stuckLatch
            risings += d.tick(s, i.toLong()).count { !it.resolved }
        }
        assertEquals(1, risings)
    }

    @Test
    fun settleStuckSilentOnLegitPrimeWall() {
        // Stray's REAL prime wall: latch held with the vendor-floored core pegged 95-100 — by design.
        val d = engine()
        val legit = healthy.copy(walled = true, fps = 40f, cpuPk = 97)
        repeat(40) { i -> assertTrue(d.tick(legit, i.toLong()).isEmpty()) }
    }

    @Test
    fun settleStuckSilentWhenLatchAbsent() {
        val d = engine()
        val belowTargetNoLatch = healthy.copy(walled = false, fps = 40f, cpuPk = 55)
        repeat(40) { i -> assertTrue(d.tick(belowTargetNoLatch, i.toLong()).isEmpty()) }
    }

    // ── park-flap: prime park/unpark oscillation (mirrors fan-oscillation) ──

    @Test
    fun parkFlapFiresOnRapidParkOscillationThenResolves() {
        val d = engine()
        // Alternating park state every tick: flips accumulate from tick 1; 6th flip lands on tick 6.
        var risings = 0
        var firedAt = -1
        repeat(8) { i ->
            val e = d.tick(healthy.copy(parked = i % 2 == 0), i.toLong())
            risings += e.count { !it.resolved }
            if (e.any { !it.resolved && it.rule == "park-flap" } && firedAt < 0) firedAt = i
        }
        assertEquals(1, risings)
        assertEquals(6, firedAt)
        // Steady state drains the window → one RESOLVED.
        var resolved = 0
        repeat(35) { i -> resolved += d.tick(healthy, (8 + i).toLong()).count { it.resolved } }
        assertEquals(1, resolved)
    }

    @Test
    fun parkFlapSilentOnNormalParkCycle() {
        // A single park→unpark cycle (2 transitions) over a session is healthy behavior (real logs show 0-2).
        val d = engine()
        var total = 0
        repeat(40) { i ->
            val parked = i in 5..19
            total += d.tick(healthy.copy(parked = parked), i.toLong()).size
        }
        assertEquals(0, total)
    }

    @Test
    fun parkFlapFirstObservationNeverCountsAsFlip() {
        val d = engine()
        var total = 0
        repeat(10) { i -> total += d.tick(healthy.copy(parked = true, fps = 60f), i.toLong()).size }
        assertEquals(0, total)
    }

    // ══ M3 — the live intent-vs-hardware rules (fed a DiagLive the service computes) ══

    private val healthyLive = DiagLive()

    @Test
    fun healthyLiveAddsNoEmits() {
        val d = engine()
        repeat(20) { i -> assertTrue(d.tick(healthy, healthyLive, i.toLong()).isEmpty()) }
    }

    // ── cap-not-biting: a trimmed (non-prime) cluster reads back near-full (vendor stomp) ──

    @Test
    fun capNotBitingFiresAfterSustainedStompThenResolves() {
        val d = engine()
        val stomp = DiagLive(capStomp = true, capStompEvidence = "0:want40,got98")
        repeat(2) { i -> assertTrue(d.tick(healthy, stomp, i.toLong()).isEmpty()) } // sustain=3
        val rising = d.tick(healthy, stomp, 2)
        assertEquals(1, rising.size)
        assertFalse(rising[0].resolved)
        assertEquals("cap-not-biting", rising[0].rule)
        val falling = d.tick(healthy, healthyLive, 3)
        assertEquals(1, falling.size)
        assertTrue(falling[0].resolved)
    }

    @Test
    fun capNotBitingBlipDoesNotFire() {
        val d = engine()
        assertTrue(d.tick(healthy, DiagLive(capStomp = true), 0).isEmpty())
        assertTrue(d.tick(healthy, healthyLive, 1).isEmpty())
    }

    // ── fan-strand: vendor left in manual (mode 6) with no PULSE loop driving the duty ──

    @Test
    fun fanStrandFiresWhenVendorInManualWithNoDriver() {
        val d = engine()
        val strand = DiagLive(fanStrand = true, fanStrandEvidence = "mode=6,custom=false")
        repeat(2) { i -> assertTrue(d.tick(healthy, strand, i.toLong()).isEmpty()) }
        val rising = d.tick(healthy, strand, 2)
        assertEquals(1, rising.size)
        assertEquals("fan-strand", rising[0].rule)
        assertEquals(DiagSeverity.SAFETY, rising[0].severity)
        assertTrue(d.tick(healthy, healthyLive, 3)[0].resolved)
    }

    // ── root-failure: PServer persistently returning null (PULSE can't control the device) ──

    @Test
    fun rootFailureFiresWhenSustainedThenResolves() {
        val d = engine()
        val fail = DiagLive(rootFail = true, rootFailCount = 12)
        repeat(2) { i -> assertTrue(d.tick(healthy, fail, i.toLong()).isEmpty()) }
        val rising = d.tick(healthy, fail, 2)
        assertEquals(1, rising.size)
        assertEquals("root-failure", rising[0].rule)
        assertEquals(DiagSeverity.SAFETY, rising[0].severity)
        assertTrue(d.tick(healthy, healthyLive, 3)[0].resolved)
    }

    // ── combo-wedge: the QA combo producer died while the feature is enabled ──

    @Test
    fun comboWedgeFiresWhenProducerDeadOnEnabledDevice() {
        val d = engine() // ctx.comboEnabled = true
        val wedge = DiagLive(comboWedge = true)
        repeat(4) { i -> assertTrue(d.tick(healthy, wedge, i.toLong()).isEmpty()) } // sustain=5
        val rising = d.tick(healthy, wedge, 4)
        assertEquals(1, rising.size)
        assertEquals("combo-wedge", rising[0].rule)
    }

    @Test
    fun comboWedgeSilencedWhenComboDisabled() {
        val noCombo = SelfDiagnostics(
            DiagDeviceContext(dualPanel = true, comboEnabled = false, customFanCapable = true),
        )
        val wedge = DiagLive(comboWedge = true)
        var total = 0
        repeat(10) { i -> total += noCombo.tick(healthy, wedge, i.toLong()).size }
        assertEquals(0, total)
    }

    // ── restore-miss: a game-exit restore didn't land (device != captured pre-game state) — #1 bug class ──

    @Test
    fun restoreMissFiresImmediatelyThenStaysLatchedThenResolvesOnCleanRestore() {
        val d = engine()
        val miss = DiagLive(restoreMiss = true, restoreMissEvidence = "gov:schedutil!=walt")
        // Immediate (no debounce): the service already did the readback, so the signal is a settled fact.
        val rising = d.tick(healthy, miss, 0)
        assertEquals(1, rising.size)
        assertFalse(rising[0].resolved)
        assertEquals("restore-miss", rising[0].rule)
        assertEquals(DiagSeverity.SAFETY, rising[0].severity)
        assertTrue("evidence carried", rising[0].evidence.contains("gov:"))
        // A persisting miss (device still wrong) does NOT spam while latched.
        repeat(3) { i -> assertTrue(d.tick(healthy, miss, (1 + i).toLong()).isEmpty()) }
        // A later clean restore (signal false) resolves exactly once.
        val falling = d.tick(healthy, healthyLive, 4)
        assertEquals(1, falling.size)
        assertTrue(falling[0].resolved)
        assertEquals("restore-miss", falling[0].rule)
    }

    // ── efficiency-regression: a session ended outside its game's learned baseline (the memory rule) ──

    @Test
    fun efficiencyRegressionFiresImmediatelyThenStaysLatchedThenResolvesOnCleanSession() {
        val d = engine()
        val reg = DiagLive(efficiencyReg = true, efficiencyRegEvidence = "draw=9.9v6.8,atTgt=84v97,moves=0.38v0.15")
        // Immediate (no debounce): the baseline compare already ran at session end — a settled verdict.
        val rising = d.tick(healthy, reg, 0)
        assertEquals(1, rising.size)
        assertFalse(rising[0].resolved)
        assertEquals("efficiency-regression", rising[0].rule)
        assertEquals("the first EFFICIENCY-severity tick rule", DiagSeverity.EFFICIENCY, rising[0].severity)
        assertTrue("evidence carries the deltas", rising[0].evidence.contains("draw="))
        // Latched between sessions — no spam while the flag stays set.
        repeat(3) { i -> assertTrue(d.tick(healthy, reg, (1 + i).toLong()).isEmpty()) }
        // A later clean same-key session clears the flag ⇒ RESOLVED exactly once.
        val falling = d.tick(healthy, healthyLive, 4)
        assertEquals(1, falling.size)
        assertTrue(falling[0].resolved)
        assertEquals("efficiency-regression", falling[0].rule)
    }
}
