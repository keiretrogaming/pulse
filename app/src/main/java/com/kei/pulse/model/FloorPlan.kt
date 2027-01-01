package com.kei.pulse.model

/**
 * **THE FLOOR CONTRACT** — what must be pinned on the min side after a clock apply.
 *
 * Every cap apply WIDENS the GPU's `min_pwrlevel` to the slowest level (it has to: the kernel clamps
 * `max_pwrlevel` to never be slower than `min_pwrlevel`, so a cap below the current floor silently snaps
 * back — see `PerformanceCommandBuilder.appendGpuLevel`). That is correct for the apply and destructive for
 * a floor the user set: until 1.20 only ONE path re-pinned it afterwards (the in-app Custom restore), so the
 * Power Target slider, the Quick Access bar, a per-app apply and every game-exit restore each left the GPU
 * floored at its slowest level while the UI chip still showed the user's value.
 *
 * Field report (GitHub #24 / #26, Odin 3, Adreno 830): `min_pwrlevel` read **13 (160 MHz)** after 123 of
 * 123 Power Target taps and after every game exit, with the chip showing 50 % (= level 8, 525 MHz); the
 * reporter measured 26 fps vs 34 fps from it.
 *
 * The rule this file encodes: **a side control still shown as set must still hold on the device after any
 * apply.** Pure + truth-table-tested; `PerformanceRepository` executes it at the single apply choke point
 * and the service uses [gpuRestoreLevel] for the game-exit hand-back.
 */
object FloorPlan {

    /** The min-side controls in force after an apply. */
    data class Held(
        val gpuLocked: Boolean = false,
        val gpuFloorPercent: Int = 0,
        val cpuFloorPercent: Int = 0,
    ) {
        /** False ⇒ nothing to pin ⇒ the apply needs NO extra root write (the common case). */
        val any: Boolean get() = gpuLocked || gpuFloorPercent > 0 || cpuFloorPercent > 0

        companion object {
            val NONE = Held()

            fun of(state: SideControlState) = Held(state.gpuLocked, state.gpuFloorPercent, state.cpuFloorPercent)

            fun of(saved: CustomTuning) = Held(saved.gpuLocked, saved.gpuFloorPercent, saved.cpuFloorPercent)
        }
    }

    /**
     * What a caller of the apply choke point (`PerformanceRepository.applyValues`) intends for the min side.
     * There is deliberately NO default: a new apply path that forgets to decide is exactly how the floor
     * went missing on four paths at once, so the compiler now makes every call site choose.
     */
    sealed interface Apply {
        /**
         * The user's side controls stay in force — re-pin them once the apply has run. [afterReboot] marks
         * the boot re-apply, where the CPU floor is gone no matter what the apply wrote.
         */
        data class Hold(val held: Held, val afterReboot: Boolean = false) : Apply

        /**
         * The apply IS the intended min-side state: a preset or Stock (which clear the side controls), a
         * sleep profile, or a per-app session apply (the game-exit restore puts the user's floors back).
         */
        data object Release : Apply
    }

    /**
     * The side controls in force for the AMBIENT (out-of-game) state, from the persisted flags. While
     * AutoTDP is the global default the manual caps are RELEASED (`setAutoTdpDefault` hands the clocks
     * over) and the saved flags are remembered, not applied — so nothing is held.
     */
    fun ambientHeld(
        gpuLocked: Boolean,
        gpuFloorPercent: Int,
        cpuFloorPercent: Int,
        autoTdpDefaultEnabled: Boolean,
    ): Held = if (autoTdpDefaultEnabled) Held.NONE else Held(gpuLocked, gpuFloorPercent, cpuFloorPercent)

    /**
     * Whether the CPU floor must be re-raised after an apply. A normal apply writes only `scaling_max` on
     * the floorable (non-prime) clusters, so their floor survives and is left alone — re-writing a
     * cluster's `scaling_min` wakes the vendor HAL for nothing. Only a RESET apply (Max / Stock / a 100 %
     * Power Target), which hands every CPU min back, or a reboot actually loses it.
     */
    fun cpuFloorOwed(held: Held, applyWasReset: Boolean, afterReboot: Boolean): Boolean =
        held.cpuFloorPercent > 0 && (applyWasReset || afterReboot)

    /**
     * Must leaving a game's own mode hand the clocks back? Its caps, its GPU pin, or a CPU floor it raised: with only the
     * last one nothing was released, and the floor stayed on at home while PULSE showed none.
     */
    fun releaseOwed(heldFreqs: Map<Int, Int>, pin: GpuPin, cpuFloorRaised: Boolean): Boolean =
        heldFreqs.isNotEmpty() || pin != GpuPin.None || cpuFloorRaised

    /**
     * Does a tier apply take the CPU floor off? Only one PULSE holds ([ambientHeld]): under the AutoTDP default the saved
     * percent is remembered, not applied, and lowering the minimum would erase the vendor's own in-game floor.
     */
    fun tierDropsCpuFloor(ambient: Held): Boolean = ambient.cpuFloorPercent > 0

