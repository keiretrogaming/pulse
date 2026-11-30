package com.kei.pulse.model

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max

/**
 * The battery time-left on the side rail and in the in-game overlay, steady enough to read. It used to follow a fast average of the draw,
 * and scrolling PULSE itself swings the draw between about 3 and 9 W: on the Odin 3 (2026-11-25) the rail read
 * 8 h 52 m, 7 h 17 m, 5 h 58 m, 6 h 22 m within ten seconds.
 *
 * - [smooth] averages the draw over about a minute ([TAU_SEC]). The first samples are a plain mean (an average
 *   seeded with one spiky sample would start far off), after that an exponential average.
 * - [rounded] gives steps that grow with the time, like a phone's: 5 minutes under an hour, then 10, 15, 30 and
 *   from 12 hours a whole hour (under 5 minutes, the minutes). At 12 hours a 1 % drift in the draw is 7 minutes,
 *   so 10-minute steps flicked 12 h 10 m / 12 h 00 m / 11 h 50 m (the overlay at ~2 W, Odin 3, 2026-11-25).
 * - [shown] changes the shown value only once the estimate has moved most of a step away from it, so it can't
 *   flicker between two neighbours.
 *
 * Pure; [com.kei.pulse.overlay.TimeLeftTracker] holds the state for both.
 */
object TimeLeftDisplay {
    /** Time constant of the draw average, seconds. */
    const val TAU_SEC = 60f

    /** How far (as a share of a step) the estimate must move before the shown value changes. */
    private const val HOLD_FRACTION = 0.75f

    /**
     * Readings needed before any time-left shows (about twelve seconds at the rail's 1.5 s poll). The first ones
     * after PULSE opens are few and spiky: the rail read 7 h 50 m, 6 h 50 m, 6 h 10 m within four seconds of a
     * restart (Odin 3, 2026-11-25).
     */
    const val MIN_SAMPLES = 8

    data class Smoothed(val watts: Float, val samples: Int)

    fun ready(s: Smoothed?): Boolean = s != null && s.samples >= MIN_SAMPLES

    fun smooth(prev: Smoothed?, sampleW: Float, dtSec: Float): Smoothed {
        if (prev == null) return Smoothed(sampleW, 1)
        val n = prev.samples + 1
        val alpha = max(1f / n, 1f - exp(-dtSec / TAU_SEC))
        return Smoothed(prev.watts + alpha * (sampleW - prev.watts), n)
    }

    fun step(minutes: Int): Int = when {
        minutes < 60 -> 5
        minutes < 180 -> 10
        minutes < 360 -> 15
        minutes < 720 -> 30
        else -> 60
    }

    fun rounded(minutes: Int): Int {
        if (minutes < 5) return minutes
        val step = step(minutes)
        return ((minutes + step / 2) / step) * step
    }

    fun shown(previous: Int?, raw: Int?): Int? {
        if (raw == null) return null
        if (previous == null) return rounded(raw)
        return if (abs(raw - previous) < step(previous) * HOLD_FRACTION) previous else rounded(raw)
    }
}
