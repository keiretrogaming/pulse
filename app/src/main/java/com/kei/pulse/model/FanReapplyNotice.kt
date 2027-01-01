package com.kei.pulse.model

/**
 * When the "Fan kept on Sport" banner is news: something ELSE changed the fan and PULSE put it back. It used to show for
 * every re-apply, so also right after the user's own Quick Access pick and after turning PULSE on (2026-12-21 review).
 * One [onTick] per fan check.
 */
class FanReapplyNotice {
    private var wanted: Int? = null
    private var told = false

    /** [want] = the fan mode in force (the user's pick); [reapplied] = the device had another one. True = say so, once per pick. */
    fun onTick(want: Int?, reapplied: Boolean): Boolean {
        if (want != wanted) {
            wanted = want
            told = false
            return false // a new pick being applied
        }
        if (!reapplied || told) return false
        told = true
        return true
    }
}
