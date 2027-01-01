package com.kei.pulse.model

/**
 * The AYANEO Pocket FIT Elite's stuck CPU floor (root cause found 2026-11-30, kernel probes on the device). Each time the
 * picture goes still (70 ms), Qualcomm's display service asks the perf2 HAL for maximum CPU through
 * `/sys/kernel/msm_performance/parameters/cpu_min_freq` — and on this video-mode panel never releases the request. On most
 * boots every core then sits at (or one step under) its top forever: main 3532.8 MHz, prime 4204.8 MHz, ~0.5-0.7 W at idle
 * and the prime held at 4.2 GHz in games (AutoTDP never writes the prime's max here). The Odin 3 runs the same service with
 * a command-mode panel and never hits it.
 *
 * The fix tested on the device: restart the perf2 HAL once ([RESTART_COMMAND]) when the floor has held at the top for
 * 10 s with the maximum left open — the leak's signature (a launch boost sets the same values but ends in ~1-2 s). The
 * restart clears it at once and it stayed clear through app switches, games, sleep/wake and the mode button; the display
 * service, SurfaceFlinger and system_server keep running. At most [MAX_RESTARTS_PER_BOOT] per boot. Pure + test-pinned.
 */
object StuckFloor {

    const val MIN_NODE = "/sys/kernel/msm_performance/parameters/cpu_min_freq"
    const val MAX_NODE = "/sys/kernel/msm_performance/parameters/cpu_max_freq"

    /** Both nodes on one line, `min|max` (root replies come back as their first line). */
    const val READ_COMMAND = "echo \"\$(cat $MIN_NODE)|\$(cat $MAX_NODE)\""

    /** Restart Qualcomm's perf2 HAL (init service `perf2-hal-1-0`), which drops every request it held. */
    const val RESTART_COMMAND = "setprop ctl.restart perf2-hal-1-0"

    /** Poll ticks (~1 s each) between two checks. */
    const val CHECK_EVERY_TICKS = 5

    /** Consecutive stuck checks before acting: three reads 5 s apart = held for 10 s. */
    const val HELD_CHECKS = 3

    const val MAX_RESTARTS_PER_BOOT = 3

    /** "At the top": the leak holds the main cluster at its top and the prime one step under (97 % of its top). */
    private const val AT_TOP = 0.95

    /** `0:3532800 1:3532800 …` -> cpu id -> kHz. */
    private fun parseCores(text: String): Map<Int, Long> =
        text.trim().split(Regex("\\s+")).mapNotNull { token ->
            val (cpu, khz) = token.split(':').takeIf { it.size == 2 } ?: return@mapNotNull null
            val id = cpu.toIntOrNull() ?: return@mapNotNull null
            val value = khz.toLongOrNull() ?: return@mapNotNull null
            id to value
        }.toMap()

    /** [READ_COMMAND]'s reply -> (minimum per core, maximum per core); null when either side read nothing. */
    fun parseReply(reply: String?): Pair<Map<Int, Long>, Map<Int, Long>>? {
        val parts = reply?.split('|')?.takeIf { it.size == 2 } ?: return null
        val min = parseCores(parts[0]).takeIf { it.isNotEmpty() } ?: return null
        val max = parseCores(parts[1]).takeIf { it.isNotEmpty() } ?: return null
        return min to max
    }

    /** Every core of every CPU cluster held at its top, with its maximum left open: the leaked request. */
    fun isStuck(min: Map<Int, Long>, max: Map<Int, Long>, policies: List<CpuPolicyInfo>): Boolean {
        val cpu = policies.filterNot { it.isGpu }
        if (cpu.isEmpty()) return false
        return cpu.all { p ->
            p.cpuIds.all { id ->
                val floor = min[id] ?: return false
                val cap = max[id] ?: return false
                floor >= p.selectableMaxFreq * AT_TOP && cap >= p.selectableMaxFreq
            }
        }
    }

    /** [streak] after one check, and whether to restart the service now. */
    data class Step(val streak: Int, val restart: Boolean)

    fun step(streak: Int, stuck: Boolean, restartsThisBoot: Int): Step {
        if (!stuck) return Step(0, false)
        val held = streak + 1
        return if (held >= HELD_CHECKS && restartsThisBoot < MAX_RESTARTS_PER_BOOT) Step(0, true) else Step(held, false)
    }

    /**
     * Restarts already done this boot, from the stored ([storedBoot], [storedCount]): a new boot starts over. An unreadable
     * [currentBoot] can't tell boots apart, so the stored count is kept and the cap still holds.
     */
    fun restartsThisBoot(storedBoot: Int?, storedCount: Int, currentBoot: Int?): Int = when {
        currentBoot == null -> storedCount
        storedBoot == currentBoot -> storedCount
        else -> 0
    }
}
