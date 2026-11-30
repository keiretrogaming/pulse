package com.kei.pulse.model

/**
 * Triage rank of a diagnostic finding, ordered most-severe first (ordinal is the rank). Android keeps a
 * graded severity where Desktop uses a flat "warn" — the host-side loop ranks safety > correctness >
 * efficiency, so carrying the rank in the record lets `pulse-diagnose` sort without a lookup table.
 */
enum class DiagSeverity { SAFETY, CORRECTNESS, EFFICIENCY }

/**
 * One edge event from [SelfDiagnostics]: a rule crossed into (`resolved=false`, ANOMALY) or out of
 * (`resolved=true`, RESOLVED) its fault condition. [evidence] is a space-free `k=v,k=v` payload the host
 * analyzers can split (Android POPULATES it — Desktop leaves its evidence channel unused).
 */
data class DiagEmit(
    val resolved: Boolean,
    val rule: String,
    val severity: DiagSeverity,
    val evidence: String,
) {
    /** The durable `PulseDiag` line. RESOLVED needs only the rule key; the host correlates it to the
     *  prior ANOMALY by key and diffs the log timestamps for episode duration. */
    fun line(): String =
        if (resolved) "RESOLVED rule=$rule"
        else "ANOMALY rule=$rule sev=$severity $evidence"

    /**
     * Short form for Settings → Diagnostics. The engine has always run on-device and reported only into a log
     * file the user could not open; showing this means a report can be "it says restore-miss" with no file
     * transfer at all. The rule id is kept VERBATIM (it is the token that makes the report actionable) and
     * only the severity is softened into a word.
     */
    fun userLabel(): String = "$rule (${severity.name.lowercase()})"
}
