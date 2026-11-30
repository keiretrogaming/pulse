package com.kei.pulse.model

import java.util.Locale
import kotlinx.serialization.Serializable

/**
 * Per-game efficiency MEMORY — the rolling baseline a finished AutoTDP session's [SessionOutcome] is
 * compared against, keyed by (pkg, bias, target) — never collapse the key: the same game at EFFICIENT/60
 * vs SMOOTH/120 are different operating points by design. This is what makes "this game used to run at
 * 5–7 W holding 60 and now doesn't" DETECTABLE instead of structurally invisible (the 2026-07-15
 * Megabonk regression: the anomaly engine saw the churn but had no memory to call it a regression).
 *
 * The regression predicate is keyed to the LOSS-OF-CONVERGENCE class, not draw alone: cap-moves-per-tick
 * separated the verified good/bad sessions by many multiples where draw separated by only ~1.4× — and
 * Megabonk's documented same-settings route variance exceeds a ×1.25 draw band on its own. So a session
 * only reads REGRESSED when a draw/fps arm fires AND the controller visibly failed to converge.
 *
 * Fold discipline (the deadlock guard): regressed sessions do NOT fold (a one-off bad day must not
 * poison the memory) — but after [REBASELINE_AFTER] consecutive regressed sessions the shift is
 * evidently the game's new reality (a content update, later-game scaling), so it folds anyway and the
 * anomaly RESOLVES ("rebaselined") instead of latching forever. Learning phase: verdicts stay silent
 * until [MIN_SESSIONS] folds. Only sessions with ≥ [MIN_FOLD_TICKS] ticks and real draw+fps data are
 * samples at all.
 */
@Serializable
data class EfficiencyBaseline(
    val drawP50W: Float = -1f,
    val atTargetPct: Float = -1f,
    val capMovesPerTick: Float = -1f,
    val sessions: Int = 0,
    val regressedStreak: Int = 0,
) {
    /** Enough folded history to judge against (the confidence gate). */
    fun armed(): Boolean = sessions >= MIN_SESSIONS

    /** The single entry point: judge [o] against this baseline, then fold/streak per the discipline. */
    fun observe(o: SessionOutcome): Observation {
        if (o.ticks < MIN_FOLD_TICKS || o.drawP50W < 0f || o.atTargetPct < 0) {
            return Observation(this, regressed = false, rebaselined = false, evidence = null)
        }
        val moves = o.capMoves.toFloat() / o.ticks
        if (!armed()) {
            return Observation(fold(o, moves), regressed = false, rebaselined = false, evidence = null)
        }
        val drawArm = o.drawP50W > drawP50W * DRAW_BAND && o.atTargetPct <= atTargetPct + AT_TGT_NOISE_PTS
        val fpsArm = o.atTargetPct < atTargetPct - AT_TGT_DROP_PTS
        val movesGate = moves > maxOf(capMovesPerTick * MOVES_BAND, MOVES_ABS_FLOOR)
        val regressed = (drawArm || fpsArm) && movesGate
        return when {
            !regressed -> Observation(
                fold(o, moves).copy(regressedStreak = 0),
                regressed = false, rebaselined = false, evidence = null,
            )
            regressedStreak + 1 >= REBASELINE_AFTER -> Observation(
                fold(o, moves).copy(regressedStreak = 0),
                regressed = false, rebaselined = true, evidence = evidence(o, moves),
            )
            else -> Observation(
                copy(regressedStreak = regressedStreak + 1),
                regressed = true, rebaselined = false, evidence = evidence(o, moves),
            )
        }
    }

    private fun fold(o: SessionOutcome, moves: Float): EfficiencyBaseline =
        if (sessions == 0) {
            EfficiencyBaseline(o.drawP50W, o.atTargetPct.toFloat(), moves, sessions = 1, regressedStreak = 0)
        } else {
            copy(
                drawP50W = ema(drawP50W, o.drawP50W),
                atTargetPct = ema(atTargetPct, o.atTargetPct.toFloat()),
                capMovesPerTick = ema(capMovesPerTick, moves),
                sessions = sessions + 1,
            )
        }

    /** Space-free evidence for the PulseDiag ANOMALY line (host parsers split on whitespace). */
    private fun evidence(o: SessionOutcome, moves: Float): String = String.format(
        Locale.US,
        "draw=%.1fv%.1f,atTgt=%dv%d,moves=%.2fv%.2f",
        o.drawP50W, drawP50W, o.atTargetPct, atTargetPct.toInt(), moves, capMovesPerTick,
    )

    private fun ema(prev: Float, sample: Float): Float = prev + ALPHA * (sample - prev)

    /** The verdict + the (possibly folded) next baseline to persist. */
    data class Observation(
        val baseline: EfficiencyBaseline,
        val regressed: Boolean,
        val rebaselined: Boolean,
        val evidence: String?,
    )

    companion object {
        /** Folds required before verdicts arm (the confidence gate). */
        const val MIN_SESSIONS = 3

        /** Sessions shorter than this are not statistical samples (menus/blips distort them). */
        const val MIN_FOLD_TICKS = 100

        /** Draw arm: p50 draw above baseline × this (route variance alone can exceed it — hence the moves gate). */
        const val DRAW_BAND = 1.25f

        /** Fps arm: at-target percentage this many points below baseline. */
        const val AT_TGT_DROP_PTS = 15

        /** Draw arm's "fps not better" tolerance (a couple points of noise doesn't count as better). */
        const val AT_TGT_NOISE_PTS = 2

        /** Convergence gate: cap-moves-per-tick above baseline × this… */
        const val MOVES_BAND = 2.5f

        /** …with an absolute floor so a near-zero converged baseline can't make the gate hair-trigger. */
        const val MOVES_ABS_FLOOR = 0.30f

        /** Consecutive regressed sessions after which the shift folds as the new reality (self-heal). */
        const val REBASELINE_AFTER = 5

        /** Fold smoothing — a new sample moves the memory about a third of the way. */
        const val ALPHA = 0.35f

        /**
         * The fps SENSOR generation a baseline was folded under. Bump it whenever `FpsReader` changes what a
         * given true frame rate reads as. v2 = the 2026-07 vsync-bin correction: before it a true 60 read
         * 62.5 (+4.2 %), so AutoTDP settled ~57 real fps and drew ~0.5–1 W LESS than it does now that it
         * holds an honest 60. A baseline folded under v1 would compare old-sensor draw with new-sensor draw
         * and report the FIX as an `efficiency-regression`.
         */
        const val SENSOR_VERSION = 2

        /**
         * The composite store key — one baseline per operating point AND sensor generation. Baselines from
         * an older sensor simply never match again, so each key re-arms from fresh sessions (3 folds) instead
         * of judging new data against incomparable history.
         */
        fun key(pkg: String, bias: AutoTdpBias, targetFps: Int): String = "$pkg|$bias|$targetFps|s$SENSOR_VERSION"
    }
}