    /**
     * The `min_pwrlevel` the node must read once [pin] has been executed against a ceiling of [capLevel] —
     * the expectation for the post-pin readback (a pin that did not stick is a restore-miss, not a silent
     * success). Null = not checkable (ceiling unknown for a lock).
     */
    fun expectedMinLevel(pin: GpuPin, gpu: CpuPolicyInfo, capLevel: Int?): Int? = when (pin) {
        GpuPin.None -> slowestLevel(gpu)
        GpuPin.LockToCap -> capLevel
        is GpuPin.Floor -> pin.level
    }

    /**
     * Make sure the node really holds [want] after an apply, and return what it holds (null = unreadable).
     *
     * PULSE keeps `min_pwrlevel` read-only so the vendor can't raise the GPU's floor. An apply opens it for an instant,
     * and the Thor's launch boost, which fires on the same app switch, sometimes wrote 0 (top speed) right then: the lock
     * closed behind it and the GPU could not slow down until PULSE's next apply (2026-12-21, seen at a game exit).
     */
    fun settleMinLevel(want: Int, read: () -> Int?, write: (Int) -> Unit): Int? {
        var got = read() ?: return null
        repeat(SETTLE_TRIES) {
            if (got == want) return got
            write(want)
            got = read() ?: return null
        }
        return got
    }

    private const val SETTLE_TRIES = 3

    /** What to do with the GPU's `min_pwrlevel` once the apply has widened it. */
    sealed interface GpuPin {
        /** No floor in force — leave it widened so the GPU can idle all the way down. */
        data object None : GpuPin

        /** GPU clock lock: pin min = max = the live ceiling. */
        data object LockToCap : GpuPin

        /** Pin `min_pwrlevel` to this power-level index (0 = fastest). */
        data class Floor(val level: Int) : GpuPin
    }

    /** The slowest power-level index of [gpu] (what "no floor" means on the node). */
    fun slowestLevel(gpu: CpuPolicyInfo): Int = (gpu.supportedFrequencies.size - 1).coerceAtLeast(0)

    /** Power-level index (0 = fastest) for a clock in kHz — the same mapping the apply script uses. */
    fun levelForFreq(gpu: CpuPolicyInfo, freqKhz: Int): Int {
        val asc = gpu.supportedFrequencies
        if (asc.isEmpty()) return 0
        val exact = asc.indexOf(freqKhz)
        val pos = if (exact >= 0) exact else asc.indices.minByOrNull { kotlin.math.abs(asc[it] - freqKhz) } ?: asc.lastIndex
        return (asc.size - 1 - pos).coerceIn(0, asc.lastIndex)
    }

    /** Power-level index for a floor PERCENT of the GPU's max clock; the slowest level when cleared. */
    fun gpuFloorLevel(gpu: CpuPolicyInfo, percent: Int): Int {
        if (percent <= 0 || gpu.supportedFrequencies.isEmpty()) return slowestLevel(gpu)
        return levelForFreq(gpu, gpu.selectableMaxFreq * percent / 100)
    }

    /**
     * The clock (kHz) a floor PERCENT actually pins on [gpu] — what the GPU FLOOR chip should SAY (GitHub #33:
     * the chips said "25 %" while that resolved to 222 MHz on an Adreno 830, 62 MHz above Off, and the user
     * had to read sysfs to learn it). Derived through [gpuFloorLevel], the same math the apply uses, so the
     * label is the value the node will hold. Null = no floor (or no table to read).
     */
    fun gpuFloorKhz(gpu: CpuPolicyInfo, percent: Int): Int? {
        val asc = gpu.supportedFrequencies
        if (percent <= 0 || asc.isEmpty()) return null
        return asc.getOrNull(asc.lastIndex - gpuFloorLevel(gpu, percent))
    }

    /**
     * The pin owed after an apply. [capLevel] is the ceiling the apply just wrote (null = unknown): a floor
     * may never be FASTER than the ceiling (a lower index), or the kernel raises the cap to satisfy it and
     * the cap silently stops biting — so the floor is clamped to it.
     */
    fun gpuPin(held: Held, gpu: CpuPolicyInfo?, capLevel: Int?): GpuPin {
        if (gpu == null || gpu.supportedFrequencies.isEmpty()) return GpuPin.None
        if (held.gpuLocked) return GpuPin.LockToCap
        if (held.gpuFloorPercent <= 0) return GpuPin.None
        val level = gpuFloorLevel(gpu, held.gpuFloorPercent).coerceAtLeast(capLevel ?: 0)
        // A floor that resolves to the slowest level IS "no floor" — the apply already wrote it.
        return if (level >= slowestLevel(gpu)) GpuPin.None else GpuPin.Floor(level)
    }

    /**
     * Game-exit hand-back: the `min_pwrlevel` to write so the GPU floor returns to what it was BEFORE the
     * session, given the level captured at entry. Null = nothing to write (never captured, or the pre-game
     * state was already "no floor", which the restore apply has just re-established). Clamped to the
     * restored ceiling for the same kernel reason as [gpuPin].
     */
    fun gpuRestoreLevel(capturedMinLevel: Int?, restoredCapLevel: Int?, gpu: CpuPolicyInfo?): Int? {
        if (capturedMinLevel == null || gpu == null || gpu.supportedFrequencies.isEmpty()) return null
        val slowest = slowestLevel(gpu)
        val level = capturedMinLevel.coerceIn(0, slowest).coerceAtLeast(restoredCapLevel ?: 0)
        return level.takeIf { it < slowest }
    }
}
