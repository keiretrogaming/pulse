package com.kei.pulse.model

/**
 * DEV-ONLY dose-response sweep: hold AutoTDP's caps at fixed values, one step at a time, so a game's real response to
 * each cap (fps, late frames, draw, which cores carry the load) can be measured on the device instead of guessed. The
 * controller's decisions are frozen while a step holds; the host reads the tick lines between the `PulseSweep` markers.
 *
 * Trigger (debug builds, an AutoTDP session running; unreachable for a user):
 *   adb shell run-as com.kei.pulse sh -c 'mkdir -p files/pulse_ab; echo "steps=0:100;0:68;0:50;0:35 sec=60 reps=2" > files/pulse_ab/sweep'
 * Each `;`-separated step is a comma list of `policyId:capPercent` (the GPU is policy -100); a policy a step leaves out
 * keeps whatever the controller held. Odd repetitions run the steps in reverse (ABBA-style) so heat soak and scene
 * drift don't line up with one end of the sweep. `stop` in the same folder, a Quick Access action, leaving the game or
 * the session ending aborts it; either way the session restarts fresh afterwards.
 */
object CapSweep {
    /** [primeMax]: also write the PRIME cluster's max (AutoTDP never does) — to measure what capping it would buy. */
    data class Config(val steps: List<Map<Int, Int>>, val stepSec: Int, val reps: Int, val primeMax: Boolean = false)

    fun parse(text: String?): Config? {
        if (text.isNullOrBlank()) return null
        val kv = text.trim().split(Regex("\\s+")).mapNotNull { tok ->
            tok.split('=', limit = 2).takeIf { it.size == 2 }?.let { it[0] to it[1] }
        }.toMap()
        val steps = kv["steps"]?.split(';')?.map { step ->
            step.split(',').mapNotNull { pair ->
                val (id, pct) = pair.split(':').takeIf { it.size == 2 } ?: return@mapNotNull null
                val i = id.toIntOrNull() ?: return@mapNotNull null
                val p = pct.toIntOrNull()?.takeIf { it in 1..100 } ?: return@mapNotNull null
                i to p
            }.toMap()
        }?.filter { it.isNotEmpty() }.orEmpty()
        if (steps.isEmpty()) return null
        val sec = kv["sec"]?.toIntOrNull()?.coerceIn(20, 600) ?: 60
        val reps = kv["reps"]?.toIntOrNull()?.coerceIn(1, 6) ?: 1
        return Config(steps, sec, reps, primeMax = kv["primemax"] == "1")
    }

    class Run(val pkg: String, val config: Config, val startMs: Long) {
        /** Step indices in run order: forward on even repetitions, reversed on odd ones. */
        val order: List<Int> = (0 until config.reps).flatMap { r ->
            if (r % 2 == 0) config.steps.indices.toList() else config.steps.indices.reversed()
        }

        /** The run slot at [nowMs] (0-based), or null once every slot has run. */
        fun slotAt(nowMs: Long): Int? {
            if (nowMs < startMs) return 0
            val slot = ((nowMs - startMs) / (config.stepSec * 1000L)).toInt()
            return slot.takeIf { it < order.size }
        }

        fun capsAt(slot: Int): Map<Int, Int> = config.steps[order[slot]]

        fun label(slot: Int): String = capsAt(slot).entries.joinToString(",") { "${it.key}:${it.value}" }
    }
}
