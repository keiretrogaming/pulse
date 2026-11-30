package com.kei.pulse.model

/**
 * The durable record of an uncaught exception — PULSE's answer to "it crashed" being the ONLY thing a field
 * report could ever say.
 *
 * Two properties drive every decision here, because this is formatted by a handler running inside a process
 * that is already dying:
 *  - **Bounded.** Frames, cause depth, and a self-referential cause cycle are all capped. An unbounded walk
 *    in a crash handler turns one crash into a hang.
 *  - **Whole-line.** No payload may contain a newline, so the file stays parseable even if the final write
 *    tears — the same invariant [com.kei.pulse.data.PulseFileLogger] relies on.
 *
 * [render] emits `logcat -v time` lines identical in shape to the session log, so `pulse-diagnose` /
 * `pulse-errors` read a crash file with ZERO new parsing code. Pure (a `Throwable` is plain JVM), so the whole
 * contract is unit-tested off-device — which matters, since the one path that produces it can't be rehearsed.
 */
class CrashRecord(
    private val versionName: String,
    private val versionCode: Int,
    private val model: String,
    private val soc: String,
    private val threadName: String,
    private val throwable: Throwable,
) {

    /** The record as bare payload lines (no timestamp/tag), one per line, newline-free. */
    fun payloads(): List<String> {
        val out = ArrayList<String>(MAX_FRAMES + 8)
        out += listOf(
            "crash",
            "ver=${clean(versionName)}",
            "vc=$versionCode",
            "model=${clean(model)}",
            "soc=${clean(soc)}",
            "thread=${clean(threadName)}",
        ).joinToString(" ")
        out += "exc=${describe(throwable)}"
        out += framesOf(throwable)

        // Identity-tracked so an A→B→A chain terminates even if MAX_CAUSE_DEPTH is later raised. Depth alone
        // would bound it today; the guard is what keeps that a property of the code, not of one constant.
        val seen = java.util.Collections.newSetFromMap(java.util.IdentityHashMap<Throwable, Boolean>())
        seen.add(throwable)
        var cause = throwable.cause
        var depth = 0
        while (cause != null && depth < MAX_CAUSE_DEPTH && seen.add(cause)) {
            out += "causedBy=${describe(cause)}"
            out += framesOf(cause)
            cause = cause.cause
            depth++
        }
        // Stopped early (depth bound or a cycle) with a real cause still unread — say so rather than let the
        // record read as a complete chain.
        if (cause != null) out += "  ... cause chain truncated"
        return out
    }

    /** The record as full `logcat -v time` lines, ready to append to a crash file. */
    fun render(stamp: String): List<String> = payloads().map { "$stamp E $TAG: $it" }

    private fun framesOf(t: Throwable): List<String> {
        val stack = runCatching { t.stackTrace }.getOrNull() ?: return emptyList()
        val shown = stack.take(MAX_FRAMES).map { "  at ${flatten(it.toString())}" }
        val hidden = stack.size - shown.size
        return if (hidden > 0) shown + "  ... $hidden more frames" else shown
    }

    companion object {
        const val TAG = "PulseCrash"

        /** Deep enough to identify the site and the caller; short enough that a dying process still writes it. */
        const val MAX_FRAMES = 12
        const val MAX_CAUSE_DEPTH = 3

        /** Frames carried by a CAUGHT exception's one-line durable payload (see [inline]). */
        const val INLINE_FRAMES = 4

        /** Crash files are named `pulse-crash-yyyyMMdd-HHmmss.log` — see [LogRetention.CRASH_PREFIX]. */
        const val FILE_PREFIX = LogRetention.CRASH_PREFIX

        /**
         * One-line `Class: message @ frame <- frame <- …` for a CAUGHT exception, used by
         * [com.kei.pulse.data.PulseLog.e]. The durable log's unit is a line, so a real multi-line trace can't
         * go there — but a class name alone ("what") without a frame ("where") is what made every existing
         * caught-exception breadcrumb undiagnosable. Bounded and newline-free like everything else here.
         */
        fun inline(t: Throwable, maxFrames: Int = INLINE_FRAMES): String {
            val head = describe(t)
            val stack = runCatching { t.stackTrace }.getOrNull().orEmpty()
            if (stack.isEmpty() || maxFrames <= 0) return head
            return head + " @ " + stack.take(maxFrames).joinToString(" <- ") { flatten(it.toString()) }
        }

        private fun describe(t: Throwable): String {
            val msg = t.message?.let { flatten(it).trim() }?.ifBlank { null }
            return if (msg != null) "${t.javaClass.name}: $msg" else t.javaClass.name
        }

        // Identity values are space-collapsed (SessionHeader's rule) so they can never split the delimited
        // header; blank degrades to "-" so a field is never an empty token.
        private fun clean(s: String): String = flatten(s).trim().ifBlank { "-" }.replace(' ', '_')

        /** The whole-line invariant: an exception message legitimately spans lines; a log payload may not. */
        private fun flatten(s: String): String = s.replace('\n', ' ').replace('\r', ' ')
    }
}
