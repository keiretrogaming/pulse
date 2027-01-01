package com.kei.pulse.root

import android.content.Context
import java.io.File
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

object RootSupport {

    // Process-wide serialization of PServer access. The binder cannot service overlapping
    // transacts reliably, and several callers (per-app watcher apply, telemetry poll, tile,
    // sleep monitor) hit it concurrently. Every PServer path — cat() reads and the
    // runGeneratedScript apply pipeline — funnels through runRootCommand, so locking here
    // serializes all of them at command granularity. Each command is short and all callers
    // run on Dispatchers.IO, so a blocking lock is fine. runGeneratedScript does not lock
    // itself, so there is no re-entrancy.
    private val pServerLock = ReentrantLock()

    /**
     * Every PServer call runs through this with a time limit (see [BoundedCall]): one `transact` that never
     * returns used to freeze every root caller — fan loop, AutoTDP, poll loop — silently and forever.
     */
    private val bounded = BoundedCall(ROOT_CALL_TIMEOUT_MS)
    @Volatile private var hangReported = false

    /**
     * Per-call-site root call census (master plan Phase 1.1): one `PulseRoot census …` line per minute ranks
     * which commands PULSE spends its root budget on. Recorded inside the lock, logged outside it.
     */
    private val census = RootCensus()

    @Volatile private var transport: RootTransport = DefaultRootTransport

    /** Tests only: run [block] with [fake] in place of the handheld's root channel, and always put the real one back. */
    @androidx.annotation.VisibleForTesting
    internal fun <T> withTransportForTest(fake: RootTransport, block: () -> T): T {
        val before = transport
        transport = fake
        try {
            return block()
        } finally {
            transport = before
        }
    }

    /** How long the root channel has been hung (0 = healthy). Feeds the deadman's heartbeat gate. */
    fun hungForMs(): Long = bounded.hungForMs()

    fun runRootCommand(command: String): String? = runRootCommandResult(command).getOrNull()

    /**
     * Run shell [statements] inline, packed into chunks PServer executes IN FULL (see [RootStatements] — PServer
     * runs only ~the first 256 bytes of an inline command). Every multi-write caller must use this (or a
     * generated script), never a `"; "`-joined [runRootCommand]. The lock is held across all chunks so nothing
     * interleaves; the first failure stops the rest and is returned.
     */
    fun runRootStatements(statements: List<String>): Result<Unit> =
        pServerLock.withLock { RootStatements.runPacked(statements) { runRootCommandResult(it) } }

    /** Distinct over-length inline commands already reported (bounded) — one line per offending call site. */
    private val overLimitReported = java.util.Collections.newSetFromMap(java.util.concurrent.ConcurrentHashMap<String, Boolean>())

    /**
     * [runRootCommand] with the outcome kept: a FAILURE (PServer absent, the transact threw, or the channel is
     * hung) is distinguishable from a successful write that printed nothing. Callers that decide something
     * from "did it land" — the apply pipeline, the game-exit restore — must use this; `null` from
     * [runRootCommand] means either (2026-11-14 audit: a failed restore logged `ok=true` and deleted the
     * pre-game snapshot).
     */
    fun runRootCommandResult(command: String): Result<String?> {
        var streak = 0
        var newlyHung = false
        var recovered = false
        var censusLine: String? = null
        val result = pServerLock.withLock {
            val wasHung = bounded.isHung
            val t0 = System.nanoTime()
            val r = bounded.run { transport.executeAsRoot(command) }
            val t1 = System.nanoTime()
            censusLine = census.record(command, t1 - t0, r.isSuccess, t1 / 1_000_000)
            if (!wasHung && bounded.isHung && !hangReported) {
                hangReported = true
                newlyHung = true
            } else if (!bounded.isHung && hangReported && r.isSuccess) {
                hangReported = false
                recovered = true
            }
            // Track PServer health for the root-failure diagnostics rule. Only a genuine Result FAILURE
            // (PServer absent / transact threw) counts — a successful write returns a blank reply, so
            // keying off getOrNull()==null would false-trip on every write. Any success resets the streak.
            if (r.isFailure) {
                streak = ++com.kei.pulse.data.PulseRootHealth.consecutiveFailures
            } else {
                com.kei.pulse.data.PulseRootHealth.consecutiveFailures = 0
            }
            r
        }
        // Logged OUTSIDE the lock, and rate-limited. The health counter above already feeds the
        // `root-failure` rule, but it carries no WHICH — a pulled log could show root failing and never
        // name the command. This is the missing half.
        if (newlyHung) {
            com.kei.pulse.data.PulseLog.e(
                TAG,
                "root call hung > ${ROOT_CALL_TIMEOUT_MS}ms - failing fast until it returns: " +
                    command.take(120).replace(10.toChar(), ' '),
            )
        }
        if (recovered) com.kei.pulse.data.PulseLog.w(TAG, "root channel recovered")
        censusLine?.let { com.kei.pulse.data.PulseLog.d(TAG, it) }
        if (streak > 0) noteFailure(command, result.exceptionOrNull(), streak)
        if (command.length > RootStatements.INLINE_WARN && overLimitReported.size < 64 &&
            overLimitReported.add(command.take(40))
        ) {
            com.kei.pulse.data.PulseLog.e(
                TAG,
                "inline command is ${command.length} chars - PServer runs only ~the first 256; use " +
                    "runRootStatements: ${command.take(80).replace(10.toChar(), ' ')}",
            )
        }
        return result
    }

