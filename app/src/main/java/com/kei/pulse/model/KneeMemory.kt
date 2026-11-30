package com.kei.pulse.model

import kotlinx.serialization.Serializable

/**
 * B5 (2026-11-21) — what AutoTDP learned about one game's KNEE, kept across sessions: per-domain learned floors (the
 * cap where frames started arriving late, plus the bias's margin) and the caps at its last smooth operating point.
 *
 * Why: the 1.20 controller forgot both at session end (and decayed floors blindly every minute), so every session
 * re-dug for the cliff, and the warm start re-applied the previous session's END caps — which could be a thermal or
 * stutter-recovery state. Keyed like the efficiency baseline (pkg|bias|target|sensor) plus the late-sensor version and
 * the SoC, so a different target, bias, sensor or chip never inherits another's knee.
 */
@Serializable
data class KneeMemory(
    /** policy id (as a string, for JSON) → learned floor (cap %). */
    val floors: Map<String, Int> = emptyMap(),
    /** policy id → caps at the last smooth, in-band point; empty when the session ended unsafe (thermal/lockout). */
    val goodCaps: Map<String, Int> = emptyMap(),
    val savedAtMs: Long = 0L,
) {
    fun floorsById(): Map<Int, Int> = floors.byId()
    fun goodCapsById(): Map<Int, Int> = goodCaps.byId()

    companion object {
        /**
         * Bump when the late-frame sensor's or the rail's rules change: knees learned under other rules must not carry over.
         * v2 (2026-11-21, field 1): clock-aware headroom + target-capped regret — v1 could learn a 95 % floor from a
         * session-start re-pace burst.
         */
        const val LATE_SENSOR_VERSION = 2

        /** The stored map keeps the newest this many games/keys (a few hundred bytes each). */
        const val MAX_KEYS = 64

        fun key(pkg: String, bias: AutoTdpBias, targetFps: Int, soc: String?): String =
            EfficiencyBaseline.key(pkg, bias, targetFps) + "|l$LATE_SENSOR_VERSION|${soc?.trim()?.ifBlank { null } ?: "-"}"

        fun of(floors: Map<Int, Int>, goodCaps: Map<Int, Int>?, nowMs: Long) = KneeMemory(
            floors = floors.filterValues { it < 100 }.mapKeys { it.key.toString() }, // full clocks is no knee
            goodCaps = goodCaps.orEmpty().mapKeys { it.key.toString() },
            savedAtMs = nowMs,
        )

        /**
         * [all] with [key] set to [value], trimmed to the [MAX_KEYS] most recently saved. A [value] without good caps (the
         * session ended in or just after a thermal/power trim or a stutter lockout) keeps the ones already stored — the
         * newer knee is still worth taking, but an unsafe end must not erase the last known-good starting point.
         */
        fun put(all: Map<String, KneeMemory>, key: String, value: KneeMemory): Map<String, KneeMemory> {
            val kept = if (value.goodCaps.isEmpty()) all[key]?.goodCaps.orEmpty() else value.goodCaps
            val next = all + (key to value.copy(goodCaps = kept))
            if (next.size <= MAX_KEYS) return next
            return next.entries.sortedByDescending { it.value.savedAtMs }.take(MAX_KEYS).associate { it.key to it.value }
        }

        private fun Map<String, Int>.byId(): Map<Int, Int> =
            mapNotNull { (k, v) -> k.toIntOrNull()?.let { it to v.coerceIn(0, 100) } }.toMap()
    }
}
