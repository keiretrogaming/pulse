package com.kei.pulse.model

/**
 * Chooses which files Settings → Diagnostics → **Share diagnostics** attaches.
 *
 * PULSE writes durable evidence that, until now, only a PC with `adb` could retrieve — so in practice a user
 * report arrived as prose and the evidence stayed on the device. This is the hand-over path: app-private
 * `filesDir/logs` straight into a share sheet, no storage permission and no dependence on the `/PULSE/` mirror.
 *
 * The selection is deliberately asymmetric: **every** (bounded) crash file, but only the **newest** session
 * log. A crash file is small and is the scarcest thing PULSE produces; a session log can be tens of megabytes
 * after an evening of play, and an attachment a user abandons is worth nothing.
 */
object DiagnosticsBundle {

    /** Crash files carried by one share. Small; the cap only guards a pathological directory. */
    const val DEFAULT_MAX_CRASHES = 5

    /**
     * Names to attach, in reading order — crash files newest-first, then the newest session log. Anything
     * unrecognized is ignored (the same whitelist discipline as [LogRetention]: this list is handed to a
     * share intent, so a stray name must never become an attachment).
     */
    fun filesToShare(
        names: List<String>,
        maxCrashes: Int = DEFAULT_MAX_CRASHES,
        maxSessions: Int = 1,
    ): List<String> {
        val crashes = names.mapNotNull { n -> LogRetention.crashMillis(n)?.let { n to it } }
            .sortedByDescending { it.second }
            .take(maxCrashes.coerceAtLeast(0))
            .map { it.first }
        val sessions = names.mapNotNull { n -> LogRetention.startMillis(n)?.let { n to it } }
            .sortedByDescending { it.second }
            .take(maxSessions.coerceAtLeast(0))
            .map { it.first }
        return crashes + sessions
    }
}
