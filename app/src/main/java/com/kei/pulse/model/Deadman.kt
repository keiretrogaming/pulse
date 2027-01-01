package com.kei.pulse.model

/**
 * **THE DEADMAN** — what must be handed back to the device if PULSE dies while holding it (GitHub #32).
 *
 * PULSE already restores everything on a CLEAN stop (`onDestroy`), recovers from a low-memory kill (the
 * service is START_STICKY and its next start restores the snapshot) and from an app update (the
 * MY_PACKAGE_REPLACED restart). What none of those cover is a death that runs NO PULSE code and is NOT
 * followed by a restart — a crash, a force-stop (swiping PULSE away, a "booster" app), or a root channel
 * wedged so hard the app stops ticking. Then:
 *  - the Custom fan stays in vendor manual passthrough (`fan_mode=6`) with nothing driving the duty — the
 *    vendor's thermal curve is OFF, only the kernel's last-resort throttling is left (THE safety case);
 *  - prime cores AutoTDP parked stay offline (controller/input threads can strand — the "controls died" class);
 *  - PULSE's per-app fps caps stay applied to other apps' sessions;
 *  - on AYANEO, PULSE's walt stays where the device's own mode runs schedutil.
 *
 * A detached ROOT watchdog (independent of PULSE's process and of the PServer lock) watches PULSE's
 * heartbeat and runs the restore script below when PULSE is gone or frozen. This file is the pure half:
 * when to arm, and the exact scripts — test-pinned, because a typo here only shows up when PULSE has died.
 *
 * Clock caps are deliberately NOT released: a stuck cap costs performance, not safety, and the persisted
 * game-exit snapshot is restored on PULSE's next start anyway.
 */
object Deadman {

    /** What PULSE currently holds that would be unsafe to leave behind. */
    data class Held(
        /** The Custom fan loop is driving the duty in vendor manual passthrough. */
        val customFanRunning: Boolean,
        /** CPU ids AutoTDP has taken OFFLINE (empty when nothing is parked). */
        val parkedCores: List<Int>,
        /** Packages PULSE has an fps cap applied to (`CapLedger`). */
        val cappedPackages: Set<String>,
        /** The governor to put back where PULSE's walt is still set (AYANEO only; null = nothing to undo). */
        val vendorGovernor: String? = null,
    ) {
        val any: Boolean
            get() = customFanRunning || parkedCores.isNotEmpty() || cappedPackages.isNotEmpty() || vendorGovernor != null
    }

    /** Seconds between watchdog checks. */
    const val POLL_SEC = 5

    /** A heartbeat older than this means PULSE is frozen (its poll loop ticks every ~1 s while armed). */
    const val STALE_SEC = 20

    /** Where the root watchdog keeps its pid and leaves its "I fired" note (root-writable, proven by the
     *  combo producer). */
    const val PID_FILE = "/data/local/tmp/.pulse_deadman.pid"
    const val FIRED_FILE = "/data/local/tmp/.pulse_deadman_fired"

    const val VENDOR_MANUAL_FAN_MODE = 6

    /**
     * May PULSE tell the watchdog it is alive? Only while its root channel can actually hand things back.
     *
     * `BoundedCall` made a hung PServer call FAIL FAST instead of freezing the app, so the poll loop keeps
     * coming round and — before this — kept the heartbeat fresh while every fan / core / cap write silently
     * failed: the watchdog never fired in exactly the wedged-channel case it exists for (2026-11-14 audit).
     * The watchdog itself needs no PServer (it is an already-running root shell), so withholding the
     * heartbeat while the channel is broken lets it hand the device back ~[STALE_SEC] s later. A short blip
     * never fires it: the heartbeat resumes on the first healthy tick, and only [STALE_SEC] s of continuous
     * trouble ages it out.
     */
    fun heartbeatAllowed(rootHungForMs: Long, rootFailureStreak: Int): Boolean =
        rootHungForMs <= 0L && rootFailureStreak < ROOT_FAILURE_STREAK_LIMIT

    /** Consecutive failed root calls that mean the channel is broken (the fan loop alone makes ~8 calls/s). */
    const val ROOT_FAILURE_STREAK_LIMIT = 10

    /** The watchdog's arm file vs PULSE's own belief, reconciled every awake tick. */
    enum class ArmState { DISARMED, ARMED, FIRED_WHILE_ALIVE }

    /**
     * The watchdog deletes the arm file when it fires. If PULSE still believes it is armed, the watchdog
     * handed the device back while PULSE was ALIVE (a frozen loop or a broken root channel) — PULSE must
     * re-arm and re-apply what was handed back, or it runs the rest of the session unprotected while every
     * relaunched watchdog exits on its first arm check (2026-11-14 audit).
     */
    /**
     * A "process-gone" fire while PULSE is demonstrably alive means `pidof` cannot see PULSE from the root
     * shell's context on this firmware (unverified on SD 8 Gen 2 when written). Trusting it again would fire
     * — and fight the fan — every few seconds, so the relaunched watchdog drops to the heartbeat alone (still
     * catches a death, ~[STALE_SEC] s instead of ~[POLL_SEC] s).
     */
    fun processCheckBroken(firedWhileAliveReport: String): Boolean = "process-gone" in firedWhileAliveReport

    fun armState(armedInMemory: Boolean, armFilePresent: Boolean): ArmState = when {
        armedInMemory && !armFilePresent -> ArmState.FIRED_WHILE_ALIVE
        armedInMemory -> ArmState.ARMED
        else -> ArmState.DISARMED
    }

