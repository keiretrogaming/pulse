package com.kei.pulse.model

import java.util.Locale
import kotlin.math.roundToInt

/**
 * One-line END-OF-SESSION outcome record for an AutoTDP session (tag [TAG], durable via the PulseLog tee) —
 * the black box's MEMORY half. Per-tick records ([DiagnosticsSnapshot], the AutoTDP tick line) show what
 * happened moment to moment; this record says how the SESSION went in the numbers that define an
 * efficiency regression: fps-hit rate, draw percentiles, and **cap convergence** (capMoves — the signal
 * that separated the 2026-07-15 Megabonk regression from its healthy baseline by >20×, where draw
 * separated by only 1.4×). Consumed on-device by the [EfficiencyBaseline] compare and host-side by
 * `pulse-diagnose`/`pulse-loop` for cross-session comparison.
 *
 * Conventions (shared with [SessionHeader]): one line, space-delimited space-free `key=value` tokens,
 * floats formatted with [Locale.US] (a comma-locale device must not corrupt the record), sentinel `-1`
 * for absent measures (e.g. draw while plugged in), never an empty token.
 *
 * A session is SEGMENTED on a live mid-session bias/target edit (the QA-bar flow): the completed segment
 * emits its own record (if it reached [MIN_EMIT_TICKS]) and accumulation restarts under the new key — so
 * every record is a PURE sample of exactly one (pkg, bias, target) and baselines never fold mixed data.
 * `onDestroy`/process death emit nothing — the PRIOR-EXIT record explains those; a missing outcome after
 * a crash is expected, not a bug. Duration is tick-derived (ticks × ~2 s), never wall clock (screen-off
 * pauses don't end sessions).
 */
