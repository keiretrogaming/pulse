package com.kei.pulse.model

/**
 * Which CPU cores the kernel says exist but are OFFLINE — from its own `possible` / `online` lists, never from
 * PULSE's cluster list.
 *
 * Why it exists (2026-11-15, Odin 3 Portal): PULSE was killed while AutoTDP had the prime cores 6-7 parked. A
 * cluster whose CPUs are all offline can't have its cpufreq policy read, so the new process loaded a cluster list
 * WITHOUT the prime — and the start-up anti-stranding net, which took "the prime" from that same list, re-onlined
 * cores 1-5 and left 6-7 offline for good (AutoTDP then "parked" 1-5). Reading the kernel's lists can't be fooled
 * that way. cpu0 is never reported: it can't be offlined and PULSE never touches it.
 */
object CpuHotplug {

    /** Root command: both kernel lists on ONE line (PServer returns only the first stdout line). */
    const val READ_CMD = "cat /sys/devices/system/cpu/possible /sys/devices/system/cpu/online 2>/dev/null | tr '\\n' ' '"

    /** Cores in [possible] but not in [online], cpu0 excluded. An unreadable list reports nothing. */
    fun offlineCores(possible: String?, online: String?): List<Int> {
        val all = parse(possible)
        val on = online?.let { parse(it) } ?: return emptyList()
        if (all.isEmpty()) return emptyList()
        return (all - on.toSet()).filter { it != 0 }
    }

    /** [READ_CMD]'s reply ("0-7 0-5 ") → the offline cores; a short or failed read reports nothing. */
    fun offlineCoresFromRead(raw: String?): List<Int> {
        val parts = raw?.trim()?.split(Regex("\\s+"))?.filter { it.isNotEmpty() }.orEmpty()
        if (parts.size < 2) return emptyList()
        return offlineCores(parts[0], parts[1])
    }

    /** How many cores a cluster's `related_cpus` names: `0 1 2 3 4 5`, as every handheld here writes it, or `0-5`. */
    fun coreCount(relatedCpus: String?): Int =
        relatedCpus.orEmpty().split(Regex("\\s+")).flatMap(::parse).distinct().size

    /** The kernel's CPU-list format: `0-7`, `0-4,7`. Malformed or absurd input parses as nothing. */
    private fun parse(raw: String?): List<Int> =
        raw.orEmpty().split(',').filter { it.isNotBlank() }.flatMap { token ->
            val t = token.trim()
            val dash = t.indexOf('-')
            if (dash > 0) {
                val from = t.substring(0, dash).toIntOrNull()
                val to = t.substring(dash + 1).toIntOrNull()
                if (from != null && to != null && from <= to && to - from < MAX_CPUS) (from..to).toList() else emptyList()
            } else {
                listOfNotNull(t.toIntOrNull())
            }
        }.distinct().sorted()

    private const val MAX_CPUS = 256
}
