package com.kei.pulse.model

/**
 * Whether a screen-off captures the clocks to put back at wake. 2.0.5 always captured: a second screen-off with no wake
 * restore in between (the restore failed, or the wake was missed) recorded the SLEEP profile's own caps as the state to
 * restore, and the next wake left the device on the sleep caps for good.
 *
 * The existing snapshot is kept only while the device still sits at the sleep profile's clocks (it never got back).
 * Anything else is a fresh state the user set since (a tier change after a failed restore) and is captured as before,
 * so a stale snapshot never wins over newer settings. Pure.
 */
object SleepSnapshotPlan {

    /** [existing]: the pending snapshot (empty = none). [current]: live caps. [sleepValues]: the sleep profile's caps. */
    fun capture(existing: Map<Int, Int>, current: Map<Int, Int>, sleepValues: Map<Int, Int>): Boolean {
        if (existing.isEmpty() || sleepValues.isEmpty()) return true
        val stillAsleep = sleepValues.all { (policy, value) -> current[policy] == value }
        return !stillAsleep
    }
}
