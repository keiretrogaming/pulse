package com.kei.pulse.model

/**
 * **The fan agent** — the Custom fan's 120 ms duty check, moved into one long-lived root script (master plan
 * Phase 1.4, 2026-11-17).
 *
 * Why: the vendor re-slams the duty to ~50 % on game↔home transitions even in manual passthrough, and PULSE
 * catches it with a duty check every [PERIOD] s — a cadence the user wants kept. Done from the app, each check was
 * a root `cat` through PServer (a binder hop + a shell + a process): ~8 root calls per second, the single biggest
 * item in PULSE's ~1 W background cost (Odin, 2026-11-17). Apps may never read the duty node themselves (it is
 * labelled `sysfs`, an AOSP neverallow), so the check stays root — but in ONE script that loops with shell
 * builtins only (`read`, `echo`, `[`, and `read -t` on a fifo as the wait: no process per check).
 *
 * Contract (the pure half lives here, test-pinned):
 *  - PULSE writes the TARGET (`<duty|pause|stop> <seq>`) to its own `root-scripts/` file; the agent is the ONLY
 *    writer of the duty node while it owns it, so two writers can never fight.
 *  - The agent re-pins on any difference from the value it last wrote — the same rule as
 *    `FanCurveController.reconcileActualDuty` — and counts those slams in its REPORT, which PULSE reads directly
 *    (a world-readable file in `/data/local/tmp`, label `shell_data_file`, which apps may read).
 *  - It exits when PULSE's process is gone, when PULSE stops refreshing the target for ~10 s (frozen — the
 *    deadman itself fires at [Deadman.STALE_SEC]), when the deadman has fired, when the target says stop, or
 *    when the target file is gone. It never restores anything itself: the deadman stays the one hand-back path.
 *  - PULSE trusts it only after a live report shows it looping ([Health]); otherwise — or the moment it goes
 *    quiet — PULSE does the check itself as before.
 */
object FanAgent {
    const val SCRIPT_NAME = "fan_agent.sh"
    const val LAUNCH_NAME = "fan_agent_launch.sh"
    /** In the app's `root-scripts/` dir (app writes, the root agent reads — the deadman's proven direction). */
    const val TARGET_NAME = "fan_target"

    const val PID_FILE = "/data/local/tmp/.pulse_fan_agent.pid"
    const val REPORT_FILE = "/data/local/tmp/.pulse_fan_rep"
    const val FIFO = "/data/local/tmp/.pulse_fan_tick"

    const val PAUSE = "pause"
    const val STOP = "stop"

    /** The duty check cadence, seconds (= the service's FAN_RECHECK_MS). */
    const val PERIOD = "0.12"

    /** The agent writes a live report every this many loops (~1 s). */
    const val REPORT_EVERY = 8

    /** Loops without a new target sequence before the agent decides PULSE is frozen (~10 s, < Deadman.STALE_SEC). */
    const val FROZEN_LOOPS = 84

    /** PULSE refreshes the target at least this often even when the duty is unchanged (the anti-freeze heartbeat). */
    const val HEARTBEAT_MS = 2_000L

    /** How long a freshly launched agent has to show a live, looping report. */
    const val STARTUP_GRACE_MS = 2_500L

    /** How long a live agent's loop counter may stand still before PULSE takes the check back. */
    const val STALE_MS = 2_500L

    fun agentScript(dutyPath: String, targetPath: String, pulsePid: Int): String = """
        #!/system/bin/sh
        # PULSE fan agent (generated, master plan 1.4): pins the Custom fan duty to PULSE's target with a
        # $PERIOD s check using shell builtins only. Exits when PULSE dies or freezes, when PULSE writes
        # "$STOP", or when the deadman has fired. It restores nothing itself.
        D='$dutyPath'
        T='$targetPath'
        R=$REPORT_FILE
        F=$FIFO
        X=${Deadman.FIRED_FILE}
        P=$pulsePid
        echo ${'$'}${'$'} > $PID_FILE
        [ -p ${'$'}F ] || mkfifo ${'$'}F 2>/dev/null
        n=0; slams=0; last=; lw=; seq=; still=0; why=stopped
        while :; do
          [ -d /proc/${'$'}P ] || { why=pulse-gone; break; }
          [ -f ${'$'}X ] && { why=deadman-fired; break; }
          [ -f "${'$'}T" ] || { why=no-target; break; }
          w=; s=
          read -r w s < "${'$'}T"
          [ "${'$'}w" = $STOP ] && break
          if [ "${'$'}s" = "${'$'}seq" ]; then
            still=${'$'}((still + 1))
            [ ${'$'}still -ge $FROZEN_LOOPS ] && { why=pulse-frozen; break; }
          else
            still=0; seq=${'$'}s
          fi
          if [ "${'$'}w" = $PAUSE ] || [ -z "${'$'}w" ]; then
            lw=
          else
            d=; read -r d < ${'$'}D
            if [ "${'$'}w" != "${'$'}lw" ]; then
              echo "${'$'}w" > ${'$'}D; lw=${'$'}w
            elif [ "${'$'}d" != "${'$'}lw" ]; then
              echo "${'$'}w" > ${'$'}D; slams=${'$'}((slams + 1)); last=${'$'}d
            fi
          fi
          n=${'$'}((n + 1))
          [ ${'$'}((n % $REPORT_EVERY)) -eq 0 ] && echo "alive ${'$'}n ${'$'}slams ${'$'}last" > ${'$'}R
          read -t $PERIOD z <> ${'$'}F
          [ ${'$'}? -lt 128 ] && sleep $PERIOD
        done
        echo "exit ${'$'}n ${'$'}slams ${'$'}last ${'$'}why" > ${'$'}R
        rm -f $PID_FILE
    """.trimIndent() + "\n"

