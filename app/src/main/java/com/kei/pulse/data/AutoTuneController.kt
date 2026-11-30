package com.kei.pulse.data

import com.kei.pulse.model.AutoTdpBias
import com.kei.pulse.model.ControllerRail
import com.kei.pulse.model.CpuPolicyInfo
import com.kei.pulse.root.PerformanceCommandBuilder
import com.kei.pulse.root.RootSupport
import kotlin.math.abs

/**
 * AutoTDP — holds a **user-set FPS target at the least power**, by regulating each clock domain against
 * live FPS *and* frame pacing:
 *
 *  - The panel is pinned to its **max refresh** (by the service) for latency; AutoTDP then trims clocks
 *    so the frame rate settles at [targetFps] instead of running flat-out.
 *  - **Per CPU cluster, prime/big first** (then performance, then efficiency), and the **GPU last**: the
 *    prime cluster is the biggest power hog and least often the limiter, so it gives up its slack first
 *    (often "for free", with no FPS cost), then the GPU eases the rate down toward the target.
 *  - **Above** the target (with headroom) it trims; **below** the target it raises the binding domain
 *    (GPU first); **in-band** it holds. A trim that worsens **frame pacing** (more ≥33 ms hitches) is
 *    undone and that domain frozen one notch above its edge — the smoothness rail.
 *  - **Max** target (0) means uncapped: keep the clocks open, only thermal trims.
 *  - **Steady-render gate:** trimming + power-split learning only happen once the app has been
 *    *continuously* rendering for a few steps; a static/bursty screen (no FPS) holds and resets the gate.
 *  - Periodic **re-probe** clears the frozen set; a **stall** restores clocks fast; a **thermal** read
 *    forces a trim regardless.
 *
 * It pairs with the Balanced CPU governor (forced by the service), which scales frequency to load *under*
 * the caps. Device writes go through [writeCaps]/[releaseCaps], which reuse [PerformanceCommandBuilder]
 * — the same path as the manual tiers — so the caps are written and then **locked read-only (`chmod
 * 444`)**; otherwise the vendor perf/thermal daemon silently stomps `scaling_max_freq` back to full
 * (and the GPU's `min_pwrlevel` must be widened first or the cap snaps back). Unit tests inject no-ops
 * so the decision logic can be driven with FPS/jank sequences.
 *
 * **Aggressive park** (opt-in, [aggressivePark]): on heavy emulators the vendor perf HAL floors the
 * prime cluster's min frequency during gaming, so a frequency cap can't lower it. When the frame rate
 * is comfortably above target with the prime already trimmed to its floor (i.e. the prime isn't the
 * limiter), AutoTDP **offlines the prime cores** to drop their draw to zero — and re-onlines them the
 * instant FPS dips, jank rises, or it overheats/stalls. A cooldown after a failed park stops flapping.
 */
