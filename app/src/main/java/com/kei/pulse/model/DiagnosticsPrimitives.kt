package com.kei.pulse.model

/**
 * The reusable edge-detection core of the in-app self-diagnostics engine — a faithful port of the PULSE
 * Desktop black box's `Debounced` / `Lingering` / `Diff` primitives (`PULSE.Core/Diagnostics/
 * SelfDiagnostics.cs`). [SelfDiagnostics] composes these per rule so that a rule emits **exactly one
 * rising (ANOMALY) and one falling (RESOLVED) event per episode** — never per-tick spam.
 *
 * All three are pure + deterministic (no clock / IO) and hold only small integer state, so the whole
 * engine is unit-testable off-device. Pinned by [DiagnosticsPrimitivesTest].
 */

/** A rising (false→true) or falling (true→false) transition of a boolean condition. */
enum class DiagEdge { RISING, FALLING }

/**
 * Reports active (`true`) only after [threshold] **consecutive** true updates; any single false resets
 * the streak to zero. This is the blip-immunity primitive — a one-tick spike can never trip a rule.
 * (Desktop `Debounced`, `SelfDiagnostics.cs:134`.)
 */
class Debouncer(private val threshold: Int) {
    private var streak = 0
    fun update(cond: Boolean): Boolean {
        streak = if (cond) streak + 1 else 0
        return streak >= threshold
    }
}

/**
 * Reports active for [window] ticks **after** the last occurrence — episode-smoothing for a discrete,
 * intermittent signal so an on/off/on flicker reads as one continuous episode (one rising + one falling
 * edge) instead of many. (Desktop `Lingering`, `SelfDiagnostics.cs:125`.)
 */
class Linger(private val window: Int) {
    private var remaining = 0
    fun update(occurred: Boolean): Boolean {
        if (occurred) {
            remaining = window
            return true
        }
        if (remaining > 0) {
            remaining--
            return true
        }
        return false
    }
}

/**
 * Emits a [DiagEdge] only on a transition of the active flag, and `null` while steady (on or off) — the
 * "one ANOMALY then one RESOLVED" contract that keeps the durable log free of per-tick anomaly spam.
 * Starts in the not-firing state, so the first `update(true)` is a [DiagEdge.RISING].
 * (Desktop's `_active` set-membership diff, `SelfDiagnostics.cs:141`.)
 */
class EdgeDetector {
    private var firing = false
    fun update(active: Boolean): DiagEdge? {
        if (active == firing) return null
        firing = active
        return if (active) DiagEdge.RISING else DiagEdge.FALLING
    }
}

/**
 * Counts how many `true` events landed within the trailing [window] ticks — the primitive behind the
 * oscillation / flap rules (Desktop's `state-flap` sliding queue, `SelfDiagnostics.cs:78`). Call `update`
 * once per tick; the return is the live in-window count. Fixed O(window) memory via a ring buffer, so it
 * needs no tick timestamps and can't grow unbounded.
 */
class SlidingWindowCounter(private val window: Int) {
    private val buf = BooleanArray(window)
    private var idx = 0
    private var count = 0
    fun update(event: Boolean): Int {
        if (buf[idx]) count--       // evict the tick rotating out of the trailing window
        buf[idx] = event
        if (event) count++
        idx = (idx + 1) % window
        return count
    }

    /** Drop every counted event — the trailing window reads empty; the ring keeps working after. */
    fun clear() {
        buf.fill(false)
        count = 0
    }
}