    /**
     * The commands that hand the held state back, run as root by the watchdog. The fan line is CONDITIONAL
     * on the fan still being in manual passthrough, so a mode the user picked from the vendor tile after
     * PULSE died is never stomped. It replays `FanController.setMode`'s hardware-verified sequence — bounce
     * through [bounceFanMode], set [releaseFanMode], raise the vendor's quick-set flag — so the stock
     * controller reloads its curve rather than only the setting changing. [clearCapCommands] maps a package
     * to its firmware's cap-clear commands (`FrameLimiter.clearCommands`).
     */
    fun restoreCommands(
        held: Held,
        releaseFanMode: Int,
        bounceFanMode: Int,
        clearCapCommands: (String) -> List<String>,
    ): List<String> = buildList {
        if (held.customFanRunning) {
            add(
                "[ \"\$(settings get system fan_mode)\" = \"$VENDOR_MANUAL_FAN_MODE\" ] && { " +
                    "settings put system fan_mode $bounceFanMode; " +
                    "settings put system fan_mode $releaseFanMode; " +
                    "settings put system is_quick_set_performance_and_fan_enable 1; }",
            )
        }
        held.parkedCores.distinct().sorted().forEach { cpu ->
            val node = "/sys/devices/system/cpu/cpu$cpu/online"
            add("chmod 666 $node 2>/dev/null; echo 1 > $node")
        }
        held.cappedPackages.sorted().forEach { pkg -> addAll(clearCapCommands(pkg)) }
        // After the cores: a cluster that is offline has no governor file. Only where walt is still set, so a mode picked on
        // AYANEO's own button after PULSE died is never stomped.
        held.vendorGovernor?.let { governor ->
            add(
                "for g in /sys/devices/system/cpu/cpufreq/policy*/scaling_governor; do " +
                    "[ \"\$(cat \$g)\" = \"${GovernorHold.WALT}\" ] && { chmod 666 \$g; echo $governor > \$g; chmod 644 \$g; }; done",
            )
        }
    }

    /** The restore script file (run with `sh`). */
    fun restoreScript(commands: List<String>): String = buildString {
        appendLine("#!/system/bin/sh")
        appendLine("# PULSE deadman restore (generated): runs only if PULSE died or froze while holding these.")
        commands.forEach(::appendLine)
    }

    /**
     * The watchdog loop (run detached with `sh`). The ARMED check comes FIRST every round, so a clean stop
     * (which deletes the arm file before the process ends) can never be mistaken for a death.
     */
    fun watchdogScript(dir: String, packageName: String, checkProcess: Boolean = true): String = """
        #!/system/bin/sh
        # PULSE deadman watchdog: hands the device back if PULSE dies or freezes while holding it.
        D="$dir"
        while true; do
          sleep $POLL_SEC
          [ -f "${'$'}D/deadman_armed" ] || exit 0
          why=""
          if ${if (checkProcess) "[ -z \"${'$'}(pidof $packageName)\" ]" else "false"}; then
            why="process-gone"
          else
            hb=${'$'}(stat -c %Y "${'$'}D/deadman_hb" 2>/dev/null || echo 0)
            now=${'$'}(date +%s)
            age=${'$'}((now - hb))
            [ "${'$'}age" -gt $STALE_SEC ] && why="heartbeat-stale-${'$'}{age}s"
          fi
          [ -z "${'$'}why" ] && continue
          sh "${'$'}D/deadman_restore.sh" >/dev/null 2>&1
          echo "${'$'}(date +%s) ${'$'}why" > $FIRED_FILE
          rm -f "${'$'}D/deadman_armed" $PID_FILE
          exit 0
        done
    """.trimIndent() + "\n"

    /**
     * Start the watchdog, replacing any earlier instance. Fully detached stdio: PServer's `transact` blocks
     * until every fd on its reply pipe closes, so a leaked fd would hang the root lock forever (the combo
     * producer's proven shape).
     */
    fun launchScript(dir: String): String = """
        P=${'$'}(cat $PID_FILE 2>/dev/null)
        [ -n "${'$'}P" ] && $IS_WATCHDOG && kill ${'$'}P 2>/dev/null
        setsid sh "$dir/deadman_watchdog.sh" </dev/null >/dev/null 2>&1 &
        echo ${'$'}! > $PID_FILE
        echo STARTED
    """.trimIndent()

    /**
     * True when the pid file's process `$P` is PULSE's watchdog. The pid file outlives the watchdog (a clean stop
     * leaves it, and so does a reboot), and Android reuses pids: 2.0.5 sent a ROOT `kill` to whatever process had the
     * number now, and counted any live process as the watchdog (found in the 2026-12-21 reviews).
     */
    private const val IS_WATCHDOG = "grep -q deadman_watchdog /proc/\$P/cmdline 2>/dev/null"

    /** One short root check: prints OK while the watchdog process is alive. */
    const val ALIVE_CMD = "P=\$(cat $PID_FILE 2>/dev/null); [ -n \"\$P\" ] && $IS_WATCHDOG && echo OK"

    /** Read and clear the "I fired" note (collapsed to one line — PServer returns the first line only). */
    const val CONSUME_FIRED_CMD = "cat $FIRED_FILE 2>/dev/null | tr '\\n' ' '; rm -f $FIRED_FILE"
}
