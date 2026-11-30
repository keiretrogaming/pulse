package com.kei.pulse.data

import com.kei.pulse.model.ComboAgent
import com.kei.pulse.root.RootSupport
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

/**
 * Drives the Quick Access bar's controller-combo trigger via a root-shell `getevent` reader (PServer).
 *
 * Three detection modes, best first:
 *  - **AGENT (master plan 1.6)**: the same lossless capture pipeline feeds a root script that judges the chord
 *    itself and writes only a count of presses to a world-readable report; PULSE reads it DIRECTLY every
 *    [STREAM_POLL_MS] — no root call per poll (see [ComboAgent]). Falls back to STREAM when the report can't be read
 *    from the app or the agent keeps dying.
 *  - **STREAM**: a persistent detached root `getevent` pipeline appends EV_KEY lines to a file;
 *    the consumer polls it with ONE short lock-held read+truncate every [STREAM_POLL_MS]. Capture is LOSSLESS
 *    (no blind gap), so a chord can never be missed and the cross-poll held-set in
 *    [InputComboParser.advanceHeld] is correct. The lock is also held far less than the windowed mode
 *    (~tens of ms per poll vs a full 1 s window), so the fan/AutoTDP re-asserts get MORE turns, not fewer.
 *  - **WINDOWED (fallback)**: the original bounded `timeout 1 getevent` windows with the [DETECT_GAP_MS]
 *    lock-free gap. Used when the producer can't start/survive (PServer absent, old firmware quirk). Its gap
 *    makes it blind ~37% of the time — that was the "combo sometimes doesn't open / opens late" bug.
 *
 * Which mode engaged is logged under `PulseCombo` — that's the on-device verification channel (PServer is
 * SELinux-hidden from the adb shell uid, so the stream's survival can only be proven by this runtime check).
 */
