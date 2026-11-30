package com.kei.pulse.model

/**
 * The service-computed live signals the [SelfDiagnostics] engine can't derive from the raw snapshot —
 * each is an INTENT-vs-HARDWARE comparison that needs device context (policy metadata, a sysfs readback,
 * job state) the pure engine doesn't have. The service does the comparison; the engine debounces/edges
 * it. Defaults are all-healthy so the M2 rules (which take only the snapshot) are unaffected.
 *
 * - [capStomp]: a trimmed NON-prime CPU cluster read its `scaling_max` back near-full — the vendor
 *   perflock stomped PULSE's cap (the prime is vendor-floored by design and excluded upstream).
 * - [fanStrand]: the vendor fan is in manual passthrough (mode 6) but PULSE's custom loop isn't running,
 *   so nothing is driving the duty — the documented package-update strand.
 * - [rootFail]: PServer is persistently returning null — PULSE can't read or write the device at all.
 * - [comboWedge]: the QA-combo capture producer died while the feature is enabled and wants to be armed.
 * - [restoreMiss]: a game exited and the restore ran, but a readback shows the device did NOT return to its
 *   captured pre-game state (a governor/fan left applied) — the #1 project bug class, state-restoration miss.
 * - [efficiencyReg]: a finished AutoTDP session read far outside this game's own learned baseline
 *   (draw/fps arm + the loss-of-convergence gate — see [EfficiencyBaseline]): "this game used to run
 *   better", self-reported.
 */
data class DiagLive(
    val capStomp: Boolean = false,
    val capStompEvidence: String = "",
    val fanStrand: Boolean = false,
    val fanStrandEvidence: String = "",
    val rootFail: Boolean = false,
    val rootFailCount: Int = 0,
    val comboWedge: Boolean = false,
    val restoreMiss: Boolean = false,
    val restoreMissEvidence: String = "",
    val efficiencyReg: Boolean = false,
    val efficiencyRegEvidence: String = "",
)

/**
 * The in-app anomaly engine — a faithful port of PULSE Desktop's `SelfDiagnostics` (`PULSE.Core/
 * Diagnostics/SelfDiagnostics.cs`), adapted to Android's subsystems. Fed one whole-device
 * [DiagnosticsSnapshot] (+ a [DiagLive] of service-computed intent-vs-hardware signals) per diagnostics tick
 * (~2s — the service gates it to every other ~1s poll, the cadence the sustain/window constants below are
 * tuned for), it returns the edge events for THIS tick: a rule emits **exactly one ANOMALY when its fault condition
 * becomes true and exactly one RESOLVED when it clears** — never per-tick spam while latched. This
 * edge-triggered honesty is what lets the durable log be the platinum debugging channel: the app writes
 * "X is broken" / "X cleared", and the host loop reads verdicts instead of eyeballing ticks.
 *
 * PURE + deterministic (no clock / IO / device access), so the whole engine — every rule's fire-once,
 * blip-immunity, no-spam, and expectation-silence behavior — is unit-tested off-device
 * ([SelfDiagnosticsTest]). The service only assembles the inputs and writes the returned lines.
 *
 * Each rule composes the [DiagnosticsPrimitives]: a raw per-tick condition → (Debouncer for a sustained
 * signal / SlidingWindowCounter for a flap signal) → [EdgeDetector] for the one-event-per-transition
 * contract, gated by [DiagnosticsExpectation] so a by-design-absent condition never arms.
 *
 * RULES:
 *  - M2 (from the snapshot): thermal-storm, autotdp-oscillation, stranded-park, store-corrupt,
 *    fan-oscillation, playability-collapse (fps collapsed while PULSE's own caps withhold clocks — the
 *    work-bound-settle class, first-session, no baseline needed), settle-stuck (the settle latch held
 *    without its engage evidence — the latch-deadlock shape), park-flap (park/unpark oscillation).
 *  - M3 (from [DiagLive], intent-vs-hardware): cap-not-biting, fan-strand, root-failure, combo-wedge,
 *    restore-miss, efficiency-regression (the first EFFICIENCY-severity rule — session-end vs the
 *    per-game [EfficiencyBaseline]).
 */
class SelfDiagnostics(private val ctx: DiagDeviceContext) {

