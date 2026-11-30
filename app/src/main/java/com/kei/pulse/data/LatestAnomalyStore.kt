package com.kei.pulse.data

import android.content.Context
import android.text.format.DateUtils
import com.kei.pulse.model.DiagEmit

/**
 * Carries the newest self-diagnosis finding from the watcher service across to the Settings UI.
 *
 * `SelfDiagnostics` has fifteen rules and, until now, appeared in no `ui/` file at all: the device could know
 * it had hit `restore-miss` and had no way to tell its owner. That made the cheapest diagnostic channel
 * available — a user reading a word off a screen — unusable.
 *
 * SharedPreferences rather than DataStore on purpose: the writer is the service and the reader is the
 * activity (two components, possibly either side of a process death), the value is a single volatile
 * breadcrumb rather than user settings, and this mirrors the one cross-process hand-off the codebase already
 * uses (`BootCompletedReceiver`'s boot breadcrumb). Never throws — a diagnostic must not break the tick.
 */
object LatestAnomalyStore {

    private const val PREFS = "pulse_diag_latest"
    private const val KEY_RULE = "rule"
    private const val KEY_LABEL = "label"
    private const val KEY_AT = "atMillis"

    /**
     * Record an ANOMALY, or clear the stored one when its own RESOLVED edge arrives. Clearing on resolve is
     * what keeps the UI honest — a fault that has since cleared must stop being advertised, otherwise the
     * screen accumulates stale alarms and the user learns to ignore it.
     */
    fun record(context: Context, emit: DiagEmit) {
        runCatching {
            val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            if (emit.resolved) {
                if (prefs.getString(KEY_RULE, null) == emit.rule) prefs.edit().clear().apply()
            } else {
                prefs.edit()
                    .putString(KEY_RULE, emit.rule)
                    .putString(KEY_LABEL, emit.userLabel())
                    .putLong(KEY_AT, System.currentTimeMillis())
                    .apply()
            }
        }
    }

    /** The finding to show, e.g. `restore-miss (safety) · 2 hours ago`, or null when there is nothing. */
    fun read(context: Context): String? = runCatching {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val label = prefs.getString(KEY_LABEL, null) ?: return@runCatching null
        val at = prefs.getLong(KEY_AT, 0L)
        if (at <= 0L) label else "$label · ${DateUtils.getRelativeTimeSpanString(at)}"
    }.getOrNull()
}
