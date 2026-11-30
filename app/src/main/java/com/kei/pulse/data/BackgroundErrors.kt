package com.kei.pulse.data

import kotlinx.coroutines.CoroutineExceptionHandler

/**
 * The catch-all for PULSE's background coroutine scopes (watcher, sleep service, QS tile).
 *
 * Each scope is `SupervisorJob + IO`. Without a handler, ONE uncaught throw in any launched job — a Quick
 * Access action's root write, a DataStore persist after an overlay drag, a settings-feed read — goes to the
 * thread's uncaught-exception handler and kills the whole process. For PULSE that is the worst outcome
 * available: the fan stays wherever it was (possibly manual passthrough, nothing driving the duty), caps stay
 * locked, and the user just sees "PULSE disappeared". The long-running loops already guard each iteration;
 * this covers every one-shot job.
 *
 * Logged through [PulseLog.e] so it is durable (session log + the crash breadcrumb ring) with frames — a
 * failure is recorded, never silent. Cancellation never reaches a handler, so it cannot mask a shutdown.
 */
object BackgroundErrors {
    fun handler(tag: String): CoroutineExceptionHandler = CoroutineExceptionHandler { _, t ->
        PulseLog.e(tag, "background job failed (kept the service alive)", t)
    }
}
