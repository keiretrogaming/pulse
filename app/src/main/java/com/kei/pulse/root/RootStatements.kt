package com.kei.pulse.root

/**
 * Packs shell statements into inline PServer commands that fit what PServer actually executes.
 *
 * **PServer runs only about the first 256 bytes of an inline command** and silently drops the rest. Measured
 * 2026-11-14: in the per-tick GPU re-assert (`chmod 666 min; echo; chmod 444 min; chmod 666 max; echo; chmod 444
 * max`, 291 chars) the max echo ending at char 242 landed while the final `chmod 444` starting at 244 never ran
 * (the Odin's `max_pwrlevel` was left 666); in every two-cluster CPU write only the first cluster changed, so
 * AutoTDP's perf + prime caps NEVER reached the RP6/Thor, a governor pick changed only policy 0, and "Prime boost
 * limited" never limited the prime. The script-file path ([RootSupport.runGeneratedScript]) has no such limit,
 * which is why the manual tiers always worked.
 *
 * Every inline multi-write goes through [pack]: whole statements joined with `"; "`, each chunk at most
 * [INLINE_BUDGET] chars, order preserved, nothing dropped — a single statement longer than the budget is sent
 * on its own (still subject to the limit, and [RootSupport] logs it) rather than silently lost.
 */
object RootStatements {
    /** Longest inline chunk PULSE sends. Comfortably under the measured ~242–290 cutoff. */
    const val INLINE_BUDGET = 200

    /** An inline command longer than this is logged as a defect (only a prefix of it will run). */
    const val INLINE_WARN = 240

    fun pack(statements: List<String>, budget: Int = INLINE_BUDGET): List<String> {
        val chunks = mutableListOf<String>()
        val current = StringBuilder()
        for (raw in statements) {
            val s = raw.trim()
            if (s.isEmpty()) continue
            if (current.isNotEmpty() && current.length + 2 + s.length > budget) {
                chunks += current.toString()
                current.setLength(0)
            }
            if (current.isNotEmpty()) current.append("; ")
            current.append(s)
        }
        if (current.isNotEmpty()) chunks += current.toString()
        return chunks
    }

    /**
     * Send [pack]ed [statements] through [run] in order. The first failure stops the sequence (later chunks are
     * NOT sent — a broken channel would fail them too, and a half-applied write must never report success).
     */
    fun runPacked(statements: List<String>, run: (String) -> Result<String?>): Result<Unit> {
        for (chunk in pack(statements)) {
            val r = run(chunk)
            if (r.isFailure) return Result.failure(r.exceptionOrNull() ?: IllegalStateException("root chunk failed"))
        }
        return Result.success(Unit)
    }
}
