package com.kei.pulse.model

/**
 * **The combo agent** — the Quick Access controller combo, judged by one long-lived root script instead of a
 * root poll (master plan Phase 1.6, 2026-11-17).
 *
 * Why: the lossless capture stream (1.19.5) collected button events in a root-owned file and PULSE read that
 * file THROUGH PServer every 400 ms in-game — a binder hop + a shell + `cat`/`printf`/`tr` per poll, ~2.1 root
 * calls a second and the largest item left in PULSE's root bill after 1.2–1.4 (Odin census 2026-11-17: ~5 s of
 * root time per minute under AutoTDP). The same `getevent | grep EV_KEY` pipeline now feeds a script that judges
 * the chord itself with shell builtins and writes only a COUNT of chord presses to a world-readable file in
 * `/data/local/tmp` (label `shell_data_file`, which apps may read — proven by the fan agent's report). PULSE reads
 * that file directly: no root call while the agent is healthy.
 *
 * Contract (the pure half lives here, test-pinned):
 *  - The report is `alive <gen> <beats> <fires>` or `exit <gen> <beats> <fires> <why>`. It never names a key: a
 *    raw button log must not be world-readable (a paired keyboard emits `KEY_*` too). Only the configured combo's
 *    keys are tracked, in the agent's memory.
 *  - The chord rule is [com.kei.pulse.data.InputComboParser.advanceHeld]: count a fire on the transition into
 *    "every combo key held"; a chord held on emits nothing more; a release and re-press fires again. One
 *    deliberate difference: a `REPEAT` value (keyboard autorepeat) counts as still held — the Kotlin parser read
 *    it as a release. Controller buttons never autorepeat, so gamepad combos behave identically.
 *  - `gen` is PULSE's launch stamp, so a report written by an earlier launch is never read as this one's.
 *  - The heartbeat runs on the shell's own clock (`$SECONDS`) every [HEARTBEAT_SEC] s, so a stream of OTHER
 *    buttons can't starve it. When the beats stop, PULSE kills the agent and relaunches it, or falls back to the
 *    root-polled stream.
 *  - It exits when PULSE's process is gone or the pipeline ends, then signals its whole process group, so
 *    `getevent` and `grep` never linger.
 */
object ComboAgent {
    const val SCRIPT_NAME = "qa_combo_agent.sh"
    const val LAUNCH_NAME = "qa_combo_agent_launch.sh"

    const val PID_FILE = "/data/local/tmp/.pulse_qa_agent.pid"
    const val REPORT_FILE = "/data/local/tmp/.pulse_qa_rep"

    /** The root-polled stream's files (1.19.5 → 1.20). A launch kills that producer so an upgrade never leaves both. */
    const val LEGACY_PID_FILE = "/data/local/tmp/.pulse_qa_ev.pid"
    const val LEGACY_EV_FILE = "/data/local/tmp/.pulse_qa_ev"

    /** The agent writes a live report at least this often, seconds. */
    const val HEARTBEAT_SEC = 2

    /** How long a fresh agent has to write its first report. */
    const val STARTUP_GRACE_MS = 4_000L

    /** How long the beats may stand still (≈3 missed heartbeats) before PULSE takes the stream back. */
    const val STALE_MS = 6_500L

    /** Most keys a combo may have for the agent (a captured chord is 1–3 buttons; more is a corrupt setting). */
    const val MAX_KEYS = 8

    private val KEY_NAME = Regex("(BTN|KEY)_[A-Z0-9_]{1,32}")

    /** True when every key is a plain getevent label, so it is safe to place inside the script's `case`. */
    fun supports(combo: Set<String>): Boolean =
        combo.isNotEmpty() && combo.size <= MAX_KEYS && combo.all { KEY_NAME.matches(it) }

    /**
     * The agent. `$1` is the launch stamp. Every per-event step is a builtin (`read`, `case`, `[`, `echo`,
     * arithmetic), so a button press costs no process; the wait is `read -t` on the pipe.
     */
    fun agentScript(combo: Set<String>, pulsePid: Int): String {
        require(supports(combo)) { "unsupported combo for the agent: $combo" }
        val keys = combo.sorted()
        val holdVars = keys.indices.joinToString(" ") { "h$it=0;" }
        val cases = keys.mapIndexed { i, k -> "        $k) h$i=${'$'}x ;;" }.joinToString("\n")
        val sum = keys.indices.joinToString(" + ") { "h$it" }
        return """
            |#!/system/bin/sh
            |# PULSE Quick Access combo agent (generated, master plan 1.6): judges the controller combo from one
            |# getevent pipeline and reports only a count of chord presses. Exits when PULSE's process is gone.
            |G=${'$'}1
            |P=$pulsePid
            |R=$REPORT_FILE
            |echo ${'$'}${'$'} > $PID_FILE
            |judge() {
            |  n=0; f=0; was=0; why=eof; nb=${'$'}((SECONDS + $HEARTBEAT_SEC))
            |  $holdVars
            |  echo "alive ${'$'}G 0 0" > ${'$'}R
            |  while :; do
            |    read -t $HEARTBEAT_SEC -r d t c v
            |    r=${'$'}?
            |    if [ ${'$'}r -eq 0 ]; then
            |      case "${'$'}v" in UP|00000000) x=0 ;; *) x=1 ;; esac
            |      case "${'$'}c" in
            |$cases
            |      esac
            |      if [ ${'$'}(($sum)) -eq ${keys.size} ]; then now=1; else now=0; fi
            |      if [ ${'$'}now = 1 ] && [ ${'$'}was = 0 ]; then f=${'$'}((f + 1)); echo "alive ${'$'}G ${'$'}n ${'$'}f" > ${'$'}R; fi
            |      was=${'$'}now
            |    elif [ ${'$'}r -lt 128 ]; then
            |      break
            |    fi
            |    [ -d /proc/${'$'}P ] || { why=pulse-gone; break; }
            |    if [ ${'$'}SECONDS -ge ${'$'}nb ]; then
            |      n=${'$'}((n + 1)); nb=${'$'}((SECONDS + $HEARTBEAT_SEC)); echo "alive ${'$'}G ${'$'}n ${'$'}f" > ${'$'}R
            |    fi
            |  done
            |  echo "exit ${'$'}G ${'$'}n ${'$'}f ${'$'}why" > ${'$'}R
            |  q=; read -r q < $PID_FILE 2>/dev/null
            |  [ "${'$'}q" = "${'$'}${'$'}" ] && rm -f $PID_FILE
            |  kill -TERM 0
            |}
            |getevent -l 2>/dev/null | grep --line-buffered -a EV_KEY | judge
        """.trimMargin() + "\n"
    }

