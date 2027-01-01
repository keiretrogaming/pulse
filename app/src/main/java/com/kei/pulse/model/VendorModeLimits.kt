package com.kei.pulse.model

/**
 * The maker's performance mode getting its own clock limits locked in by PULSE ([DeviceProfile.vendorModeLowersLimits], the
 * Retroid Pocket Duo Lite Plus, 2026-12-22). Its mode 1 is 1497 / 2073 / 2150 MHz and GPU 975 MHz, and its settings app writes
 * those again when apps switch. It is not root, so a limit PULSE locked (444) stops it; but PULSE opens each file for its own
 * write, and a write of theirs in that moment is what the lock then closes on. Seen at about one game exit in fifty: the GPU
 * stayed at 975 of 1150 MHz (or the prime core at 2150), and the next game's start recorded that as the user's limit, so every
 * exit wrote it back until PULSE was switched off and on.
 */
object VendorModeLimits {

    /** How often an apply is written again before a low reading is taken for something else (a hot chip reads low too). */
    const val TRIES = 3

    /**
     * Each policy's own maximum, for those whose LOW reading may be somebody else's doing ([SnapshotCaps]): the CPU clusters
     * anywhere (heat), and the GPU only where [vendorLowersLimits].
     */
    fun hardwareMax(policies: List<CpuPolicyInfo>, vendorLowersLimits: Boolean): Map<Int, Int> =
        policies.filter { !it.isGpu || vendorLowersLimits }.associate { it.id to it.selectableMaxFreq }

    /**
     * Does an apply leave the CPU limits read-only? A hand-back ([isReset]) leaves them to the system. AAA / Max ([fullSpeed])
     * is one too, but where [fullSpeedLocksCpu] ([DeviceProfile.fullSpeedLocksCpu]) that gave the user the maker's limits
     * instead of full speed.
     */
    fun locksCpu(isReset: Boolean, fullSpeed: Boolean, fullSpeedLocksCpu: Boolean): Boolean =
        !isReset || (fullSpeed && fullSpeedLocksCpu)

    /** What each limit of [written] reads as once it landed: the closest clock the device has, at or below it. */
    fun landed(policies: List<CpuPolicyInfo>, written: Map<Int, Int>): Map<Int, Int> = written.mapNotNull { (id, khz) ->
        policies.firstOrNull { it.id == id }?.let { p -> id to (p.supportedFrequencies.filter { it <= khz }.maxOrNull() ?: khz) }
    }.toMap()

    /**
     * After an apply [written] by PULSE: read the limits back and write them again while one reads lower. Once they read right
     * they are locked and stay. [cpuLeftOpen] = that apply handed the CPU files back writable (Stock), so the
     * maker's CPU limits are welcome there; the GPU's files are locked in every mode. [superseded] = another apply began since
     * (the main screen's don't wait for the service's): a lower reading is that one's, not to be written over.
     */
    inline fun settle(
        written: Map<Int, Int>,
        cpuLeftOpen: Boolean,
        superseded: () -> Boolean,
        read: () -> Map<Int, Int>,
        writeAgain: () -> Boolean,
    ): Settled {
        var readings = read()
        val first = lowered(written, cpuLeftOpen, readings)
        var tries = 0
        var rewrites = 0
        while (tries++ < TRIES && lowered(written, cpuLeftOpen, readings).isNotEmpty() && !superseded()) {
            if (writeAgain()) rewrites++
            readings = read()
        }
        return Settled(readings, first, rewrites)
    }

    /**
     * What the limits read in the end, which were [lowered] at the first look (policy id -> (reading, PULSE's)), and how many
     * [rewrites] went through.
     */
    data class Settled(val readings: Map<Int, Int>, val lowered: Map<Int, Pair<Int, Int>>, val rewrites: Int)

    /** A missing or unreadable (0) reading is not a lowered one. */
    fun lowered(written: Map<Int, Int>, cpuLeftOpen: Boolean, readings: Map<Int, Int>): Map<Int, Pair<Int, Int>> =
        written.filterKeys { it == CpuPolicyInfo.GPU_POLICY_ID || !cpuLeftOpen }.mapNotNull { (id, want) ->
            readings[id]?.takeIf { it in 1 until want }?.let { id to (it to want) }
        }.toMap()
}