    // thermal-storm — sustained heat above the hard trip
    private val thermalDebounce = Debouncer(THERMAL_SUSTAIN)
    private val thermalEdge = EdgeDetector()

    // stranded-park — prime parked while not rendering (never-strand invariant)
    private val parkDebounce = Debouncer(PARK_SUSTAIN)
    private val parkEdge = EdgeDetector()

    // store-corrupt — a DataStore reset fired (immediate, no debounce)
    private val storeEdge = EdgeDetector()

    // autotdp-oscillation — raise<->trim flapping within a window, with a warm-start grace: a session
    // start or a wake legitimately probes in a raise/trim burst while the controller converges, and both
    // false-fired live (2026-07-19 07:03:34 entry +40s; 2026-07-16 19:28:32 wake +5.5s on a window whose
    // pre-off flips FROZE across sleep — evidence verbatim in test resources/diag/warmstart_*.log).
    private val oscWindow = SlidingWindowCounter(OSC_WINDOW)
    private val oscEdge = EdgeDetector()
    private var lastNonHoldAct: String? = null
    private var lastAutoOn: Boolean? = null // null = no observation yet (first sample is never an edge)
    private var lastAutoPkg: String? = null // the package of the last AutoTDP-on snapshot
    private var oscGraceLeft = 0

    // fan-oscillation — rapid fan-mode changes within a window
    private val fanOscWindow = SlidingWindowCounter(FAN_OSC_WINDOW)
    private val fanOscEdge = EdgeDetector()
    private var lastFanMode = FAN_MODE_NONE

    // playability-collapse — fps collapsed far below target while PULSE's own caps hold clocks down
    private val playabilityWindow = SlidingWindowCounter(PLAYABILITY_WINDOW)
    private val playabilityEdge = EdgeDetector()

    // settle-stuck — the settle latch held without its engage evidence (no pegged core)
    private val settleStuckWindow = SlidingWindowCounter(SETTLE_STUCK_WINDOW)
    private val settleStuckEdge = EdgeDetector()

    // park-flap — prime park/unpark oscillation within a window
    private val parkFlapWindow = SlidingWindowCounter(PARK_FLAP_WINDOW)
    private val parkFlapEdge = EdgeDetector()
    private var lastParked: Boolean? = null

    // ── M3 live intent-vs-hardware rules ──
    private val capStompDebounce = Debouncer(CAP_STOMP_SUSTAIN)
    private val capStompEdge = EdgeDetector()
    private val fanStrandDebounce = Debouncer(FAN_STRAND_SUSTAIN)
    private val fanStrandEdge = EdgeDetector()
    private val rootFailDebounce = Debouncer(ROOT_FAIL_SUSTAIN)
    private val rootFailEdge = EdgeDetector()
    private val comboWedgeDebounce = Debouncer(COMBO_WEDGE_SUSTAIN)
    private val comboWedgeEdge = EdgeDetector()
    // restore-miss — a game-exit restore didn't land (device != captured pre-game state). Immediate, no
    // debounce: the service already did the readback + comparison, so the signal is a settled fact, not noise.
    private val restoreMissEdge = EdgeDetector()
    // efficiency-regression — a session ended far outside its game's learned baseline. Immediate, no
    // debounce: the compare already ran at session end against a >=3-session baseline (a settled verdict).
    private val efficiencyRegEdge = EdgeDetector()

    /**
     * Service hook: the screen just came back on (the SleepGate WENT_ON edge). The engine cannot see this
     * from snapshots — diag ticks stop while the screen is off, so every snapshot it receives says
     * `screenOn=true` — yet the tick-indexed oscillation window FREEZES across the gap: pre-off flips
     * survive into the wake and 1-2 wake re-harvest flips cross the fire bar (live FP 2026-07-16
     * 19:28:32, 5.5s after wake). Clears the flip window and opens the warm-start grace.
     */
    fun noteWake() = startOscGrace()