    /**
     * Start the agent with launch stamp [generation]. Order matters: kill the previous agent (only a process whose
     * command line names the agent — a stale pid file is never trusted — and as a whole group, so its getevent
     * goes too) and any legacy stream producer FIRST, then truncate the report and make it world-readable, then
     * start. Fully detached stdio: PServer's `transact` blocks until every fd on its reply pipe closes.
     */
    fun launchScript(agentPath: String, generation: Long): String = """
        P=${'$'}(cat $PID_FILE 2>/dev/null)
        [ -n "${'$'}P" ] && grep -q qa_combo_agent /proc/${'$'}P/cmdline 2>/dev/null && kill -TERM -${'$'}P 2>/dev/null
        L=${'$'}(cat $LEGACY_PID_FILE 2>/dev/null)
        [ -n "${'$'}L" ] && grep -q pulse_qa_ev /proc/${'$'}L/cmdline 2>/dev/null && kill ${'$'}L ${'$'}(pgrep -P ${'$'}L) 2>/dev/null
        rm -f $LEGACY_PID_FILE $LEGACY_EV_FILE
        : > $REPORT_FILE
        chmod 644 $REPORT_FILE
        setsid sh "$agentPath" $generation </dev/null >/dev/null 2>&1 &
        echo STARTED
    """.trimIndent() + "\n"

    /**
     * Kill the agent's whole process group — only when the pid file really names the agent — and remove its files.
     * One inline root call, so it must stay inside the RootStatements budget (`F` shortens the two paths).
     */
    const val KILL_CMD = "F=/data/local/tmp/.pulse_qa_; P=\$(cat \${F}agent.pid 2>/dev/null); [ -n \"\$P\" ] && " +
        "grep -q qa_combo_agent /proc/\$P/cmdline 2>/dev/null && kill -TERM -\$P 2>/dev/null; rm -f \${F}agent.pid \${F}rep"

    /** One report line: `alive <gen> <beats> <fires>` or `exit <gen> <beats> <fires> <why>`. */
    data class Report(
        val alive: Boolean,
        val generation: Long,
        val beats: Long,
        val fires: Long,
        val exitReason: String?,
    )

    fun parseReport(text: String?): Report? {
        val parts = text?.lineSequence()?.firstOrNull()?.trim()?.split(' ') ?: return null
        val gen = parts.getOrNull(1)?.toLongOrNull() ?: return null
        val beats = parts.getOrNull(2)?.toLongOrNull() ?: return null
        val fires = parts.getOrNull(3)?.toLongOrNull() ?: return null
        return when (parts[0]) {
            "alive" -> Report(true, gen, beats, fires, null)
            "exit" -> Report(false, gen, beats, fires, parts.getOrNull(4)?.takeIf { it.isNotEmpty() } ?: "?")
            else -> null
        }
    }

    enum class Verdict { STARTING, ACTIVE, STALE, DEAD, FAILED }

    /**
     * Whether one launch is serving the combo. ACTIVE from its first report of THIS launch; stays ACTIVE while the
     * beats (or the fire count) keep moving. Every other end state is final for the launch.
     */
    class Health(private val generation: Long, private val launchedAtMs: Long) {
        var verdict: Verdict = Verdict.STARTING
            private set

        /** Chord presses the agent counted since the previous [observe]. */
        var newFires: Long = 0
            private set
        var exitReason: String? = null
            private set
        var activeSinceMs: Long? = null
            private set

        private var lastBeats = -1L
        private var firesSeen = 0L
        private var lastProgressMs = launchedAtMs

        fun observe(report: Report?, nowMs: Long): Verdict {
            newFires = 0
            if (verdict != Verdict.STARTING && verdict != Verdict.ACTIVE) return verdict
            val mine = report?.takeIf { it.generation == generation }
            if (mine != null && !mine.alive) {
                exitReason = mine.exitReason
                verdict = Verdict.DEAD
                return verdict
            }
            if (mine != null && (mine.beats > lastBeats || mine.fires > firesSeen)) {
                lastBeats = maxOf(lastBeats, mine.beats)
                lastProgressMs = nowMs
                newFires = (mine.fires - firesSeen).coerceAtLeast(0)
                firesSeen = maxOf(firesSeen, mine.fires)
                if (verdict == Verdict.STARTING) activeSinceMs = nowMs
                verdict = Verdict.ACTIVE
                return verdict
            }
            verdict = when (verdict) {
                Verdict.STARTING -> if (nowMs - launchedAtMs > STARTUP_GRACE_MS) Verdict.FAILED else Verdict.STARTING
                else -> if (nowMs - lastProgressMs > STALE_MS) Verdict.STALE else Verdict.ACTIVE
            }
            return verdict
        }
    }
}
