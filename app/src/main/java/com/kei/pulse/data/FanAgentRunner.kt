package com.kei.pulse.data

import com.kei.pulse.model.FanAgent
import com.kei.pulse.root.RootSupport
import java.io.File

/**
 * The app side of the fan agent (master plan Phase 1.4; the agent itself is [FanAgent]).
 *
 * PULSE talks to the agent only through two files: the TARGET it writes into its own `root-scripts/` dir
 * (`<duty|pause|stop> <seq>`, replaced atomically) and the REPORT the agent writes into `/data/local/tmp`. Until a
 * live report shows the agent looping, and the moment it goes quiet, [owns] is false and the service keeps doing
 * its own 120 ms root check — so a missing, refused or broken agent leaves the fan exactly as it was before 1.21.
 *
 * Lifecycle rules (test-pinned):
 *  - nothing launches until a Custom session calls [arm]; [stop] disarms, so a fan-loop pass racing a stop can never
 *    relaunch an agent after PULSE has handed the fan back;
 *  - a clean [stop] is not a failure; an abnormal end (dead, stale, never started, launch refused) kills it and backs
 *    off [RELAUNCH_BACKOFF_MS] × failures; [MAX_FAILURES] failures — or a report the app can never read — disable it
 *    for the life of the process.
 *
 * Every method is synchronized: the fan loop, the poll loop's stop and the teardown thread all call in.
 */