    /**
     * Open the oscillation warm-start grace: clear the flip window (stale pre-edge flips must not carry),
     * forget the last probe direction (a fresh session's first RAISE/TRIM is a baseline, not a flip), and
     * discard flips for the next [OSC_WARMSTART_GRACE] diag ticks. Direction TRACKING continues through
     * the grace (registerActFlip still runs), so a flap that persists past it counts immediately — the
     * grace delays the verdict, it is not a blind spot (pinned by SelfDiagnosticsTest).
     */
    private fun startOscGrace() {
        oscWindow.clear()
        lastNonHoldAct = null
        oscGraceLeft = OSC_WARMSTART_GRACE
    }

    /** Convenience for the snapshot-only (M2) callers/tests — no live signals. */
    fun tick(s: DiagnosticsSnapshot, tick: Long): List<DiagEmit> = tick(s, DiagLive(), tick)

    fun tick(s: DiagnosticsSnapshot, live: DiagLive, tick: Long): List<DiagEmit> {
        val out = ArrayList<DiagEmit>(2)

        // ── M2: rules derived from the raw snapshot ──

        // thermal-storm: the safety backstop is engaged and losing (>= the hard trip, sustained). Set at
        // the HARD trip so the normal 80-88C hot-prime band on a heavy AAA game never false-fires.
        val hot = thermalDebounce.update(s.cT >= THERMAL_HOT_C || s.gT >= THERMAL_HOT_C)
        edge(out, thermalEdge, "thermal-storm", DiagSeverity.SAFETY, hot) { "cT=${s.cT},gT=${s.gT}" }

        // stranded-park: prime cores parked while frames aren't flowing — the not-rendering early-return
        // is supposed to re-online them, so this persisting is the "dead controls" invariant violation.
        val stranded = parkDebounce.update(s.parked && s.fps <= 0f)
        edge(out, parkEdge, "stranded-park", DiagSeverity.SAFETY, stranded) { "parked=${s.parked},fps=${s.fps}" }

        // store-corrupt: a preferences_pb reset — the app is alive but the user's config was wiped.
        edge(out, storeEdge, "store-corrupt", DiagSeverity.CORRECTNESS, !s.storeOk) { "storeOk=false" }

        // autotdp-oscillation: the controller can't settle — many raise<->trim reversals in the window.
        // A session start (autoOn rising — a SEEN false→true transition only, matching registerParkFlip's
        // first-observation convention) opens the warm-start grace; wakes arrive via noteWake().
        if (lastAutoOn == false && s.autoOn) startOscGrace()
        // A DIRECT game→game switch (AutoTDP stays on, the package changes) is a session start too: the new
        // session converges in the same raise/trim burst. Without this, switching games every ~30 s (the
        // 2026-11-14 soak) false-fired the rule; a flap that outlasts the grace still counts.
        if (s.autoOn && lastAutoOn == true && lastAutoPkg != null && s.pkg != lastAutoPkg) startOscGrace()
        if (s.autoOn) lastAutoPkg = s.pkg
        lastAutoOn = s.autoOn
        val flip = registerActFlip(s.act) // runs even in grace: direction must keep tracking
        val counted = if (oscGraceLeft > 0) { oscGraceLeft--; false } else flip
        val oscCount = oscWindow.update(counted)
        edge(out, oscEdge, "autotdp-oscillation", DiagSeverity.CORRECTNESS, oscCount >= OSC_FLIPS) {
            "flips=$oscCount,window=$OSC_WINDOW"
        }

        // fan-oscillation: PULSE's MANAGED fan mode (its intent) flapping — the arbiter can't settle on one
        // mode. (Detects intent thrash, NOT the vendor duty re-pin fight, which would need a per-tick readMode
        // we deliberately avoid.) Dormant while fanMode is the -1 sentinel; silenced on a no-custom-fan device.
        val fanCount = fanOscWindow.update(registerFanFlip(s.fanMode))
        edge(out, fanOscEdge, "fan-oscillation", DiagSeverity.CORRECTNESS, fanCount >= FAN_OSC_CHANGES) {
            "changes=$fanCount,window=$FAN_OSC_WINDOW"
        }

        // playability-collapse: fps far below target with real roughness WHILE PULSE's own caps hold the
        // clocks down — "strangled by our own tuning", the work-bound-settle class (2026-07-15: fps 19-31
        // @ tgt 60, jank 18-32, caps floored 35-40, chip cold at 43C). The caps conjunct separates it from
        // a merely-heavy scene (the fps-regret rail raises caps toward full there) and from an untuned
        // menu; the jank conjunct silences smooth low-fps media. Window-counted, NOT debounced: the real
        // incident interleaved lone at-target blips that reset a consecutive streak (calibrated on the
        // recovered RED fixture — 8 qualifying of the trailing 10 ticks fires; the healthy warm-start
        // climb bottoms at 39fps, above the 0.6x60=36 bar, and stays silent).
        // ...and a domain must be WORKING: PULSE's caps can only strangle a domain that is busy (a strangled
        // domain reads busy at its lowered clock — the RED incident: GPU 44-94 %, hottest core 40-67 %). An
        // idle device at low fps is the content pacing itself — a loading screen, a menu, a pause (2026-11-14
        // soak, Odin: Subnautica's load screen ran 20-30 fps with the GPU 0-4 % and cores <=34 % busy and
        // false-fired this SAFETY rule).
        val strangled = s.autoOn && s.tgt > 0 && s.fps > 0f && s.fps < PLAYABILITY_FRAC * s.tgt &&
            s.jank >= 1 && capsHeldLow(s.caps) && domainWorking(s)
        val strangleCount = playabilityWindow.update(strangled)
        edge(out, playabilityEdge, "playability-collapse", DiagSeverity.SAFETY, strangleCount >= PLAYABILITY_TICKS) {
            "fps=${s.fps},tgt=${s.tgt},minCap=${minCapPercent(s.caps)},jank=${s.jank}"
        }

        // settle-stuck: the settle latch (walled / the stl=1 marker) is HELD while its engage evidence is
        // absent — no pegged core (cpuPk far below the controller's 90 engage wall) yet fps sits below
        // target. A latch whose action suppresses its own release is a deadlock by construction (the
        // work-bound-settle shape); a LEGIT prime wall (Stray) shows cpuPk 95-100 and stays silent.
        // Window-counted at 2/3 density: the incident's walled stretch touched 60fps between drops for
        // its whole 10 minutes, so a consecutive streak would never build.
        val stuck = s.autoOn && s.walled && s.tgt > 0 && s.fps > 0f &&
            s.fps < SETTLE_BELOW_FRAC * s.tgt && s.cpuPk in 0 until SETTLE_WALL_PK
        val stuckCount = settleStuckWindow.update(stuck)
        edge(out, settleStuckEdge, "settle-stuck", DiagSeverity.CORRECTNESS, stuckCount >= SETTLE_STUCK_TICKS) {
            "walled=true,cpuPk=${s.cpuPk},fps=${s.fps},tgt=${s.tgt}"
        }

        // park-flap: prime park/unpark oscillation — parking naturally toggles a couple of times at scene
        // changes (healthy captures show 0-2 transitions per session); >=6 changes inside the window is
        // the controller thrashing cores on/off. Mirrors fan-oscillation. NOTE: counts the ~2s DIAG-tick
        // stream — SessionOutcome.parkFlips counts the controller-tick stream, so the two won't match 1:1.
        val parkFlips = parkFlapWindow.update(registerParkFlip(s.parked))
        edge(out, parkFlapEdge, "park-flap", DiagSeverity.CORRECTNESS, parkFlips >= PARK_FLAP_CHANGES) {
            "flips=$parkFlips,window=$PARK_FLAP_WINDOW"
        }

        // ── M3: intent-vs-hardware rules (the service did the comparison; the engine debounces/edges) ──

        // cap-not-biting: PULSE trimmed a non-prime cluster but the hardware read back near-full — the
        // vendor perflock stomped the cap and the tuning is silently a no-op.
        val capStomp = capStompDebounce.update(live.capStomp)
        edge(out, capStompEdge, "cap-not-biting", DiagSeverity.CORRECTNESS, capStomp) { live.capStompEvidence }

        // fan-strand: the vendor fan is in manual passthrough with no PULSE loop driving it — the fan is
        // unregulated (the package-update strand that leaves the duty pinned with nothing behind it).
        val fanStrand = fanStrandDebounce.update(live.fanStrand)
        edge(out, fanStrandEdge, "fan-strand", DiagSeverity.SAFETY, fanStrand) { live.fanStrandEvidence }

        // root-failure: PServer is persistently returning null — every tuning read/write is failing, so
        // PULSE has effectively lost control of the device.
        val rootFail = rootFailDebounce.update(live.rootFail)
        edge(out, rootFailEdge, "root-failure", DiagSeverity.SAFETY, rootFail) { "fails=${live.rootFailCount}" }

        // combo-wedge: the QA-combo capture producer died while the feature is enabled — the in-game
        // hotkey silently stops opening the bar (silenced by the expectation table when combo is off).
        val comboWedge = comboWedgeDebounce.update(live.comboWedge)
        edge(out, comboWedgeEdge, "combo-wedge", DiagSeverity.CORRECTNESS, comboWedge) { "producer-dead" }

        // restore-miss: a game exited but the device did NOT return to its captured pre-game state (a
        // governor/fan left applied) — the #1 project bug class. Immediate edge (the service already did the
        // readback), latched until a later clean restore flips it false ⇒ RESOLVED. SAFETY: a leftover
        // governor/cap silently drains battery or throttles the whole device after the game is gone.
        edge(out, restoreMissEdge, "restore-miss", DiagSeverity.SAFETY, live.restoreMiss) { live.restoreMissEvidence }

        // efficiency-regression: a finished AutoTDP session read outside its game's OWN history (the
        // baseline compare fires only with a draw/fps arm AND the loss-of-convergence gate, after a
        // >=3-session confidence gate — see EfficiencyBaseline). The first EFFICIENCY-severity tick rule:
        // a lead generator ("this game used to run better"), latched until a clean session of the same
        // key (or a rebaseline) clears it. This is the memory the 2026-07-15 Megabonk hunt was missing.
        edge(out, efficiencyRegEdge, "efficiency-regression", DiagSeverity.EFFICIENCY, live.efficiencyReg) {
            live.efficiencyRegEvidence
        }

        return out
    }

