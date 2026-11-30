package com.kei.pulse.model

/**
 * Classifies WHY the prior PULSE process died, from Android's `ApplicationExitInfo.getReason()`. This is
 * the Android-native flight recorder (the equivalent of Desktop's heartbeat + OS-event correlation, but
 * with ZERO runtime cost — the OS records it for us and it persists across restarts): read the last exit
 * at startup and emit one `PulseDiag PRIOR-EXIT` line so "PULSE just disappeared" reports get an answer —
 * a low-memory kill (the RP6 Winlator class), a native crash, an ANR, or a force-stop.
 *
 * The `REASON_*` values mirror `ApplicationExitInfo` (stable framework constants) so this stays pure and
 * unit-tested; the service maps a live `ApplicationExitInfo` through [classify] and formats the line.
 */
object ExitForensics {
    const val REASON_EXIT_SELF = 1
    const val REASON_SIGNALED = 2
    const val REASON_LOW_MEMORY = 3
    const val REASON_CRASH = 4          // unhandled JVM exception
    const val REASON_CRASH_NATIVE = 5
    const val REASON_ANR = 6
    const val REASON_USER_REQUESTED = 10 // swipe-away / a 3rd-party booster's forceStopPackage
    const val REASON_DEPENDENCY_DIED = 12

    data class Verdict(val report: Boolean, val severity: DiagSeverity, val label: String)

    fun classify(reason: Int): Verdict = when (reason) {
        REASON_LOW_MEMORY -> Verdict(true, DiagSeverity.SAFETY, "low-memory-kill")
        REASON_CRASH -> Verdict(true, DiagSeverity.SAFETY, "crash")
        REASON_CRASH_NATIVE -> Verdict(true, DiagSeverity.SAFETY, "native-crash")
        REASON_ANR -> Verdict(true, DiagSeverity.SAFETY, "anr")
        REASON_SIGNALED -> Verdict(true, DiagSeverity.CORRECTNESS, "signaled")
        REASON_DEPENDENCY_DIED -> Verdict(true, DiagSeverity.CORRECTNESS, "dependency-died")
        // A force-stop is un-survivable and NOT a PULSE bug, but it's the likeliest "it disappeared" cause,
        // so report it at the lowest tier to answer the question without crying wolf.
        REASON_USER_REQUESTED -> Verdict(true, DiagSeverity.EFFICIENCY, "user-or-booster-stop")
        else -> Verdict(false, DiagSeverity.EFFICIENCY, "clean")
    }

    /** Lines of the retained trace carried into the durable log. */
    const val TRACE_MAX_LINES = 20

    /** Per-line clamp — an ANR/tombstone line can be enormous and would otherwise dominate the log. */
    const val TRACE_MAX_LINE_CHARS = 300

    private const val TRACE_PREFIX = "PRIOR-EXIT-TRACE "

    /**
     * Whether Android retains a trace for this exit reason — a Java stack trace for [REASON_CRASH], the ANR
     * trace for [REASON_ANR], the native tombstone for [REASON_CRASH_NATIVE]. Everything else has none
     * (a low-memory kill has nothing to trace: the process was killed, it did not fail).
     */
    fun hasTrace(reason: Int): Boolean =
        reason == REASON_CRASH || reason == REASON_CRASH_NATIVE || reason == REASON_ANR

    /**
     * Bounded, newline-free, ready-to-emit head of a retained trace.
     *
     * This is evidence the OS already collected and PULSE simply never read — but it is also the one input
     * here with no natural size limit (a native tombstone runs to thousands of lines), so it is clamped on
     * BOTH axes and any drop is disclosed rather than silent.
     */
    fun traceHead(lines: List<String>, maxLines: Int = TRACE_MAX_LINES): List<String> {
        val useful = lines
            .map { it.replace('\n', ' ').replace('\r', ' ').trim() }
            .filter { it.isNotEmpty() }
        if (useful.isEmpty()) return emptyList()
        val shown = useful.take(maxLines).map { TRACE_PREFIX + it.take(TRACE_MAX_LINE_CHARS) }
        val hidden = useful.size - shown.size
        return if (hidden > 0) shown + "$TRACE_PREFIX... $hidden more lines" else shown
    }
}