class FanAgentRunner(
    private val scriptDir: File,
    private val pulsePid: Int,
    private val reportFile: File = File(FanAgent.REPORT_FILE),
    private val dutyPath: String = FanController.FAN_DUTY_PATH,
    launch: ((agentScript: File) -> Boolean)? = null,
    private val kill: () -> Unit = { RootSupport.runRootCommand(FanAgent.KILL_CMD) },
    private val log: (warn: Boolean, msg: String) -> Unit = { w, m -> if (w) PulseLog.w(TAG, m) else PulseLog.d(TAG, m) },
    private val sleep: (Long) -> Unit = { Thread.sleep(it) },
) {
    private val launch: (File) -> Boolean = launch ?: { agent ->
        RootSupport.runScriptFileResult(scriptDir, FanAgent.LAUNCH_NAME, FanAgent.launchScript(agent.absolutePath))
            .getOrNull()?.contains("STARTED") == true
    }

    internal val scriptDirForTest: File get() = scriptDir
    private val targetFile = File(scriptDir, FanAgent.TARGET_NAME)

    data class Slams(val count: Long, val lastValue: Int?)

    private var armed = false
    private var health: FanAgent.Health? = null
    private var failures = 0
    private var nextLaunchAtMs = 0L
    private var seq = 0L
    private var lastWord: String? = null
    private var lastWriteMs = 0L
    private var everReadReport = false
    private var lastReadError: String? = null

    /** Why the agent is off for the rest of this process (null = it may run). */
    @Volatile var disabledReason: String? = null
        private set

    /** True only while a live agent is looping — the service then leaves the duty node to it. */
    @Volatile var owns: Boolean = false
        private set

    private val live: Boolean
        get() = health?.verdict.let { it == FanAgent.Verdict.STARTING || it == FanAgent.Verdict.ACTIVE }

    /** A Custom fan session started: launching is allowed again. */
    @Synchronized fun arm() {
        armed = true
    }

    /** Launch an agent holding [duty] unless one is live, the session is not armed, it is backing off, or disabled. */
    @Synchronized fun ensureStarted(nowMs: Long, duty: Int) {
        if (!armed || disabledReason != null || live || nowMs < nextLaunchAtMs) return
        runCatching {
            writeTarget(duty.toString(), nowMs)
            val agent = File(scriptDir, FanAgent.SCRIPT_NAME)
            writeWorldReadable(agent, FanAgent.agentScript(dutyPath, targetFile.absolutePath, pulsePid))
            agent.setExecutable(true, false)
            health = FanAgent.Health(nowMs)
            if (!launch(agent)) throw IllegalStateException("launch refused by the root channel")
            log(false, "agent launched (duty=$duty)")
        }.onFailure { t ->
            health = null
            owns = false
            fail(nowMs, "launch failed: ${t.message ?: t.javaClass.simpleName}")
        }
    }

    /** Read the agent's report; returns slams it caught since the last call (null = none). */
    @Synchronized fun poll(nowMs: Long): Slams? {
        val h = health ?: return null
        if (!live) return null
        val before = h.verdict
        val verdict = h.observe(readReport(), nowMs)
        owns = h.owns
        if (verdict == FanAgent.Verdict.ACTIVE && before == FanAgent.Verdict.STARTING) {
            log(false, "agent active: the 120 ms duty check left the root channel")
        }
        if (verdict == FanAgent.Verdict.STALE || verdict == FanAgent.Verdict.DEAD || verdict == FanAgent.Verdict.FAILED) {
            runCatching { kill() }
            val why = when (verdict) {
                FanAgent.Verdict.DEAD -> "exited (${h.exitReason})"
                FanAgent.Verdict.STALE -> "went quiet"
                else -> "never reported" + (lastReadError?.let { " (report $it)" } ?: "")
            }
            if (verdict == FanAgent.Verdict.FAILED && !everReadReport) {
                disable("report unreadable from the app${lastReadError?.let { ": $it" } ?: ""}")
            } else {
                fail(nowMs, why)
            }
            return null
        }
        return if (h.newSlams > 0) Slams(h.newSlams, h.lastSlam) else null
    }

    /** Keep the agent's target on [duty] (no-op without a live agent, or when unchanged). */
    @Synchronized fun setDuty(duty: Int, nowMs: Long) {
        if (live && lastWord != FanAgent.PAUSE) writeTargetIfChanged(duty.toString(), nowMs)
    }

    /** An external driver (autocalibrate) owns the node: the agent writes nothing. */
    @Synchronized fun pause(nowMs: Long) {
        if (live) writeTargetIfChanged(FanAgent.PAUSE, nowMs)
    }

    /** The external driver is done: hand the agent [duty] again. */
    @Synchronized fun resume(duty: Int, nowMs: Long) {
        if (live && lastWord == FanAgent.PAUSE) writeTarget(duty.toString(), nowMs)
    }

    /** Refresh the target's sequence so the agent knows PULSE is not frozen. */
    @Synchronized fun heartbeat(nowMs: Long) {
        val word = lastWord ?: return
        if (live && nowMs - lastWriteMs >= FanAgent.HEARTBEAT_MS) writeTarget(word, nowMs)
    }

    /**
     * Stop the agent BEFORE anything else writes the fan (blocking, bounded): disarm, tell it to stop, give it a few
     * loops to exit, then kill it regardless. A clean stop is not a failure.
     */
    @Synchronized fun stop(reason: String) {
        armed = false
        val h = health ?: return
        health = null
        owns = false
        runCatching { writeTarget(FanAgent.STOP, System.currentTimeMillis()) }
        var exited = false
        for (i in 0 until STOP_WAIT_STEPS) {
            if (readReport()?.alive == false) {
                exited = true
                break
            }
            sleep(STOP_WAIT_STEP_MS)
        }
        runCatching { kill() }
        lastWord = null
        log(false, "agent stopped ($reason${if (h.verdict == FanAgent.Verdict.ACTIVE && !exited) ", killed" else ""})")
    }

    private fun fail(nowMs: Long, why: String) {
        failures++
        owns = false
        if (failures >= MAX_FAILURES) {
            disable("gave up after $failures failures, last: $why")
        } else {
            nextLaunchAtMs = nowMs + RELAUNCH_BACKOFF_MS * failures
            log(true, "agent ended: $why - the in-app 120 ms check took over (retry in ${RELAUNCH_BACKOFF_MS * failures / 1000} s)")
        }
    }

    private fun disable(why: String) {
        disabledReason = why
        owns = false
        log(true, "agent disabled for this run: $why - the in-app 120 ms check stays on")
    }

    private fun readReport(): FanAgent.Report? = try {
        val text = reportFile.readText()
        everReadReport = true
        lastReadError = null
        FanAgent.parseReport(text)
    } catch (t: Throwable) {
        lastReadError = t.javaClass.simpleName
        null
    }

    private fun writeTargetIfChanged(word: String, nowMs: Long) {
        if (word != lastWord) writeTarget(word, nowMs)
    }

    /** Atomic replace (tmp + rename) so the agent never reads a half-written target. */
    private fun writeTarget(word: String, nowMs: Long) {
        seq++
        val tmp = File(scriptDir, FanAgent.TARGET_NAME + ".tmp")
        writeWorldReadable(tmp, FanAgent.targetText(word, seq))
        if (!tmp.renameTo(targetFile)) {
            writeWorldReadable(targetFile, FanAgent.targetText(word, seq))
        }
        lastWord = word
        lastWriteMs = nowMs
    }

    @android.annotation.SuppressLint("SetWorldReadable")
    private fun writeWorldReadable(f: File, text: String) {
        f.parentFile?.mkdirs()
        f.writeText(text)
        // The root agent runs as a different uid and must read it (the deadman's proven direction).
        f.setReadable(true, false)
    }

    companion object {
        private const val TAG = "PulseFan"
        const val RELAUNCH_BACKOFF_MS = 30_000L
        const val MAX_FAILURES = 5
        private const val STOP_WAIT_STEPS = 8
        private const val STOP_WAIT_STEP_MS = 50L
    }
}