    /** True on a direction reversal between RAISE and TRIM; HOLD/idle ticks don't change direction. */
    private fun registerActFlip(act: String): Boolean {
        if (act != "RAISE" && act != "TRIM") return false
        val flip = lastNonHoldAct != null && lastNonHoldAct != act
        lastNonHoldAct = act
        return flip
    }

    /** True when the fan mode changed vs the last KNOWN mode; the `-1` sentinel (not wired) never counts. */
    private fun registerFanFlip(fanMode: Int): Boolean {
        if (fanMode == FAN_MODE_UNKNOWN) return false
        val flip = lastFanMode != FAN_MODE_NONE && lastFanMode != fanMode
        lastFanMode = fanMode
        return flip
    }

    /** True when the prime park state changed vs the last KNOWN state; the first observation never counts. */
    private fun registerParkFlip(parked: Boolean): Boolean {
        val flip = lastParked != null && lastParked != parked
        lastParked = parked
        return flip
    }

    /** Smallest per-domain cap percent in the snapshot's `caps` string, or null when not tuning ("-"). */
    private fun minCapPercent(caps: String): Int? =
        caps.split(',').mapNotNull { it.substringAfter(':', "").toIntOrNull() }.minOrNull()

    /**
     * True when PULSE is holding at least one domain at/below [CAPS_LOW_PCT] — the controller has
     * headroom it is NOT giving. On a merely-heavy scene the fps-regret rail raises caps toward full, so
     * a collapsed-fps tick with high caps is content/physics, not a PULSE strangle. Malformed / "-"
     * (not tuning) parses to false — never throws.
     */
    private fun capsHeldLow(caps: String): Boolean = (minCapPercent(caps) ?: Int.MAX_VALUE) <= CAPS_LOW_PCT

