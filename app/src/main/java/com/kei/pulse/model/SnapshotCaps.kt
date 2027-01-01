package com.kei.pulse.model

/**
 * The CPU caps a pre-game snapshot may record (2026-11-23, found on the Portal in Queen's Domain).
 *
 * `scaling_max_freq` reads the kernel's EFFECTIVE max — the lowest of every request on the policy, the thermal
 * limit included — so a session that started on a hot chip recorded the throttle (main 2.23 GHz, prime 3.51 GHz
 * at 102-104 C) as if the user had set it, and every exit wrote it back as a HARD cap: the device stayed slowed long
 * after it cooled while PULSE said AAA / Max, and each later entry read the cap back in (it fed itself). Heat can only
 * LOWER the reading, so a CPU value below the cap PULSE itself set is a throttle, not a cap: record PULSE's value. A
 * reading ABOVE it is kept (a reboot lost the caps, or the vendor daemon stomped one up — restore what was there).
 * The GPU is changed only where the maker's own mode lowers it ([VendorModeLimits]): kgsl's thermal limit does not move
 * `max_pwrlevel` (read at full on the same hot chip).
 * Pure + test-pinned.
 */
object SnapshotCaps {

    /** [values] = what to record; [raised] = policy id -> (the reading, the value recorded instead). */
    data class Result(val values: Map<Int, Int>, val raised: Map<Int, Pair<Int, Int>>)

    /**
     * [captured] = the live per-policy readings; [cpuMax] = each CPU policy's hardware max (the GPU's too where
     * the maker's mode lowers it, [VendorModeLimits.hardwareMax]); [intents] =
     * the caps PULSE set, as seen from each source of truth. A CPU reading below the largest intent for it is raised to
     * that intent (never past the hardware max); a policy no intent names is left as read.
     */
    fun sanitize(captured: Map<Int, Int>, cpuMax: Map<Int, Int>, intents: List<Map<Int, Int>>): Result {
        val raised = LinkedHashMap<Int, Pair<Int, Int>>()
        val values = captured.mapValues { (id, read) ->
            val hwMax = cpuMax[id] ?: return@mapValues read // the GPU, or a policy we know nothing about
            val want = intents.mapNotNull { it[id] }.maxOrNull()?.coerceAtMost(hwMax) ?: return@mapValues read
            if (read < want) {
                raised[id] = read to want
                want
            } else {
                read
            }
        }
        return Result(values, raised)
    }

    /**
     * The intents at session ENTRY: the map PULSE last applied (ProfileStorage `last_values` — every ambient apply
     * writes it: tiers, Custom, Power Target, a saved profile, the AutoTDP default's stock release; nothing applied yet
     * means the kernel's own max for the CPU and the GPU's reading as it is), plus the ambient preset tier's caps, which
     * heal a `last_values` that already carried a throttle back from an earlier exit.
     */
    fun captureIntents(lastApplied: Map<Int, Int>, cpuMax: Map<Int, Int>, tierCaps: Map<Int, Int>?): List<Map<Int, Int>> =
        listOfNotNull(lastApplied.ifEmpty { cpuMax - CpuPolicyInfo.GPU_POLICY_ID }, tierCaps)

    /**
     * The preset whose caps the out-of-game state holds: MAX under the global AutoTDP default (its enable released
     * the manual caps to stock — nothing is held), the label's tier for a preset, null for Custom or an unknown label
     * (Custom's truth is the map it applied, which [captureIntents] already has).
     */
    fun ambientTier(autoTdpDefault: Boolean, activeTierLabel: String?): PowerTier? {
        if (autoTdpDefault) return PowerTier.MAX
        return PowerTier.entries.firstOrNull { it.label == activeTierLabel }?.takeIf { it != PowerTier.CUSTOM }
    }
}
