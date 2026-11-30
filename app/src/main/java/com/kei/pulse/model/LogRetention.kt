package com.kei.pulse.model

import java.util.GregorianCalendar
import java.util.concurrent.TimeUnit

/**
 * Pure retention policy for PULSE's on-disk logs. Two families live in the same directory and are pruned
 * INDEPENDENTLY:
 *  - `pulse-session-yyyyMMdd-HHmmss.log` — one per detailed-logging session (`PulseFileLogger`).
 *  - `pulse-crash-yyyyMMdd-HHmmss.log` — one per uncaught exception (`CrashRecord`, always-on).
 *
 * Separate caps are the point, not a detail: crash files are the scarcest evidence PULSE produces, and a
 * single evening of play can roll 20 session logs. Sharing one newest-N cap would let routine sessions evict
 * the one crash that explains them.
 *
 * Mirrors PULSE Desktop's `LogRetention` discipline: age-based prune plus a newest-N cap, and — critically —
 * it ONLY ever names files matching a recognized pattern. So it can never return a `root-scripts/`, DataStore,
 * or config file to delete, no matter what else is in the directory. Pure + unit-tested; the writer does the IO.
 */
object LogRetention {

    const val PREFIX = "pulse-session-"
    const val CRASH_PREFIX = "pulse-crash-"
    const val SUFFIX = ".log"

    /** Delete logs older than this many days (both families). */
    const val DEFAULT_MAX_AGE_DAYS = 14

    /** Keep at most this many session logs (newest wins), even if all are within the age window. */
    const val DEFAULT_MAX_FILES = 20

    /** Keep at most this many crash logs. Small, but never evictable by session churn. */
    const val DEFAULT_MAX_CRASH_FILES = 5

    // The exact shapes the writers emit, nothing else matches.
    private val SESSION_NAME = Regex("""^pulse-session-(\d{4})(\d{2})(\d{2})-(\d{2})(\d{2})(\d{2})\.log$""")
    private val CRASH_NAME = Regex("""^pulse-crash-(\d{4})(\d{2})(\d{2})-(\d{2})(\d{2})(\d{2})\.log$""")

    /**
     * The session start time (epoch millis, local zone — the same zone the writer stamped the name in) for a
     * recognized SESSION log file name, or null if [name] isn't one of ours (⇒ always kept).
     */
    fun startMillis(name: String): Long? = parse(SESSION_NAME, name)

    /** As [startMillis], for a CRASH log file name. Each parser rejects the other family's names. */
    fun crashMillis(name: String): Long? = parse(CRASH_NAME, name)

    private fun parse(pattern: Regex, name: String): Long? {
        val m = pattern.matchEntire(name) ?: return null
        val (y, mo, d, h, mi, s) = m.destructured
        return try {
            // Strict (non-lenient) so an impossible date like month 13 / day 99 throws → null, instead of
            // rolling over. Month is 0-based; default zone matches SimpleDateFormat's default at write time.
            GregorianCalendar().apply {
                isLenient = false
                clear()
                set(y.toInt(), mo.toInt() - 1, d.toInt(), h.toInt(), mi.toInt(), s.toInt())
            }.timeInMillis
        } catch (e: Exception) {
            null
        }
    }

    /**
     * Which of [names] to delete right now. Each family is evaluated on its own — a recognized log older than
     * [maxAgeDays], OR (once that family exceeds its cap) the oldest beyond its newest-N. Unrecognized or
     * undated names are ALWAYS kept (never returned). Order is unspecified; callers delete each.
     */
    fun toPrune(
        names: List<String>,
        nowMillis: Long,
        maxAgeDays: Int = DEFAULT_MAX_AGE_DAYS,
        maxFiles: Int = DEFAULT_MAX_FILES,
        maxCrashFiles: Int = DEFAULT_MAX_CRASH_FILES,
    ): List<String> =
        (family(names, nowMillis, maxAgeDays, maxFiles, ::startMillis) +
            family(names, nowMillis, maxAgeDays, maxCrashFiles, ::crashMillis)).distinct()

    private fun family(
        names: List<String>,
        nowMillis: Long,
        maxAgeDays: Int,
        maxFiles: Int,
        stampOf: (String) -> Long?,
    ): List<String> {
        val dated = names.mapNotNull { n -> stampOf(n)?.let { n to it } }
        val maxAgeMs = TimeUnit.DAYS.toMillis(maxAgeDays.toLong())
        val tooOld = dated.filter { nowMillis - it.second > maxAgeMs }.map { it.first }
        val overflow = dated.sortedByDescending { it.second }
            .drop(maxFiles.coerceAtLeast(0))
            .map { it.first }
        return (tooOld + overflow).distinct()
    }
}
