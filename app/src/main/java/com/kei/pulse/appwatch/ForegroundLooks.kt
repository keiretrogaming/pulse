package com.kei.pulse.appwatch

/**
 * How far back the watcher asks Android "which app came to the front". Android only reports the moment an app opens, and the
 * watcher wants to see the same new app in two looks in a row before it acts, so each look has to reach back to the look
 * before the previous one. A fixed 10 seconds did that only while the rounds were short: on the AYANEO in Power Saving
 * (main cores held at 384 MHz) the first round after a start took 20 s, and a game opened meanwhile was never seen, so it
 * got no profile, no AutoTDP and no overlay until the user left it and came back (2026-12-26).
 */
class ForegroundLooks {
    private var last = 0L
    private var beforeLast = 0L

    /** The window for a look at [now] (wall clock, like the events), and remembers the look. */
    fun windowMs(now: Long): Long {
        val window = (now - beforeLast).coerceIn(USUAL_MS, LONGEST_MS)
        beforeLast = last
        last = now
        return window
    }

    /** Nothing is looked at while the screen is off; the app in front reports itself again on wake. */
    fun screenOff(now: Long) {
        last = now
        beforeLast = now
    }

    companion object {
        const val USUAL_MS = 10_000L

        /** The first looks after a start: long enough to see a game that has been in front for hours. */
        const val LONGEST_MS = 12 * 60 * 60 * 1000L
    }
}
