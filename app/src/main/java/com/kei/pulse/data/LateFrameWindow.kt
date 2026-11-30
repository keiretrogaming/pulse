package com.kei.pulse.data

import kotlin.math.roundToInt

/**
 * The late-frame count the AutoTDP controller sees at each step (B1, 2026-11-21).
 *
 * fps is read — and SurfaceFlinger's TimeStats cleared — every ~1 s poll, but the controller steps every other
 * poll, so it only ever saw the frames of every other window. This collects EVERY poll's [FpsReader.FpsSample.lateFrames]
 * and hands the step the total since the previous step, normalized to the controller's nominal [WINDOW_MS] window.
 * A window longer than nominal (root latency stretched the tick) is scaled DOWN; a shorter one is never scaled up,
 * so a short gap can't inflate a count into a false alarm.
 *
 * Never double-counted: a HELD sample (the reader's stale last-good reading across a stall), an unknown count, and
 * the same sample object offered twice (the reader's 500 ms cadence cache) are skipped. A window with no known
 * sample drains as null (unknown), never 0. The poll loop and session start can run on different coroutines, so
 * every entry point is synchronized; the work inside is a few field writes.
 */
class LateFrameWindow {
    private var sum = 0
    private var known = false
    private var lastOffered: FpsReader.FpsSample? = null
    private var windowStartMs = -1L

    /** One poll's sample (null = nothing read this poll). */
    @Synchronized
    fun offer(sample: FpsReader.FpsSample?, nowMs: Long) {
        if (sample == null || sample === lastOffered) return
        lastOffered = sample
        val late = sample.lateFrames ?: return
        if (sample.isHeld || late < 0) return
        sum += late
        known = true
    }

    /** The late frames since the previous drain, per [WINDOW_MS]; null when no known sample arrived. Opens the next window. */
    @Synchronized
    fun drain(nowMs: Long): Int? {
        val span = if (windowStartMs < 0) WINDOW_MS else (nowMs - windowStartMs).coerceAtLeast(WINDOW_MS)
        val out = if (known) (sum * WINDOW_MS.toFloat() / span).roundToInt().coerceAtMost(MAX_LATE) else null
        sum = 0
        known = false
        windowStartMs = nowMs
        return out
    }

    /** A new session: forget the previous one's frames and its window start. */
    @Synchronized
    fun reset() {
        sum = 0
        known = false
        lastOffered = null
        windowStartMs = -1L
    }

    companion object {
        /** The controller's nominal step window (every other ~1 s poll). */
        const val WINDOW_MS = 2_000L

        /** A sanity bound (240 fps × 2 s): a corrupt reply can't push an absurd count into the controller. */
        const val MAX_LATE = 480
    }
}