class InputComboWatcher(
    /** Short root command → first stdout line (the PServer contract). Injected for tests. */
    private val runCommand: (String) -> String? = RootSupport::runRootCommand,
    /**
     * Script-file runner (length-agnostic; needed for the multi-line producer script — the PServer inline
     * length gotcha). Null (e.g. the Settings capture flow) disables stream mode entirely.
     */
    private val runScript: ((String) -> String?)? = null,
    /**
     * True while a combo would actually DO something (the bar is showable). Drives the poll cadence: fast
     * in-game, slow while idle/neutral — capture is lossless, so slow polling misses nothing, it just reads
     * (and discards, via the service's action gate) the events later. Keeps the idle root-command traffic
     * near zero without ever disarming.
     */
    private val fastPoll: () -> Boolean = { true },
    /** Monotonic ms for the action cooldown (injected for tests; wall-clock jumps must not re-open it). */
    private val clock: () -> Long = android.os.SystemClock::elapsedRealtime,
    /** The combo agent's device side (process-lifetime). Null (e.g. the Settings capture flow) = no agent tier. */
    private val agent: ComboAgentIo? = null,
    /** Poll cadences (injected for tests; the defaults are the shipped values). */
    private val pollMs: Long = STREAM_POLL_MS,
    private val idlePollMs: Long = STREAM_POLL_IDLE_MS,
    private val agentRelaunchMs: Long = AGENT_RELAUNCH_MS,
    /** Log sink, level 'd' / 'i' / 'w' (injected for JVM tests, where android.util.Log is not available). */
    private val log: (level: Char, msg: String) -> Unit = { level, msg ->
        when (level) {
            'w' -> PulseLog.w(TAG, msg)
            'i' -> PulseLog.i(TAG, msg)
            else -> PulseLog.d(TAG, msg)
        }
    },
) {

    /** Last gated fire, monotonic ms; null = never fired (see [InputComboParser.actionAllowed]). */
    private var lastTriggerAt: Long? = null

    /**
     * BOTH detect loops fire through this gate: one chord episode = one toggle. The 2026-07-16 Megabonk
     * incident was a double-toggle 857 ms apart (a release+re-press re-fire) whose second focus flip
     * force-released Winlator's pointer capture — the pad died. The swallow is breadcrumbed so a "combo
     * didn't open" report is distinguishable from a wedge in a pulled log.
     */
    private fun fireGated(onTrigger: () -> Unit) {
        val now = clock()
        if (InputComboParser.actionAllowed(lastTriggerAt, now)) {
            lastTriggerAt = now
            onTrigger()
        } else {
            log('d', "combo fire swallowed (action cooldown)")
        }
    }

    /** One ~1 s window of button events, or empty if root/getevent is unavailable. */
    private fun readWindow(): List<InputComboParser.KeyEvent> {
        val raw = runCommand(WINDOW_CMD) ?: return emptyList()
        return raw.split('~').mapNotNull { InputComboParser.parseEvent(it) }
    }

    /**
     * Capture the next combo the user holds. Returns the largest simultaneous held-set seen across a few
     * windows (or empty if nothing was pressed in time). Runs off the main thread. Stays windowed — capture
     * happens in the Settings UI where a 1 s window is fine and no producer lifecycle is wanted.
     */
    suspend fun captureNext(windows: Int = CAPTURE_WINDOWS): Set<String> = withContext(Dispatchers.IO) {
        var held = emptySet<String>()
        var best = emptySet<String>()
        repeat(windows) {
            for (e in readWindow()) {
                held = InputComboParser.applyEvent(held, e)
                if (held.size > best.size) best = held
            }
            if (best.size >= 2) return@withContext best // a real (2+ button) combo captured
        }
        best
    }

    /**
     * Detect loop: stream mode when the producer starts and survives, else the windowed fallback. Runs until
     * the calling coroutine is cancelled; a no-op for an empty combo. The producer is killed on cancellation
     * and on stream collapse (finally), and each producer (re)start kills any stale instance via the pidfile —
     * covering the package-update orphan (the process survives PULSE's death; it is root and detached).
     */
    suspend fun detect(combo: Set<String>, onTrigger: () -> Unit) = withContext(Dispatchers.IO) {
        if (combo.isEmpty()) return@withContext
        val io = agent
        if (io != null && io.disabledReason == null && ComboAgent.supports(combo)) {
            try {
                agentLoop(io, combo, onTrigger) // returns only if the agent can't serve this session
            } finally {
                runCatching { io.kill() }
            }
            log('w', "combo agent unavailable — using the root-polled capture stream")
        }
        if (runScript != null && startStream()) {
            try {
                streamLoop(combo, onTrigger) // returns only if the stream collapsed (producer kept dying)
            } finally {
                stopStream()
            }
            log('w', "capture stream collapsed — falling back to windowed detection")
        }
        windowedLoop(combo, onTrigger)
    }

    /**
     * Run the combo agent until the session is cancelled, or return when it can't serve it: a report the app can
     * never read disables the agent for the process ([ComboAgentIo.disable]); [AGENT_MAX_FAILURES] abnormal ends
     * in a row end it for this session. A launch that stayed healthy for [AGENT_HEALTHY_MS] clears the count.
     */
    private suspend fun agentLoop(io: ComboAgentIo, combo: Set<String>, onTrigger: () -> Unit) {
        var failures = 0
        while (currentCoroutineContext().isActive) {
            val generation = clock()
            val health = ComboAgent.Health(generation, generation)
            val launched = runCatching { io.launch(combo, generation) }.getOrDefault(false)
            val why = if (launched) watchAgent(io, health, onTrigger) else "launch refused by the root channel"
            if (io.disabledReason != null) return
            runCatching { io.kill() }
            val healthyMs = health.activeSinceMs?.let { clock() - it } ?: 0L
            if (healthyMs >= AGENT_HEALTHY_MS) failures = 0
            if (++failures >= AGENT_MAX_FAILURES) {
                log('w', "combo agent ended $failures times in a row (last: $why)")
                return
            }
            log('w', "combo agent ended: $why — relaunching ($failures/$AGENT_MAX_FAILURES)")
            delay(agentRelaunchMs)
        }
    }

    /**
     * Poll one agent launch's report (a plain file read) until its verdict is final; returns why it ended. Fires go
     * through the same [fireGated] cooldown as the other modes.
     */
    private suspend fun watchAgent(io: ComboAgentIo, health: ComboAgent.Health, onTrigger: () -> Unit): String {
        var everRead = false
        var readError: String? = null
        while (true) {
            delay(if (fastPoll()) pollMs else idlePollMs)
            val text = try {
                io.readReport().also {
                    everRead = true
                    readError = null
                }
            } catch (e: Exception) { // noqa: BLE001 — FileNotFound/EACCES/SecurityException all mean "can't read it"
                readError = e.javaClass.simpleName
                null
            }
            val before = health.verdict
            val verdict = health.observe(ComboAgent.parseReport(text), clock())
            if (verdict == ComboAgent.Verdict.ACTIVE && before == ComboAgent.Verdict.STARTING) {
                log('i', "combo agent ACTIVE: the poll reads its report directly (no root call per poll)")
            }
            if (health.newFires > 0) fireGated(onTrigger)
            when (verdict) {
                ComboAgent.Verdict.DEAD -> return "exited (${health.exitReason})"
                ComboAgent.Verdict.STALE -> return "went quiet"
                ComboAgent.Verdict.FAILED -> {
                    if (!everRead) {
                        val why = "report unreadable from the app" + (readError?.let { ": $it" } ?: "")
                        io.disable(why)
                        log('w', "combo agent disabled for this run: $why")
                    }
                    return "never reported" + (readError?.let { " (report $it)" } ?: "")
                }
                else -> Unit
            }
        }
    }

    /** Start the detached producer and verify it survived PServer's command returning. */
    private suspend fun startStream(): Boolean {
        val reply = runScript?.invoke(PRODUCER_SCRIPT)
        delay(STREAM_VERIFY_MS)
        val alive = InputComboParser.parseStreamRead(runCommand(READ_CMD)).alive
        if (alive) {
            log('i', "combo capture stream ACTIVE (producer survived; polling every ${STREAM_POLL_MS}ms)")
        } else {
            log('w', "capture stream unavailable (start reply=$reply) — using windowed detection")
            runCommand(KILL_CMD) // best-effort cleanup of any half-started producer
        }
        return alive
    }

    /**
     * Poll the stream file. Held-state notes: edges are lossless while the producer lives, so the carried
     * held-set is the true controller state — deliberately NO idle expiry (a combo button legitimately held
     * for seconds, e.g. L3 sprint, must still complete the chord when its partner lands). The held-set resets
     * whenever the producer died (edges were lost while it was down). The read command's tr→truncate has a
     * sub-ms race that could in theory drop one edge; a dropped UP self-heals on that button's next cycle.
     */
    private suspend fun streamLoop(combo: Set<String>, onTrigger: () -> Unit) {
        var held = emptySet<String>()
        var consecutiveDead = 0
        while (currentCoroutineContext().isActive) {
            delay(if (fastPoll()) pollMs else idlePollMs)
            val chunk = InputComboParser.parseStreamRead(runCommand(READ_CMD))
            if (!chunk.alive) {
                if (++consecutiveDead > STREAM_DEAD_FALLBACK) return // collapsed — caller falls back
                log('w', "producer dead — respawning ($consecutiveDead/$STREAM_DEAD_FALLBACK)")
                runScript?.invoke(PRODUCER_SCRIPT)
                held = emptySet()
                continue
            }
            consecutiveDead = 0
            val (next, fired) = InputComboParser.advanceHeld(held, chunk.events, combo)
            held = next
            if (fired) fireGated(onTrigger)
        }
    }

    private fun stopStream() {
        runCommand(KILL_CMD)
        log('i', "combo capture stream stopped")
    }

    /**
     * The original windowed loop. Each window is judged on its own via [InputComboParser.chordPressedInWindow]
     * — NO held-set is carried across windows (lossy windows made a carried set go stale and wedge; see the
     * parser doc). IMPORTANT — lock contention: [readWindow] holds the process-wide `RootSupport` PServer lock
     * for the whole `timeout 1 getevent` window, and that same lock serializes the 120 ms Custom-fan duty
     * reconcile and AutoTDP's per-tick cap re-asserts. The lock is released only during [DETECT_GAP_MS], so
     * that gap is the fan/AutoTDP paths' ONLY turn — DON'T shrink it to chase combo latency, that starves
     * them (fan oscillation / cap drift). Stream mode exists precisely because this trade-off caps how good
     * windowed detection can get.
     */
    private suspend fun windowedLoop(combo: Set<String>, onTrigger: () -> Unit) {
        while (currentCoroutineContext().isActive) {
            if (!fastPoll()) {
                // Windowed capture has no backing file — reading while the action is gated off would burn a
                // full lock-held window for events that would be discarded anyway. Sleep instead.
                delay(idlePollMs)
                continue
            }
            if (InputComboParser.chordPressedInWindow(readWindow(), combo)) fireGated(onTrigger)
            delay(DETECT_GAP_MS) // release the shared PServer lock so fan/AutoTDP re-asserts get a turn
        }
    }

    companion object {
        private const val TAG = "PulseCombo"

        // `timeout` / `getevent` / `grep` / `tr` / `setsid` / `pgrep` are all present on the AYN/Retroid
        // firmware (probed 2026-07-03 on the Odin: /system/bin/setsid exists, grep has --line-buffered).
        private const val WINDOW_CMD = "timeout 1 getevent -l 2>/dev/null | grep -a EV_KEY | tr '\\n' '~'"
        private const val CAPTURE_WINDOWS = 8
        private const val DETECT_GAP_MS = 600L

        private const val EV_FILE = "/data/local/tmp/.pulse_qa_ev"
        private const val PID_FILE = "/data/local/tmp/.pulse_qa_ev.pid"
        internal const val STREAM_POLL_MS = 400L
        internal const val STREAM_POLL_IDLE_MS = 2000L // action-gated (home/Settings): capture is lossless, read lazily
        private const val STREAM_VERIFY_MS = 1200L
        private const val STREAM_DEAD_FALLBACK = 3

        /** Agent ends in a row before this session falls back to the root-polled stream. */
        internal const val AGENT_MAX_FAILURES = 3
        internal const val AGENT_RELAUNCH_MS = 1_000L
        /** A launch that served this long resets the failure count (a rare death in a long session isn't a pattern). */
        internal const val AGENT_HEALTHY_MS = 60_000L

        /**
         * The persistent producer. Critical shape constraints:
         *  - stdio fully detached at the `setsid` child (`</dev/null >/dev/null 2>&1`) — RootExec's binder
         *    transact is BLOCKING with no timeout, so nothing may keep PServer's reply pipe open;
         *  - `setsid` puts it in its own session so it survives the PServer shell exiting;
         *  - `grep --line-buffered -a EV_KEY` filters the analog-stick flood at the source (file stays tiny,
         *    ~zero flash writes) and keeps events flowing per-line;
         *  - `head -c 10MB` is the orphan safety valve: even if PULSE dies without cleanup, the pipeline
         *    self-terminates after 10 MB (millions of presses) instead of growing forever;
         *  - each start kills any stale instance via the pidfile (leader + its pipeline children);
         *  - `chmod 600` — a button-event log shouldn't be world-readable (paired keyboards emit KEY_* too).
         * Runs via runGeneratedScript: multi-line + ~600 chars would hit the PServer inline truncation.
         */
        private val PRODUCER_SCRIPT = """
            P=${'$'}(cat "$PID_FILE" 2>/dev/null)
            [ -n "${'$'}P" ] && kill ${'$'}P ${'$'}(pgrep -P ${'$'}P) 2>/dev/null
            : > "$EV_FILE"
            chmod 600 "$EV_FILE"
            setsid sh -c "getevent -l 2>/dev/null | grep --line-buffered -a EV_KEY | head -c 10000000 >> $EV_FILE" </dev/null >/dev/null 2>&1 &
            echo ${'$'}! > "$PID_FILE"
            chmod 600 "$PID_FILE"
            echo STARTED
        """.trimIndent()

        /**
         * One short poll: liveness marker, then the buffered events collapsed to the single line PServer
         * returns, then truncate. Producer appends (O_APPEND), so truncate-to-zero is safe.
         */
        private val READ_CMD =
            "kill -0 ${'$'}(cat $PID_FILE 2>/dev/null) 2>/dev/null && printf 'OK|' || printf 'DEAD|'; " +
                "tr '\\n' '~' < $EV_FILE 2>/dev/null; : > $EV_FILE 2>/dev/null"

        /** Kill the producer (leader + pipeline children) and remove its files. */
        private val KILL_CMD =
            "P=${'$'}(cat $PID_FILE 2>/dev/null); [ -n \"${'$'}P\" ] && kill ${'$'}P ${'$'}(pgrep -P ${'$'}P) 2>/dev/null; " +
                "rm -f $PID_FILE $EV_FILE"
    }
}
