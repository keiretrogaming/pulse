package com.kei.pulse.data

/**
 * Tracks consecutive genuine PServer failures so the `root-failure` self-diagnostics rule can tell "PULSE
 * has lost control of the device" (every tuning read/write failing) from an ordinary momentary miss.
 *
 * Counts only a real [kotlin.Result] FAILURE from `executeAsRoot` (PServer absent / the binder transact
 * threw) — NOT an empty stdout, because a successful write legitimately returns a blank reply (the "null
 * return is ambiguous" gotcha). Any success resets the streak to 0, so this only climbs while PServer is
 * persistently unreachable; the rule arms on a high streak. `@Volatile` — written under the pServer lock,
 * read by the poll loop.
 */
object PulseRootHealth {
    @Volatile
    var consecutiveFailures: Int = 0

    /** A high streak = PServer is persistently down (normal operation resets to 0 on any success). */
    const val FAILURE_THRESHOLD = 8
}