class AutoTuneController(
    private val writeCaps: (List<CpuPolicyInfo>, Map<Int, Int>) -> Unit = Companion::applyCapsToDevice,
    private val releaseCaps: (List<CpuPolicyInfo>) -> Unit = Companion::releaseCapsToDevice,
    private val setCoresOnline: (List<Int>, Boolean) -> Unit = Companion::setCoresOnlineToDevice,
) {

    /** Per-policy cap as a percent of that policy's max (CPU clusters + the synthetic GPU policy). */
    private val capPercent = HashMap<Int, Int>()

    /** The per-SoC power model this session learns into (loaded/persisted by the service). */
    var powerModel = PowerModel()

    /** Frame-rate target (fps) to regulate to; `0` = Max (uncapped). Set by the service per session. */
    var targetFps: Int = 0

    /** Opt-in: offline the prime cores when they aren't the limiter (set by the service per session). */
    var aggressivePark: Boolean = false

    /** Efficiency↔smoothness lean (set by the service per session; scales the margin gate + harvest). */
    var bias: AutoTdpBias = AutoTdpBias.EFFICIENT

    /** Odin-only power tuning: the watt cap ([powerCeilingW]) + the prime-walled settle. Both assume the Odin's
     *  tight chassis envelope and vendor-FLOORED prime. The SD 8 Gen 2 (Thor/RP6) has a scaling prime and a
     *  different chassis, so the service turns this OFF there (see [appliesOdinPowerTuning]); AutoTDP then just
     *  chases the target. The thermal ceiling stays on as a universal safety backstop regardless. */
    var wattCapAndSettleEnabled: Boolean = true

    /** The plan's [ControllerRail]s this session runs (set by the service per session from the device profile).
     *  Empty = the 1.20 controller on every path. Session config like [targetFps]: [reset] keeps it. */
    var rails: Set<ControllerRail> = emptySet()

    /**
     * DEV-ONLY ([com.kei.pulse.model.CapSweep]): while set, [step] holds these caps (policy id -> %) and decides
     * nothing — no trim, raise, park or learning — so a dose-response sweep measures the game, not the controller.
     * Null in normal use. [release] clears it.
     */
    var devHoldCaps: Map<Int, Int>? = null

    /**
     * Android's own thermal status (`PowerManager.THERMAL_STATUS_*`, 0 NONE … 6 SHUTDOWN), set by the service before each
     * step. Read only under [ControllerRail.ANDROID_THERMAL].
     */
    var androidThermalStatus: Int = 0

    /**
     * Android's thermal headroom FORECAST (`PowerManager.getThermalHeadroom`, 1.0 = severe throttling), set by the service
     * at most every 10 s; null or NaN = unsupported or not read yet. Read only under [ControllerRail.THERMAL_BUDGET].
     */
    var thermalHeadroom: Float? = null

    /**
     * [ControllerRail.POWER_TARGET]: the smoothed draw has stayed over the bias's watt limit for [OVER_LIMIT_CONFIRM] steps
     * — the scene needs more than the limit at this frame rate, after the harvest took what it could (the overlay says so).
     */
    val isOverPowerLimit: Boolean get() = overLimitStreak >= OVER_LIMIT_CONFIRM

    /** The bias's watt limit (W) — the POWER_TARGET the controller works toward; under THERMAL_BUDGET the heat-cut budget. */
    val powerLimitW: Float
        get() = if (budgetOn()) thermalBudget.budgetW(gateParams().powerCeilingW) else gateParams().powerCeilingW

    /** THERMAL_BUDGET: the limit the fast draw is held under right now (burst or budget, W); -1 = off or no reading. */
    val budgetLimitW: Float get() = if (budgetOn()) thermalBudget.limitW(gateParams().powerCeilingW) else -1f

    /**
     * THERMAL_BUDGET: the held budget is costing frames — the draw sits at the budget while the game runs under its target
     * (with hysteresis, so one good window doesn't blink it off). The overlay says so: "CAPPED AT 11 W · TRY 40 FPS".
     */
    val isBudgetCapping: Boolean get() = budgetOn() && budgetCapScore >= BUDGET_CAP_CONFIRM

    /** The bias's own watt limit (W), before any heat cut — the number the user chose (the overlay states it). */
    val modeLimitW: Float get() = gateParams().powerCeilingW

    /**
     * THERMAL_BUDGET: over the limit with every lever at its floor — the limit is out of reach (a domain PULSE never caps, the
     * prime, carries the rest), so the budget stands aside and lateness may raise again until the draw is back under it.
     */
    val isBudgetExhausted: Boolean get() = budgetOn() && budgetExhausted

    /** THERMAL_BUDGET: the draw averaged over the budget's time constant (W); -1 = off or no reading. */
    val budgetSlowW: Float get() = if (budgetOn()) thermalBudget.slowW else -1f

    /** The smoothed system draw (W) the power rules act on; -1 while charging or unknown. */
    val smoothedDrawW: Float get() = drawWEma

    /** [ControllerRail.ANDROID_THERMAL] shed heat within the last [THERMAL_PROTECT_HOLD_TICKS] steps (the overlay says so). */
    val isThermalProtecting: Boolean get() = thermalProtectHold > 0

    /** CPU clusters whose `scaling_max` AutoTDP never writes (all but [autoTdpMaxWriteIds]); set with [rails]. A cap
     *  "raise" there moves nothing on the hardware — under [ControllerRail.RAISE_WRITTEN_ONLY] they stay pinned. */
    var unwrittenCpuIds: Set<Int> = emptySet()

    /** Which decide() rule produced the last action (`why=` in the tick log) — the controller explaining itself. */
    var lastWhy: String = "-"
        private set

    private var fpsEma = 0f
    private var jankEma = 0f
    private var jankAtLastTrim = 0f
    private var lastTrimPolicy: Int? = null // policy id of the last single trim (feedback + learning)
    private var wBeforeTrim: Float? = null // draw (W) just before the last single-domain trim
    private val edged = HashSet<Int>() // policies whose further trimming costs frames/smoothness
    private var reprobeCounter = 0
    private var gpuIdleStreak = 0 // consecutive steps the 3D GPU is idle (media) — drops its harvest floor
    private var steadyCount = 0 // consecutive steps with real, continuous rendering
    private var primeParked = false // prime cores currently offlined
    private var parkSteady = 0 // consecutive steps eligible to park (hysteresis)
    private var parkCooldown = 0 // steps to wait before re-parking after a park hurt FPS
    private var jankAtPark = 0f
    private var bottleneck = Bottleneck.NONE // which domain is the limiter this step (Bug 6)
    private var cpuPeakPct = -1 // busiest PRIME-cluster core %, this step (park guard; -1 = unknown)
    private var cpuCorePeakPct = -1 // busiest single core across ALL CPUs (hot-thread bottleneck; -1 = unknown)
    private var clusterPeakPct: Map<Int, Int>? = null // per CPU cluster: its own busiest core (headroom + decay)
    private var clockFracMap: Map<Int, Float>? = null // per domain: actual clock / cap (headroom = busy AT the cap)
    private var sessionSettled = false // game has rendered continuously long enough that the initial load is done
    private var notRenderingStreak = 0 // consecutive not-rendering steps (in-emulator game switch / load detection)
    private var parkHurtCount = 0 // times parking cost frames this session (grows the re-park cooldown)
    private var fpsBeforeTrim = 0f // smoothed fps just before the last single trim (fps-regret backoff)
    private var pendingRaise: Int? = null // domain raised on spec, awaiting an fps response (clock-probe)
    private var fpsBeforeRaise = 0f // smoothed fps when [pendingRaise] was set
    private val raiseStalled = HashSet<Int>() // domains where raising stopped moving fps (content-capped)
    private val raiseStallStreak = HashMap<Int, Int>() // consecutive no-response probes per domain (confirm gate)
    private var raiseStallCounter = 0 // ticks since [raiseStalled] last cleared (slow re-probe)
    // Learned per-domain floor (cap %): ratchets UP when a trim hurts so a domain settles at its knee
    // instead of being re-trimmed to CPU_MIN every reprobe (the perf-cluster oscillation). Decays slowly.
    private val domainFloor = HashMap<Int, Int>()
    private var floorDecayCounter = 0
    // Recovery lockout: a *sustained* dip/roughness means we've harvested into — or a scene change caused —
    // a real stutter. Stop harvesting, snap the caps back up to the last smooth point, and raise the limiter
    // (the saturated GPU first) until frames recover; then a learned-floor bump + a short cooldown prevent
    // an immediate relapse (the TRIM↔RAISE flip-flop that left fps at 42–55 for ~90 s in the field log).
    private var gpuBusyPct = -1 // raw GPU busy% (saturation at current clock) this step (GPU-first recovery)
    private var cpuBusyPct = -1 // aggregate CPU load% this step (not-clock-bound harvest signal)
    private var drawWEma = -1f // smoothed system draw (W) on battery; -1 = charging/unknown (power ceiling off)
    private var primeBoundStreak = 0 // consecutive prime-bound below-target ticks → latches "target unreachable"
    private var primeBoundReleaseStreak = 0 // consecutive reach-target / bottleneck-shift ticks → releases the latch
    private var primeBoundLatched = false // settle is LATCHED on; a lucky fps spike can't knock it loose into a chase
    private var powerCooldown = 0 // ticks left suppressing fps-chase raises after the power ceiling fired (anti-bounce)
    private var frameTimeTailMs = -1f // worst present-to-present (ms) this step; -1 = unknown (margin gate)
    private var tailEma = 0f // EMA of the frametime tail; the gate acts on THIS (not the raw worst) so an
    // isolated emulator spike doesn't trip it — only a sustained rough tail does. Smoothing + thresholds are
    // bias-scaled (see [gateParams]): EFFICIENT smooths hard + high thresholds (ignore jitter, harvest);
    // SMOOTH reacts fast + low thresholds (protect frames).
    private var marginOverStreak = 0 // consecutive holding-but-tail-over-budget steps (pre-raise confirm)
    private var troubleStreak = 0 // consecutive rough ticks (toward engaging the lockout)
    private var recoverStreak = 0 // consecutive smooth ticks while locked (toward releasing it)
    private var jankLocked = false // in recovery: harvesting suppressed, raising to recover
    private var lastJankRaw = 0 // this window's own jank count (the lockout's spike filter under the late rail)
    // THERMAL_STANDDOWN: one ceiling episode (from the first tick at the ceiling until the chip is CEILING_EXIT_C under it)
    private var ceilingEpisode = false
    private var ceilingTrims = 0
    private val ceilingSnapshot = HashMap<Int, Int>() // the caps before the episode's first trim
    private var ceilingStandDown = 0 // steps left leaving the heat to the device's own thermal protection
    private var harvestCooldown = 0 // ticks to keep harvesting suppressed after a recovery
    private var overLimitStreak = 0 // POWER_TARGET: steps over the watt limit with nothing left to trim smoothly
    private var mainSaturatedStreak = 0 // MAIN_CEILING: steps at the ceiling with the main cores maxed out
    private var mainCeilingLifted = false // MAIN_CEILING: this session's game proved it needs the main cluster's top clocks
    private var overPowerNow = false // POWER_TARGET: the smoothed draw is over the watt limit this step
    // THERMAL_BUDGET ([com.kei.pulse.model.ThermalBudget]): the slow average + heat cut, and the pacing of its trims
    private val thermalBudget = com.kei.pulse.model.ThermalBudget()
    private var budgetTrimCooldown = 0
    private var budgetCapScore = 0 // THERMAL_BUDGET: hysteresis count toward [isBudgetCapping]
    private var budgetExhausted = false // THERMAL_BUDGET: over the limit with nothing left to trim — standing aside
    private var budgetReachMisses = 0 // THERMAL_BUDGET: failed trims in a row with the draw clearly over the limit
    private var thermalProtectHold = 0 // ANDROID_THERMAL: steps left to report "cooling" after the last heat shed
    private val lastGoodCaps = HashMap<Int, Int>() // caps at the last smooth, in-band operating point
    private val lockRaised = HashSet<Int>() // domains raised during this lockout (floor-pinned on exit)
    // B4 — the LATE_FRAME rail (see [lateRail]). All of it is inert while the rail is off.
    private var lateEma = -1f // EMA of the late-present count per 2 s window; -1 = never known this session
    private var lateRef = -1f // the lateness when the current harvest descent began (-1 = not yet known)
    private var lateSamples = 0 // known late windows this session (the reference needs a few before it judges)
    private var lateBlock = false // THIS step: no path may trim (lateness up, or a trim is still being judged)
    private var lateHigh = false // THIS step: lateness itself is over the game's reference + budget (parking waits)
    private var lateOverStreak = 0 // consecutive steps with lateEma over the raise trigger
    private var lateRaiseCooldown = 0 // steps before the next lateness raise (let the last one show)
    private var stepsSinceHarvestTrim = Int.MAX_VALUE // a new descent starts after a pause in harvesting
    private var trimEvalId: Int? = null // the domain whose harvest trim is being judged…
    private var trimEvalSum = 0 // …the late presents counted since it…
    private var trimEvalSteps = 0 // …over how many windows…
    private var trimEvalAge = 0 // …and steps since it (a guard if late counts stop arriving)
    private var trimEvalLoad = -1 // …and the trimmed domain's busiest load in the judged windows that had late frames
    private var trimEvalAlibi = -1 // …and the hottest never-written CPU domain in those windows (where the work went)
    private var lastHarvestTrimId: Int? = null // the most recently harvest-trimmed domain (any age)
    private var lateProbeId: Int? = null // a domain raised for lateness, awaiting its effect…
    private var lateBeforeProbe = 0f // …the lateEma when it was raised…
    private var lateProbeAge = 0 // …and how many steps ago…
    private var lateProbeStart = 0 // …its cap before the probe began (a useless climb is handed back whole)…
    private var lateProbeSteps = 0 // …and how many raise steps it has climbed
    private val lateStalled = HashSet<Int>() // domains whose lateness raise didn't help (re-tested every ~60 s)
    private var lateStallCounter = 0 // steps since [lateStalled] was last cleared
    // B5 — KNEE_MEMORY
    private val kneeCalm = HashMap<Int, Int>() // per floored domain: consecutive calm, lightly loaded steps (decay evidence)
    private var stepsSinceUnsafe = Int.MAX_VALUE // steps since a thermal/power trim or a stutter lockout (good-caps gate)
    private var kneeBlindCounter = 0 // the slow safety-net decay (a floor learned from noise must still come down)

    /** Which clock domain is the bottleneck — protected from trimming, prioritized for raising. */
    private enum class Bottleneck { NONE, CPU, GPU }

    /** From the busy% signals: the saturated domain (≥ [BOUND_THRESHOLD]); the higher one wins a tie. */
    private fun computeBottleneck(cpuBusy: Int?, gpuBusy: Int?, cpuCorePeak: Int?): Bottleneck {
        val g = gpuBusy ?: -1
        val c = cpuBusy ?: -1
        val pk = cpuCorePeak ?: -1
        val gpuBound = g >= BOUND_THRESHOLD
        // CPU-bound on AGGREGATE load, or on a single hot core: one pegged game/emulator thread eats most of
        // a frame's budget but reads low on the 8-core aggregate (~18%), so without the per-core signal the
        // limiter is invisible and PULSE raises the GPU (the wrong domain) while the perf cluster starves.
        val cpuBound = c >= BOUND_THRESHOLD || (pk >= CPU_CORE_BOUND && pk - c >= CPU_CORE_GAP)
        return when {
            gpuBound && (!cpuBound || g >= c) -> Bottleneck.GPU
            cpuBound -> Bottleneck.CPU
            else -> Bottleneck.NONE
        }
    }

    /** True if [p] belongs to the current bottleneck domain (so it shouldn't be trimmed for power). */
    private fun isBottleneck(p: CpuPolicyInfo): Boolean = when (bottleneck) {
        Bottleneck.GPU -> p.isGpu
        Bottleneck.CPU -> !p.isGpu
        Bottleneck.NONE -> false
    }

    /** The late-frame count the last [step] received (-1 = unknown) — read by the log and, from B4, the late rail. */
    var lastLateFrames: Int = -1
        private set

    /** The late-frame EMA the rail judges (-1 = unknown) — the tick log's `lateE=`. */
    val lateEmaValue: Float get() = lateEma

    /** True while the prime cores are offlined (for the overlay readout). */
    val isPrimeParked: Boolean get() = primeParked

    /** True while the prime-walled settle is latched — the `stl=` diagnostic-log marker. */
    val isPrimeWalled: Boolean get() = primeBoundLatched

    /** How many domains are currently judged content-capped (raising them didn't move fps) — for the log. */
    val stalledDomainCount: Int get() = raiseStalled.size

    /** The current bottleneck domain, for the diagnostic log ("CPU"/"GPU"/"-"). */
    val bottleneckLabel: String
        get() = when (bottleneck) {
            Bottleneck.CPU -> "CPU"
            Bottleneck.GPU -> "GPU"
            Bottleneck.NONE -> "-"
        }

    /** Read-only view of the current caps (policy id → percent) for the overlay readout. */
    val caps: Map<Int, Int> get() = capPercent.toMap()

    fun capFor(policyId: Int): Int = capPercent[policyId] ?: 100

    /** 0..100 confidence in the learned CPU/GPU power split, for the overlay "learning…" line. */
    fun learnedPercent(): Int =
        if (powerModel.hasSplit()) 100
        else (powerModel.splitSamples * 100 / PowerModel.MIN_SPLIT_SAMPLES).coerceIn(0, 99)

    fun reset() {
        capPercent.clear()
        ceilingEpisode = false
        ceilingTrims = 0
        ceilingSnapshot.clear()
        ceilingStandDown = 0
        fpsEma = 0f
        jankEma = 0f
        jankAtLastTrim = 0f
        lastTrimPolicy = null
        wBeforeTrim = null
        edged.clear()
        raiseStalled.clear()
        raiseStallStreak.clear()
        raiseStallCounter = 0
        domainFloor.clear()
        floorDecayCounter = 0
        pendingRaise = null
        reprobeCounter = 0
        gpuIdleStreak = 0
        steadyCount = 0
        primeParked = false
        parkSteady = 0
        parkCooldown = 0
        parkHurtCount = 0
        sessionSettled = false
        notRenderingStreak = 0
        bottleneck = Bottleneck.NONE
        gpuBusyPct = -1
        cpuBusyPct = -1
        drawWEma = -1f
        primeBoundStreak = 0
        primeBoundReleaseStreak = 0
        primeBoundLatched = false
        powerCooldown = 0
        troubleStreak = 0
        recoverStreak = 0
        jankLocked = false
        harvestCooldown = 0
        overLimitStreak = 0
        overPowerNow = false
        thermalBudget.reset()
        budgetTrimCooldown = 0
        budgetCapScore = 0
        budgetExhausted = false
        budgetReachMisses = 0
        mainSaturatedStreak = 0
        mainCeilingLifted = false
        thermalProtectHold = 0
        frameTimeTailMs = -1f
        tailEma = 0f
        marginOverStreak = 0
        lastGoodCaps.clear()
        lockRaised.clear()
        lateEma = -1f
        lateRef = -1f
        lateSamples = 0
        kneeBlindCounter = 0
        lateBlock = false
        lateHigh = false
        lateOverStreak = 0
        lateRaiseCooldown = 0
        stepsSinceHarvestTrim = Int.MAX_VALUE
        trimEvalId = null
        trimEvalSum = 0
        trimEvalSteps = 0
        trimEvalAge = 0
        trimEvalLoad = -1
        trimEvalAlibi = -1
        lastHarvestTrimId = null
        lateProbeId = null
        lateBeforeProbe = 0f
        lateProbeAge = 0
        lateProbeStart = 0
        lateProbeSteps = 0
        lateStalled.clear()
        lateStallCounter = 0
        kneeCalm.clear()
        stepsSinceUnsafe = Int.MAX_VALUE
        // Note: powerModel is intentionally preserved (it carries across sessions/apps).
    }

    /**
     * Warm-start from a previous session's converged caps for this app (Step 5 memory): apply them as
     * the starting point so the loop only has to fine-tune, not re-discover from full clocks.
     */
    fun warmStart(policies: List<CpuPolicyInfo>, savedCaps: Map<Int, Int>, floors: Map<Int, Int> = emptyMap()) {
        if (savedCaps.isEmpty() && floors.isEmpty()) return
        for (p in policies) {
            // B5: a remembered knee is seeded as the domain's floor, and the start cap never sits below it
            floors[p.id]?.let { f -> domainFloor[p.id] = f.coerceIn(minFor(p), minOf(100 - stepFor(p), maxFor(p))) }
            val saved = savedCaps[p.id] ?: continue
            capPercent[p.id] = maxOf(saved, domainFloor[p.id] ?: 0, harvestFloor(p)).coerceIn(minFor(p), maxFor(p))
        }
        pinUnwritten(policies)
        if (capPercent.isNotEmpty()) writeCaps(policies, caps)
    }

    /**
     * Field 2: how far above a REMEMBERED point a session opens (cap %), for [p] under the late rail; 0 otherwise. The
     * session's lateness reference is measured in its opening windows — opened right on a remembered (possibly too
     * low) point, it took 13 late/min as "the game's own" (Queen's Domain). One bias margin above it, the reference is
     * clean and the paced harvest walks back down, each step judged against it. Set [rails] and [bias] first.
     */
    fun warmStartMargin(p: CpuPolicyInfo): Int =
        if (lateRailOn() && !(!p.isGpu && p.id in unwrittenCpuIds)) gateParams().lateMarginSteps * stepFor(p) else 0

    /** What this session learned about the game's knee (B5): its floors, and its last smooth caps when it ended safe. */
    data class KneeState(val floors: Map<Int, Int>, val goodCaps: Map<Int, Int>?)

    /**
     * The knee to remember, or null when nothing was learned. The good caps are left out when the session is ending in
     * (or just after) a thermal/power trim or a stutter lockout — that is no operating point to start the next one at.
     */
    fun kneeState(): KneeState? {
        if (domainFloor.isEmpty() && lastGoodCaps.isEmpty()) return null
        val safe = !jankLocked && stepsSinceUnsafe >= KNEE_SAFE_STEPS && lastGoodCaps.isNotEmpty()
        // a floor at full clocks says "never harvest" — not a knee worth carrying into the next session
        return KneeState(domainFloor.filterValues { it < 100 }, if (safe) lastGoodCaps.toMap() else null)
    }

    /** A live bias/target change (B5): the old key's floors no longer apply — take [floors] (the new key's) instead. */
    fun reseedKnees(policies: List<CpuPolicyInfo>, floors: Map<Int, Int>) {
        domainFloor.clear()
        kneeCalm.clear()
        lastGoodCaps.clear() // the old key's smooth point is not this key's (review fix)
        var raised = false
        for (p in policies) {
            val f = floors[p.id]?.coerceIn(minFor(p), 100 - stepFor(p)) ?: continue
            domainFloor[p.id] = f
            if ((capPercent[p.id] ?: 100) < f) {
                capPercent[p.id] = f
                raised = true
            }
        }
        if (raised) writeCaps(policies, caps) // the device must hold what the controller now reports
    }

    /**
     * Advance one step and apply the caps if they changed.
     *
     * @param fps smoothed source frame rate (null/0 ⇒ not rendering → gate resets, holds)
     * @param jankFrames ≥33 ms presents in the last window (frame-pacing roughness)
     * @param drawW live system draw (W) on battery, null while charging/unknown — across a single-domain
     *   trim its delta is folded into [powerModel] to learn this SoC's CPU/GPU power split.
     * @param cpuBusyPercent AGGREGATE CPU load (0..100) — the CPU bottleneck signal (so one busy thread
     *   doesn't shield the whole CPU from trimming)
     * @param gpuBusyPercent raw GPU busy% (0..100) — the GPU bottleneck signal. Together these decide
     *   which domain is the limiter so AutoTDP protects it and only trims the one with slack (Bug 6).
     * @param cpuPeakPercent busiest single CPU core (0..100) — used only as a guard so aggressive park
     *   won't offline a prime that's running a pegged render thread.
     * @param worstFrameMs worst present-to-present interval (ms) in the last window — the frametime TAIL.
     *   The average rate can still read on-target while the tail creeps toward the frame budget right before a
     *   scene-transition misses; this lets the controller pre-empt the stutter instead of only reacting (via
     *   the jank lockout) after frames already dropped.
     */
    fun step(
        policies: List<CpuPolicyInfo>,
        fps: Float?,
        jankFrames: Int?,
        drawW: Float?,
        cpuTempC: Int?,
        gpuTempC: Int?,
        cpuBusyPercent: Int? = null,
        gpuBusyPercent: Int? = null,
        cpuPeakPercent: Int? = null,
        cpuCorePeakPercent: Int? = null,
        worstFrameMs: Float? = null,
        // True when [fps] is the reader's HELD last-good sample, not a fresh measurement. A frozen game
        // reads exactly like this for the hold window — parking must treat it as "possibly not rendering"
        // (unpark, never park) instead of proof of health (the freeze-mask fix). Default false keeps the
        // replay harness/fixtures (which have no staleness field) byte-identical.
        fpsIsHeld: Boolean = false,
        // Late presents in the controller's 2 s window (B1: >= half a vsync past the target's frame period; null =
        // unknown). B1 only records it — no decision reads it yet — so every existing path is unchanged.
        lateFrames: Int? = null,
        // Per CPU cluster (policy id), the busiest of ITS OWN cores (review fix): the headroom line judges each domain by
        // its own load — the all-core peak let a busy prime core hold the main cluster up. Null = fall back to the
        // all-core peak (the replay harness and older callers).
        clusterPeaks: Map<Int, Int>? = null,
        // Per domain (policy id, the GPU included): its ACTUAL clock as a fraction of its cap (field 1). A busy % only
        // means saturation when the clock is at the cap — the GPU's devfreq governor holds ~75 % busy at a low clock by
        // design. Null / missing = assume at the cap (the replay harness and older callers keep today's behaviour).
        clockFrac: Map<Int, Float>? = null,
    ): Decision {
        lastLateFrames = lateFrames ?: -1
        lastJankRaw = jankFrames ?: 0
        clusterPeakPct = clusterPeaks
        clockFracMap = clockFrac
        // Attribute the previous single-domain trim's draw delta before this step changes anything.
        val prev = lastTrimPolicy
        val before = wBeforeTrim
        if (prev != null && before != null && drawW != null) {
            val isGpu = policies.firstOrNull { it.id == prev }?.isGpu == true
            val domain = if (isGpu) PowerModel.Domain.GPU else PowerModel.Domain.CPU
            powerModel = powerModel.observe(domain, before - drawW)
        }

        // Steady-render gate: a static/bursty screen (no FPS) never gets tuned or learned from.
        if (fps == null || fps <= 0f) {
            // A SUSTAINED render gap = a new game/content loading in the same emulator ⇒ re-arm the settle
            // gate ("relearn on launch"). A brief 1-2 tick fps-read miss stays below the threshold so it
            // doesn't needlessly re-arm mid-game.
            notRenderingStreak++
            onRenderingStopped(policies, sustained = notRenderingStreak >= SESSION_RESET_TICKS)
            lastWhy = "not-rendering"
            return Decision(Action.HOLD, caps)
        }
        notRenderingStreak = 0
        devHoldCaps?.let { hold ->
            if (primeParked) { // a sweep step measures the cores as the scheduler uses them: never parked
                setCoresOnline(primeCores(policies), true)
                primeParked = false
                parkSteady = 0
            }
            var changed = false
            for (p in policies) {
                val c = hold[p.id] ?: continue
                if (capPercent[p.id] != c) {
                    capPercent[p.id] = c
                    changed = true
                }
            }
            if (changed) writeCaps(policies, caps)
            lastWhy = "dev-hold"
            return Decision(Action.HOLD, caps)
        }
        steadyCount++
        // Park gate: don't offline the prime until the game has actually settled into continuous play. A
        // load renders erratically — frames stall and stutter, which resets steadyCount above — so it can
        // never reach this run length; real gameplay (frame-capped or uncapped) sails past it. Latched for
        // the session so a mid-game stutter can't re-trigger the caution and block re-parking.
        if (steadyCount >= PARK_SETTLE_TICKS) sessionSettled = true
        fpsEma = if (fpsEma <= 0f) fps else fpsEma * (1f - FPS_ALPHA) + fps * FPS_ALPHA
        jankEma = jankEma * (1f - JANK_ALPHA) + (jankFrames ?: 0).toFloat() * JANK_ALPHA
        cpuPeakPct = cpuPeakPercent ?: -1
        cpuCorePeakPct = cpuCorePeakPercent ?: -1
        cpuBusyPct = cpuBusyPercent ?: -1
        gpuBusyPct = gpuBusyPercent ?: -1
        frameTimeTailMs = worstFrameMs ?: -1f
        if (frameTimeTailMs > 0f) {
            val a = gateParams().alpha
            tailEma = if (tailEma <= 0f) frameTimeTailMs else tailEma * (1f - a) + frameTimeTailMs * a
        }
        // B4: smooth the late-present count (an unknown window leaves the EMA where it was).
        if (lateRailOn()) lateFrames?.takeIf { it >= 0 }?.let { l ->
            val a = gateParams().lateAlpha
            lateEma = if (lateEma < 0f) l.toFloat() else lateEma * (1f - a) + l * a
            lateSamples++
            if (lateRef < 0f || lateSamples <= LATE_REF_MIN_SAMPLES) lateRef = lateEma // the opening reference
            trimEvalId?.let { id ->
                trimEvalSum += l
                trimEvalSteps++
                if (l > 0) {
                    trimEvalLoad = maxOf(trimEvalLoad, judgedLoad(id))
                    trimEvalAlibi = maxOf(trimEvalAlibi, unwrittenHotLoad())
                }
            }
        }
        val rawBottleneck = computeBottleneck(cpuBusyPercent, gpuBusyPercent, cpuCorePeakPercent)
        // Hysteresis on a hot-thread CPU bottleneck: the hot core's load fluctuates around the detect
        // threshold, and a momentary dip to NONE used to (mis)raise the GPU first — which, on an emulator
        // wave that no clock fixes, climbed the GPU to max for nothing (burned ~11 W / 50 °C). Hold CPU while
        // the core stays moderately busy AND the GPU isn't itself saturated, so the wave keeps feeding the
        // perf cluster instead of over-raising the GPU. A real GPU bottleneck (gpuBusy high) still overrides.
        bottleneck = if (rawBottleneck == Bottleneck.NONE && bottleneck == Bottleneck.CPU &&
            (cpuCorePeakPercent ?: -1) >= CPU_CORE_HOLD && (gpuBusyPercent ?: -1) < BOUND_THRESHOLD
        ) {
            Bottleneck.CPU
        } else {
            rawBottleneck
        }

        // Idle-GPU floor: during media the 3D GPU sits idle (video decode is fixed-function, so gpuBusy≈0),
        // yet the vendor daemon pins the clock to whatever ceiling we allow. Once the GPU has been idle for a
        // sustained stretch, let it harvest below the responsive gaming floor toward its true min (≈160 MHz).
        // The streak's hysteresis keeps games (gpuBusy fluctuates) on the higher floor; on the first sign of
        // real GPU work the floor — and the cap — snap back up so a heavy scene can still ramp quickly.
        policies.firstOrNull { it.isGpu }?.let { gpu ->
            val gpuIdle = (gpuBusyPercent ?: 100) <= GPU_IDLE_BUSY && bottleneck != Bottleneck.GPU
            gpuIdleStreak = if (gpuIdle) gpuIdleStreak + 1 else 0
            if (gpuIdleStreak == 0 && (capPercent[gpu.id] ?: 100) in 1 until GPU_MIN_PERCENT) {
                capPercent[gpu.id] = GPU_MIN_PERCENT // re-activation: restore the responsive floor at once
            }
        }

        // Smooth the system draw for the power ceiling: a single-tick spike must not trim, but a sustained
        // over-budget must. Stands down (-1) while charging/unknown so the ceiling can't act on a bad signal.
        drawWEma = when {
            drawW == null || drawW <= 0f -> -1f
            drawWEma < 0f -> drawW
            else -> drawWEma * (1f - DRAW_ALPHA) + drawW * DRAW_ALPHA
        }
        if (budgetOn()) {
            thermalBudget.update(drawW, com.kei.pulse.model.ThermalBudget.heat(androidThermalStatus, thermalHeadroom), gateParams().powerCeilingW)
        }
        val steady = steadyCount >= STEADY_TICKS
        pinUnwritten(policies)
        val ceilingClamped = clampMainCeiling(policies)
        val capsBefore = if (lateRailOn()) HashMap(capPercent) else null
        if (stepsSinceHarvestTrim < Int.MAX_VALUE) stepsSinceHarvestTrim++
        if (trimEvalId != null) trimEvalAge++
        if (thermalProtectHold > 0) thermalProtectHold--
        // THERMAL_BUDGET: no raise may take the draw over the budget's limit — every raise path, judged once here. A blocked
        // raise leaves the caps, the learned floors and the probe exactly as they were (the hard cap's cost: frames).
        val budgetCaps = if (budgetOn()) HashMap(capPercent) else null
        val budgetFloors = if (budgetCaps != null) HashMap(domainFloor) else null
        val budgetProbe = lateProbeId
        var action = decide(policies, fpsEma, jankEma, cpuTempC, gpuTempC, steady)
        // out of reach ([budgetExhausted]): the limit can't be met, so lateness gets its raises back (frames are not paid for
        // a limit no trim reaches — Odin, Queen's heavy city at 55 %: 18.7 vs stock's 5.9 late/min); nothing else may raise
        val lateRaiseWhileOutOfReach = budgetExhausted && lastWhy in BUDGET_OUT_OF_REACH_RAISES
        if (budgetCaps != null && budgetFloors != null && action == Action.RAISE && budgetBlocksRaise() && !lateRaiseWhileOutOfReach) {
            capPercent.clear()
            capPercent.putAll(budgetCaps)
            domainFloor.clear()
            domainFloor.putAll(budgetFloors)
            lateProbeId = budgetProbe
            pendingRaise = null
            action = why("budget-hold", Action.HOLD)
        }
        if (budgetOn()) {
            val sustained = gateParams().powerCeilingW
            val binding = lastWhy == "budget" || lastWhy == "budget-hold" ||
                (thermalBudget.slowW > 0f && thermalBudget.slowW >= thermalBudget.budgetW(sustained) * BUDGET_BINDING_FRAC)
            budgetCapScore = if (binding && fpsEma < targetFps * TARGET_HYST_LO) {
                (budgetCapScore + 1).coerceAtMost(BUDGET_CAP_MAX)
            } else {
                (budgetCapScore - 1).coerceAtLeast(0)
            }
        }
        if (capsBefore != null && action == Action.TRIM) noteTrim(policies, capsBefore)
        wBeforeTrim = if (action == Action.TRIM) drawW else null
        if (action != Action.HOLD || ceilingClamped) writeCaps(policies, caps)
        handlePrimeParking(policies, fpsEma, jankEma, cpuTempC, gpuTempC, steady, action, fpsIsHeld)
        return Decision(action, caps)
    }

    /**
     * Offline the prime cores when they're clearly not the limiter and let perf + GPU do the fine
     * frequency stepping. The prime can't be frequency-scaled below the vendor floor (~3.28 GHz) mid-game,
     * so offlining is the *only* way to cut its power — park it when AutoTDP has harvested its cap to the
     * floor, fps is holding the target, the prime cores themselves are idle, and it's cool/steady. This is
     * NOT gated on battery: AutoTDP means efficiency regardless of power source (parking also sheds heat).
     * Re-online the moment anything goes wrong; a cooldown after a park that hurt fps prevents flapping.
     */
    /**
     * The rendering-stopped safety block, shared by [step]'s not-rendering early return and the screen-off
     * pause ([pauseForScreenOff]). Safety: never hold the prime cores offline while nothing is rendering —
     * a prime parked just before rendering stopped (an in-emulator game switch, a load screen, a pause,
     * the display turning off) would otherwise stay offlined until the foreground PACKAGE changed — which
     * never happens inside a multi-game emulator — stranding controller/input threads on the dead cores.
     * Re-onlining is always the safe direction (parking re-arms once continuous rendering resumes).
     * [sustained] additionally re-arms the settle gate + drops the per-session park penalties so the next
     * render session re-learns its park decision from scratch.
     */
    private fun onRenderingStopped(policies: List<CpuPolicyInfo>, sustained: Boolean) {
        steadyCount = 0
        lastTrimPolicy = null
        lateProbeId = null // neither a probe nor a trim can be judged across a render gap
        trimEvalId = null
        wBeforeTrim = null
        bottleneck = Bottleneck.NONE
        if (primeParked) {
            setCoresOnline(primeCores(policies), true)
            primeParked = false
            parkSteady = 0
        }
        if (sustained) {
            sessionSettled = false
            parkCooldown = 0
            parkHurtCount = 0
        }
    }

    /**
     * Screen-off hand-off for the watcher's TOTAL-sleep gate: [step] stops being called entirely while the
     * display is off, so run the rendering-stopped safety NOW — re-online a parked prime (never leave cores
     * offline unattended) and re-arm the settle gate as a sustained gap would, so wake re-decides parking
     * from scratch. Session identity and the learned power model are untouched; stepping resumes on the
     * first screen-on tick.
     */
    fun pauseForScreenOff(policies: List<CpuPolicyInfo>) {
        notRenderingStreak = 0
        onRenderingStopped(policies, sustained = true)
    }

    private fun handlePrimeParking(
        policies: List<CpuPolicyInfo>,
        fps: Float,
        jank: Float,
        cpuTempC: Int?,
        gpuTempC: Int?,
        steady: Boolean,
        action: Action,
        fpsIsHeld: Boolean = false,
    ) {
        val cores = primeCores(policies)
        if (cores.isEmpty()) return
        val thermal = (cpuTempC ?: 0) >= THERMAL_C || (gpuTempC ?: 0) >= THERMAL_C
        val holding = fps >= targetFps * TARGET_HYST_LO // at/above target (works under a frame cap)
        if (primeParked) {
            val hurt = !holding // parking cost frames ⇒ the prime was needed after all
            // A HELD fps sample while parked = the game may have stopped presenting (a freeze onset looks
            // "healthy" for the reader's hold window) — unpark NOW rather than waiting the hold out. The safe
            // direction costs one cheap re-park later; the unsafe one is a frozen game with its prime offline.
            val unpark = !aggressivePark || thermal || targetFps <= 0 || fpsIsHeld ||
                hurt || jank > jankAtPark + JANK_TOL || action == Action.RAISE
            if (unpark) {
                setCoresOnline(cores, true)
                primeParked = false
                parkSteady = 0
                if (hurt) {
                    // A game that keeps needing the prime gets an ever-longer re-park cooldown, so the
                    // dip-on-unpark stops recurring (bursty emulators) instead of flapping every minute.
                    parkHurtCount++
                    parkCooldown = (PARK_COOLDOWN_TICKS * parkHurtCount).coerceAtMost(PARK_COOLDOWN_MAX)
                }
            }
            return
        }
        if (parkCooldown > 0) {
            parkCooldown--
            parkSteady = 0
            return
        }
        val prime = trimOrder(policies).firstOrNull { !it.isGpu }
        val primeAtFloor = prime != null && (capPercent[prime.id] ?: 100) <= minFor(prime)
        // Never park a prime whose own cores are still busy (cpuPeakPct = prime-cluster peak; unknown ⇒ allow).
        // Field 2: under the late rail the prime must be nearly IDLE, not merely un-pegged — Queen's Domain runs its game
        // thread there at 51-68 %; every park offlined it mid-frame (35-49 fps, 17-39 late) and the next trim took the blame.
        // Megabonk's prime sat at 3-28 % before its parks, which held 60 (parked was its best state: 98 % at 58+).
        val parkPeakMax = if (lateRailOn()) PARK_CPU_PEAK_MAX_LATE else PARK_CPU_PEAK_MAX
        val primeNotPegged = cpuPeakPct < 0 || cpuPeakPct < parkPeakMax
        // Don't park until the game has settled into continuous play (sessionSettled). During the initial
        // load the screen renders erratically — stalls and stutters — with the prime idle, which otherwise
        // looks parkable and only slows the load.
        // !fpsIsHeld: never step TOWARD a park on a held (stale) reading — eligibility is earned on fresh frames.
        // B4: parking is a trim too — never START one while frames are late over the rail's budget (any lateness
        // raise already un-parks, via the RAISE action below)
        val eligible = aggressivePark && steady && targetFps > 0 && !thermal && sessionSettled &&
            !fpsIsHeld && bottleneck != Bottleneck.CPU && primeNotPegged &&
            holding && jank <= PARK_JANK_MAX && primeAtFloor && !lateHigh
        parkSteady = if (eligible) parkSteady + 1 else 0
        if (parkSteady >= PARK_TICKS) {
            setCoresOnline(cores, false)
            primeParked = true
            jankAtPark = jank
            parkSteady = 0
        }
    }

    /** The prime cluster's offlinable cores (its cpuIds, never cpu0). */
    private fun primeCores(policies: List<CpuPolicyInfo>): List<Int> {
        // One CPU cluster known = no distinct prime: that list is missing the real prime (an all-offline
        // cluster's policy can't be read), and "the prime" would be the LITTLE cluster. 2026-11-15, Portal: a
        // list loaded while the prime was parked made AutoTDP park cores 1-5 (Wreckfest 18.5 fps on cpu0).
        if (policies.count { !it.isGpu } < 2) return emptyList()
        return trimOrder(policies).firstOrNull { !it.isGpu }?.cpuIds?.filter { it != 0 }.orEmpty()
    }

    /** Mutates the caps/edges and returns what it did. No device I/O here (that's [writeCaps]). */
    // Bottleneck awareness (Bug 6): which domain to trim/raise is decided by [bottleneck] (set in step
    // from live busy%). trimNext skips the bound domain; raiseNext prioritizes it. This keeps a GPU-bound
    // game's GPU up (no oscillation to the floor) and trims the CPU that actually has slack instead.
    private fun decide(
        policies: List<CpuPolicyInfo>,
        fps: Float,
        jank: Float,
        cpuTempC: Int?,
        gpuTempC: Int?,
        steady: Boolean,
    ): Action {
        if (++reprobeCounter >= REPROBE_TICKS) {
            reprobeCounter = 0
            edged.clear()
        }
        // Re-probe content-capped domains far less often than trim edges — clearing this every trim cycle
        // would re-probe a video every few seconds and waste power. Content does change though (a clip ends,
        // a cutscene starts), so re-test roughly once a minute.
        if (++raiseStallCounter >= RAISE_STALL_REPROBE_TICKS) {
            raiseStallCounter = 0
            raiseStalled.clear()
            // NB: keep raiseStallStreak across the reprobe. A domain that's still content-capped (video)
            // re-stalls on the very next no-response probe instead of paying the full confirm again, so the
            // reprobe stays a cheap 1-probe re-test; a domain whose content changed responds and resets.
        }
        // Slowly relax each learned floor by a notch so a domain re-tests whether the game's demand dropped
        // (a lighter scene). Far slower than the trim reprobe, so it doesn't re-introduce the bounce.
        if (stepsSinceUnsafe < Int.MAX_VALUE) stepsSinceUnsafe++
        if (kneeMemoryOn() && lateEma >= 0f) {
            evidenceDecay(policies, fps) // B5: a floor comes down after a long calm, light stretch…
            if (++kneeBlindCounter >= KNEE_BLIND_DECAY_TICKS) { // …or, as a safety net, every ~10 min regardless
                kneeBlindCounter = 0
                domainFloor.entries.removeIf { e ->
                    val p = policies.firstOrNull { it.id == e.key } ?: return@removeIf false
                    val lower = stepDown(p, e.value, minFor(p))
                    if (lower <= minFor(p)) true else { e.setValue(lower); false }
                }
            }
        } else if (++floorDecayCounter >= FLOOR_DECAY_TICKS) {
            floorDecayCounter = 0
            domainFloor.entries.forEach { e ->
                policies.firstOrNull { it.id == e.key }?.let { p ->
                    e.setValue(stepDown(p, e.value, minFor(p)))
                }
            }
        }
        if (harvestCooldown > 0) harvestCooldown--
        if (powerCooldown > 0) powerCooldown--
        if (lateRaiseCooldown > 0) lateRaiseCooldown--
        // Prime-WALLED LATCH: track whether the fps target is structurally unreachable — below target, a single
        // core PEGGED (the vendor-floored prime gating each frame), and the GPU has headroom (so it's not GPU-
        // bound: raising the GPU wouldn't help). Key off the RAW pegged-core + GPU-headroom signals, NOT the
        // aggregate bottleneck label (it flickers CPU/GPU/NONE on this noisy signal and never let the latch
        // build). Engage after [PRIME_BOUND_CONFIRM] such ticks; RELEASE only after [PRIME_BOUND_RELEASE] ticks
        // of genuinely reaching the FULL target (a lone 58-fps near-miss must NOT release it — that flutter was
        // the bug). Once latched the settle below outranks the recovery lockout, which otherwise fires forever on
        // a chronically-rough prime-walled game (jankEma ≫ LOCK_JANK) and pumps heat raising clocks that can't
        // lift a prime-gated frame.
        val reachedTarget = targetFps <= 0 || fps >= targetFps
        val below = targetFps > 0 && fps < targetFps * TARGET_HYST_LO
        // Gated to Odin power tuning: the SD 8 Gen 2's prime SCALES, so it must keep chasing (raising) — never
        // settle. With the flag off, primeWalled is always false ⇒ the latch never engages and both settle
        // short-circuits below are skipped.
        // The core must be TRULY PEGGED (>= CPU_CORE_WALL ~90), not merely busy: a light game (Megabonk) whose
        // hottest core sits at 66–81 % is NOT prime-gated — raising its clocks DOES lift fps — so it must keep
        // chasing/holding 60. Only a near-pegged core (Stray's vendor-floored Box64 thread, 95–100) is the real
        // wall the settle exists for. CPU_CORE_BOUND (65) is the bottleneck-detection bar; the settle needs the
        // stricter "actually maxed" bar or it strangles a cool 5 W / 44 °C mid-range game into GPU oscillation.
        // B3: under RAISE_WRITTEN_ONLY a pegged core is the wall only when it is the PRIME's (the vendor-floored cluster
        // AutoTDP never caps) or every written cluster is already open. A hot core on a main cluster PULSE itself capped
        // is self-inflicted — raise it; latching the settle there never releases (the sim's 98 %-busy deadlock).
        val hotCoreIsWall = !writtenOnly() || cpuPeakPct >= CPU_CORE_WALL || writtenCpuOpen(policies)
        if (!hotCoreIsWall && primeBoundLatched) {
            primeBoundLatched = false
            primeBoundStreak = 0
        }
        val primeWalled = wattCapAndSettleEnabled &&
            below && cpuCorePeakPct >= CPU_CORE_WALL && gpuBusyPct in 0 until BOUND_THRESHOLD && hotCoreIsWall
        if (primeWalled) {
            primeBoundStreak = (primeBoundStreak + 1).coerceAtMost(PRIME_BOUND_CONFIRM)
            if (primeBoundStreak >= PRIME_BOUND_CONFIRM) primeBoundLatched = true
            primeBoundReleaseStreak = 0
        } else if (reachedTarget) {
            primeBoundReleaseStreak++
            if (primeBoundReleaseStreak >= PRIME_BOUND_RELEASE) {
                primeBoundLatched = false
                primeBoundStreak = 0
            }
        } // else: below target but GPU-bound / flicker — preserve both streaks
        // B4 LATE_FRAME: the rail's state advances EVERY step, whichever rule decides it. Active only near the target
        // (a 40 fps scene at a 60 target is the below-target logic's job, as today) and never on a prime-walled game.
        val lateActive = lateRailOn() && lateEma >= 0f && targetFps > 0 && fps >= targetFps * LATE_ACTIVE_FRAC &&
            !primeBoundLatched && !primeWalled
        if (lateRailOn() && ++lateStallCounter >= LATE_RESTALL_TICKS) {
            lateStallCounter = 0 // re-test now and then whether clocks fix the lateness after all
            lateStalled.clear()
        }
        if (trimEvalId != null && trimEvalAge > LATE_EVAL_MAX_AGE) trimEvalId = null // late counts stopped: let go
        val lateG = gateParams()
        val ref = lateRef.coerceAtLeast(0f)
        lateOverStreak = if (lateActive && lateEma > ref + 2 * lateG.lateBudget) lateOverStreak + 1 else 0
        lateHigh = lateActive && lateEma > ref + lateG.lateBudget
        lateBlock = lateActive && (lateHigh || trimEvalId != null || lateSamples <= LATE_REF_MIN_SAMPLES)
        // Absolute thermal trip (last resort): shed heat ANY way, including the maybe-no-op prime — ignoring
        // edges AND learned floors (a floor pinned while chasing must not block the safety trim).
        if ((cpuTempC ?: 0) >= HARD_THERMAL_C || (gpuTempC ?: 0) >= HARD_THERMAL_C) {
            lastTrimPolicy = null
            return why("hard-thermal", if (trimNext(policies, ignoreEdges = true, ignoreFloor = true) != null) Action.TRIM else Action.HOLD)
        }
        // THERMAL_BUDGET: hold the draw under the budget's limit — ahead of the CRITICAL hold below, because the budget is
        // what keeps the device out of CRITICAL in the first place (its trims never go under MAIN_FLOOR, so the work stays
        // off the prime, and never touch the prime).
        if (budgetOn()) budgetDecide(policies)?.let { return it }
        // ANDROID_THERMAL (Odin field 2026-11-23): PULSE's sensors read 81-86 C while the hottest zones read 103-105 C and
        // Android reported EMERGENCY, so the 90 C trip above never fired. At Android's CRITICAL or worse AutoTDP HOLDS: no
        // raise (adds heat) and no cut. A first version cut like the 90 C trip (main 55 -> 35 %, GPU 100 -> 40 %) and the
        // draw ROSE 12-13 -> 14.5-16.7 W: the work moved onto the never-capped prime, whose cores were the hottest zones
        // (92-95 C). The device's own throttling (it held the prime at 3.51 GHz) is what sheds that heat.
        if (ControllerRail.ANDROID_THERMAL in rails && androidThermalStatus >= ANDROID_THERMAL_TRIP) {
            thermalProtectHold = THERMAL_PROTECT_HOLD_TICKS
            lastTrimPolicy = null
            pendingRaise = null
            // The smooth harvest still goes on, down to the floors and judged like any harvest trim: above MAIN_FLOOR the
            // work stays on the main cluster, so it sheds a little heat without spilling onto the prime. (A plain hold
            // froze a session that restarted mid-descent at 65 % — Odin, 2026-11-23.)
            if (lateRailOn() && lateActive && steady && !lateBlock && harvestCooldown == 0) {
                val trimmed = trimNext(policies, ignoreEdges = false)
                if (trimmed != null) {
                    lastTrimPolicy = trimmed
                    jankAtLastTrim = jank
                    fpsBeforeTrim = fps
                    return why("android-harvest", Action.TRIM)
                }
            }
            return why("android-thermal", Action.HOLD)
        }
        // Bias thermal CEILING (cascade backstop): hold the chip at/under the ceiling by trimming the REAL heat
        // levers (perf+GPU, NOT the vendor-floored prime), OVERRIDING the fps target. Set ABOVE the prime floor
        // (EFFICIENT 82 / BALANCED 84 / SMOOTH 87) so the fan gets first crack at the heat and the GPU isn't
        // strangled below its floor. Normal games run cool and never hit it.
        val ceilingC = gateParams().ceilingC
        if (ControllerRail.THERMAL_STANDDOWN in rails) {
            thermalStandDownCeiling(policies, maxOf(cpuTempC ?: 0, gpuTempC ?: 0), ceilingC)?.let { return it }
        } else if ((cpuTempC ?: 0) >= ceilingC || (gpuTempC ?: 0) >= ceilingC) {
            lastTrimPolicy = null
            return why("ceiling", if (thermalTrim(policies) != null) Action.TRIM else Action.HOLD)
        }
        // Bias POWER ceiling (the PRIMARY lever for the Odin's tiny chassis ~13–14 W envelope): cap the CAUSE
        // of heat (watts) ahead of the lagging temp. Hold draw under the envelope by trimming perf+GPU (skip
        // the prime — its draw can't be capped). Acts on the SMOOTHED draw so a single-tick spike doesn't trim;
        // stands down while charging (drawWEma -1) — the thermal ceiling above is the backstop then.
        val powerCeilingW = gateParams().powerCeilingW
        // Field 2: under the late rail the power ceiling acts only BELOW the target band (chasing). At the target it
        // saturated: Queen's Domain's power was in the never-capped prime pair, so trimming the main cluster and GPU
        // every tick took frames (72 % at target, 102 late/min) and no watts (12.9 -> 12.1 W). Heat is the ceilings' job.
        // THERMAL_STANDDOWN (Portal field 2026-11-22, Queen's Domain heavy city): below the band the power rule cut the
        // main cluster the game was bound on (own cores 66-83 % busy) to 1.15 GHz — 13 'power' trims in the block that
        // collapsed to 34 % at target, for ~1 W. Same rule as the ceiling: never trade frames for sub-trip watts.
        if (budgetOn()) {
            // THERMAL_BUDGET owns the watts (budgetDecide above, and the raise gate in step)
        } else if (ControllerRail.POWER_TARGET in rails) {
            // POWER_TARGET (2026-11-23): smooth first. The harvest already takes every watt it can without late frames;
            // over the limit the controller adds none on its own (no chase-raises, no pre-emptive headroom raises — the
            // late rail's lateness raises still run) and, once that has held for [OVER_LIMIT_CONFIRM] steps, reports it
            // (the overlay shows what the scene needs). No extra trims: judged "power trims" past the harvest saved
            // <= 0.04 W in the closed-loop sim and added 3-13 late/min (each was a risky step the late rail undid).
            val over = wattCapAndSettleEnabled && drawWEma > 0f && drawWEma > powerCeilingW
            overPowerNow = over
            if (over) powerCooldown = POWER_COOLDOWN_TICKS
            overLimitStreak = if (over) overLimitStreak + 1 else 0
        } else {
            overPowerNow = false
            val powerCutsTheGame = ControllerRail.THERMAL_STANDDOWN in rails &&
                thermalTrimCandidate(policies)?.let { carriesTheGame(it) } == true
            if (wattCapAndSettleEnabled && drawWEma > 0f && drawWEma > powerCeilingW && (!lateRailOn() || below) && !powerCutsTheGame) {
                powerCooldown = POWER_COOLDOWN_TICKS // hold off chase-raises for a few ticks so we don't bounce back over
                lastTrimPolicy = null
                return why("power", if (thermalTrim(policies) != null) Action.TRIM else Action.HOLD)
            }
        }
        // LATCHED prime-walled settle — placed ABOVE the recover/lockout/raise machinery on purpose. On a
        // chronically-rough prime-walled game the recovery lockout (jankEma ≫ LOCK_JANK) would fire EVERY tick
        // and pump heat raising clocks that can't lift a prime-gated frame — the raise→heat→thermal-trim→cool→
        // raise oscillation. When we've confirmed the wall AND the GPU isn't currently the bottleneck, just hold
        // (harvest the idle GPU) and let the thermal/power ceilings above shed heat. If the GPU IS saturated this
        // tick (a GPU-heavy moment), fall through so the normal logic can raise the real bottleneck.
        if (primeBoundLatched && gpuBusyPct in 0 until BOUND_THRESHOLD) {
            return why("settle", primeBoundSettle(policies, fps, jank, steady))
        }
        // Genuine stall (loading spike / very heavy scene): restore clocks fast and re-learn floors fresh.
        if (fps < RECOVER_FLOOR_FPS) {
            edged.clear()
            raiseStalled.clear()
            raiseStallStreak.clear()
            // B5: a load screen or stall says nothing about the knee — keep it (floors only ever hold clocks UP)
            if (!kneeMemoryOn()) domainFloor.clear()
            pendingRaise = null
            lastTrimPolicy = null
            return why("stall<20", if (raiseAll(policies)) Action.RAISE else Action.HOLD)
        }
        // Max target = uncapped: keep the clocks open; only the thermal guard above ever trims.
        if (targetFps <= 0) {
            lastTrimPolicy = null
            return why("max", if (raiseAll(policies)) Action.RAISE else Action.HOLD)
        }
        val lo = targetFps * TARGET_HYST_LO
        // Recovery lockout — the jank rail made *sustained*. One bad trim is caught by the single-undo rails
        // just below; a dip or roughness that persists for ≥ LOCK_ENTER_TICKS is a real stutter (we harvested
        // too far, or the scene got heavier). Then: stop harvesting, snap the caps up to the last smooth point
        // in one move ([enterLockout]), and raise the limiter — the saturated GPU first, the exact case a
        // hot-thread bn=CPU used to mis-serve by feeding the CPU while the GPU sat starved — until frames hold
        // for LOCK_RECOVER_TICKS. On release, pin the raised domains' floors and suppress harvesting for a
        // cooldown so the loop can't immediately dig back into the same stutter.
        // A real stutter shows up as frame-pacing *roughness* (uneven frame times), not merely a low rate.
        // Steady low-fps content — a 24 fps video under a 30 target — paces evenly (jank≈0), so it stays on
        // the harvest path and isn't mistaken for a clock-starved game. Triggering on fps-below-target alone
        // would conflate the two and pin clocks chasing an unreachable rate.
        // Field 2: under the late rail the current window must be rough ITSELF — the EMA alone kept one 2-second load
        // hitch "rough" for 3 ticks, which entered the lockout, raised the main cluster 65 -> 85 % with frames already
        // clean, and pinned 85 % as a remembered floor (11-14 W / 84 C for the rest of the session).
        val rough = jank >= LOCK_JANK && (!lateRailOn() || lastJankRaw >= LOCK_JANK)
        if (jankLocked) {
            recoverStreak = if (rough) 0 else recoverStreak + 1
            if (recoverStreak < LOCK_RECOVER_TICKS) {
                lastTrimPolicy = null
                return why("lockout", if (recoverRaise(policies)) Action.RAISE else Action.HOLD)
            }
            // the late rail learns knees (regretted trims, with the bias margin); a stutter recovery's level is not one
            if (!lateRailOn()) lockRaised.forEach { id -> capPercent[id]?.let { domainFloor[id] = maxOf(domainFloor[id] ?: 0, it) } }
            lockRaised.clear()
            jankLocked = false
            troubleStreak = 0
            harvestCooldown = LOCK_COOLDOWN_TICKS
            // fall through into the normal logic; the cooldown suppresses trims for the next few ticks
        } else {
            troubleStreak = if (rough) troubleStreak + 1 else 0
            if (troubleStreak >= LOCK_ENTER_TICKS) {
                enterLockout(policies)
                lastTrimPolicy = null
                return why("lockout", if (recoverRaise(policies)) Action.RAISE else Action.HOLD)
            }
        }
        // Smoothness rail: if the last trim worsened frame pacing, undo it, freeze it, and raise its floor.
        val last = lastTrimPolicy
        if (last != null && jank > jankAtLastTrim + JANK_TOL) {
            raiseAndLearnFloor(policies, last)
            lastTrimPolicy = null
            return why("jank-undo", Action.RAISE)
        }
        // FPS-regret rail: a trim that actually dropped frames (it WAS load-bearing) gets the same handling.
        // Under the late rail a drop TO the target is no cost (field 1: a re-pace burst at 89-103 fps after the cap send
        // made a fall back to 60 read as a 35 % regret, which learned the main cluster's floor at 95 % for the session).
        val regretRef = if (lateRailOn() && targetFps > 0) minOf(fpsBeforeTrim, targetFps.toFloat()) else fpsBeforeTrim
        if (last != null && fps < regretRef - regretRef * FPS_REGRET_FRAC) {
            raiseAndLearnFloor(policies, last)
            lastTrimPolicy = null
            return why("regret-undo", Action.RAISE)
        }
        // B4 LATE_FRAME rail: lateness a trim caused is undone; lateness over the allowance is probed with a raise.
        if (lateActive) lateRail(policies, cpuTempC, gpuTempC, steady)?.let { return it }
        // At/above target (overshooting, or holding under the Game-Mode cap): harvest the slack. Hill-climb
        // — trim the next non-bottleneck domain a notch; the rails above back it off if it costs frames.
        if (steady && fps >= lo) {
            // Remember this smooth, in-band point so a later stutter can snap straight back to it.
            if (jank < LOCK_JANK && !lateBlock) { // B4: a point with lateness over budget is not "good"
                lastGoodCaps.clear()
                lastGoodCaps.putAll(capPercent)
            }
            pendingRaise = null // climbed back into the band; any pending clock-probe is resolved
            // Frametime-margin early-warning: the AVERAGE rate still holds the target, but the worst-frame
            // TAIL is creeping toward the frame budget — a scene-transition is starting to miss before the
            // average collapses (and before jank accumulates enough to trip the recovery lockout). When a real
            // clock domain is saturated, PRE-RAISE it (predictive recovery; the lockout stays the backstop);
            // when nothing is saturated, raising can't help (emulator/IO overhead) so just stop harvesting.
            // Either way, never harvest deeper while the tail is tight.
            val gate = gateParams()
            val budgetMs = if (targetFps > 0) 1000f / targetFps else null
            val tail = tailEma.takeIf { it > 0f }
            val overBudget = budgetMs != null && tail != null && tail >= budgetMs * gate.overFrac
            // B4: with the late rail on, the 1-vsync-late range (25 ms at 60/120 Hz) is the late rail's — the tail gate
            // only holds the harvest for a tail of 2x budget or worse (SMOOTH's 1.3x stopped every harvest on any game
            // with one irreducible 25 ms frame per window).
            val nearFrac = if (lateRailOn() && lateEma >= 0f) maxOf(gate.nearFrac, LATE_TAIL_FRAC) else gate.nearFrac
            val tailTight = budgetMs != null && tail != null && tail >= budgetMs * nearFrac
            marginOverStreak = if (overBudget) marginOverStreak + 1 else 0
            if (marginOverStreak >= gate.confirm && bottleneck != Bottleneck.NONE) {
                marginOverStreak = 0
                lastTrimPolicy = null
                if (raiseNext(policies, raiseStalled) != null) return why("margin-raise", Action.RAISE)
            }
            if (harvestCooldown == 0 && !tailTight && !lateBlock) {
                val trimmed = trimNext(policies, ignoreEdges = false)
                if (trimmed != null) {
                    lastTrimPolicy = trimmed
                    jankAtLastTrim = jank
                    fpsBeforeTrim = fps
                    return why("harvest", Action.TRIM)
                }
            }
        }
        // Below the target. Don't assume low fps means "needs more clock" — *probe* and watch the response.
        if (fps < lo) {
            // Resolve the last clock-probe: did raising that domain actually move fps?
            val probe = pendingRaise
            var probeHelped = false
            if (probe != null && lateBlock) {
                pendingRaise = null // B4: lateness up — keep the clock; lateness, not fps, judges it now
            } else if (probe != null) {
                pendingRaise = null
                val needed = maxOf(RAISE_RESPONSE_FPS, fpsBeforeRaise * RAISE_RESPONSE_FRAC)
                if (fps <= fpsBeforeRaise + needed) {
                    // No response THIS probe — hand back the clock that did nothing (as before). But don't
                    // *latch* "content-capped" on a single bad probe: in a high-fps-variance game a wave can
                    // land on the probe and mask a real gain, which used to harvest into a stutter and stay
                    // stuck. Require the no-response SUSTAINED; any probe that moves fps resets the streak. A
                    // truly hard-capped video reads no response every time, so it still latches within a few.
                    trimOne(policies, probe)
                    lastTrimPolicy = null
                    val stall = (raiseStallStreak[probe] ?: 0) + 1
                    raiseStallStreak[probe] = stall
                    if (stall >= RAISE_STALL_CONFIRM) {
                        raiseStalled.add(probe)
                        // B3: keep the streak one short of the confirm, so the ~60 s re-probe is the one-probe re-test
                        // the comment above promises (the 1.20 path deleted it: every re-probe re-paid 3 probes).
                        if (writtenOnly()) raiseStallStreak[probe] = RAISE_STALL_CONFIRM - 1 else raiseStallStreak.remove(probe)
                    }
                    return why("probe-handback", Action.TRIM)
                } else {
                    raiseStallStreak.remove(probe) // it moved fps — reset; climb another notch below.
                    probeHelped = true
                }
            }
            // Prime-walled & target UNREACHABLE (pre-latch fallback): the GPU has headroom and a pegged core
            // gates the frame, so chasing only pumps heat. SETTLE structurally (the latch above handles it once
            // confirmed; this catches the first ticks if execution reaches here before the latch engages).
            if (primeWalled) return why("settle", primeBoundSettle(policies, fps, jank, steady))
            // Not clock-bound AND hot: below target with NO domain saturated (every busy% below the
            // bottleneck line ⇒ each has idle headroom ⇒ none is clock-starved), no probe just moved fps, and
            // the SoC is warm (≥ THERMAL_SOFT_C, just under the hard 85 °C trip). Raising a non-bottleneck to
            // full clock can't lift the rate (the limit is emulator overhead / a frame cap) and only adds
            // heat, which throttles fps *further* — the field log's CPU pinned at 3.5 GHz / 90 °C while only
            // 42 % busy, fps stuck ~50. Harvest toward the floor to shed heat at no fps cost. (Cool-and-not-
            // bound is left to the probe/content-cap path below, which still climbs when raising DOES help.)
            val hot = (cpuTempC ?: 0) >= THERMAL_SOFT_C || (gpuTempC ?: 0) >= THERMAL_SOFT_C
            // THERMAL_STANDDOWN (Thronefall on the Thor): a GPU-bound game below target at 80 C+ is clock-starved, not
            // "not clock-bound" — this block held (`hot`) instead of raising the GPU stock would run free. Let it raise.
            val thorGpuStarved = ControllerRail.THERMAL_STANDDOWN in rails && gpuBoundWithRoom(policies)
            if (!probeHelped && hot && !thorGpuStarved && (cpuBusyPct >= 0 || gpuBusyPct >= 0)) {
                // THERMAL_STANDDOWN: the ceiling just proved trims can't cool this chip — this harvest would re-starve
                // the same clocks it gave back. Hold (no trim, no pump) until the stand-down ends.
                if (ceilingStandDown > 0 && ControllerRail.THERMAL_STANDDOWN in rails) return why("hot-standdown", Action.HOLD)
                // Thermally bound below target: the last clock-probe didn't move fps and the SoC is warm.
                // Raising further just hits the 85 °C wall and throttles — or, on a maxed Box64 single thread /
                // vendor-floored prime, does nothing — which is Stray's 18 W / 91 °C chase. STOP pumping: harvest
                // the NON-bottleneck toward its hard floor (ignoreFloor — past any floor pinned while chasing) to
                // shed heat, and return here so we never reach the raise below — that's what breaks the pump cycle
                // while the SoC stays warm (no need to stall, which would unprotect the bottleneck). The pegged
                // CPU is left alone; the hard 85 °C guard trims it if heat keeps climbing. (This previously
                // required NO bottleneck, so a maxed-CPU emulated game — exactly Stray — was never caught.)
                pendingRaise = null
                if (steady && harvestCooldown == 0 && !lateBlock) {
                    val trimmed = trimNext(policies, ignoreEdges = false, ignoreFloor = true)
                    if (trimmed != null) {
                        lastTrimPolicy = trimmed
                        jankAtLastTrim = jank
                        fpsBeforeTrim = fps
                        return why("hot", Action.TRIM)
                    }
                }
                return why("hot", Action.HOLD)
            }
            // Don't raise INTO the power ceiling: within [POWER_RAISE_FRAC] of the watt envelope — OR during the
            // [powerCooldown] right after the cap fired — more clock just overheats for frames the chassis can't
            // sustain (the power rail above would trim it right back ⇒ oscillation). Hold at the budget. The
            // cooldown is the sticky part: it suppresses the chase even once the smoothed draw dips back under,
            // which is what stops the raise→spike→trim bounce. Safety raises (stutter recovery) above aren't gated.
            if (wattCapAndSettleEnabled && drawWEma > 0f &&
                (powerCooldown > 0 || if (budgetOn()) budgetBlocksRaise() else drawWEma >= gateParams().powerCeilingW * POWER_RAISE_FRAC)) {
                lastTrimPolicy = null
                return why("power-hold", Action.HOLD)
            }
            val raised = raiseNext(policies, raiseStalled)
            if (raised != null) {
                edged.remove(raised)
                pendingRaise = raised
                fpsBeforeRaise = fps
                lastTrimPolicy = null
                return why("raise", Action.RAISE)
            }
            // Raising is exhausted (everything raiseable is maxed or already proven useless) yet fps is
            // still below target ⇒ content-/externally-capped, not clock-starved. Mark every domain
            // content-capped so the harvest can trim even a high-load one (e.g. a video-compositing GPU that
            // reads as the "bottleneck"), then harvest toward the floor. A trim that really costs frames hits
            // the fps-regret rail above and is undone — so a genuinely maxed-but-too-heavy game stays pinned.
            if (steady && harvestCooldown == 0 && !lateBlock) {
                policies.forEach { raiseStalled.add(it.id) }
                val trimmed = trimNext(policies, ignoreEdges = false)
                if (trimmed != null) {
                    lastTrimPolicy = trimmed
                    jankAtLastTrim = jank
                    fpsBeforeTrim = fps
                    return why("exhausted", Action.TRIM)
                }
            }
        }
        lastTrimPolicy = null
        return why("hold", Action.HOLD)
    }

    /** Record which rule decided ([lastWhy]) and pass the action through. */
    internal fun poissonUpperForTest(lambda: Float, alpha: Double): Int = poissonUpper(lambda, alpha)

    private fun why(rule: String, action: Action): Action {
        lastWhy = rule
        if (rule in UNSAFE_RULES) stepsSinceUnsafe = 0
        return action
    }

    /**
     * B5 evidence decay: each floored domain counts consecutive CALM steps — at target, lateness at the game's own
     * reference, no stutter lockout, and the domain itself lightly loaded (CPU hot core under [KNEE_CPU_LIGHT] %, GPU
     * under [KNEE_GPU_LIGHT] %: the game got lighter, so its knee may be lower now). After [KNEE_DECAY_CALM_STEPS]
     * (~5 min) the floor comes down one step and the harvest re-tests it (paced and judged by the late rail).
     */
    private fun evidenceDecay(policies: List<CpuPolicyInfo>, fps: Float) {
        val g = gateParams()
        val calmGame = targetFps > 0 && fps >= targetFps * TARGET_HYST_LO && !jankLocked &&
            lateEma <= lateRef.coerceAtLeast(0f) + g.lateBudget
        val it = domainFloor.entries.iterator()
        while (it.hasNext()) {
            val e = it.next()
            val p = policies.firstOrNull { pp -> pp.id == e.key } ?: continue
            val light = if (p.isGpu) gpuBusyPct in 0 until KNEE_GPU_LIGHT else ownPeak(p) in 0 until KNEE_CPU_LIGHT
            // leaky: one noisy window costs a few steps of evidence, not the whole five minutes
            val calm = if (calmGame && light) (kneeCalm[e.key] ?: 0) + 1 else ((kneeCalm[e.key] ?: 0) - KNEE_CALM_LEAK).coerceAtLeast(0)
            if (calm >= KNEE_DECAY_CALM_STEPS) {
                kneeCalm.remove(e.key)
                val lower = stepDown(p, e.value, minFor(p))
                if (lower <= minFor(p)) it.remove() else e.setValue(lower)
            } else {
                kneeCalm[e.key] = calm
            }
        }
    }

    private fun kneeMemoryOn(): Boolean = ControllerRail.KNEE_MEMORY in rails

    /** The smallest n with P(X >= n) <= [alpha] for X ~ Poisson([lambda]) — the late-regret threshold. */
    private fun poissonUpper(lambda: Float, alpha: Double): Int {
        val l = lambda.toDouble().coerceAtLeast(1e-6)
        var p = kotlin.math.exp(-l) // P(X = 0)
        var cdf = p
        var n = 0
        while (1.0 - cdf > alpha && n < 1000) {
            n++
            p *= l / n
            cdf += p
        }
        return n + 1
    }

    /**
     * B4 — the LATE_FRAME rail. Late presents (B1: half a vsync past the target's frame period — a missed 60 fps frame
     * on a 120 Hz panel shows for 25 ms, invisible to jank and to the tail gates) judged RELATIVE to the game's own
     * lateness, because every game has some no clock fixes (IO, shader compiles, devfreq): a fixed budget below it
     * raised forever in the closed-loop sim (BALANCED/SMOOTH collapsed into stock clocks), and an estimated
     * "irreducible base" soaked up lateness the trims caused (the harvest crept 75 -> 50 %). The reference
     * ([lateRef]) is the lateness when each harvest descent began. In order:
     *  1. a lateness raise in flight ([lateProbeId]) is judged after [LATE_PROBE_TICKS]: it helped (lateness fell to
     *     [LATE_HELP_FRAC] or under the trigger) — keep it; it didn't — hand the clock back and mark the domain stalled
     *     for [LATE_RESTALL_TICKS]; once every writable domain is stalled the current lateness becomes the reference
     *     (raising can't fix it, so it is the game's own). While waiting: hold;
     *  2. late-regret: the harvest is PACED — each harvest trim is judged on the next [LATE_EVAL_WINDOWS] windows
     *     before another may land ([lateBlock]) — and undone, with that level learned as the domain's floor (the knee),
     *     when those windows' late SUM beats the reference by more than `2 x budget + 1` (above Poisson hitch noise; a
     *     power or thermal-ceiling trim is never judged: the safety rail owns it);
     *  3. lateness over `reference + 2 x budget` for the bias's confirm count: probe a raise — the most recently
     *     harvested written domain first — unless the power envelope is near ([POWER_RAISE_FRAC]), the chip is warm
     *     ([THERMAL_SOFT_C]) or the last raise is still settling; otherwise hold.
     * No other path trims while lateness is over `reference + budget` or a trim is being judged. Lateness no clock
     * fixes therefore costs power, never frames. Returns null when it has nothing to do (today's controller decides).
     */
    private fun lateRail(policies: List<CpuPolicyInfo>, cpuTempC: Int?, gpuTempC: Int?, steady: Boolean): Action? {
        val g = gateParams()
        val ref = lateRef.coerceAtLeast(0f)
        lateProbeId?.let { id ->
            if (++lateProbeAge < LATE_PROBE_TICKS) {
                pendingRaise = null
                lastTrimPolicy = null
                return why("late-probe", Action.HOLD)
            }
            val helped = lateEma <= ref + 2 * g.lateBudget || lateEma <= lateBeforeProbe * LATE_HELP_FRAC
            val p = policies.firstOrNull { it.id == id }
            if (!helped && p != null && lateProbeSteps < LATE_PROBE_MAX_STEPS && (capPercent[id] ?: 100) < maxFor(p)) {
                // one step may not reach the knee: climb on before calling the lateness clock-proof
                raiseOne(policies, id)
                lateProbeSteps++
                lateProbeAge = 0
                pendingRaise = null
                lastTrimPolicy = null
                return why("late-raise", Action.RAISE)
            }
            lateProbeId = null
            if (!helped) {
                capPercent[id] = minOf(capPercent[id] ?: 100, lateProbeStart) // hand the whole useless climb back
                lateStalled.add(id)
                if (lateRaiseCandidate(policies) == null) lateRef = maxOf(lateRef, lateEma)
                lastTrimPolicy = null
                return why("late-handback", Action.TRIM)
            }
        }
        trimEvalId?.let { id ->
            // improbable for the game's own lateness: P(count >= observed | ref) <= LATE_REGRET_ALPHA
            val threshold = poissonUpper(maxOf(ref, LATE_REF_FLOOR) * trimEvalSteps, LATE_REGRET_ALPHA)
            if (trimEvalSteps > 0 && trimEvalSum >= threshold) {
                trimEvalId = null
                // Portal field (2026-11-22, Coffee Talk Tokyo): a scene change hitched (32 fps, an 86 ms frame) with the
                // main cluster 35-49 % busy and the work on the prime, which had just come back from parking — and the
                // main trim before it was blamed: floor 95 %, saved as the game's knee, every later session pinned there
                // (the same power as the Custom tier, +10 C peak). A cap only costs frames on a domain that is working
                // against it: with the trimmed domain under [LATE_BLAME_LOAD] in every late window AND the work seen on a
                // domain PULSE never caps (a never-written cluster at [CPU_CORE_BOUND]+ in one of them), the frames were the
                // content's. Thor field (same day, Coffee Talk with the perf cluster written): its trims cost frames with the
                // perf cluster 36-48 % busy and NOTHING else hot (prime 1-8 %) — a light game's bursts hide inside a 2 s
                // average, so a low load alone is no alibi (13.4 late/min vs stock 3.9). Without the alibi the trim is blamed.
                // content's. The trim stands; the lateness rail below still probes a raise if lateness persists.
                if (trimEvalLoad < LATE_BLAME_LOAD && trimEvalAlibi >= CPU_CORE_BOUND) {
                    lateBlock = lateEma > ref + g.lateBudget || lateSamples <= LATE_REF_MIN_SAMPLES
                    lastTrimPolicy = null
                    return why("late-not-trim", Action.HOLD)
                }
                val p = policies.firstOrNull { it.id == id }
                if (p != null && !isPinned(p) && (capPercent[id] ?: 100) < maxFor(p)) {
                    raiseAndLearnFloor(policies, id)
                    // the bias's MARGIN: the knee plus this many steps of headroom for the game's spikes (stock rides them
                    // out at full clocks; a controller parked exactly on the knee misses frames on every one)
                    repeat(g.lateMarginSteps) { raiseOne(policies, id) }
                    capPercent[id]?.let { domainFloor[id] = maxOf(domainFloor[id] ?: 0, it) }
                    pendingRaise = null
                    lastTrimPolicy = null
                    lateRaiseCooldown = LATE_RAISE_COOLDOWN_TICKS
                    return why("late-undo", Action.RAISE)
                }
            } else if (trimEvalSteps >= LATE_EVAL_WINDOWS) {
                trimEvalId = null // the trim cost no frames: the harvest may go on
                lateBlock = lateEma > ref + g.lateBudget || lateSamples <= LATE_REF_MIN_SAMPLES
            }
        }
        if (lateOverStreak < g.lateConfirm) {
            // headroom raise: a domain far over the bias's busy line is raised BEFORE its frames turn late (a rising
            // wave), unless the power envelope is near or the chip is warm; judged like any lateness raise
            // (under THERMAL_BUDGET heat is the budget's: its limit gates every raise, see step)
            val hotNow = !budgetOn() && ((cpuTempC ?: 0) >= THERMAL_SOFT_C || (gpuTempC ?: 0) >= THERMAL_SOFT_C)
            // (no power hold here — the late rail runs at the target, where frames outrank the watt envelope; Field 2)
            // POWER_TARGET over the watt limit: no pre-emptive watts — the power trim it would raise straight back
            // flapped 100 <-> 95 % every 3 steps (AutoTunePowerTargetTest). Real lateness still raises (late-undo/-raise).
            if (steady && lateRaiseCooldown == 0 && !hotNow && !overPowerNow) {
                val busy = policies.firstOrNull { !isPinned(it) && overHeadroom(it, HEADROOM_RAISE_PT) && (capPercent[it.id] ?: 100) < maxFor(it) }
                if (busy != null) {
                    raiseOne(policies, busy.id)
                    edged.remove(busy.id)
                    lateRaiseCooldown = LATE_RAISE_COOLDOWN_TICKS
                    pendingRaise = null
                    lastTrimPolicy = null
                    return why("headroom-raise", Action.RAISE)
                }
            }
            return null
        }
        pendingRaise = null
        lastTrimPolicy = null
        // under THERMAL_BUDGET heat is the budget's: a budget trim left the GPU late at 82 C (PULSE's sensors) and this
        // warm check never gave it back — 487 late-holds at 12.5 W of a 17 W limit (ClosedLoopHeatSimTest)
        val hot = !budgetOn() && ((cpuTempC ?: 0) >= THERMAL_SOFT_C || (gpuTempC ?: 0) >= THERMAL_SOFT_C)
        if (steady && lateRaiseCooldown == 0 && !hot) {
            val pick = lateRaiseCandidate(policies)
            if (pick != null) {
                lateProbeStart = capPercent[pick] ?: 100
                raiseOne(policies, pick)
                edged.remove(pick)
                lateProbeId = pick
                lateBeforeProbe = lateEma
                lateProbeAge = 0
                lateProbeSteps = 1
                lateRaiseCooldown = LATE_RAISE_COOLDOWN_TICKS
                return why("late-raise", Action.RAISE)
            }
        }
        return why("late-hold", Action.HOLD)
    }

    /**
     * The domain a lateness raise should go to: a saturated (bottleneck) domain first — late frames on a busy GPU are the
     * GPU's — else the most recently harvested written one (it most likely caused them), else the raise order.
     */
    private fun lateRaiseCandidate(policies: List<CpuPolicyInfo>): Int? {
        fun ok(p: CpuPolicyInfo) = !isPinned(p) && p.id !in lateStalled && (capPercent[p.id] ?: 100) < maxFor(p)
        if (bottleneck != Bottleneck.NONE) policies.firstOrNull { isBottleneck(it) && ok(it) }?.let { return it.id }
        lastHarvestTrimId?.let { id -> policies.firstOrNull { it.id == id } }?.takeIf(::ok)?.let { return it.id }
        return raiseOrder(policies).firstOrNull(::ok)?.id
    }

    /**
     * B4: [p]'s busy % is over the bias's headroom line plus [extraPt] (CPU: the busiest core; GPU: raw busy). Only with
     * the late rail on and the sensor known; an unknown busy never counts (so it can never block or force anything).
     */
    private fun overHeadroom(p: CpuPolicyInfo, extraPt: Int): Boolean {
        if (!lateRailOn() || lateEma < 0f || targetFps <= 0) return false
        val raw = if (p.isGpu) gpuBusyPct else ownPeak(p)
        if (raw < 0) return false
        // LOAD RELATIVE TO THE CAP (field 1): a governor running the domain below its cap reads busy against its LOW
        // clock — the Portal's GPU sat ~75 % busy at 443-525 MHz under an 1100 MHz cap, and the raw busy raised that
        // cap 50 -> 100 % for nothing. busy x clock/cap is the share of the CAP's capacity in use: the CPU (WALT runs
        // it at the cap) reads as before, and the harvest line and the raise-ahead line (+15) form a real hysteresis band.
        val frac = (clockFracMap?.get(p.id) ?: 1f).coerceIn(0f, 1f)
        return raw * frac >= gateParams().headroomBusy + extraPt
    }

    /**
     * The load a trimmed domain carried in a late window, for the late-regret judge: the GPU's busy %, a CPU cluster's own
     * busiest core. No per-cluster loads (replay, the sim, older callers) or an unread one = assume it was working (100):
     * the judge blames the trim exactly as before.
     */
    private fun judgedLoad(id: Int): Int =
        if (id == CpuPolicyInfo.GPU_POLICY_ID) gpuBusyPct.takeIf { it >= 0 } ?: 100
        else clusterPeakPct?.get(id)?.takeIf { it >= 0 } ?: 100

    /**
     * The busiest never-written CPU cluster's own load this window ([unwrittenCpuIds]; per-cluster loads only), or -1: the
     * late-regret judge's alibi — frames late while the work sat somewhere PULSE has no hand on.
     */
    private fun unwrittenHotLoad(): Int =
        unwrittenCpuIds.maxOfOrNull { clusterPeakPct?.get(it) ?: -1 } ?: -1

    /** [p]'s own busiest core (%), or the all-core peak when the caller gave no per-cluster loads; -1 = unknown. */
    private fun ownPeak(p: CpuPolicyInfo): Int = clusterPeakPct?.get(p.id) ?: cpuCorePeakPct

    /** B4 bookkeeping after a TRIM: a harvest trim opens a judgement window (and maybe a new descent). */
    private fun noteTrim(policies: List<CpuPolicyInfo>, before: Map<Int, Int>) {
        if (lastWhy !in HARVEST_RULES) return
        val id = policies.firstOrNull { (capPercent[it.id] ?: 100) < (before[it.id] ?: 100) }?.id ?: return
        if (stepsSinceHarvestTrim > LATE_DESCENT_GAP && lateEma >= 0f) lateRef = lateEma // a new descent: re-reference
        stepsSinceHarvestTrim = 0
        lastHarvestTrimId = id
        trimEvalId = id
        trimEvalSum = 0
        trimEvalSteps = 0
        trimEvalAge = 0
        trimEvalLoad = -1
        trimEvalAlibi = -1
    }

    private fun lateRailOn(): Boolean = ControllerRail.LATE_FRAME in rails

    /**
     * Prime-bound settle: the target is unreachable because a single core (the vendor-floored prime) gates each
     * frame. Never raise into that wall; harvest the idle GPU toward saturation (no fps cost — fps is CPU-gated)
     * so it sheds watts/heat. Stops trimming once the GPU nears saturation ([GPU_SETTLE_BUSY]) so it never digs
     * into a stutter. The over-raised CPU clusters are brought down by the power ceiling, not here (trimming the
     * bn=CPU clusters directly is bottleneck-protected); this just stops the chase and harvests the wasted GPU.
     */
    private fun primeBoundSettle(policies: List<CpuPolicyInfo>, fps: Float, jank: Float, steady: Boolean): Action {
        pendingRaise = null
        if (steady && harvestCooldown == 0 && gpuBusyPct in 0 until GPU_SETTLE_BUSY) {
            val g = policies.firstOrNull { it.isGpu }
            if (g != null && (capPercent[g.id] ?: 100) > effectiveMin(g)) {
                trimOne(policies, g.id)
                lastTrimPolicy = g.id
                jankAtLastTrim = jank
                fpsBeforeTrim = fps
                return Action.TRIM
            }
        }
        lastTrimPolicy = null
        return Action.HOLD
    }

    /**
     * Trim the first still-trimmable policy in prime→efficiency→GPU order, **skipping the bottleneck
     * domain** (its load-gated floor is its current cap — don't starve the limiter). [ignoreEdges] (used
     * by the thermal guard) also ignores the bottleneck skip, since shedding heat outranks it. A domain
     * that's been *proven* content-capped ([raiseStalled] — raising it didn't move fps) is no longer
     * protected as a bottleneck: that's how a high-load-but-clock-insensitive GPU (video compositing) still
     * gets harvested. If trimming it really does cost frames, the fps-regret rail undoes and freezes it.
     *
     * NB: trim order is intentionally prime→perf→GPU, not watt-ranked. Two proven behaviors depend on it:
     * the prime must reach its floor FAST so it can *park* (its only real power lever — frequency-capping it
     * is futile mid-game), and the GPU stays *last* as an fps-safety hedge (it's the common bottleneck). A
     * pure watt-rank trims the GPU first (one big domain) and starves both. The learned CPU/GPU split is
     * used where it's safe — the battery/EST-PK estimate — not to reorder live trims.
     */
    private fun trimNext(
        policies: List<CpuPolicyInfo>,
        ignoreEdges: Boolean,
        ignoreFloor: Boolean = false,
    ): Int? {
        for (p in trimOrder(policies)) {
            if (isPinned(p)) continue
            if (!ignoreEdges && overHeadroom(p, 0)) continue // B4: no harvest into the spike headroom
            // Field 2: a GPU its governor already runs well below the cap saves nothing when the cap comes down — until the
            // cap reaches the clock, where it only takes the headroom devfreq keeps for spikes. Harvest it only while it binds.
            if (!ignoreEdges && p.isGpu && lateRailOn() && (clockFracMap?.get(p.id) ?: 1f) < GPU_BINDING_FRAC) continue
            val protectedBottleneck = isBottleneck(p) && p.id !in raiseStalled && ownsCpuBottleneck(p)
            if (!ignoreEdges && (p.id in edged || protectedBottleneck)) continue
            val cur = capPercent[p.id] ?: 100
            // [ignoreFloor] drops to the HARD min, bypassing the learned [domainFloor] — used when shedding
            // heat outranks the learned knee (the thermal guard / thermal-bound harvest). Otherwise the floors
            // pinned while chasing an unreachable target would block the safety trim (the Stray 91°C runaway).
            val min = if (ignoreFloor) minFor(p) else effectiveMin(p)
            if (cur > min) {
                capPercent[p.id] = stepDown(p, cur, min)
                return p.id
            }
        }
        return null
    }

    /** Raise the first still-capped policy, **bottleneck domain first**, skipping [skip] (stalled probes). */
    private fun raiseNext(policies: List<CpuPolicyInfo>, skip: Set<Int> = emptySet()): Int? {
        for (p in raiseOrder(policies)) {
            if (p.id in skip) continue
            val cur = capPercent[p.id] ?: 100
            if (cur < maxFor(p)) {
                capPercent[p.id] = stepUp(p, cur)
                return p.id
            }
        }
        return null
    }

    /** Trim a specific policy one notch (used to hand back a clock-probe that didn't move fps). */
    private fun trimOne(policies: List<CpuPolicyInfo>, id: Int) {
        val p = policies.firstOrNull { it.id == id } ?: return
        capPercent[id] = stepDown(p, capPercent[id] ?: 100, effectiveMin(p))
    }

    /** Raise priority: the bottleneck domain first; otherwise GPU→efficiency→prime (reverse trim order). */
    private fun raiseOrder(policies: List<CpuPolicyInfo>): List<CpuPolicyInfo> {
        val cpus = trimOrder(policies).filterNot { it.isGpu } // prime → efficiency
        val gpu = policies.filter { it.isGpu }
        val order = when (bottleneck) {
            Bottleneck.GPU -> gpu + cpus.asReversed()
            Bottleneck.CPU -> cpus + gpu
            Bottleneck.NONE -> trimOrder(policies).asReversed()
        }
        return if (writtenOnly()) order.filterNot(::isPinned) else order
    }

    private fun raiseOne(policies: List<CpuPolicyInfo>, id: Int) {
        val p = policies.firstOrNull { it.id == id } ?: return
        capPercent[id] = stepUp(p, capPercent[id] ?: 100)
    }

    /**
     * Undo a hurtful trim of [id] (freeze + raise a notch) AND pin its **learned floor** at the recovered
     * level, so future trims/reprobes won't take it back below its knee — this is what stops the perf
     * cluster bouncing to CPU_MIN every reprobe on a game that needs the clock in its heavy moments.
     */
    private fun raiseAndLearnFloor(policies: List<CpuPolicyInfo>, id: Int) {
        edged.add(id)
        raiseOne(policies, id)
        val recovered = capPercent[id] ?: return
        domainFloor[id] = maxOf(domainFloor[id] ?: 0, recovered)
    }

    /**
     * Climb out of a sustained stutter by raising the limiter — the **saturated GPU first** (when gpuBusy is
     * pegged), exactly the case a hot-thread bn=CPU used to mis-serve by feeding the CPU while the GPU sat
     * starved; otherwise the normal bottleneck-first order. Content-cap latches are ignored here (a stutter
     * means they may be stale). Records what it raised so the floor can be pinned on recovery; returns false
     * once everything is already maxed (a genuinely too-heavy scene — hold at full clocks until it eases).
     */
    private fun recoverRaise(policies: List<CpuPolicyInfo>): Boolean {
        val gpu = policies.firstOrNull { it.isGpu }
        if (gpu != null && gpuBusyPct >= BOUND_THRESHOLD && (capPercent[gpu.id] ?: 100) < 100) {
            raiseOne(policies, gpu.id)
            lockRaised.add(gpu.id)
            return true
        }
        val raised = raiseNext(policies)
        if (raised != null) {
            lockRaised.add(raised)
            return true
        }
        return false
    }

    /**
     * Engage the recovery lockout: **snap the caps up to the last smooth operating point** in one move
     * (undoes a multi-notch over-harvest that crept into a stutter; never snaps *down*, since a heavier
     * scene needs more, not less — [recoverRaise] climbs from there). A stutter invalidates the harvest
     * assumptions, so edges, content-cap latches and any pending probe are cleared too.
     */
    private fun enterLockout(policies: List<CpuPolicyInfo>) {
        jankLocked = true
        recoverStreak = 0
        lockRaised.clear()
        for (p in policies) {
            if (isPinned(p)) continue
            val good = lastGoodCaps[p.id] ?: continue
            if (good > (capPercent[p.id] ?: 100)) {
                capPercent[p.id] = good
                lockRaised.add(p.id)
            }
        }
        edged.clear()
        raiseStalled.clear()
        raiseStallStreak.clear()
        pendingRaise = null
    }

    private fun raiseAll(policies: List<CpuPolicyInfo>): Boolean {
        var changed = false
        for (p in policies) {
            if (isPinned(p)) continue
            val cur = capPercent[p.id] ?: 100
            val raised = stepUp(p, cur)
            if (raised != cur) {
                capPercent[p.id] = raised
                changed = true
            }
        }
        return changed
    }

    /** CPU clusters prime(highest max freq)→efficiency, then the GPU. */
    private fun trimOrder(policies: List<CpuPolicyInfo>): List<CpuPolicyInfo> =
        policies.sortedWith(compareBy({ it.isGpu }, { -it.selectableMaxFreq }))

    private fun minFor(p: CpuPolicyInfo): Int = when {
        !p.isGpu -> CPU_MIN_PERCENT
        gpuIdleStreak >= GPU_IDLE_TICKS -> GPU_IDLE_MIN_PERCENT // sustained idle (media): harvest to ~160 MHz
        else -> GPU_MIN_PERCENT
    }
    private fun stepFor(p: CpuPolicyInfo): Int = if (p.isGpu) GPU_STEP else CPU_STEP

    /** [p]'s REAL clock at cap [pct] — the same nearest-supported-frequency mapping the cap write uses ([capFreqs]). */
    private fun levelFreq(p: CpuPolicyInfo, pct: Int): Int {
        val target = p.selectableMaxFreq * pct / 100
        return p.supportedFrequencies.minByOrNull { abs(it - target) } ?: target
    }

    /**
     * One step up from [cur] that lands on a DIFFERENT real clock. Thor field (2026-11-21): its GPU has 9 levels
     * (124.8/220/295/348/401/475/550/615/680 MHz), so 40 % and 45 % are both 295 MHz — a "raise" changed nothing, the
     * probe saw no fps response, the stall latch called the GPU content-capped, and Megabonk sat at 45 fps with the GPU
     * 99 % busy at 295 MHz (uncapped it ran 59). Without a real frequency table (replay, the sim) it is the plain step.
     */
    private fun stepUp(p: CpuPolicyInfo, cur: Int): Int {
        val top = maxFor(p)
        if (cur >= top) return cur // at its ceiling ([ControllerRail.MAIN_CEILING]) or full clocks: nothing to raise
        var next = (cur + stepFor(p)).coerceAtMost(top)
        if (ControllerRail.LEVEL_STEPS !in rails || p.supportedFrequencies.size < MIN_KNOWN_LEVELS) return next
        val now = levelFreq(p, cur)
        while (next < top && levelFreq(p, next) == now) next = (next + stepFor(p)).coerceAtMost(top)
        return next
    }

    /**
     * The highest cap a raise may give [p]: 100, or [MAIN_CEILING_PCT] for the written main cluster under
     * [ControllerRail.MAIN_CEILING] unless its own cores are maxed out ([MAIN_SATURATED_PCT]+ busy at the cap) — then
     * the work needs the clock. Above the ceiling the Odin's main cluster reproduced stock's stutter (Queen's sweep).
     */
    private fun maxFor(p: CpuPolicyInfo): Int =
        if (mainCeilingOn(p) && !mainCeilingLifted) MAIN_CEILING_PCT else 100

    private fun mainCeilingOn(p: CpuPolicyInfo): Boolean =
        ControllerRail.MAIN_CEILING in rails && !p.isGpu && p.id !in unwrittenCpuIds

    /**
     * MAIN_CEILING bookkeeping, once per step: lift the ceiling for the rest of the session once the main cluster has sat
     * AT it with its own cores maxed out ([MAIN_SATURATED_PCT]+) for [MAIN_LIFT_CONFIRM] steps — that game needs the
     * clock (sticky: a per-tick test flapped 70 <-> 75 % with every wave in the closed-loop sim). Otherwise bring a cap
     * above it back down (a fresh session starts at 100 %). True when a cap changed (the step writes it even on a HOLD).
     */
    private fun clampMainCeiling(policies: List<CpuPolicyInfo>): Boolean {
        var changed = false
        for (p in policies) {
            if (!mainCeilingOn(p) || mainCeilingLifted) continue
            val cur = capPercent[p.id] ?: 100
            mainSaturatedStreak = if (cur >= MAIN_CEILING_PCT && ownPeak(p) >= MAIN_SATURATED_PCT) mainSaturatedStreak + 1 else 0
            if (mainSaturatedStreak >= MAIN_LIFT_CONFIRM) {
                mainCeilingLifted = true
                continue
            }
            if (cur > MAIN_CEILING_PCT) {
                capPercent[p.id] = MAIN_CEILING_PCT
                changed = true
            }
        }
        return changed
    }

    /** One step down from [cur] (not under [min]) that lands on a different real clock — see [stepUp]. */
    private fun stepDown(p: CpuPolicyInfo, cur: Int, min: Int): Int {
        var next = (cur - stepFor(p)).coerceAtLeast(min)
        if (ControllerRail.LEVEL_STEPS !in rails || p.supportedFrequencies.size < MIN_KNOWN_LEVELS) return next
        val now = levelFreq(p, cur)
        while (next > min && levelFreq(p, next) == now) next = (next - stepFor(p)).coerceAtLeast(min)
        return next
    }

    /** Per-[bias] tuning: margin-gate (tail-EMA α + suppress/pre-raise thresholds × budget + confirm) AND the
     *  thermal CEILING (°C) AutoTDP holds by trimming perf+GPU, overriding the fps target. EFFICIENT smooths
     *  hard + high gate thresholds + a LOW (quiet) ceiling; SMOOTH the reverse (responsive + a higher ceiling). */
    internal data class GateParams(
        val alpha: Float,
        val nearFrac: Float,
        val overFrac: Float,
        val confirm: Int,
        val ceilingC: Int,
        val powerCeilingW: Float,
        /** B4: late presents per 2 s window (EMA) the bias tolerates before the late rail acts. */
        val lateBudget: Float,
        /** B4: the late EMA's weight on the newest window. */
        val lateAlpha: Float,
        /** B4: consecutive over-budget steps before the rail acts. */
        val lateConfirm: Int,
        /** B4: steps of headroom kept above a learned knee (the margin the biases differ by). */
        val lateMarginSteps: Int,
        /** B4: a domain busier than this (%) is not harvested — headroom for the game's spikes at the CURRENT load. */
        val headroomBusy: Int,
    )
    private fun gateParams(): GateParams = gateParamsFor(bias)

    /** [gateParams] for an explicit [b] — exposed (internal, no behavior change) so unit tests can pin the
     *  per-bias values AND the EFFICIENT→SMOOTH monotonic gradient without driving a full session. Pure: reads
     *  nothing but [b]. The live decision path always goes through [gateParams] (= `gateParamsFor(bias)`). */
    internal fun gateParamsFor(b: AutoTdpBias): GateParams = when (b) {
        // ceilingC sits ABOVE the chip's uncoolable prime floor (~80 °C on the Odin under heavy load) so the
        // trim is REACHABLE — a ceiling below the floor (the old EFFICIENT 74) saturates: it strangles the GPU
        // to its floor forever (Stray 60→42 fps) for ~0 thermal/power gain. Above the floor the ceiling is a
        // genuine cascade backstop: the fan (target ≤ ceiling − [AUTOTDP_FAN_CASCADE_GAP_C]) takes the first
        // bite, clocks only trim when it can't hold. Band width (floor→ceiling) = the bias's noise↔fps trade.
        // powerCeilingW (the sustained draw each mode holds) is the PRIMARY lever — see [powerCeilingW]; over
        // the chassis envelope, heat outruns cooling regardless of fan. ceilingC is the thermal backstop.
        // B4 late knobs (2026-11-21): EVERY bias must match stock smoothness (user decision), so the lateness budget
        // (late presents per window above the game's own reference), its EMA weight and confirm are the SAME for all
        // three; the biases differ by MARGIN — steps kept above a learned knee for the game's spikes — plus the
        // unchanged thermal/power ceilings and fan cascade. Picked from a 3-seed closed-loop sweep (ClosedLoopSimTest):
        // the knee margin (steps) and the headroom line (busy %, spikes at the CURRENT load — the knee moves with the
        // scene) were swept together (3 seeds, all three rails) over four game shapes (Megabonk-like, GPU-heavy, hitch-heavy,
        // light 2D): E 2/62, B 3/60, S 4/55 held every bias within 1 pt of stock's at-target share on all four, for
        // ~7-26 % less power in the model. The model's response is noisy — these are STARTING values for the on-device
        // AutoTDP<->Stock A/B, not tuned results.
        AutoTdpBias.EFFICIENT -> GateParams(alpha = 0.30f, nearFrac = 1.9f, overFrac = 2.2f, confirm = 3, ceilingC = 82, powerCeilingW = powerCeilingW(b),
            lateBudget = 0.8f, lateAlpha = 0.5f, lateConfirm = 1, lateMarginSteps = 2, headroomBusy = 62)
        AutoTdpBias.BALANCED -> GateParams(alpha = 0.45f, nearFrac = 1.6f, overFrac = 1.9f, confirm = 2, ceilingC = 84, powerCeilingW = powerCeilingW(b),
            lateBudget = 0.8f, lateAlpha = 0.5f, lateConfirm = 1, lateMarginSteps = 3, headroomBusy = 60)
        AutoTdpBias.SMOOTH -> GateParams(alpha = 0.60f, nearFrac = 1.3f, overFrac = 1.6f, confirm = 2, ceilingC = 87, powerCeilingW = powerCeilingW(b),
            lateBudget = 0.8f, lateAlpha = 0.5f, lateConfirm = 1, lateMarginSteps = 4, headroomBusy = 55)
    }

    /** The active bias's thermal-trim ceiling (°C). The fan loop reads this to target a temp just below it so
     *  the fan takes the first bite of the heat (see [autoTdpFanTargetC]). */
    fun thermalCeilingC(): Int = gateParams().ceilingC

    /**
     * Trim a REAL heat-shedding domain (perf/efficiency CPU or GPU) to hold the thermal ceiling, **skipping the
     * prime** — its cap is a no-op on SoCs that vendor-floor it (the Odin's prime stays ~3.5 GHz however low we
     * cap it), so "trimming" it sheds no heat (that left Stray riding 97 °C while the guard wasted trims on the
     * floored prime). Drops to the hard floor (ignores learned floors) and ignores bottleneck protection — the
     * ceiling overrides the fps target on purpose.
     */
    private fun thermalTrim(policies: List<CpuPolicyInfo>): Int? {
        val p = thermalTrimCandidate(policies) ?: return null
        capPercent[p.id] = stepDown(p, capPercent[p.id] ?: 100, minFor(p))
        return p.id
    }

    /** The domain [thermalTrim] cuts next — the first in [trimOrder] above its floor, never the prime — or null. */
    private fun thermalTrimCandidate(policies: List<CpuPolicyInfo>): CpuPolicyInfo? {
        val primeId = trimOrder(policies).firstOrNull { !it.isGpu }?.id
        return trimOrder(policies).firstOrNull { (it.isGpu || it.id != primeId) && (capPercent[it.id] ?: 100) > minFor(it) }
    }

    /** [ControllerRail.THERMAL_BUDGET] is on: the Odin chip's watt rules (never on a device without them). */
    private fun budgetOn(): Boolean = ControllerRail.THERMAL_BUDGET in rails && wattCapAndSettleEnabled

    /** THERMAL_BUDGET: the draw is within [BUDGET_RAISE_FRAC] of the limit — a raise now would cross it. */
    private fun budgetBlocksRaise(): Boolean {
        val limit = thermalBudget.limitW(gateParams().powerCeilingW)
        return limit > 0f && drawWEma > 0f && drawWEma >= limit * BUDGET_RAISE_FRAC
    }

    /**
     * THERMAL_BUDGET: the (fast) draw is over the limit — trim one step, at most every [BUDGET_TRIM_TICKS] so the draw can
     * answer first. Null = nothing to do here (under the limit, pacing, or nothing left to trim).
     */
    private fun budgetDecide(policies: List<CpuPolicyInfo>): Action? {
        val limit = thermalBudget.limitW(gateParams().powerCeilingW)
        val over = limit > 0f && drawWEma > 0f && drawWEma > limit
        overPowerNow = over || budgetBlocksRaise()
        overLimitStreak = if (over) overLimitStreak + 1 else 0
        // the stand-aside ends once the limit can be met again (the draw back under it: a lighter scene, a harvest) or
        // there is no reading
        if (budgetExhausted && (limit <= 0f || (drawWEma > 0f && drawWEma < limit * BUDGET_RESUME_FRAC))) budgetExhausted = false
        if (!over) budgetReachMisses = 0
        if (budgetTrimCooldown > 0) budgetTrimCooldown--
        if (!over || budgetExhausted || budgetTrimCooldown > 0) return null
        budgetTrimCooldown = BUDGET_TRIM_TICKS
        lastTrimPolicy = null
        powerCooldown = POWER_COOLDOWN_TICKS
        if (budgetTrim(policies) != null) {
            budgetReachMisses = 0
            return why("budget", Action.TRIM)
        }
        // every lever at its floor and still over on [BUDGET_REACH_CONFIRM] tries in a row (~12 s): the limit is not met
        // and no trim can meet it, so frames come first. The streak is the noise filter (one reading under the limit
        // resets it), not a margin: a 1-5 % margin held every raise at the floors for 1.5-2 minutes for a limit the
        // floors never met (sim, prime-bound: 11.2 W on 11 W; the Odin field: 13 W on 11)
        budgetReachMisses++
        if (budgetReachMisses >= BUDGET_REACH_CONFIRM) budgetExhausted = true
        return null
    }

    /**
     * The step that costs the fewest frames per watt: a written CPU cluster the game is NOT bound on (free watts), then a
     * GPU that binds, then a written CPU cluster the game IS bound on. Never the prime (cutting it moves no heat, and under
     * MAIN_FLOOR the work moves onto it — the Odin's ANDROID_THERMAL lesson); the CPU never under MAIN_FLOOR, the GPU never
     * under its responsive floor, and never a GPU its governor runs well under the cap (it saves nothing until the cap
     * reaches its clock, and only costs frames past it — the Odin's 55 % heavy city walked one to its floor for ~0.7 W).
     * Learned knees do not stop it — a held limit costs frames when the scene needs more and the limit can be met.
     */
    private fun budgetTrim(policies: List<CpuPolicyInfo>): Int? {
        val primeId = trimOrder(policies).firstOrNull { !it.isGpu }?.id
        val order = trimOrder(policies).filterNot { isPinned(it) || (!it.isGpu && it.id == primeId) }
        val cpus = order.filterNot { it.isGpu }
        val gpus = order.filter { it.isGpu }
        // a GPU its governor runs well under the cap saves nothing when the cap comes down: binding GPUs before the CPU
        // the game is bound on, a non-binding one last (ClosedLoopHeatSimTest: 100 -> 90 % cut no watts, then over-cut)
        // within reach of saving: the GPU's clock near its cap (a busy GPU's governor keeps ~15 % headroom — the heavy city ran
        // it at 0.85-0.95 of the cap); far under it (the Odin's 55 % heavy city: 0.4) the cap saves nothing until the floor
        val binding = gpus.filter { (clockFracMap?.get(it.id) ?: 1f) >= GPU_BUDGET_NEAR_FRAC }
        val pick = (cpus.filterNot(::carriesTheGame) + binding + cpus.filter(::carriesTheGame))
            .firstOrNull { (capPercent[it.id] ?: 100) > budgetMin(it) } ?: return null
        capPercent[pick.id] = stepDown(pick, capPercent[pick.id] ?: 100, budgetMin(pick))
        return pick.id
    }

    private fun budgetMin(p: CpuPolicyInfo): Int = if (p.isGpu) minFor(p) else maxOf(minFor(p), harvestFloor(p))

    /**
     * [p] is what the game is bound on right now: a GPU at [BOUND_THRESHOLD] busy or more, or a CPU cluster whose own
     * cores carry a [CPU_CORE_BOUND] thread (or the aggregate is that busy). Cutting it costs frames this tick. An unread
     * load (-1) is no proof, so it reads as free — the old behaviour.
     */
    private fun carriesTheGame(p: CpuPolicyInfo): Boolean =
        if (p.isGpu) gpuBusyPct >= BOUND_THRESHOLD else cpuBusyPct >= BOUND_THRESHOLD || ownPeak(p) >= CPU_CORE_BOUND

    /** THERMAL_STANDDOWN: the game is GPU-bound and the GPU still has clock to give (a raise is what lifts fps). */
    private fun gpuBoundWithRoom(policies: List<CpuPolicyInfo>): Boolean =
        gpuBusyPct >= BOUND_THRESHOLD && policies.any { it.isGpu && (capPercent[it.id] ?: 100) < 100 }

    /**
     * Odin field (2026-11-21, Queen's Domain): a CPU bottleneck is a WRITTEN cluster's only when its own cores carry it.
     * The game thread ran on the never-written prime at 66-77 % (over [CPU_CORE_BOUND]), the aggregate label said CPU,
     * and that shielded the main cluster — its own cores ~50 % busy — from every harvest (main held at 70 %, 0 trims).
     * Under [ControllerRail.RAISE_WRITTEN_ONLY] + [ControllerRail.LATE_FRAME] (which judges every trim this lets through) the
     * hot core has to be the domain's own (or the aggregate busy); without
     * per-cluster loads (replay, older callers) the all-core peak stands in and nothing changes.
     */
    private fun ownsCpuBottleneck(p: CpuPolicyInfo): Boolean {
        if (p.isGpu || !writtenOnly() || !lateRailOn()) return true // the late rail judges the trims this lets through
        // the label's own hysteresis bar ([CPU_CORE_HOLD]), so a domain the label keeps as the bottleneck stays it
        return cpuBusyPct >= BOUND_THRESHOLD || ownPeak(p) >= CPU_CORE_HOLD
    }

    /**
     * The bias thermal ceiling under [ControllerRail.THERMAL_STANDDOWN] (the Thor). An episode starts at the first tick at
     * the ceiling and ends once the chip is [CEILING_EXIT_C] under it; each tick at the ceiling trims as the plain ceiling
     * does. When [CEILING_SAT_TRIMS] trims in one episode never cooled the chip out of it, the heat is somewhere the trims
     * can't reach (the Thor's never-capped perf + prime clusters): put the episode's trimmed caps back and leave the heat
     * to the device's own thermal protection for [CEILING_STANDDOWN_STEPS] — stock does exactly that. The hard trip
     * ([HARD_THERMAL_C]) is above this and untouched. Null = nothing to do here (the normal logic decides).
     */
    private fun thermalStandDownCeiling(policies: List<CpuPolicyInfo>, hotC: Int, ceilingC: Int): Action? {
        if (ceilingStandDown > 0) {
            ceilingStandDown--
            return null
        }
        if (hotC < ceilingC - CEILING_EXIT_C) {
            ceilingEpisode = false
            ceilingTrims = 0
            return null
        }
        if (hotC < ceilingC) return null // between the exit line and the ceiling: the episode continues, nothing to trim
        if (!ceilingEpisode) {
            ceilingEpisode = true
            ceilingTrims = 0
            ceilingSnapshot.clear()
            ceilingSnapshot.putAll(capPercent)
        }
        lastTrimPolicy = null
        // Thor field (2026-11-21, Thronefall): the next trim would cut the very clock the game is bound on (the GPU at
        // 86-96 % busy) — 550 -> 401 MHz for ~2 C, and 34-60 % at target against stock's 98-100 % at the same heat (stock
        // ran this game at 83-87 C with no fps loss: the device's own protection owns that range). Never trade frames for
        // sub-trip heat here: stand down at once, exactly as a saturated episode does. Free heat (a domain with headroom)
        // is still shed.
        val next = thermalTrimCandidate(policies)
        if (ceilingTrims >= CEILING_SAT_TRIMS || (next != null && carriesTheGame(next))) {
            var raised = false
            for ((id, pct) in ceilingSnapshot) {
                if ((capPercent[id] ?: 100) < pct) {
                    capPercent[id] = pct
                    raised = true
                }
            }
            ceilingEpisode = false
            ceilingTrims = 0
            ceilingStandDown = CEILING_STANDDOWN_STEPS
            return why("ceiling-standdown", if (raised) Action.RAISE else Action.HOLD)
        }
        ceilingTrims++
        return why("ceiling", if (thermalTrim(policies) != null) Action.TRIM else Action.HOLD)
    }

    /** Every written (non-pinned) CPU cluster is uncapped — a pegged core can't be PULSE's doing then. */
    private fun writtenCpuOpen(policies: List<CpuPolicyInfo>): Boolean =
        policies.filter { !it.isGpu && !isPinned(it) }.all { (capPercent[it.id] ?: 100) >= maxFor(it) }

    /** B3 is on for this session: only written domains are raised/trimmed, and only with a real fps target. */
    private fun writtenOnly(): Boolean = ControllerRail.RAISE_WRITTEN_ONLY in rails && targetFps > 0

    /** [p] is an unwritten CPU cluster held at its floor under [ControllerRail.RAISE_WRITTEN_ONLY]. */
    private fun isPinned(p: CpuPolicyInfo): Boolean = writtenOnly() && !p.isGpu && p.id in unwrittenCpuIds

    /**
     * Hold every unwritten CPU cluster at its floor. On the Odin that is the prime: its max is never written, so the
     * cap% only decides whether the per-step re-assert lowers its min (cap < 100) — pinning it at the floor keeps the
     * min lowered from the first step and keeps parking available (parking requires the prime at its floor), while the
     * raises go to the main cluster and the GPU, which actually move.
     */
    private fun pinUnwritten(policies: List<CpuPolicyInfo>) {
        if (!writtenOnly()) return
        for (p in policies) if (isPinned(p)) capPercent[p.id] = minFor(p)
    }

    /** The floor a trim may reach: the hard min, raised by any **learned** floor for this domain (its knee). */
    private fun effectiveMin(p: CpuPolicyInfo): Int = maxOf(minFor(p), domainFloor[p.id] ?: 0, harvestFloor(p))

    /**
     * MAIN_FLOOR: the harvest's own floor for a WRITTEN CPU cluster (0 otherwise). Only [effectiveMin] carries it, so the
     * thermal trims (ignoreFloor -> [minFor]) still reach the hard min, and a pinned (never-written) cluster keeps its own
     * floor — the prime pinned at [CPU_MIN_PERCENT] is what lets parking engage.
     */
    private fun harvestFloor(p: CpuPolicyInfo): Int =
        if (ControllerRail.MAIN_FLOOR in rails && !p.isGpu && !isPinned(p)) MAIN_HARVEST_FLOOR_PCT else 0

    /** Reopen caps to full, re-online the prime cores, and restore stock writability for the restore. */
    fun release(policies: List<CpuPolicyInfo>) {
        // Defense in depth: re-online the prime cluster UNCONDITIONALLY (not gated on the primeParked
        // flag) so a stale/false flag can never strand cores offline. Onlining already-online cores is a
        // harmless no-op. runCatching so a failed write can't skip the cap-release + reset below.
        val cores = primeCores(policies)
        if (cores.isNotEmpty()) runCatching { setCoresOnline(cores, true) }
        primeParked = false
        devHoldCaps = null
        for (p in policies) capPercent[p.id] = 100
        if (policies.isNotEmpty()) releaseCaps(policies)
        reset()
    }

    data class Decision(val action: Action, val caps: Map<Int, Int>)

    enum class Action { RAISE, TRIM, HOLD }

    companion object {
        /** Cascade gap (°C): during AutoTDP the Custom fan targets [thermalCeilingC] − this, so the fan ramps
         *  up BEFORE the clock-trim ceiling engages — it buys back GPU clocks (more fps) by spending noise on a
         *  hot AAA game, instead of the clocks throttling first. See [autoTdpFanTargetC]. */
        const val AUTOTDP_FAN_CASCADE_GAP_C = 2

        /** The fan's effective target temp while AutoTDP runs: the user's manual target, but never above the
         *  trim ceiling minus the cascade gap — guarantees the fan takes the first bite regardless of how lazy
         *  the user's manual fan target is, so the GPU isn't strangled while the fan sleeps. */
        fun autoTdpFanTargetC(userTargetC: Int, ceilingC: Int): Int =
            minOf(userTargetC, ceilingC - AUTOTDP_FAN_CASCADE_GAP_C)

        /** The sustained power ceiling (W) each AutoTDP bias holds — the PRIMARY heat lever (the Odin's chassis
         *  only dissipates ~13–14 W). Single source of truth: the controller's [gateParams] AND the UI read
         *  this so the mode descriptions can state the TDP cap. Odin-tuned; on-device adjustable. */
        fun powerCeilingW(bias: AutoTdpBias): Float = when (bias) {
            AutoTdpBias.EFFICIENT -> 11f
            AutoTdpBias.BALANCED -> 12.5f
            AutoTdpBias.SMOOTH -> 14f
        }

        /** True only for the Odin (CQ8725S) — the device the watt cap + prime-walled settle are tuned for (tight
         *  chassis, vendor-floored prime). The SD 8 Gen 2 (QCS8550, Thor/RP6) and any unknown SoC return false,
         *  so they get plain chase-and-harvest. The UI also uses this to hide the per-mode watt labels there.
         *  Delegates to the [com.kei.pulse.model.DeviceProfiles] invariants table. */
        fun appliesOdinPowerTuning(socModel: String?): Boolean =
            com.kei.pulse.model.DeviceProfiles.forSoc(socModel).appliesOdinPowerTuning

        private const val DRAW_ALPHA = 0.4f // EMA weight on live draw for the power ceiling (smooth out spikes)
        private const val POWER_RAISE_FRAC = 0.95f // don't raise clocks once draw is within 5% of the ceiling
        private const val BUDGET_RAISE_FRAC = 0.95f // THERMAL_BUDGET: no raise within 5 % of the limit
        private const val BUDGET_TRIM_TICKS = 2 // THERMAL_BUDGET: one trim per this many steps (the draw answers first)
        private const val BUDGET_BINDING_FRAC = 0.97f // THERMAL_BUDGET: the slow average this close to the budget = it binds
        private const val BUDGET_CAP_CONFIRM = 5 // THERMAL_BUDGET: steps of "held and short" before the overlay says so
        private const val BUDGET_CAP_MAX = 10 // …the count's ceiling (as many steps to clear it again)
        private const val GPU_BUDGET_NEAR_FRAC = 0.75f // THERMAL_BUDGET: a GPU running at this share of its cap or more is trimmed
        private const val BUDGET_RESUME_FRAC = 0.97f // THERMAL_BUDGET: out of reach ends once the draw is back under the limit (a hair under)
        private const val BUDGET_REACH_CONFIRM = 3 // …and begins after this many failed trim tries in a row over it (~12 s)
        private val BUDGET_OUT_OF_REACH_RAISES = setOf("late-raise", "late-undo") // the raises the out-of-reach stand-aside lets through
        private const val POWER_COOLDOWN_TICKS = 4 // suppress chase-raises this many ticks after the cap fired
        private const val PRIME_BOUND_CONFIRM = 3 // prime-bound below-target ticks before the settle latches on
        private const val PRIME_BOUND_RELEASE = 3 // reach-target/shift ticks before it releases (engage-fast/release-slow)

        const val CPU_MIN_PERCENT = 35
        /** MAIN_FLOOR (Odin chip, 2026-11-22 sweeps): the harvest stops the written main cluster here. */
        const val MAIN_HARVEST_FLOOR_PCT = 55
        const val GPU_MIN_PERCENT = 40 // responsive gaming floor (keeps ramp headroom)
        private const val GPU_IDLE_MIN_PERCENT = 15 // sustained-idle GPU (media): harvest to its true min (~160 MHz)
        private const val GPU_IDLE_BUSY = 10 // gpuBusy% at/under which the 3D GPU counts as idle
        private const val GPU_IDLE_TICKS = 8 // sustained idle steps (~16 s) before dropping to the idle floor
        private const val CPU_STEP = 5
        private const val CEILING_EXIT_C = 3 // a ceiling episode ends this far under the ceiling (the trims cooled it)
        private const val CEILING_SAT_TRIMS = 20 // ~40 s of ceiling trims that never cooled the chip out of the episode
        private const val CEILING_STANDDOWN_STEPS = 150 // ~5 min leaving the heat to the device's own protection
        private const val MAIN_CEILING_PCT = 70 // MAIN_CEILING: the main cluster's highest raise (Queen's sweep, Odin)
        private const val MAIN_SATURATED_PCT = 90 // ...unless its own busiest core is this busy AT the ceiling...
        private const val MAIN_LIFT_CONFIRM = 3 // ...for this many steps in a row: then lifted for the session
        private const val ANDROID_THERMAL_TRIP = 4 // PowerManager.THERMAL_STATUS_CRITICAL: Android's own "shed heat now"
        private const val THERMAL_PROTECT_HOLD_TICKS = 15 // ~30 s of "cooling" on the overlay after the last heat shed
        private const val OVER_LIMIT_CONFIRM = 15 // ~30 s over the watt limit (the harvest has had its go) before saying so
        private const val MIN_KNOWN_LEVELS = 3 // fewer = no real frequency table (replay/sim policies carry only min+max)
        private const val GPU_STEP = 5
        private const val TARGET_HYST_HI = 1.08f // trim only above target × this (deadband upper)
        private const val TARGET_HYST_LO = 0.97f // raise only below target × this (deadband lower)
        private const val BOUND_THRESHOLD = 85 // busy% at/above which a domain is the bottleneck (aggregate)
        private const val GPU_SETTLE_BUSY = 80 // prime-bound settle: harvest the idle GPU only while busy% is
        // under this (leaves headroom below the 85 saturation line so the trim never makes the GPU the limiter)
        private const val CPU_CORE_BOUND = 65 // a single core this busy can be the limiter (hot game thread)
        // The prime-WALLED settle needs a STRICTER bar than CPU_CORE_BOUND: only a near-pegged core (the vendor-
        // floored prime / a maxed Box64 thread — Stray reads 95–100) is a true wall where chasing 60 is futile.
        // A merely-busy core (Megabonk 66–81) still lifts fps when given clock, so it must NOT settle (that mis-
        // fire harvested the GPU and oscillated a cool 5 W / 44 °C game — the "AutoTDP got worse" regression).
        private const val CPU_CORE_WALL = 90 // a core must be ~pegged to count as the unreachable prime wall
        private const val CPU_CORE_GAP = 30 // …but only if it's this far above the aggregate (one hot thread,
        // not balanced multi-core load the aggregate already covers)
        private const val CPU_CORE_HOLD = 55 // once CPU-bound, hold it until the hot core drops below this
        // (hysteresis below CPU_CORE_BOUND so a fluctuating hot thread doesn't flicker to NONE and raise the GPU)
        private const val RAISE_RESPONSE_FRAC = 0.02f // fps rise (vs fps) for a clock-probe to count as helping
        private const val RAISE_RESPONSE_FPS = 1.5f // …with this absolute floor so low-fps jitter isn't "help"
        private const val FPS_REGRET_FRAC = 0.05f // fps dropping ≥5% after a trim means it cost frames → undo
        private const val RAISE_STALL_REPROBE_TICKS = 30 // re-probe content-capped domains ~every 60s
        private const val RAISE_STALL_CONFIRM = 3 // consecutive no-response probes before a domain is content-capped
        private const val FLOOR_DECAY_TICKS = 30 // relax a learned per-domain floor a notch ~every 60s
        private const val JANK_TOL = 2f // extra ≥33 ms hitches/window that mean a trim hurt pacing
        private const val RECOVER_FLOOR_FPS = 20f
        // B4 LATE_FRAME rail
        private const val LATE_ACTIVE_FRAC = 0.85f // the rail judges frames only at/near the target (51 fps at 60)
        // B5 KNEE_MEMORY
        const val KNEE_DECAY_CALM_STEPS = 150 // ~5 min of calm, light play before a floor comes down a step
        private const val KNEE_CALM_LEAK = 3 // a not-calm step costs this many calm steps (leaky evidence)
        const val KNEE_BLIND_DECAY_TICKS = 300 // the ~10 min safety-net decay under KNEE_MEMORY
        private const val LATE_REF_MIN_SAMPLES = 5 // windows of the game's own lateness before the rail judges a trim
        private const val LATE_REF_FLOOR = 0.05f // a reference never reads as cleaner than this (late per window; was 0.3,
        // which hid a clean game's 5x rise — Field 2)
        private const val GPU_BINDING_FRAC = 0.9f // the GPU is harvested only while it runs at >= this share of its cap
        private const val LATE_REGRET_ALPHA = 0.01 // a trim is blamed only when its late count is this improbable
        private const val KNEE_CPU_LIGHT = 55 // hot-core % under which a CPU domain counts as lightly loaded
        private const val KNEE_GPU_LIGHT = 60 // GPU busy % under which the GPU counts as lightly loaded
        private const val KNEE_SAFE_STEPS = 15 // a session's good caps are kept only this long after any unsafe rule
        private val UNSAFE_RULES = setOf("hard-thermal", "ceiling", "power", "lockout", "android-thermal", "budget")
        private const val HEADROOM_RAISE_PT = 15 // a domain this far over its headroom line is raised ahead of lateness
        private const val LATE_TAIL_FRAC = 2.0f // under the late rail the tail gate holds the harvest only at >= 2x budget
        private const val LATE_EVAL_WINDOWS = 2 // each harvest trim is judged on this many windows before the next
        // a trim is blamed for late frames only if its domain was this busy in a late window (the CPU bottleneck's own
        // hold line: below it the domain had headroom, so the frames were the content's — Coffee Talk, 2026-11-22)
        private const val LATE_BLAME_LOAD = CPU_CORE_HOLD
        private const val LATE_EVAL_MAX_AGE = 6 // …unless late counts stop arriving (then let the trim stand)
        private const val LATE_DESCENT_GAP = 6 // steps without a harvest trim that end a descent (re-reference)
        private const val LATE_RAISE_COOLDOWN_TICKS = 2 // steps between lateness raises (the EMA needs to see each one)
        private const val LATE_PROBE_TICKS = 2 // a lateness raise is judged this many steps later
        private const val LATE_PROBE_MAX_STEPS = 3 // a probe climbs up to this many steps before giving the domain up
        private const val LATE_HELP_FRAC = 0.7f // …and helped if lateness fell to this fraction (or under the trigger)
        private const val LATE_RESTALL_TICKS = 30 // re-test stalled domains ~every 60 s
        private val HARVEST_RULES = setOf("harvest", "hot", "exhausted", "probe-handback", "android-harvest")
        private const val LOCK_JANK = 3f // jankEma at/above which frame pacing counts as rough (recovery trigger)
        private const val LOCK_ENTER_TICKS = 2 // consecutive rough ticks before recovery engages (sustained dip)
        private const val LOCK_RECOVER_TICKS = 3 // consecutive smooth ticks before recovery releases
        private const val LOCK_COOLDOWN_TICKS = 4 // harvesting stays suppressed this many ticks after recovery
        // Frametime-margin early-warning gate, scaled by the efficiency↔smoothness bias. Acts on the tail EMA
        // (× frame budget), not the raw worst frame, so isolated emulator jitter doesn't trip it. Tuned
        // starting values — on-device adjustable like the fan gains:
        //  - EFFICIENT: smooth the tail hard (low alpha) + high thresholds + long confirm → ignore jitter,
        //    keep harvesting; only a sustained rough tail acts.
        //  - SMOOTH: react fast (high alpha) + low thresholds → protect frames aggressively (≈ the prior gate).
        //  - BALANCED: between. All stay below the 33 ms hard-jank line so we act BEFORE the lockout would.
        private const val THERMAL_C = 85 // park-unpark thermal threshold (handlePrimeParking)
        private const val HARD_THERMAL_C = 90 // absolute trip — trim anything (incl the floored prime); above any bias ceiling
        private const val THERMAL_SOFT_C = 80 // warm (below the hard 85 trip): stop raising a non-bottleneck
        // domain to pre-empt the throttle, instead of pumping heat in chasing an fps the clocks can't reach
        private const val REPROBE_TICKS = 8 // re-test trimming roughly every ~16s (step runs ~2s)
        private const val STEADY_TICKS = 2 // continuous rendering required before trimming for power
        private const val FPS_ALPHA = 0.6f
        private const val JANK_ALPHA = 0.5f
        // Aggressive park (prime core offlining).
        private const val PARK_JANK_MAX = 1f // …and pacing is clean
        private const val PARK_TICKS = 3 // …sustained for this many steps (hysteresis, ~6s)
        private const val PARK_COOLDOWN_TICKS = 30 // base wait after a park that hurt fps (~60s)
        private const val PARK_COOLDOWN_MAX = 300 // cap the growing re-park cooldown (~10 min)
        private const val PARK_CPU_PEAK_MAX = 90 // don't park if any core is busier than this
        private const val PARK_CPU_PEAK_MAX_LATE = 40 // …under the late rail: the prime's own cores must be this idle
        private const val PARK_SETTLE_TICKS = 10 // continuous rendered frames before the first park (load done)
        private const val SESSION_RESET_TICKS = 4 // sustained not-rendering steps (~8s) ⇒ treat as a new in-emulator game: re-arm the settle gate

        /**
         * Apply [caps] (policy id → percent) via [PerformanceCommandBuilder] so the writes are locked
         * read-only — the only way they survive the vendor perf daemon (CPU `scaling_max_freq` + GPU
         * `min_pwrlevel`/`max_pwrlevel`). Percent is turned into a real OPP per policy first.
         *
         * Only the **prime** cluster's `scaling_min` is lowered (see [primePolicyId]). The vendor floors the
         * prime's min ~3 GHz during gaming, so without this the prime cap is rejected (max < min) and it
         * never drops — this is what the old "working" build did for the prime. The *perf* cluster's min is
         * deliberately left alone: writing it wakes the HAL and stomps the perf cap back up (the regression
         * we fixed). Net: prime drops AND perf keeps biting.
         */
        fun applyCapsToDevice(policies: List<CpuPolicyInfo>, caps: Map<Int, Int>, maxWriteIds: Set<Int>? = null) {
            if (policies.isEmpty()) return
            RootSupport.runRootStatements(applyStatements(policies, caps, maxWriteIds))
        }

        /**
         * The CPU clusters whose `scaling_max` AutoTDP writes: the FIRST cluster only (lowest policy id), on every
         * device. Before 2026-11-14 that is all that ever landed — PServer ran only ~the first 256 bytes of the
         * joined command — and the controller's tuning is built on it. Letting the RP6's perf + prime caps bite
         * was A/B-tested the same day (Subnautica 60 BALANCED): at-target 99 % -> 57 %, jank 0 -> 1.2, for NO watt
         * saving (5.9 W both). So 1.20 keeps the proven behavior on purpose; the other clusters' `caps%` stay the
         * controller's intent (declared as `maxw=` in the session header). A closed-loop retune is 1.21 work.
         * The prime's `scaling_min` lower (which did land) is unchanged. Pass the FULL policy list.
         */
        fun autoTdpMaxWriteIds(policies: List<CpuPolicyInfo>, writesCpuMax: Boolean = true): Set<Int> =
            if (!writesCpuMax) emptySet() else setOfNotNull(policies.filterNot { it.isGpu }.minByOrNull { it.id }?.id)

        /** CPU clusters in [policies] whose max must NOT be written (null = write every cluster's max). */
        private fun skippedMaxIds(policies: List<CpuPolicyInfo>, maxWriteIds: Set<Int>?): Set<Int> =
            if (maxWriteIds == null) emptySet() else policies.filterNot { it.isGpu }.map { it.id }.toSet() - maxWriteIds

        /** The statements [applyCapsToDevice] sends; [maxWriteIds] = [autoTdpMaxWriteIds] for AutoTDP (null = all). */
        internal fun applyStatements(
            policies: List<CpuPolicyInfo>,
            caps: Map<Int, Int>,
            maxWriteIds: Set<Int>? = null,
        ): List<String> =
            PerformanceCommandBuilder().buildApplyStatements(
                policies,
                capFreqs(policies, caps),
                isReset = false,
                lowerMinPolicyIds = setOfNotNull(primePolicyId(policies)),
                skipMaxPolicyIds = skippedMaxIds(policies, maxWriteIds),
            )

        /**
         * Re-assert an explicit, already-resolved locked cap (policy id → kHz; a GPU value is a kHz the builder
         * maps to a pwrlevel) — used to HOLD a per-app Custom/tier binding's caps against the vendor daemon, the
         * same lock + prime-only `scaling_min` lower as [applyCapsToDevice]. [policies] MUST be the full detected
         * set so the prime is identified correctly; only ids present in [freqs] are written, so an uncapped
         * cluster (incl. an uncapped prime, whose min we then never touch) is left completely alone.
         *
         * [gpuPin] is the GPU floor the held binding owns (a per-app Custom setup's lock/floor). This writer
         * re-runs every ~2 s for a bound session, and each run WIDENS `min_pwrlevel` — so without the pin the
         * floor a Custom binding just applied was gone two seconds into the game (GitHub #24). The default
         * keeps every other caller's script unchanged; AutoTDP's own loop never passes one.
         */
        fun applyFreqsToDevice(
            policies: List<CpuPolicyInfo>,
            freqs: Map<Int, Int>,
            gpuPin: com.kei.pulse.model.FloorPlan.GpuPin = com.kei.pulse.model.FloorPlan.GpuPin.None,
        ) {
            if (policies.isEmpty() || freqs.isEmpty()) return
            RootSupport.runRootStatements(
                PerformanceCommandBuilder().buildApplyStatements(
                    policies,
                    freqs,
                    isReset = false,
                    lowerMinPolicyIds = setOfNotNull(primePolicyId(policies)),
                    gpuPin = gpuPin,
                ),
            )
        }

        /**
         * Re-assert the NON-PRIME CPU clusters' caps (`scaling_max`, 444-locked) WITHOUT lowering their
         * `scaling_min` (writing a perf cluster's min wakes the HAL and stomps its max — the brief's #1 rule)
         * and WITHOUT touching the prime. Called every tick so the perf cap holds even while the prime is
         * PARKED: the per-tick prime re-assert is skipped when parked, and the vendor then stomps perf's
         * `scaling_max` back to full → the CPU runs free → heat → loud fan. Only writes clusters capped < 100%.
         */
        fun applyNonPrimeCpuCaps(policies: List<CpuPolicyInfo>, caps: Map<Int, Int>, maxWriteIds: Set<Int>? = null) {
            if (policies.isEmpty()) return
            val statements = nonPrimeStatements(policies, caps, maxWriteIds)
            if (statements.isNotEmpty()) RootSupport.runRootStatements(statements)
        }

        /**
         * Every statement of one tick's re-assert, in the order the service's three separate writes sent them: the
         * prime (min lower + lock — skipped while parked or uncapped), the non-prime clusters' max, the GPU ceiling.
         * The service runs them as ONE script file (master plan 1.3): ~6 inline root calls per step → 1. The
         * statements themselves are unchanged — [ReassertStatementsTest] pins them to the old three writes.
         */
        internal fun reassertStatements(
            policies: List<CpuPolicyInfo>,
            caps: Map<Int, Int>,
            maxWriteIds: Set<Int>?,
            primeParked: Boolean,
        ): List<String> = buildList {
            if (!primeParked) {
                val prime = policies.filterNot { it.isGpu }.maxByOrNull { it.selectableMaxFreq }
                if (prime != null && (caps[prime.id] ?: 100) < 100) {
                    addAll(applyStatements(listOf(prime), caps, maxWriteIds))
                }
            }
            addAll(nonPrimeStatements(policies, caps, maxWriteIds))
            policies.firstOrNull { it.isGpu }?.let { gpu ->
                if ((caps[gpu.id] ?: 100) < 100) addAll(applyStatements(listOf(gpu), caps))
            }
        }

        /** The statements [applyNonPrimeCpuCaps] sends (only clusters in [maxWriteIds], when given). */
        internal fun nonPrimeStatements(
            policies: List<CpuPolicyInfo>,
            caps: Map<Int, Int>,
            maxWriteIds: Set<Int>? = null,
        ): List<String> {
            val primeId = primePolicyId(policies)
            val freqs = policies
                .filterNot { it.isGpu }
                .filter { it.id != primeId && (caps[it.id] ?: 100) < 100 }
                .filter { maxWriteIds == null || it.id in maxWriteIds }
                .associate { p ->
                    val target = p.selectableMaxFreq * (caps[p.id] ?: 100) / 100
                    p.id to (p.supportedFrequencies.minByOrNull { abs(it - target) } ?: p.selectableMaxFreq)
                }
            if (freqs.isEmpty()) return emptyList()
            return PerformanceCommandBuilder().buildApplyStatements(
                policies, freqs, isReset = false, lowerMinPolicyIds = emptySet(),
            )
        }

        /**
         * Reopen every policy to its max and restore stock writability (`644`) so the firmware takes over.
         * Rewriting *every* CPU `scaling_min` writable (`644`) clears any stale read-only min lock and hands
         * min control back to the HAL.
         */
        fun releaseCapsToDevice(policies: List<CpuPolicyInfo>, maxWriteIds: Set<Int>? = null) {
            if (policies.isEmpty()) return
            RootSupport.runRootStatements(releaseStatements(policies, maxWriteIds))
        }

        /** The statements [releaseCapsToDevice] sends; [maxWriteIds] as in [applyStatements]. */
        internal fun releaseStatements(policies: List<CpuPolicyInfo>, maxWriteIds: Set<Int>? = null): List<String> {
            val full = policies.associate { it.id to it.selectableMaxFreq }
            val allCpuIds = policies.filterNot { it.isGpu }.map { it.id }.toSet()
            return PerformanceCommandBuilder().buildApplyStatements(
                policies, full, isReset = true, lowerMinPolicyIds = allCpuIds,
                skipMaxPolicyIds = skippedMaxIds(policies, maxWriteIds),
            )
        }

        /** The prime cluster = the CPU policy with the highest max frequency (its min is the floored one). */
        private fun primePolicyId(policies: List<CpuPolicyInfo>): Int? =
            policies.filterNot { it.isGpu }.maxByOrNull { it.selectableMaxFreq }?.id

        /** Percent caps → a concrete supported frequency per policy (CPU kHz / GPU kHz; builder maps GPU→level). */
        private fun capFreqs(policies: List<CpuPolicyInfo>, caps: Map<Int, Int>): Map<Int, Int> =
            policies.associate { p ->
                val target = p.selectableMaxFreq * (caps[p.id] ?: 100) / 100
                p.id to (p.supportedFrequencies.minByOrNull { abs(it - target) } ?: p.selectableMaxFreq)
            }

        /** Offline (`online=false`) or online the given CPU cores via their `cpuN/online` node. */
        fun setCoresOnlineToDevice(cores: List<Int>, online: Boolean) {
            if (cores.isEmpty()) return
            val v = if (online) 1 else 0
            RootSupport.runRootStatements(
                cores.flatMap {
                    val path = "/sys/devices/system/cpu/cpu$it/online"
                    listOf("chmod 666 $path 2>/dev/null", "echo $v > $path")
                },
            )
        }
    }
}