    /**
     * Is some domain doing real work? GPU busy or the busiest core at/above the floors below. Both loads
     * unreadable (-1) answers TRUE: a SAFETY rule must not be silenced by missing evidence.
     */
    private fun domainWorking(s: DiagnosticsSnapshot): Boolean =
        (s.gpuB < 0 && s.cpuPk < 0) || s.gpuB >= PLAYABILITY_GPU_BUSY || s.cpuPk >= PLAYABILITY_CPU_PEAK

    /** Runs one rule's active flag through its edge detector + the expectation gate, appending any edge. */
    private inline fun edge(
        out: MutableList<DiagEmit>,
        detector: EdgeDetector,
        rule: String,
        severity: DiagSeverity,
        active: Boolean,
        evidence: () -> String,
    ) {
        val armed = active && !DiagnosticsExpectation.isSilenced(rule, ctx)
        when (detector.update(armed)) {
            DiagEdge.RISING -> out += DiagEmit(false, rule, severity, evidence())
            DiagEdge.FALLING -> out += DiagEmit(true, rule, severity, "")
            null -> {}
        }
    }

    companion object {
        // All compile-time constants (Desktop-style — no runtime config). Tuned to the Odin/Thor/RP6.
        const val THERMAL_HOT_C = 90   // HARD_THERMAL_C — at/above this sustained, the backstop is losing
        const val THERMAL_SUSTAIN = 5  // ~10s at the 2s tick — above transient spikes and the hot-prime band
        const val PARK_SUSTAIN = 3
        const val OSC_WINDOW = 20
        const val OSC_FLIPS = 6         // mirrors Desktop state-flap (6 changes / 20 ticks)
        // Warm-start grace: flips are discarded for this many diag ticks (~40s at the 2s cadence) after a
        // session start or wake. Calibrated on the TWO live false fires (independent days, per the loop
        // contract): the 07-19 entry burst ran ~20 ticks before firing, the 07-16 wake fire rode pre-off
        // flips + 2-3 wake ticks. The REAL 07-15 oscillation episodes fired MID-session, minutes past any
        // edge — a 40s start delay cannot mask a genuine sustained flap (it just fires ~40s later).
        const val OSC_WARMSTART_GRACE = 20
        const val FAN_OSC_WINDOW = 10
        const val FAN_OSC_CHANGES = 4
        const val CAP_STOMP_SUSTAIN = 3
        const val FAN_STRAND_SUSTAIN = 3
        const val ROOT_FAIL_SUSTAIN = 3
        const val COMBO_WEDGE_SUSTAIN = 5

        // playability-collapse — every number below is calibrated on REAL captures (the 2026-07-15
        // strangle RED fixture vs the 2026-07-16 healthy GREEN fixture), not taste. Don't retune from a
        // single new session (the rule-6 overfit class).
        const val PLAYABILITY_FRAC = 0.6f  // collapsed = below 60% of target (36 @ tgt60). The strangle ran
                                           // 19-31; the healthy warm-start climb bottoms at 39 — the real
                                           // data separates at 36/39.
        const val CAPS_LOW_PCT = 60        // a domain held at/below this = PULSE is withholding clocks
        const val PLAYABILITY_WINDOW = 10  // ~20-30s at the ~2-3s diag cadence
        const val PLAYABILITY_TICKS = 8    // fire at >=8 qualifying of the trailing 10 (at-target-blip tolerant)
        const val PLAYABILITY_GPU_BUSY = 30 // "working" floors — the RED strangle's lowest qualifying tick read
        const val PLAYABILITY_CPU_PEAK = 50 // GPU 44 % / hottest core 40 %+ (with the other well above); the
                                            // 2026-11-14 load screen read GPU <=4 % and cores <=34 %

        // settle-stuck
        const val SETTLE_WALL_PK = 90      // mirrors AutoTuneController.CPU_CORE_WALL (private there; model/
                                           // can't depend on data/ — keep the two in sync by hand)
        const val SETTLE_BELOW_FRAC = 0.97f // the codebase's at-target convention (score.py / SessionOutcome)
        const val SETTLE_STUCK_WINDOW = 30 // ~60-90s
        const val SETTLE_STUCK_TICKS = 20  // 2/3 density — the incident's walled stretch held ~70% qualifying

        // park-flap
        const val PARK_FLAP_WINDOW = 30    // ~60-90s
        const val PARK_FLAP_CHANGES = 6    // >=3 full park cycles in-window; healthy sessions show 0-2 transitions

        private const val FAN_MODE_UNKNOWN = -1        // DiagnosticsSnapshot's "not wired" fan-mode sentinel
        private const val FAN_MODE_NONE = Int.MIN_VALUE // "no previous reading yet" (distinct from -1)
    }
}
