package com.kei.pulse.data

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * A bounded in-memory ring of the most recent diagnostic lines, appended on EVERY [PulseLog] call — whether
 * or not detailed logging is on — and read only when the process is dying.
 *
 * This is what makes a FIRST crash report actionable. Detailed logging is default-OFF, so the durable session
 * log almost never exists at the moment a user hits a bug; without this, a crash file would carry a stack
 * trace and no story. Keeping it in memory is the whole trick: **zero disk cost while healthy, full pre-crash
 * context when it matters** — so it is affordable to leave permanently on.
 *
 * Hot-path contract (it sits under the ~2 s AutoTDP tick and the 120 ms fan loop):
 *  - **No allocation per add** — three parallel arrays, no wrapper object, no string building. Newline
 *    sanitizing and timestamp formatting happen in [snapshot], i.e. once, at crash time.
 *  - **One short lock, never held across IO**, and never [com.kei.pulse.root.RootSupport]'s PServer lock.
 *  - **Never throws.** A diagnostic that can crash the app is worse than no diagnostic.
 */
class CrashBreadcrumbs(
    private val capacity: Int = DEFAULT_CAPACITY,
    private val clock: () -> Long = System::currentTimeMillis,
) {

    private val enabled = capacity > 0
    private val size = if (enabled) capacity else 0
    private val times = LongArray(size)
    private val tags = arrayOfNulls<String>(size)
    private val msgs = arrayOfNulls<String>(size)

    private var next = 0  // next write slot
    private var count = 0 // valid entries, saturating at capacity
    private val lock = Any()

    // SimpleDateFormat is not thread-safe; every use is guarded by synchronized(stamp).
    private val stamp = SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US)

    /** Record one line. Non-blocking, allocation-free, and swallows anything rather than propagating. */
    fun add(tag: String, msg: String) {
        if (!enabled) return
        try {
            val at = clock()
            synchronized(lock) {
                times[next] = at
                tags[next] = tag
                msgs[next] = msg
                next = (next + 1) % capacity
                if (count < capacity) count++
            }
        } catch (t: Throwable) {
            // A breadcrumb must never be the reason the app dies.
        }
    }

    /**
     * The ring oldest→newest as `logcat -v time` lines. NON-destructive on purpose: a handler that runs twice
     * (or a delegate handler that also reports) must still see the evidence. Formatting is done here so the
     * append path stays free of it.
     */
    fun snapshot(): List<String> {
        if (!enabled) return emptyList()
        val t: LongArray
        val g: Array<String?>
        val m: Array<String?>
        val start: Int
        val n: Int
        synchronized(lock) {
            if (count == 0) return emptyList()
            t = times.copyOf(); g = tags.copyOf(); m = msgs.copyOf()
            n = count
            start = if (count < capacity) 0 else next
        }
        val out = ArrayList<String>(n)
        for (i in 0 until n) {
            val idx = (start + i) % capacity
            out += synchronized(stamp) { stamp.format(Date(t[idx])) } +
                " D " + flatten(g[idx] ?: "-") + ": " + flatten(m[idx] ?: "")
        }
        return out
    }

    fun clear() {
        if (!enabled) return
        synchronized(lock) { next = 0; count = 0 }
    }

    /** The whole-line invariant — a breadcrumb carrying a newline would tear the crash file it lands in. */
    private fun flatten(s: String): String = s.replace('\n', ' ').replace('\r', ' ')

    companion object {
        /** ~300 lines ≈ the last several minutes of AutoTDP ticks, or hundreds of transitions/errors. */
        const val DEFAULT_CAPACITY = 300

        /** The single process-wide ring that [PulseLog] feeds and the crash handler reads. */
        val shared = CrashBreadcrumbs()
    }
}
