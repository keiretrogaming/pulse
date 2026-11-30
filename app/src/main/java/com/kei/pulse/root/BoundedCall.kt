package com.kei.pulse.root

import java.util.concurrent.Callable
import java.util.concurrent.ExecutionException
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/**
 * Runs root calls with a time limit.
 *
 * The stock PServer binder `transact` blocks with NO timeout, and every root call in PULSE (the 120 ms fan
 * reconcile, AutoTDP's cap re-asserts, the poll loop's reads) shares one process-wide lock around it. One
 * call that never returns therefore froze ALL of them, silently, forever: the fan stopped being driven,
 * AutoTDP stopped, the OSD stopped updating, and nothing was logged.
 *
 * Calls run on one dedicated worker thread; the caller waits at most [timeoutMs]. A call that overruns is
 * reported as a failure and remembered as HUNG; until it actually returns, every further call FAILS FAST
 * instead of queueing behind it (queueing would just recreate the freeze, one timeout at a time). A binder
 * call can't be cancelled, so the hung one keeps its thread — the deadman watchdog is what makes that state
 * safe for the hardware. Once it returns, calls flow normally again.
 *
 * Not thread-safe on its own: the caller serialises [run] (RootSupport's lock), as PServer needs anyway.
 */
class BoundedCall(
    private val timeoutMs: Long,
    private val executor: ExecutorService = Executors.newSingleThreadExecutor { r ->
        Thread(r, "pulse-root").apply { isDaemon = true }
    },
) {
    class HungException(message: String) : RuntimeException(message)

    @Volatile private var hung: Future<*>? = null
    @Volatile private var hungSinceMs = 0L

    /** True while an earlier call is still stuck past its time limit. */
    val isHung: Boolean
        get() {
            val h = hung ?: return false
            if (h.isDone) {
                hung = null
                return false
            }
            return true
        }

    /** How long the current hang has lasted (0 when not hung). */
    fun hungForMs(nowMs: Long = System.currentTimeMillis()): Long = if (isHung) nowMs - hungSinceMs else 0L

    fun <T> run(block: () -> Result<T>): Result<T> {
        if (isHung) return Result.failure(HungException("an earlier root call is still hung"))
        val future = executor.submit(Callable { block() })
        return try {
            future.get(timeoutMs, TimeUnit.MILLISECONDS)
        } catch (e: TimeoutException) {
            hung = future
            hungSinceMs = System.currentTimeMillis()
            Result.failure(HungException("root call exceeded ${timeoutMs}ms"))
        } catch (e: ExecutionException) {
            Result.failure(e.cause ?: e)
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            Result.failure(e)
        }
    }
}