    /**
     * Bounded failure reporting: the FIRST failure of a streak names the command, then every
     * [FAILURE_LOG_EVERY]-th while it persists. Deliberately NOT per-command — this path is the shared
     * PServer lock that the 120 ms Custom-fan duty reconcile and AutoTDP's per-tick cap re-asserts also use,
     * and logging every failed command during an outage is exactly the contention class this project keeps
     * fixing.
     */
    private fun noteFailure(command: String, error: Throwable?, streak: Int) {
        if (streak != 1 && streak % FAILURE_LOG_EVERY != 0) return
        com.kei.pulse.data.PulseLog.e(
            TAG,
            "root command failed (streak=$streak): ${command.take(120).replace('\n', ' ')}",
            error,
        )
    }

    fun runGeneratedScript(
        context: Context,
        scriptName: String,
        scriptContents: String,
    ): String? = runGeneratedScriptResult(context, scriptName, scriptContents).getOrNull()

    /**
     * [runGeneratedScript] with the outcome kept (see [runRootCommandResult]).
     *
     * The generated script lives in app-private storage but MUST be world-readable/-executable: the stock
     * PServer service runs it as root from a DIFFERENT uid, so it has to read+exec our file. This is the core
     * of the no-root mechanism, not an oversight — hence the deliberate suppression.
     */
    fun runGeneratedScriptResult(
        context: Context,
        scriptName: String,
        scriptContents: String,
    ): Result<String?> = runScriptFileResult(File(context.filesDir, "root-scripts"), scriptName, scriptContents)

    /** Absolute path → the contents [runScriptFileResult] last wrote there. Guarded by [pServerLock]. */
    private val writtenScripts = HashMap<String, String>()

    /**
     * Run [scriptContents] as the script file [scriptName] in [scriptDir] (see [runGeneratedScriptResult] for why it
     * is world-readable). The file is (re)written only when its contents changed or it is missing: a per-second
     * caller (the telemetry batch, the fps probe) used to rewrite an identical file every call (master plan 1.2).
     * Safe because PULSE is one process and nothing else writes these names; a deleted file is rewritten.
     */
    @android.annotation.SuppressLint("SetWorldReadable")
    fun runScriptFileResult(
        scriptDir: File,
        scriptName: String,
        scriptContents: String,
    ): Result<String?> {
        // Write AND run under the PServer lock (reentrant — runRootCommand re-takes it on this thread). Several
        // callers share one script name (every repository apply uses "apply-frequencies.sh": the watcher, the
        // sleep monitor, the ViewModel, the tile), so writing outside the lock let one caller run ANOTHER's
        // script, or a half-written one (2026-11-14 audit). The write is a few ms; nothing else waits longer.
        return pServerLock.withLock {
            val scriptFile = File(scriptDir, scriptName)
            val path = scriptFile.absolutePath
            if (writtenScripts[path] != scriptContents || !scriptFile.exists()) {
                if (!scriptDir.exists()) {
                    scriptDir.mkdirs()
                }
                scriptFile.writeText(scriptContents)
                scriptFile.setReadable(true, false)
                scriptFile.setExecutable(true, false)
                writtenScripts[path] = scriptContents
            }

            runRootCommandResult("sh $path")
        }
    }

    private const val TAG = "PulseRoot"

    /** Failures past the first are logged only every Nth — see [noteFailure]. */
    private const val FAILURE_LOG_EVERY = 20

    /**
     * Longest a single root call may take. Normal calls are milliseconds; the slowest legitimate ones (a
     * SurfaceFlinger timestats dump under load, a 1 s `getevent` window, a generated apply script) stay well
     * under a few seconds, so 8 s only ever trips on a genuinely stuck channel.
     */
    private const val ROOT_CALL_TIMEOUT_MS = 8_000L
}
