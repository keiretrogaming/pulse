package com.kei.pulse.model

/**
 * DEV-ONLY memory-clock cap for the [CapSweep] (2026-11-23): measure whether the CPU side of the DDR clock is a real
 * power lever before any product code uses it. On the Odin chip the DDR clock is the highest vote of the bus_dcvs
 * "memlat" voters under [ROOT] (gold, gold-compute, prime, prime-latfloor — each with a root-writable min_freq /
 * max_freq). Capping every voter's max stops the CPU from pulling memory up; the GPU votes bandwidth on its own path,
 * so it is not capped. A sweep step's `-200:<pct>` ([DOMAIN_ID]) = the highest available DDR clock <= pct % of the
 * hardware max. The sweep captures every voter before the first cap and restores it when a step drops the domain, the
 * sweep ends or it aborts. (If PULSE dies mid-sweep, the caps stay until a reboot: dev-only, so accepted.)
 *
 * Why: in Queen's Domain's heavy city the Odin's DDR ran 4.22 GHz at 19 W vs 3.69 GHz at 9.8 W on 11-21 — memory follows
 * the prime's clock, and it is the one power lever never measured.
 */
object DdrCap {
    const val DOMAIN_ID = -200
    const val ROOT = "/sys/devices/system/cpu/bus_dcvs/DDR"

    data class Voter(val dir: String, val minKhz: Int, val maxKhz: Int)

    /** A sysfs voter directory name that is safe to put in a root shell command (it is written with `echo > path`). */
    fun isSafeName(name: String): Boolean = name != "." && name != ".." && SAFE_NAME.matches(name)

    /** The highest available frequency <= [pct] % of [hwMaxKhz], or the lowest one if none is; null without a table. */
    fun targetKhz(available: List<Int>, hwMaxKhz: Int, pct: Int): Int? {
        if (available.isEmpty() || hwMaxKhz <= 0) return null
        val limit = hwMaxKhz.toLong() * pct.coerceIn(1, 100) / 100
        val sorted = available.sorted()
        return sorted.lastOrNull { it <= limit } ?: sorted.first()
    }

    /** Cap every voter at [khz]: a voter whose min sits above it gets the min lowered first (the kernel keeps min <= max). */
    fun capStatements(voters: List<Voter>, khz: Int): List<String> = voters.flatMap { v ->
        buildList {
            if (v.minKhz > khz) add("echo $khz > ${v.dir}/min_freq")
            add("echo $khz > ${v.dir}/max_freq")
        }
    }

    /** Put every voter back as captured: max first (so the captured min is legal again), then min. */
    fun restoreStatements(voters: List<Voter>): List<String> = voters.flatMap { v ->
        listOf("echo ${v.maxKhz} > ${v.dir}/max_freq", "echo ${v.minKhz} > ${v.dir}/min_freq")
    }

    private val SAFE_NAME = Regex("[A-Za-z0-9:,._-]{1,80}")
}
