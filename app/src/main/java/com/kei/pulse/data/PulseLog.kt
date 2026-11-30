package com.kei.pulse.data

import android.util.Log
import com.kei.pulse.model.CrashRecord

/**
 * The tee: every PULSE diagnostic goes to logcat exactly as before, AND to two durable-ish sinks —
 *  1. the on-disk [PulseFileLogger], when the user has detailed logging on; and
 *  2. the always-on in-memory [CrashBreadcrumbs] ring, read only if the process crashes.
 *
 * Sink 2 is what makes a FIRST bug report actionable. Detailed logging is default-OFF, so sink 1 usually
 * does not exist at the moment a user hits a bug; the ring costs no disk and no allocation, so it can be
 * left permanently on and still hand a crash file the minutes of context leading up to the failure.
 *
 * When [writer] is null (the default) this is `android.util.Log` plus one volatile null-check and one ring
 * append — nothing touches disk, so the hot path is unchanged.
 *
 * Routed sites span every subsystem the debug loop needs to SEE: the AutoTDP tick + session header +
 * frame-cap, the `PulseSnap` whole-device snapshot, the poll-loop error breadcrumbs, and the fan / sleep /
 * refresh / reassert / rgb / DataStore-corruption events. Anything still on raw `android.util.Log` is
 * logcat-only by choice (too high-frequency, or not yet needed durably) — `LoggingCompletenessTest` pins
 * that no `Log.e`/`Log.w`/`Log.wtf` escapes this tee.
 */
object PulseLog {

    @Volatile
    var writer: PulseFileLogger? = null

    fun d(tag: String, msg: String) {
        Log.d(tag, msg)
        emit(tag, msg)
    }

    fun i(tag: String, msg: String) {
        Log.i(tag, msg)
        emit(tag, msg)
    }

    fun w(tag: String, msg: String) {
        Log.w(tag, msg)
        emit(tag, msg)
    }

    /**
     * The durable payload carries the exception's CLASS, MESSAGE **and first frames** (one line, via
     * [CrashRecord.inline]). It used to keep only `SimpleName: message`, which told a reader what failed and
     * never where — the single cheapest thing that made caught-exception breadcrumbs undiagnosable in a
     * pulled log. Logcat behavior is unchanged: `Log.e` already receives the full throwable.
     */
    fun e(tag: String, msg: String, tr: Throwable? = null) {
        Log.e(tag, msg, tr)
        emit(tag, if (tr != null) "$msg | ${CrashRecord.inline(tr)}" else msg)
    }

    private fun emit(tag: String, payload: String) {
        writer?.offer(tag, payload)
        CrashBreadcrumbs.shared.add(tag, payload)
    }
}