data class SessionOutcome(
    val pkg: String,
    val bias: AutoTdpBias,
    val targetFps: Int,
    val ticks: Int,
    val fpsP50: Float,        // -1 if the session never rendered
    val atTargetPct: Int,     // % of RENDERING ticks with fps >= 0.97×target (score.py parity) ; -1 if none
    val jankMean: Float,      // mean jank frames per window over rendering ticks; -1 if none
    val drawP50W: Float,      // battery-draw percentiles over DISCHARGING ticks only; -1 if never on battery
    val drawP90W: Float,
    val peakTempC: Int,       // max of max(cpuT, gpuT) seen; -1 if never read
    val capMoves: Int,        // ticks where ANY policy's cap changed — the convergence signal
    val trimRaiseFlips: Int,  // adjacent TRIM<->RAISE alternations — the oscillation signal
    val parkedPct: Int,       // % of ticks with the prime parked
    val settlePct: Int,       // % of ticks with an unreachable-target settle latched (stl marker)
    val contentCappedPct: Int, // % of ticks with any content-cap latched
    // ── appended 2026-07-16 (FIELD_COUNT 15→19; host parsers are kv-based so old records still read) ──
    val fpsP10: Float,        // the TAIL percentile — the 07-15 strangle hid a 19-31fps tail behind fpsP50=56
    val parkFlips: Int,       // park state transitions on the CONTROLLER-tick stream (the diag-stream
                              //   park-flap rule counts its own ~2s stream — the two won't match 1:1)
    val jankParkedMean: Float, // mean jank over rendering ticks WITH the prime parked; -1 if none —
    val jankActiveMean: Float, //   the park-quality attribution pair ("does parking cost smoothness?")
    // ── appended 2026-11-21 (FIELD_COUNT 19→20) ──
    val lateMin: Float = -1f, // late presents per minute (B1 sensor: >= half a vsync past the target period) over
                              //   the ticks whose count was known; -1 if never known — the missed frame jank can't see
) {
    fun serialize(): String = listOf(
        "pkg=${clean(pkg)}",
        "bias=$bias",
        "tgt=$targetFps",
        "ticks=$ticks",
        "fpsP50=${f1(fpsP50)}",
        "atTgt=$atTargetPct",
        "jank=${f1(jankMean)}",
        "drawP50=${f2(drawP50W)}",
        "drawP90=${f2(drawP90W)}",
        "peakT=$peakTempC",
        "capMoves=$capMoves",
        "flips=$trimRaiseFlips",
        "parked=$parkedPct",
        "stl=$settlePct",
        "capped=$contentCappedPct",
        "fpsP10=${f1(fpsP10)}",
        "parkFlips=$parkFlips",
        "jankPark=${f1(jankParkedMean)}",
        "jankAct=${f1(jankActiveMean)}",
        "lateMin=${f1(lateMin)}",
    ).joinToString(" ")

    /**
     * Per-session accumulator — plain fields fed once per AutoTDP controller tick (~2 s) from the service's
     * `stepAutoTdp` (the `lastAutoAction`/`lastDrawW` cache point), snapshot into a [SessionOutcome] at
     * session end BEFORE the controller's `release()` wipes its state. Pure Kotlin (JVM-tested); bounded
     * memory ([MAX_SAMPLES] caps the percentile lists — ticks past the cap still count, their samples
     * aren't stored).
     */
    class Accumulator(val pkg: String, val bias: AutoTdpBias, val targetFps: Int) {
        private var ticks = 0
        private val fpsSamples = ArrayList<Float>()
        private var atTarget = 0
        // jank split by park state (the combined jankMean is derived from the pair in build()).
        private var jankParkedSum = 0.0
        private var jankParkedTicks = 0
        private var jankActiveSum = 0.0
        private var jankActiveTicks = 0
        private val drawSamples = ArrayList<Float>()
        private var peakTempC = -1
        private var capMoves = 0
        private var lastCaps: Map<Int, Int>? = null
        private var flips = 0
        private var lastTrimOrRaise: String? = null
        private var parked = 0
        private var parkFlips = 0
        private var lastParkState: Boolean? = null
        private var settled = 0
        private var capped = 0
        private var lateSum = 0L
        private var lateTicks = 0

        /** True while this accumulator still matches the session's resolved regulation key. */
        fun matches(bias: AutoTdpBias, targetFps: Int): Boolean =
            this.bias == bias && this.targetFps == targetFps

        fun tick(
            fps: Float?,
            jank: Int?,
            drawW: Float?,
            cpuTempC: Int?,
            gpuTempC: Int?,
            action: String,
            caps: Map<Int, Int>,
            parked: Boolean,
            settleLatched: Boolean,
            contentCapped: Boolean,
            late: Int? = null,
        ) {
            ticks++
            if (late != null && late >= 0) {
                lateSum += late
                lateTicks++
            }
            if (fps != null) {
                if (fpsSamples.size < MAX_SAMPLES) fpsSamples.add(fps)
                if (targetFps > 0 && fps >= 0.97f * targetFps) atTarget++
                if (jank != null && jank >= 0) {
                    if (parked) {
                        jankParkedSum += jank
                        jankParkedTicks++
                    } else {
                        jankActiveSum += jank
                        jankActiveTicks++
                    }
                }
            }
            if (drawW != null && drawW > 0f && drawSamples.size < MAX_SAMPLES) drawSamples.add(drawW)
            val t = maxOf(cpuTempC ?: -1, gpuTempC ?: -1)
            if (t > peakTempC) peakTempC = t
            lastCaps?.let { if (it != caps) capMoves++ }
            lastCaps = HashMap(caps)
            if (action == "TRIM" || action == "RAISE") {
                if (lastTrimOrRaise != null && lastTrimOrRaise != action) flips++
                lastTrimOrRaise = action
            }
            if (parked) this.parked++
            if (lastParkState != null && lastParkState != parked) parkFlips++
            lastParkState = parked
            if (settleLatched) settled++
            if (contentCapped) capped++
        }

        /** The outcome record, or null when the segment is too short to be a meaningful sample. */
        fun build(): SessionOutcome? {
            if (ticks < MIN_EMIT_TICKS) return null
            val renderTicks = fpsSamples.size
            val jankTicks = jankParkedTicks + jankActiveTicks
            val jankSum = jankParkedSum + jankActiveSum
            return SessionOutcome(
                pkg = pkg,
                bias = bias,
                targetFps = targetFps,
                ticks = ticks,
                fpsP50 = percentile(fpsSamples, 0.50f),
                atTargetPct = if (renderTicks > 0) (100f * atTarget / renderTicks).roundToInt() else -1,
                jankMean = if (jankTicks > 0) (jankSum / jankTicks).toFloat() else -1f,
                drawP50W = percentile(drawSamples, 0.50f),
                drawP90W = percentile(drawSamples, 0.90f),
                peakTempC = peakTempC,
                capMoves = capMoves,
                trimRaiseFlips = flips,
                parkedPct = pct(parked),
                settlePct = pct(settled),
                contentCappedPct = pct(capped),
                fpsP10 = percentile(fpsSamples, 0.10f),
                parkFlips = parkFlips,
                jankParkedMean = if (jankParkedTicks > 0) (jankParkedSum / jankParkedTicks).toFloat() else -1f,
                jankActiveMean = if (jankActiveTicks > 0) (jankActiveSum / jankActiveTicks).toFloat() else -1f,
                lateMin = if (lateTicks > 0) lateSum.toFloat() / lateTicks * TICKS_PER_MIN else -1f,
            )
        }

        private fun pct(count: Int): Int = if (ticks > 0) (100f * count / ticks).roundToInt() else 0
    }

    companion object {
        const val TAG = "PulseOutcome"
        const val FIELD_COUNT = 20

        /** Controller ticks per minute (one tick ≈ 2 s) — turns a per-tick late count into late/min. */
        private const val TICKS_PER_MIN = 30

        /** Segments shorter than this emit no record (a 2-tick blip isn't a sample). */
        const val MIN_EMIT_TICKS = 10

        /** Percentile-list memory bound (~4 h at the 2 s cadence); ticks beyond it still count. */
        const val MAX_SAMPLES = 7200

        /** Nearest-rank percentile of [values]; -1 when empty. */
        fun percentile(values: List<Float>, q: Float): Float {
            if (values.isEmpty()) return -1f
            val sorted = values.sorted()
            val idx = ((sorted.size - 1) * q).roundToInt().coerceIn(0, sorted.size - 1)
            return sorted[idx]
        }

        private fun clean(s: String): String = s.trim().ifBlank { "-" }.replace(' ', '_')

        private fun f1(v: Float): String = String.format(Locale.US, "%.1f", v)

        private fun f2(v: Float): String = String.format(Locale.US, "%.2f", v)
    }
}
