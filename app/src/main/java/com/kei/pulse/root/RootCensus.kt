package com.kei.pulse.root

import java.util.Locale

/**
 * Counts every PServer call by the SHAPE of its command and summarizes one window at a time (master plan
 * Phase 1.1, 2026-11-17).
 *
 * Why: in-game PULSE made ~28–30 root calls per second (AutoTDP + Custom fan + OSD + QA bar), and the processes
 * those calls spawn cost ~37 % of one core — most of the ~1 W "PULSE on, no tuning" measured on the Odin. Nothing
 * said which call site cost what. One line per window ranks them, so the overhead cut is driven by evidence.
 *
 * Cheap by construction: [record] is a string scan plus one map update, called inside the PServer lock that
 * already serializes every call; the summary is built once per window and the caller logs it OUTSIDE the lock.
 */
class RootCensus(
    private val windowMs: Long = DEFAULT_WINDOW_MS,
    private val topN: Int = DEFAULT_TOP_N,
    private val maxKeys: Int = DEFAULT_MAX_KEYS,
) {
    private class Stat {
        var calls = 0
        var nanos = 0L
        var fails = 0
    }

    private val stats = HashMap<String, Stat>()
    private var windowStartMs = -1L

    /**
     * Count one call. Returns the window's summary line when [nowMs] reaches the end of the window (this call
     * included), else null. The window then restarts empty at [nowMs].
     */
    @Synchronized
    fun record(command: String, elapsedNanos: Long, ok: Boolean, nowMs: Long): String? {
        if (windowStartMs < 0) windowStartMs = nowMs
        val key = keyOf(command).let { if (it in stats || stats.size < maxKeys) it else OTHER_KEY }
        val s = stats.getOrPut(key) { Stat() }
        s.calls++
        s.nanos += elapsedNanos.coerceAtLeast(0)
        if (!ok) s.fails++
        if (nowMs - windowStartMs < windowMs) return null
        val line = summarize()
        stats.clear()
        windowStartMs = nowMs
        return line
    }

    private fun summarize(): String {
        val calls = stats.values.sumOf { it.calls }
        val ms = stats.values.sumOf { it.nanos } / 1_000_000
        val fails = stats.values.sumOf { it.fails }
        val secs = windowMs / 1000.0
        val top = stats.entries.sortedWith(compareByDescending<Map.Entry<String, Stat>> { it.value.calls }
            .thenByDescending { it.value.nanos })
            .take(topN)
            .joinToString("; ") { (k, v) ->
                "$k c=${v.calls} ms=${v.nanos / 1_000_000}" + if (v.fails > 0) " f=${v.fails}" else ""
            }
        return String.format(
            Locale.US, "census %ds calls=%d rate=%.1f/s ms=%d fail=%d | %s",
            (windowMs / 1000).toInt(), calls, if (secs > 0) calls / secs else 0.0, ms, fails, top,
        )
    }

    companion object {
        const val DEFAULT_WINDOW_MS = 60_000L
        const val DEFAULT_TOP_N = 12
        const val DEFAULT_MAX_KEYS = 64
        const val KEY_MAX = 72
        const val OTHER_KEY = "(other)"

        private val WS = Regex("\\s+")
        private val DIGITS = Regex("[0-9]+")

        /**
         * The call site's identity: the command's first line, whitespace collapsed, digit runs → `#` (so policy
         * numbers and written values don't split one site into many keys). A generated script is keyed by its
         * file name; a `settings put` by table + name, never by its value. Bounded to [KEY_MAX] chars.
         */
        fun keyOf(command: String): String {
            val first = command.trimStart().lineSequence().firstOrNull().orEmpty().trim().replace(WS, " ")
            if (first.startsWith("sh ") && !first.contains(';') && first.endsWith(".sh")) {
                return "script:" + first.substringAfterLast('/').take(KEY_MAX - 7)
            }
            if (first.startsWith("settings put ")) {
                return first.split(' ').take(4).joinToString(" ").take(KEY_MAX)
            }
            return first.replace(DIGITS, "#").take(KEY_MAX)
        }
    }
}
