package com.kei.pulse.model

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

/**
 * AYANEO's own performance modes, read from the file its Settings app and game panel keep them in (2026-12-04, Pocket FIT
 * Elite fw 01.00_20260409, found while researching the community app Pocket Nuts): `/data/system/aya/
 * aya_performance_mode_<date>.conf`, one JSON line — `currentMode` plus, per mode, the CPU scheduler (a governor swap), a
 * max frequency per CPU, the GPU max (and whether it is fixed) and the fan mode. AYANEO re-applies the current mode at every
 * boot and on each mode-button press.
 *
 * Why PULSE reads it: between games the device belongs to AYANEO's mode, not to "uncapped". The game-exit hand-back used to
 * write full clocks and lock them read-only (444) — which even root cannot write through on sysfs (checked live) — so
 * AYANEO's own mode could no longer cap the CPU: Streaming's 1996/3072 MHz were gone while its performance governor and its
 * 734 MHz GPU cap stayed, a state nobody chose. Pure + test-pinned; the root read lives in PerformanceRepository.
 */
object AyaneoModes {

    /** Prints the newest mode file as one line (root: the folder is system-only). Other firmwares name it differently. */
    const val READ_COMMAND = "cat \"\$(ls -t /data/system/aya/aya_performance_mode* 2>/dev/null | head -1)\" 2>/dev/null | tr -d '\\r\\n'"

    /** AYANEO Settings' tab order — for logs and the UI only. */
    private val NAMES = listOf("Eco", "Balanced", "Streaming", "Gaming", "Max")

    /** The kernel governors AYANEO's Balanced scheduler stands for: schedutil on the Pocket FIT Elite (2026-11-30). */
    private val BALANCED_GOVERNORS = listOf("schedutil", "walt")

    /** One AYANEO mode: [scheduler] POWER_SAVING / BALANCED / HIGH_PERFORMANCE, [cpuMaxKhz] cpu id -> kHz. */
    data class Mode(
        val index: Int,
        val scheduler: String?,
        val cpuMaxKhz: Map<Int, Int>,
        val gpuMaxHz: Long?,
        val gpuFixed: Boolean,
    ) {
        val name: String get() = NAMES.getOrNull(index) ?: "mode $index"
    }

    /** The CURRENT mode in the file's text, or null for anything else (unreadable, another shape, no such mode). */
    fun parse(text: String?): Mode? = runCatching {
        val root = Json.parseToJsonElement(text?.trim().orEmpty()).jsonObject
        val current = root["currentMode"]?.jsonPrimitive?.intOrNull ?: return null
        val config = root["modeConfigurations"]?.jsonObject?.get(current.toString())?.jsonObject ?: return null
        val cpu = config["cpuFrequencies"]?.jsonArray.orEmpty().mapNotNull { e ->
            val o = e.jsonObject
            val id = o["cpuId"]?.jsonPrimitive?.intOrNull ?: return@mapNotNull null
            val khz = o["selectedFrequency"]?.jsonPrimitive?.intOrNull?.takeIf { it > 0 } ?: return@mapNotNull null
            id to khz
        }.toMap()
        val gpu = config["gpuFrequency"]?.jsonObject
        Mode(
            index = current,
            scheduler = config["cpuSchedulerMode"]?.jsonPrimitive?.contentOrNull,
            cpuMaxKhz = cpu,
            gpuMaxHz = gpu?.get("maxFrequency")?.jsonPrimitive?.longOrNull,
            gpuFixed = gpu?.get("isFixed")?.jsonPrimitive?.booleanOrNull == true,
        )
    }.getOrNull()

    /**
     * Each CPU cluster's cap under [mode]: its cores' frequency, snapped down to a step the cluster offers and never above
     * its top. Null when the mode leaves a cluster out — a half hand-back would leave that cluster as PULSE set it.
     */
    fun cpuCaps(mode: Mode, policies: List<CpuPolicyInfo>): Map<Int, Int>? {
        val cpu = policies.filterNot { it.isGpu }
        if (cpu.isEmpty()) return null
        return cpu.associate { p ->
            val want = p.cpuIds.mapNotNull { mode.cpuMaxKhz[it] }.maxOrNull() ?: return null
            val step = p.supportedFrequencies.filter { it <= want }.maxOrNull() ?: want
            p.id to step.coerceAtMost(p.selectableMaxFreq)
        }
    }

    /**
     * The governor [mode]'s scheduler stands for (the names AYANEO's apps write). No mode names walt, so a walt found on the
     * device is PULSE's own ([DeviceProfile.waltBetweenGames]) and never what Balanced hands back. Null = unknown, or not
     * offered by the kernel ([available] empty = unknown, accepted): keep what was captured.
     */
    fun governor(mode: Mode, available: List<String>): String? {
        val want = when (mode.scheduler) {
            "HIGH_PERFORMANCE" -> "performance"
            "POWER_SAVING" -> "powersave"
            "BALANCED" -> BALANCED_GOVERNORS.firstOrNull { available.isEmpty() || it in available }
            else -> null
        }
        return want?.takeIf { available.isEmpty() || it in available }
    }

    /**
     * The game-exit [snapshot] handed back to AYANEO's [mode] instead of PULSE's capture: the CPU caps and the governor are
     * the mode's; the GPU entry (PULSE's own power-level node, which AYANEO does not use) and everything else stay as
     * captured. Null when the mode cannot cover every CPU cluster — the caller restores the capture as before.
     */
    fun handBack(snapshot: PerAppRestoreState, mode: Mode, policies: List<CpuPolicyInfo>, available: List<String>): PerAppRestoreState? {
        val caps = cpuCaps(mode, policies) ?: return null
        val gpu = snapshot.values.filterKeys { it == CpuPolicyInfo.GPU_POLICY_ID }
        return snapshot.copy(values = caps + gpu, governor = governor(mode, available) ?: snapshot.governor)
    }

    /**
     * AYANEO's GPU limit in MHz (`devfreq/max_freq`, which its modes set — PULSE's power-level cap cannot lift it) when it is
     * below PULSE's own [pulseCapMhz]; null when it is not what limits the GPU.
     */
    fun gpuLimitMhz(devfreqMaxHz: Long?, pulseCapMhz: Int): Int? {
        val mhz = devfreqMaxHz?.takeIf { it > 0 }?.let { (it / 1_000_000L).toInt() } ?: return null
        return mhz.takeIf { it < pulseCapMhz * 0.985f }
    }
}
