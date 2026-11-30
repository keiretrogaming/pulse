package com.kei.pulse.model

/**
 * DEV-ONLY governor A/B: rotate the CPU governor in fixed slots while an AutoTDP session keeps running, so each
 * governor's real smoothness / power / heat can be measured on the device (graded on the host by gov_blocks.py from
 * the sampler's SurfaceFlinger timestamps). The controller is NOT frozen — only the governor changes per slot.
 *
 * Trigger (debug builds, an AutoTDP session running; unreachable for a user):
 *   adb shell run-as com.kei.pulse sh -c 'mkdir -p files/pulse_ab; echo "govs=walt,schedutil,performance sec=90 rounds=4" > files/pulse_ab/gov'
 * `stop` in the same folder, a Quick Access action, leaving the game or the session ending aborts it. The governor the
 * session had when the run started is put back at the end (unless the session already ended and restored its own).
 *
 * Why (2026-11-22): AAA / Max on walt let Queen's Domain settle at 40 fps on the Odin 3 while Performance held clocks
 * pinned at twice the power — the governor is a real smoothness/power trade-off worth measuring, not guessing.
 */
object GovSweep {
    data class Config(val governors: List<String>, val slotSec: Int, val rounds: Int)

    /** Governor names are written into a root shell command (`echo <name> > scaling_governor`): letters and `_` only. */
    private val NAME = Regex("[a-z_]{2,24}")

    fun parse(text: String?): Config? {
        if (text.isNullOrBlank()) return null
        val kv = text.trim().split(Regex("\\s+")).mapNotNull { tok ->
            tok.split('=', limit = 2).takeIf { it.size == 2 }?.let { it[0] to it[1] }
        }.toMap()
        val governors = kv["govs"]?.split(',')
            ?.map { it.trim().lowercase() }
            ?.filter { NAME.matches(it) }
            ?.distinct()
            ?.take(MAX_GOVERNORS)
            .orEmpty()
        if (governors.size < 2) return null // a comparison needs two
        val sec = kv["sec"]?.toIntOrNull()?.coerceIn(30, 600) ?: 90
        val rounds = kv["rounds"]?.toIntOrNull()?.coerceIn(1, 8) ?: 2
        return Config(governors, sec, rounds)
    }

    /** The requested governors the kernel doesn't offer (`scaling_available_governors`) — a run with any is rejected. */
    fun missing(config: Config, available: List<String>): List<String> = config.governors.filter { it !in available }

    class Run(val pkg: String, val config: Config, val startMs: Long, val restoreGovernor: String?) {
        /**
         * Governor indices in run order. Round r rotates the list by r/2 and runs it reversed on odd rounds, so every
         * governor meets every position (and two governors run ABBA, BAAB) — heat soak and scene drift don't line up
         * with one governor.
         */
        val order: List<Int> = (0 until config.rounds).flatMap { r ->
            val n = config.governors.size
            val rotated = (0 until n).map { (it + r / 2) % n }
            if (r % 2 == 0) rotated else rotated.reversed()
        }

        /** The run slot at [nowMs] (0-based), or null once every slot has run. */
        fun slotAt(nowMs: Long): Int? {
            if (nowMs < startMs) return 0
            val slot = ((nowMs - startMs) / (config.slotSec * 1000L)).toInt()
            return slot.takeIf { it < order.size }
        }

        fun governorAt(slot: Int): String = config.governors[order[slot]]
    }

    private const val MAX_GOVERNORS = 6
}