    /**
     * Start the agent, replacing an earlier instance. The report is truncated (and made world-readable) BEFORE the
     * agent starts, so an old run's exit line can never be read as this one's. Fully detached stdio — PServer's
     * `transact` blocks until every fd on its reply pipe closes (the combo producer's and the deadman's shape).
     */
    fun launchScript(agentPath: String): String = """
        : > $REPORT_FILE
        chmod 644 $REPORT_FILE
        P=${'$'}(cat $PID_FILE 2>/dev/null)
        [ -n "${'$'}P" ] && grep -q fan_agent /proc/${'$'}P/cmdline 2>/dev/null && kill ${'$'}P 2>/dev/null
        setsid sh "$agentPath" </dev/null >/dev/null 2>&1 &
        echo STARTED
    """.trimIndent() + "\n"

    /** Kill the agent — only a process whose command line really names the agent (a stale pid file is never trusted). */
    const val KILL_CMD = "P=\$(cat $PID_FILE 2>/dev/null); [ -n \"\$P\" ] && " +
        "grep -q fan_agent /proc/\$P/cmdline 2>/dev/null && kill \$P 2>/dev/null; rm -f $PID_FILE"

    fun targetText(word: String, seq: Long): String = "$word $seq\n"

    /** One line the agent wrote: `alive <loops> <slams> <lastSlam>` or `exit <loops> <slams> <lastSlam> <why>`. */
    data class Report(
        val alive: Boolean,
        val loops: Long,
        val slams: Long,
        val lastSlam: Int?,
        val exitReason: String?,
    )

    fun parseReport(text: String?): Report? {
        val parts = text?.lineSequence()?.firstOrNull()?.trim()?.split(' ') ?: return null
        val loops = parts.getOrNull(1)?.toLongOrNull() ?: return null
        val slams = parts.getOrNull(2)?.toLongOrNull() ?: return null
        val last = parts.getOrNull(3)?.toIntOrNull()
        return when (parts[0]) {
            "alive" -> Report(true, loops, slams, last, null)
            "exit" -> Report(false, loops, slams, last, parts.getOrNull(4)?.takeIf { it.isNotEmpty() } ?: "?")
            else -> null
        }
    }

    enum class Verdict { STARTING, ACTIVE, STALE, DEAD, FAILED }

    /**
     * When PULSE may leave the duty to the agent. It owns the duty only while [Verdict.ACTIVE]: a live report whose
     * loop counter keeps moving. Every other end state is final for this launch — PULSE takes the check back and
     * decides separately whether to try another launch.
     */
    class Health(private val launchedAtMs: Long) {
        var verdict: Verdict = Verdict.STARTING
            private set
        val owns: Boolean get() = verdict == Verdict.ACTIVE

        /** Slams the agent caught since the previous [observe]. */
        var newSlams: Long = 0
            private set
        var lastSlam: Int? = null
            private set
        var exitReason: String? = null
            private set

        private var lastLoops = 0L
        private var lastProgressMs = launchedAtMs
        private var slamsSeen = 0L

        fun observe(report: Report?, nowMs: Long): Verdict {
            newSlams = 0
            if (verdict != Verdict.STARTING && verdict != Verdict.ACTIVE) return verdict
            if (report != null && !report.alive) {
                exitReason = report.exitReason
                verdict = Verdict.DEAD
                return verdict
            }
            if (report != null && report.loops > lastLoops) {
                lastLoops = report.loops
                lastProgressMs = nowMs
                newSlams = (report.slams - slamsSeen).coerceAtLeast(0)
                slamsSeen = report.slams
                if (newSlams > 0) lastSlam = report.lastSlam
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
