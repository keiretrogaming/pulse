package com.kei.pulse.data

/**
 * Reads every telemetry node in ONE root call (master plan Phase 1.2, 2026-11-17).
 *
 * Why: telemetry used one PServer call per value — ~11 root calls a second in-game, each a binder hop plus a
 * shell plus a `cat` process — part of the ~1 W "PULSE on, no tuning" measured on the Odin (on 5.87/6.03 W vs off
 * 4.88 W, bracketed). One script now reads them all with shell BUILTINS only (`read`, `print`; on the Odin's mksh
 * `printf` and `cat` are separate programs) and prints ONE line, because PServer returns only the first stdout line
 * on some firmware.
 *
 * Contract: [parse] accepts only an exactly framed reply with exactly one field per path; anything else is null
 * ("batch failed") and the caller falls back to the per-value reads. A misaligned value is never accepted.
 */
object TelemetryBatch {
    const val SCRIPT_NAME = "telemetry.sh"

    private const val HEAD = "TB"
    private const val TAIL = "END"
    private const val SEP = '|'

    private fun shQuote(s: String) = "'" + s.replace("'", "'\\''") + "'"

    /** The script: one `read` per path (a missing node yields an empty field), all on one output line. */
    fun script(paths: List<String>): String = buildString {
        append("print -nr -- '").append(HEAD).append("'\n")
        append("for f in ")
        paths.forEach { append(shQuote(it)).append(' ') }
        append("; do v=; read -r v < \"\$f\"; print -nr -- \"").append(SEP).append("\$v\"; done 2>/dev/null\n")
        append("echo '").append(SEP).append(TAIL).append("'\n")
    }

    /** path → value (blank = null) for a well-framed reply with exactly one field per path, else null. */
    fun parse(reply: String?, paths: List<String>): Map<String, String?>? {
        val line = reply?.lineSequence()?.firstOrNull()?.trim() ?: return null
        val parts = line.split(SEP)
        if (parts.size != paths.size + 2 || parts.first() != HEAD || parts.last() != TAIL) return null
        return paths.indices.associate { i -> paths[i] to parts[i + 1].trim().takeIf { it.isNotEmpty() } }
    }
}
