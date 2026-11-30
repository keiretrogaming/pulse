package com.kei.pulse.data

import com.kei.pulse.model.CpuPolicyInfo

class CpuPolicyDetector(
    private val fileSystem: SysfsFileSystem = RealSysfsFileSystem(),
    private val privilegedReader: PrivilegedSysfsReader,
    private val policyRoot: String = "/sys/devices/system/cpu/cpufreq",
    private val gpuDetector: GpuFreqDetector? = null,
) {
    fun detectPolicies(): List<CpuPolicyInfo> {
        val cpuPolicies = fileSystem.listPolicyDirectories(policyRoot)
            .sortedBy(::policyIdOrMax)
            .mapNotNull(::parsePolicy)
            .sortedBy { it.id }
        // Append the GPU as a synthetic policy so it appears last in the UI and flows
        // through the same profile/apply pipeline. Null-safe: if no GPU node is found,
        // the app behaves exactly like upstream ClusterTune.
        val gpuPolicy = gpuDetector?.detectAsPolicy()
        return if (gpuPolicy != null) cpuPolicies + gpuPolicy else cpuPolicies
    }

    fun readCurrentMaxValues(policies: List<CpuPolicyInfo>): Map<Int, Int> {
        return policies.mapNotNull { policy ->
            val value = if (policy.isGpu) {
                gpuDetector?.readCurrentMaxKHz(policy)
            } else {
                readText(policy.scalingMaxPath)?.toIntOrNull()
            }
            value?.let { policy.id to it }
        }.toMap()
    }

    private fun parsePolicy(policyPath: String): CpuPolicyInfo? {
        val policyName = policyPath.substringAfterLast('/')
        val id = policyName.removePrefix("policy").toIntOrNull() ?: return null
        val scalingMaxPath = "$policyPath/scaling_max_freq"
        val rawSupported = parseFrequencies(readText("$policyPath/scaling_available_frequencies"))
        val cpuIds = parseCpuIds(readText("$policyPath/affected_cpus"))
            .ifEmpty { parseCpuIds(readText("$policyPath/related_cpus")) }
            .ifEmpty { listOf(id) }
        val cpuInfoMax = readText("$policyPath/cpuinfo_max_freq")?.toIntOrNull()
        val scalingMax = readText(scalingMaxPath)?.toIntOrNull()
        val timeInStateMax = readTimeInStateMax("$policyPath/stats/time_in_state")
        val minFreq = readText("$policyPath/scaling_min_freq")?.toIntOrNull()
            ?: rawSupported.firstOrNull()
            ?: 0
        val supported = rawSupported.ifEmpty {
            buildFallbackFrequencies(
                minFreq = minFreq,
                maxFreq = maxOfNotNull(cpuInfoMax, scalingMax) ?: 0,
                currentMaxFreq = scalingMax ?: cpuInfoMax ?: 0,
            )
        }
        val selectableMax = supported.lastOrNull() ?: maxOfNotNull(scalingMax, cpuInfoMax) ?: return null
        val observedMax = maxOfNotNull(cpuInfoMax, scalingMax, timeInStateMax, selectableMax) ?: selectableMax
        val currentMax = scalingMax ?: supported.lastOrNull() ?: cpuInfoMax ?: selectableMax

        return CpuPolicyInfo(
            id = id,
            policyPath = policyPath,
            scalingMaxPath = scalingMaxPath,
            currentMaxFreq = currentMax,
            selectableMaxFreq = selectableMax,
            observedMaxFreq = observedMax,
            minFreq = minFreq,
            supportedFrequencies = supported,
            cpuIds = cpuIds,
        )
    }

    internal fun parseFrequencies(raw: String?): List<Int> {
        return raw.orEmpty()
            .split(Regex("\\s+"))
            .mapNotNull { it.toIntOrNull() }
            .distinct()
            .sorted()
    }

    internal fun buildFallbackFrequencies(
        minFreq: Int,
        maxFreq: Int,
        currentMaxFreq: Int,
    ): List<Int> {
        return listOf(minFreq, currentMaxFreq, maxFreq)
            .filter { it > 0 }
            .distinct()
            .sorted()
    }

    /**
     * A cpufreq CPU list. The three supported kernels write a space-separated list (`0 1 2 3`), but the kernel's
     * own list format also allows ranges and commas (`0-3`, `0-3,6`), which used to parse as NOTHING — the
     * policy then had no CPUs (community PR #10, jbripley). Both forms are accepted; a malformed or absurd
     * range contributes nothing rather than guessing.
     */
    internal fun parseCpuIds(raw: String?): List<Int> {
        return raw.orEmpty()
            .split(Regex("[\\s,]+"))
            .filter { it.isNotBlank() }
            .flatMap { token ->
                val dash = token.indexOf('-')
                if (dash > 0) {
                    val from = token.substring(0, dash).toIntOrNull()
                    val to = token.substring(dash + 1).toIntOrNull()
                    if (from != null && to != null && from <= to && to - from < MAX_CPU_RANGE) (from..to).toList() else emptyList()
                } else {
                    listOfNotNull(token.toIntOrNull())
                }
            }
            .distinct()
            .sorted()
    }

    /** No handheld has anywhere near this many CPUs; a wider "range" is corrupt input, not a cluster. */
    private val MAX_CPU_RANGE = 256

    private fun readTimeInStateMax(path: String): Int? {
        return readText(path)
            ?.lineSequence()
            ?.mapNotNull { line ->
                line.trim()
                    .split(Regex("\\s+"))
                    .firstOrNull()
                    ?.toIntOrNull()
            }
            ?.maxOrNull()
    }

    private fun maxOfNotNull(vararg values: Int?): Int? {
        return values.filterNotNull().maxOrNull()
    }

    private fun readText(path: String): String? {
        return privilegedReader
            .readText(path)
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
    }

    private fun policyIdOrMax(policyPath: String): Int {
        return policyPath.substringAfterLast('/').removePrefix("policy").toIntOrNull() ?: Int.MAX_VALUE
    }
}
