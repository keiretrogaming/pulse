package com.kei.pulse.overlay

import com.kei.pulse.model.TimeLeftDisplay

/**
 * The battery time-left shown on the side rail and in the in-game overlay, worked out the same way in both:
 * the draw averaged over about a minute, then capacity ÷ draw, shown in 10-minute (5 under an hour) steps that
 * hold until the estimate has really moved, and nothing until a few readings exist ([TimeLeftDisplay]).
 *
 * The overlay used to average the MINUTES instead (capacity ÷ a fast draw average). A quiet second, such as a
 * pause at 1.5 W, divides out to many hours and pulled the shown time up; averaging the watts first doesn't.
 *
 * Plugged in it shows nothing (time-to-full is worked out elsewhere) and starts fresh after unplugging.
 */
class TimeLeftTracker {
    private var smoothed: TimeLeftDisplay.Smoothed? = null

    /** The minutes on screen, or null for "—". */
    var shown: Int? = null
        private set

    /**
     * One reading. [drawW] null (no reading this time) keeps the last value. Returns [shown].
     */
    fun update(drawW: Float?, discharging: Boolean, dtSec: Float, capacityWh: Float?, percent: Int?): Int? {
        if (!discharging) {
            reset()
            return null
        }
        if (drawW != null) smoothed = TimeLeftDisplay.smooth(smoothed, drawW, dtSec)
        val raw = if (TimeLeftDisplay.ready(smoothed)) {
            batteryMinutesLeft(capacityWh, percent, smoothed?.watts, discharging = true)
        } else {
            null
        }
        // A reading that can't give a time (no capacity yet, a draw too small to trust) keeps what is shown
        // rather than flashing "—"; only plugging in or a reset clears it.
        shown = if (raw == null) shown else TimeLeftDisplay.shown(shown, raw)
        return shown
    }

    fun reset() {
        smoothed = null
        shown = null
    }
}
