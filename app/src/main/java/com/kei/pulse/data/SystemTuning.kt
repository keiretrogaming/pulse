package com.kei.pulse.data

import android.content.Context
import android.hardware.display.DisplayManager
import android.view.Display
import com.kei.pulse.model.BatteryMath
import com.kei.pulse.model.CpuPolicyInfo
import com.kei.pulse.model.DeviceProfiles
import com.kei.pulse.model.RefreshRatePlan
import com.kei.pulse.root.RootSupport
import kotlin.math.pow
import kotlin.math.roundToInt

private fun cat(path: String): String? {
    val escaped = path.replace("'", "'\\''")
    return RootSupport.runRootCommand("cat '$escaped' 2>/dev/null")?.trim()?.takeIf { it.isNotEmpty() }
}

/** Battery reads shared by the per-app draw tracker (outside the HUD's TelemetryReader). */
object BatteryReader {
    /** Live system draw in watts and whether the battery is actually discharging. */
    fun drawSnapshot(): Pair<Float?, Boolean> {
        val status = cat("/sys/class/power_supply/battery/status")
        val ua = cat("/sys/class/power_supply/battery/current_now")?.toLongOrNull()
        val uv = cat("/sys/class/power_supply/battery/voltage_now")?.toLongOrNull()
        return BatteryMath.watts(ua, uv) to BatteryMath.isDischarging(status)
    }

    /** Full-battery energy in Wh, read from the battery chip ([BatteryMath.capacityWh]). */
    fun capacityWh(): Float? = BatteryMath.capacityWh(
        energyFullUwh = cat("/sys/class/power_supply/battery/energy_full")?.toLongOrNull(),
        chargeFullUah = cat("/sys/class/power_supply/battery/charge_full")?.toLongOrNull(),
        ratedUah = cat("/sys/class/power_supply/battery/charge_full_design")?.toLongOrNull(),
    )
}

/** Per-cluster CPU governor control. Reversible (set back to Balanced). */
open class GovernorController {
    fun readGovernor(policy: CpuPolicyInfo): String? = cat("${policy.policyPath}/scaling_governor")

    fun availableGovernors(policy: CpuPolicyInfo): List<String> =
        cat("${policy.policyPath}/scaling_available_governors")
            ?.split(Regex("\\s+"))?.filter { it.isNotBlank() } ?: emptyList()

    /** Writes a raw kernel governor name to every CPU policy (used to restore a captured governor). */
    fun setGovernorRaw(policies: List<CpuPolicyInfo>, governor: String): Boolean {
        if (policies.none { !it.isGpu } || governor.isBlank()) return false
        RootSupport.runRootStatements(governorStatements(policies, governor))
        return true
    }

    /** Applies the first supported candidate of [option] to every CPU policy; returns it. */
    open fun setGovernor(policies: List<CpuPolicyInfo>, option: GovernorOption): String? {
        val cpu = policies.filterNot { it.isGpu }
        if (cpu.isEmpty()) return null
        val avail = availableGovernors(cpu.first())
        val chosen = option.candidates.firstOrNull { c -> avail.any { it.equals(c, true) } }
            ?: option.candidates.first()
        RootSupport.runRootStatements(governorStatements(policies, chosen))
        return chosen
    }

    companion object {
        /**
         * Set [governor] on EVERY CPU policy. Sent packed ([RootSupport.runRootStatements]): as one joined inline
         * command only policy 0 ever changed (PServer runs ~the first 256 bytes — 2026-11-14).
         */
        fun governorStatements(policies: List<CpuPolicyInfo>, governor: String): List<String> =
            policies.filterNot { it.isGpu }.flatMap { p ->
                val path = "${p.policyPath}/scaling_governor"
                listOf("chmod 666 $path", "echo $governor > $path", "chmod 644 $path")
            }

        // Each option lists candidate kernel governors in preference order. "walt" is the
        // Odin 3 stock balanced scaler, so it maps to Balanced (schedutil as fallback).
        val OPTIONS = listOf(
            GovernorOption("Performance", listOf("performance")),
            GovernorOption("Balanced", listOf("walt", "schedutil", "sched_pixel")),
            GovernorOption("Power Save", listOf("powersave")),
        )

        /** Which option a live governor name belongs to (so the right chip highlights). */
        fun optionForGovernor(governor: String?): GovernorOption? {
            if (governor.isNullOrBlank()) return null
            return OPTIONS.firstOrNull { o -> o.candidates.any { it.equals(governor, true) } }
        }
    }
}

data class GovernorOption(val label: String, val candidates: List<String>)

/**
 * Display refresh-rate control. Reversible. Two write mechanisms, decided once at construction (the Thor
 * Screen-2 fix, 1.19.7):
 *  - **single INTERNAL display** (Odin 3 / RP6 — including while docked to an external TV, which is
 *    TYPE_EXTERNAL and must NOT flip the detection): the proven global `peak/min_refresh_rate` settings
 *    write, byte-identical to every prior release;
 *  - **DUAL internal displays** (the AYN Thor's main panel + "Screen-2"): ANY global-settings change makes
 *    the vendor framework recompute BOTH displays' policies and request a mode id that doesn't exist on
 *    Screen-2 (`E/DisplayDevice: … invalid mode 0|1` — the panel freezes, and a later suspend/resume can
 *    wedge both panels until reboot; killed the bottom screen twice in testing). These devices are
 *    **never-touch**: every write is the per-display `cmd display set-user-preferred-display-mode
 *    <w> <h> <hz> 0` REQUEST (pins the MAIN panel only, can never recompute Screen-2), and the globals
 *    stay vendor-QS-tile-owned — except [migrateLegacyGlobals], a ONE-TIME cleanup of pre-1.19.7 PULSE
 *    residue (a stale `min_refresh_rate=120` outvotes everything and pins the panel at 120).
 * The command choice is the pure, tested [RefreshRatePlan]; main-panel geometry comes from the platform
 * `Display.getMode()` API (no shell parsing). A null [context] (unit tests / legacy construction) behaves
 * as single-display.
 */
class RefreshRateController(
    context: Context? = null,
    /** The root call [setRate] writes through. A parameter only so a test can make it fail; the app uses the default. */
    private val root: (String) -> Result<String?> = RootSupport::runRootCommandResult,
) {
    private val displayManager =
        context?.applicationContext?.getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager

    /**
     * True only for a device with a SECOND BUILT-IN panel (the Thor) — never for a docked external TV.
     * `Display.getType()`/TYPE_INTERNAL are hidden API (compile-probed), so two PUBLIC prongs stand in:
     * the vendor's second-panel display name ("Screen-2" — a TV reports its EDID model name instead), or
     * the known dual-screen product model ([DeviceProfiles.hasDualInternalDisplays]).
     *
     * The MODEL prong stands on its own (2026-11-14 audit): this is computed once per process, and a Thor
     * whose bottom screen was OFF at that moment (Screen-2 not attached) used to read single-panel for the
     * whole process — every refresh write then went to the GLOBAL settings, the exact Screen-2 freeze
     * trigger. The Thor's second panel is built in, and the per-display write it gets instead targets
     * display 0 only, so it is correct with Screen-2 on or off. The NAME prong still needs the second display
     * attached, so a docked TV can't reroute a single-panel device.
     */
    private val dualInternalDisplay: Boolean by lazy {
        if (DeviceProfiles.hasDualInternalDisplays(android.os.Build.MODEL)) return@lazy true
        val displays = displayManager?.displays ?: return@lazy false
        displays.size >= 2 && displays.any { it.name == SECOND_PANEL_NAME }
    }

    /**
     * The Retroid Pocket Duo Lite Plus: both built-in screens are fixed at 60 Hz and left to Android, so PULSE writes no
     * refresh setting there at all (a global write's effect on its second screen is unproven; there is nothing to gain).
     */
    private val systemManagedPanels: Boolean by lazy { DeviceProfiles.isDuoLitePlus(android.os.Build.MODEL) }

    /**
     * A second built-in screen (the Thor, the Duo Lite Plus): the foreground and fps readers ignore what that screen shows.
     * Unlike [isDualInternal], this says nothing about HOW refresh is written.
     */
    val hasSecondScreen: Boolean get() = dualInternalDisplay || systemManagedPanels

    private fun mainMode(): Display.Mode? =
        runCatching { displayManager?.getDisplay(Display.DEFAULT_DISPLAY)?.mode }.getOrNull()

    /**
     * The MAIN panel's real refresh modes (public `Display.supportedModes` — a READ, never a write, so it
     * is safe on the dual-internal Thor too). This is the authority behind
     * [com.kei.pulse.model.FpsEnforcementPlan]'s divisor law: the fps targets PULSE may offer are
     * `panelMax ÷ n`, so they must come from the hardware rather than a hand-written table — the RP6
     * reports exactly `{60, 120}` while this project's table claimed it had a 90 Hz mode for months.
     * Empty when unreadable (no context / no DisplayManager); callers fall back to the profile table.
     * A panel's mode list is fixed, so the result is memoized — but only when non-empty, so an early
     * unreadable call can never freeze the device into its conservative fallback for the whole process.
     */
    fun panelRatesLive(): List<Int> {
        cachedPanelRates?.let { return it }
        val rates = runCatching {
            displayManager?.getDisplay(Display.DEFAULT_DISPLAY)?.supportedModes
                ?.map { it.refreshRate.roundToInt() }
                ?.filter { it > 0 }
                ?.distinct()
                ?.sorted()
                .orEmpty()
        }.getOrDefault(emptyList())
        if (rates.isNotEmpty()) cachedPanelRates = rates
        return rates
    }

    @Volatile
    private var cachedPanelRates: List<Int>? = null

    /**
     * The ceiling the vendor QS tile currently allows, on a dual-internal device. **A READ of the globals,
     * which was never the Screen-2 hazard — only WRITING them recomputes the second panel's policy.**
     *
     * Taken as `max(tile global, live main-panel mode)`: a per-display preferred-mode request can pin the
     * panel BELOW the tile but never above it, so whichever is higher is the true ceiling. Null when
     * neither can be read — callers then assume [RefreshRatePlan.DUAL_INTERNAL_SAFE_HZ].
     *
     * **[allowRootRead] = false is for the MAIN THREAD.** PServer's `transact` blocks with NO timeout, so a
     * root call during ViewModel construction is an ANR waiting for the day PServer is slow. Without it the
     * ceiling comes from the live panel mode alone (the public Display API, no shell) — which can READ LOW,
     * because Android drops the refresh rate for static content, so a Thor idling on a menu may report 60
     * while its tile allows 120. That errs NARROW (a conservative grid), never wide, and callers that need
     * the true ceiling re-read it off the main thread.
     */
    fun readTileCeilingHz(allowRootRead: Boolean = true): Int? {
        val tile = if (allowRootRead) {
            RootSupport.runRootCommand("settings get system peak_refresh_rate")
                ?.trim()?.toFloatOrNull()?.roundToInt()?.takeIf { it > 0 }
        } else {
            null
        }
        val live = mainMode()?.refreshRate?.roundToInt()?.takeIf { it > 0 }
        return listOfNotNull(tile, live).maxOrNull()
    }

    /**
     * The panel rates AutoTDP may actually reach — [panelRatesLive] narrowed by the vendor tile on a
     * dual-internal device (see [RefreshRatePlan.effectiveRates]). This, not the raw supported-mode list,
     * is what the fps-target grid must derive from: on the Thor a mode above the tile is unreachable, so
     * offering a target that needs one would be a chip that lies.
     *
     * Pass [allowRootRead] = false when calling from the main thread (see [readTileCeilingHz]). Single-panel
     * devices never take the root path at all, so the flag is a no-op there.
     */
    fun effectivePanelRates(allowRootRead: Boolean = true): List<Int> = RefreshRatePlan.effectiveRates(
        panelRatesLive(),
        dualInternalDisplay,
        if (dualInternalDisplay) readTileCeilingHz(allowRootRead) else null,
    )

    /** True for the Thor's dual-built-in-panel topology — the Thor-only gates (the AutoTDP 60-only clamp)
     *  key off THIS, never the SoC (`QCS8550` can't tell the Thor from the RP6). */
    val isDualInternal: Boolean get() = dualInternalDisplay

    /**
     * Single-panel only: true when `peak_refresh_rate` has never been set (the shell prints `null`, which the root layer
     * already turns into a null reply — comparing with "null" could never match). A FAILED read is NOT "unset" — it
     * returns false, so PULSE never deletes a setting it simply couldn't read.
     */
    fun peakSettingUnset(): Boolean {
        if (dualInternalDisplay) return false
        val read = root("settings get system peak_refresh_rate")
        val value = read.getOrNull()?.trim()
        return read.isSuccess && (value.isNullOrEmpty() || value == "null")
    }

    /**
     * Put a CAPTURED rate back (single-panel): [RefreshRatePlan.UNSET_HZ] deletes PULSE's write (the setting
     * had never been set), and a rate an older build saved that the panel can't do (1.19.6 offered 90 Hz)
     * is snapped onto a real mode first — never written as-is.
     */
    fun restoreCaptured(hz: Int) {
        if (dualInternalDisplay) return // dual-internal hands back by CLEARING the preference, never a rate
        if (systemManagedPanels) return // Android owns both panels there: PULSE never wrote a rate to hand back
        if (hz == RefreshRatePlan.UNSET_HZ) {
            RootSupport.runRootCommand(RefreshRatePlan.UNSET_COMMAND)
            com.kei.pulse.data.PulseLog.i("PulseRefresh", "restore — refresh setting was never set; PULSE's write deleted")
            return
        }
        setRate(RefreshRatePlan.snapSaved(hz, panelRatesLive()) ?: hz)
    }

    fun setRate(hz: Int): Boolean {
        if (systemManagedPanels) {
            // Nothing is written; the rate is "set" only if the fixed panel already runs at it.
            val fixed = hz in panelRatesLive()
            com.kei.pulse.data.PulseLog.d("PulseRefresh", "setRate($hz) skipped — Android manages both screens here (fixed=$fixed)")
            return fixed
        }
        val mode = if (dualInternalDisplay) mainMode() else null
        val cmd = RefreshRatePlan.setRateCommand(
            dualInternalDisplay,
            mode?.physicalWidth,
            mode?.physicalHeight,
            hz,
        )
        if (cmd == null) {
            // Dual-internal with unreadable panel geometry — the legacy global write is the
            // Screen-2-unsafe one, so skip entirely (self-heals on the next successful read).
            com.kei.pulse.data.PulseLog.w("PulseRefresh", "setRate($hz) skipped — main-panel mode unreadable on dual-display device")
            return false
        }
        // The real outcome: 2.0.5 returned true even when the write failed, so the screen showed a rate the panel
        // didn't have (2026-12-21 review).
        val ok = root(cmd).isSuccess
        // Durable: which path applied the rate. The branch IS the safety story — "preferred-mode" never touches
        // the Screen-2-unsafe globals; "legacy-globals" is single-panel only. A pulled log must show this.
        val path = if (dualInternalDisplay) "preferred-mode (main panel only)" else "legacy globals"
        if (ok) {
            com.kei.pulse.data.PulseLog.i("PulseRefresh", "setRate($hz) via $path")
        } else {
            com.kei.pulse.data.PulseLog.w("PulseRefresh", "setRate($hz) via $path FAILED — the root write didn't go through")
        }
        return ok
    }

    /**
     * Hand the panel back at the end of a tuning session, dual-internal only: CLEAR the per-display
     * preference so the vendor QS tile owns the panel again between games. A no-op elsewhere — single-panel
     * devices restore their captured rate through [setRate], because PULSE owns their globals and there is
     * nothing to hand back to.
     *
     * This exists because AutoTDP now pins the Thor's panel to its (tile-bounded) max for the duration of a
     * session. Re-pinning the captured rate on exit would leave a permanent PULSE-owned mode behind on the
     * one device whose globals we deliberately never touch; clearing keeps our footprint session-scoped.
     * Verified on the Thor 2026-07-24: `clear-user-preferred-display-mode 0` left both panels healthy with
     * zero invalid-mode errors.
     */
    fun releaseSessionRefresh() {
        val clear = RefreshRatePlan.clearCommand(dualInternalDisplay) ?: return
        RootSupport.runRootCommand(clear)
        com.kei.pulse.data.PulseLog.i("PulseRefresh", "session end — cleared display-0 preference (vendor tile owns the panel)")
    }

    /**
     * ONE-TIME cleanup of the global peak/min residue pre-1.19.7 builds left on a dual-internal device
     * (no-op elsewhere). The CALLER gates this on the persisted done-flag — running it more than once per
     * install would re-roll the Screen-2 recompute dice for a user who has since set the vendor tile.
     */
    fun migrateLegacyGlobals() {
        RefreshRatePlan.migrationCommand(dualInternalDisplay)?.let { RootSupport.runRootCommand(it) }
    }

    /** Current peak rate: dual-internal reads the LIVE main-panel mode (no shell at all); else the setting. */
    fun readPeak(): Int? =
        if (dualInternalDisplay) {
            mainMode()?.refreshRate?.roundToInt()
        } else {
            RootSupport.runRootCommand("settings get system peak_refresh_rate")?.trim()?.toFloatOrNull()?.toInt()
        }

    /**
     * Stock hand-back (master off): dual-internal CLEARS the display-0 preference only (the globals are
     * vendor-tile-owned and PULSE never wrote them); single-display restores the captured [capturedHz]
     * via the legacy write (unchanged).
     */
    fun restoreStock(capturedHz: Int?) {
        val clear = RefreshRatePlan.clearCommand(dualInternalDisplay)
        when {
            clear != null -> {
                RootSupport.runRootCommand(clear)
                com.kei.pulse.data.PulseLog.i("PulseRefresh", "restoreStock — cleared display-0 preference (dual-internal)")
            }
            capturedHz != null -> {
                com.kei.pulse.data.PulseLog.i("PulseRefresh", "restoreStock — restoring captured ${capturedHz}Hz (single-panel)")
                restoreCaptured(capturedHz) // UNSET deletes; a stale 90 snaps; emits its own line too
            }
            else -> com.kei.pulse.data.PulseLog.d("PulseRefresh", "restoreStock — nothing to restore")
        }
    }

    companion object {
        /** The AYN vendor's name for the built-in second panel (captured from the Thor's DisplayDeviceInfo). */
        private const val SECOND_PANEL_NAME = "Screen-2"
    }
}

/**
 * GPU minimum-frequency floor via kgsl `min_pwrlevel`. Pairs with the max cap to pin the
 * GPU into a band. A higher index = slower clock, so the floor's index is >= the ceiling's,
 * which the kernel requires. Passing the slowest level clears the floor.
 */
class GpuFloorController {
    /** Live `min_pwrlevel` index (0 = fastest) — the readback that proves a pin actually stuck. */
    fun readMinLevel(kgslRoot: String): Int? =
        RootSupport.runRootCommand("cat $kgslRoot/min_pwrlevel")?.trim()?.toIntOrNull()

    fun setFloorLevel(kgslRoot: String, floorLevel: Int): Boolean {
        val path = "$kgslRoot/min_pwrlevel"
        RootSupport.runRootCommand("chmod 666 $path; echo $floorLevel > $path; chmod 444 $path")
        return true
    }

    /**
     * Pins the GPU to its current ceiling by setting BOTH min_pwrlevel and max_pwrlevel to the
     * live max_pwrlevel. Returns the read-back min_pwrlevel so the caller can confirm it stuck.
     */
    fun lockToCurrentCap(kgslRoot: String): Int? {
        val maxP = "$kgslRoot/max_pwrlevel"
        val minP = "$kgslRoot/min_pwrlevel"
        val level = RootSupport.runRootCommand("cat $maxP")?.trim()?.toIntOrNull() ?: return null
        RootSupport.runRootStatements(lockStatements(kgslRoot, level))
        return RootSupport.runRootCommand("cat $minP")?.trim()?.toIntOrNull()
    }

    companion object {
        /** Pin both GPU bounds to [level] and lock them read-only (the old joined command left min 666). */
        fun lockStatements(kgslRoot: String, level: Int): List<String> {
            val maxP = "$kgslRoot/max_pwrlevel"
            val minP = "$kgslRoot/min_pwrlevel"
            return listOf(
                "chmod 666 $maxP", "chmod 666 $minP",
                "echo $level > $maxP", "echo $level > $minP",
                "chmod 444 $maxP", "chmod 444 $minP",
            )
        }
    }
}

/** Snapshot of live device telemetry for the HUD. Nulls render as "—". */
data class TelemetrySnapshot(
    val cpuClocksMhz: Map<Int, Int> = emptyMap(),
    /** All-core CPU load, capacity-weighted: busy time × current/boost-max clock per core. */
    val cpuLoadPercent: Int? = null,
    /** Per-logical-core busy %, ordered by core id — for the overlay's per-core histogram. */
    val cpuCoreLoadsPercent: List<Int> = emptyList(),
    /**
     * Aggregate CPU iowait % (time blocked on disk I/O). Logged as a diagnostic only — on this platform it
     * reads ~0 even under heavy loads (per-core iowait is unreliable on Android, and emulator loads are
     * container/GPU/network-bound, not disk-bound), so parking gates on continuous-render instead.
     */
    val cpuIowaitPercent: Int? = null,
    val gpuMhz: Int? = null,
    /**
     * The GPU's live ceiling (MHz) read back from `max_pwrlevel` — the fastest the GPU is ALLOWED to run
     * right now. Diagnostic for the media GPU-pin (Batch 4): if PULSE caps the GPU low but this reads back
     * near the top, the vendor daemon has reverted `max_pwrlevel` to level 0.
     */
    val gpuCeilingMhz: Int? = null,
    /** Raw `max_pwrlevel`/`min_pwrlevel` indices (fastest = 0) the device currently holds — daemon-revert proof. */
    val gpuMaxLevel: Int? = null,
    val gpuMinLevel: Int? = null,
    /** Raw kgsl busy %, relative to the CURRENT clock — used for the calibration gate. */
    val gpuBusyPercent: Int? = null,
    /** Busy % weighted by current/max clock — utilisation of full GPU capacity, for display. */
    val gpuLoadPercent: Int? = null,
    val batteryPercent: Int? = null,
    val cpuTempC: Int? = null,
    val gpuTempC: Int? = null,
    val batteryDrawMa: Int? = null,
    val batteryDrawW: Float? = null,
    /** False while charging/full — current_now then reads charger current, not system draw. */
    val isDischarging: Boolean = true,
    val ramUsedMb: Int? = null,
    val ramTotalMb: Int? = null,
    val ramUsedPercent: Int? = null,
    /**
     * The GPU limit the vendor's own mode holds (`devfreq/max_freq`, Hz) — read only where the vendor keeps its own modes
     * (AYANEO: Streaming holds 734 MHz there, which PULSE's power-level cap cannot lift). Null elsewhere.
     */
    val gpuVendorMaxHz: Long? = null,
)

/**
 * Reads live clocks / GPU load / battery / temps / draw. Best-effort: missing nodes read null.
 *
 * Every value is read with its own single `cat`, and the thermal-zone scan is the sequential
 * loop — both verbatim from the last build verified on-device. Do NOT batch these reads into
 * combined PServer commands or "optimise" the zone scan: both were tried and silently broke
 * CPU temperature on all three target devices (PServer's combined-stdout reply format is not
 * reliable on this firmware).
 */
/**
 * Turn a PServer `/proc/stat` reply back into newline-separated per-core lines. The command collapses the
 * lines with `;` (PServer hands back only the first stdout line), so this splits on `;` AND on real
 * newlines, keeps only `cpuN …` rows, and returns null when no per-core row survived — which is how a
 * truncated or empty reply stays "unknown" instead of becoming a bogus 0 % load.
 */
internal fun normalizeProcStatReply(raw: String?): String? =
    raw?.split(';', '\n')
        ?.map { it.trim() }
        ?.filter { it.length > 3 && it.startsWith("cpu") && it[3].isDigit() }
        ?.takeIf { it.isNotEmpty() }
        ?.joinToString("\n")

/**
 * GitHub #18 ("CPU Load shows -", two reporters on Odin 3 fw 1.0.0.187 — while the maintainer's Odin on the
 * SAME firmware reads it fine, so the cause is device-specific and not what the code suggested). Rather than
 * guess again, the first time CPU load can't be computed in a process, say WHY in the durable log — which read
 * failed and what came back — so a reporter's Share-diagnostics file names the cause. Once per process: this
 * sits on the 1 s telemetry path.
 */
private val cpuLoadUnavailableReported = java.util.concurrent.atomic.AtomicBoolean(false)

private fun reportCpuLoadUnavailable(why: String) {
    if (cpuLoadUnavailableReported.compareAndSet(false, true)) {
        PulseLog.w("PulseTelemetry", "cpu load unavailable: $why")
    }
}

/**
 * [scriptDir] non-null (the watcher service) reads every node in ONE root call per tick via [TelemetryBatch]; a
 * failed or malformed batch falls back to the per-value reads for that tick. Null (the ViewModel, tests) keeps the
 * per-value reads.
 */
class TelemetryReader(
    private val scriptDir: java.io.File? = null,
    /** Also read the vendor mode's GPU limit ([TelemetrySnapshot.gpuVendorMaxHz]) — AYANEO only; off = paths unchanged. */
    private val readsVendorGpuLimit: Boolean = false,
) {
    // Resolved once: which thermal zones report CPU / GPU temperature, found via the
    // single-value reads that work reliably (the shell chokes on multi-line loops).
    private var zonesResolved = false
    private var cpuZone: String? = null
    private var gpuZone: String? = null

    // Previous /proc/stat per-core (busy, total) jiffies; CPU load needs two samples to delta.
    private var prevCoreJiffies: Map<Int, Pair<Long, Long>> = emptyMap()
    private var prevIowaitJiffies = 0L
    private var prevTotalJiffies = 0L

    /**
     * Total CPU load as "% of the max it can do": each core's busy-time fraction (from
     * /proc/stat deltas between polls) weighted by its cluster's current clock over its
     * observed boost ceiling, averaged across cores. Busy cores at half clock read ~50%,
     * not 100 — so the number honestly reflects boost headroom and user caps alike.
     * Null on the first poll (a delta needs two samples).
     */
    /**
     * Fetches just the cpu lines of /proc/stat. Never reads the whole file through PServer —
     * its reply silently fails on large outputs and the full file (intr line) can be 10KB+.
     * Tries a direct file read first (free when SELinux allows), then small PServer commands.
     */
    private fun readProcStatCpuLines(): String? {
        val direct = runCatching { java.io.File("/proc/stat").readLines() }
        direct.getOrNull()
            ?.filter { it.startsWith("cpu") }
            ?.takeIf { it.isNotEmpty() }
            ?.let { return it.joinToString("\n") }
        val directWhy = direct.exceptionOrNull()?.javaClass?.simpleName ?: "no-cpu-lines"
        // PServer returns only the FIRST stdout line on some builds, so the per-core lines are collapsed into
        // ONE line and split back out here. (This was first suspected as GitHub #18's cause, but the
        // maintainer's Odin on the same 1.0.0.187 firmware reads CPU load fine — the real cause is unknown,
        // hence the one-shot reason line below.)
        val grep = RootSupport.runRootCommand("grep '^cpu[0-9]' /proc/stat 2>/dev/null | tr '\\n' ';'")
        normalizeProcStatReply(grep)?.let { return it }
        val head = RootSupport.runRootCommand("head -n 12 /proc/stat 2>/dev/null | tr '\\n' ';'")
        normalizeProcStatReply(head)?.let { return it }
        statFailure = "direct=$directWhy grep=${describeReply(grep)} head=${describeReply(head)}"
        return null
    }

    /** Why the last `/proc/stat` read produced nothing — reported once (see [reportCpuLoadUnavailable]). */
    @Volatile private var statFailure: String = ""

    private fun describeReply(reply: String?): String =
        if (reply == null) "null" else "len=${reply.length}:'${reply.take(40).map { if (it in ' '..'~') it else '?' }.joinToString("")}'"

    /** Aggregate (capacity-weighted) CPU load, raw per-core busy% (overlay histogram), and iowait%. */
    private data class CpuLoadResult(val overall: Int?, val perCore: List<Int>, val iowaitPct: Int?)

    private fun readCpuLoad(policies: List<CpuPolicyInfo>, curMhzByPolicy: Map<Int, Int>): CpuLoadResult {
        val stat = readProcStatCpuLines() ?: run {
            reportCpuLoadUnavailable("stat-unreadable $statFailure")
            return CpuLoadResult(null, emptyList(), null)
        }
        val cores = mutableMapOf<Int, Pair<Long, Long>>()
        var iowaitSum = 0L
        var totalSum = 0L
        stat.lineSequence().forEach { line ->
            if (!line.startsWith("cpu") || line.length < 4 || !line[3].isDigit()) return@forEach
            val parts = line.trim().split(Regex("\\s+"))
            val id = parts[0].removePrefix("cpu").toIntOrNull() ?: return@forEach
            val fields = parts.drop(1).mapNotNull { it.toLongOrNull() }
            if (fields.size < 5) return@forEach
            val total = fields.sum()
            val idleAll = fields[3] + fields[4] // idle + iowait
            cores[id] = (total - idleAll) to total
            iowaitSum += fields[4]
            totalSum += total
        }
        if (cores.isEmpty()) {
            reportCpuLoadUnavailable("no-per-core-rows first='${stat.lineSequence().firstOrNull()?.take(40)}'")
            return CpuLoadResult(null, emptyList(), null)
        }
        val prev = prevCoreJiffies
        prevCoreJiffies = cores
        // Aggregate iowait% over the same window (null on the first sample, before we have a baseline).
        val prevIo = prevIowaitJiffies
        val prevTot = prevTotalJiffies
        prevIowaitJiffies = iowaitSum
        prevTotalJiffies = totalSum
        val iowaitPct = ((totalSum - prevTot).takeIf { it > 0 && prev.isNotEmpty() })
            ?.let { dTot -> (((iowaitSum - prevIo).toDouble() / dTot) * 100).toInt().coerceIn(0, 100) }
        if (prev.isEmpty()) return CpuLoadResult(null, emptyList(), null)

        var weighted = 0.0
        var counted = 0
        val perCore = mutableMapOf<Int, Int>()
        for ((id, now) in cores) {
            val before = prev[id] ?: continue
            val deltaTotal = now.second - before.second
            if (deltaTotal <= 0) continue
            val busyFrac = ((now.first - before.first).toDouble() / deltaTotal).coerceIn(0.0, 1.0)
            perCore[id] = (busyFrac * 100).toInt().coerceIn(0, 100)
            val policy = policies.firstOrNull { !it.isGpu && id in it.cpuIds }
            val clockFrac = policy?.let { p ->
                val curKhz = curMhzByPolicy[p.id]?.times(1000.0) ?: return@let null
                val maxKhz = p.observedMaxFreq.toDouble().takeIf { it > 0 } ?: return@let null
                (curKhz / maxKhz).coerceIn(0.0, 1.0)
            } ?: 1.0
            weighted += busyFrac * clockFrac
            counted++
        }
        if (counted == 0) {
            reportCpuLoadUnavailable("no-delta cores=${cores.keys.sorted()} prev=${prev.keys.sorted()}")
            return CpuLoadResult(null, emptyList(), iowaitPct)
        }
        val overall = ((weighted / counted) * 100).toInt().coerceIn(0, 100)
        return CpuLoadResult(overall, perCore.toSortedMap().values.toList(), iowaitPct)
    }

    /** Used/total RAM (MB) and used %, from /proc/meminfo. Direct read; no PServer needed. */
    private fun readRam(): Triple<Int?, Int?, Int?> {
        val lines = runCatching { java.io.File("/proc/meminfo").readLines() }.getOrNull()
            ?: return Triple(null, null, null)
        fun kb(prefix: String): Long? = lines.firstOrNull { it.startsWith(prefix) }
            ?.let { Regex("(\\d+)").find(it)?.groupValues?.get(1)?.toLongOrNull() }
        val totalKb = kb("MemTotal:") ?: return Triple(null, null, null)
        val availKb = kb("MemAvailable:") ?: return Triple(null, null, null)
        if (totalKb <= 0) return Triple(null, null, null)
        val usedKb = (totalKb - availKb).coerceAtLeast(0)
        val usedMb = (usedKb / 1024).toInt()
        val totalMb = (totalKb / 1024).toInt()
        val pct = (usedKb * 100 / totalKb).toInt().coerceIn(0, 100)
        return Triple(usedMb, totalMb, pct)
    }

    private fun resolveZones() {
        if (zonesResolved) return
        var i = 0
        while (i <= 90 && (cpuZone == null || gpuZone == null)) {
            val base = "/sys/class/thermal/thermal_zone$i"
            val type = cat("$base/type")?.lowercase()
            if (type != null) {
                if (cpuZone == null && type.contains("cpu")) cpuZone = base
                if (gpuZone == null &&
                    (type.contains("gpu") || type.contains("kgsl") || type.contains("gfx"))
                ) {
                    gpuZone = base
                }
            }
            i++
        }
        zonesResolved = true
    }

    private fun readTemp(zone: String?, get: (String) -> String? = ::cat): Int? {
        val raw = zone?.let { get("$it/temp") }?.toLongOrNull() ?: return null
        val c = (if (raw > 1000) raw / 1000 else raw).toInt()
        return c.takeIf { it in 1..150 }
    }

    /** One-shot reporting of a failed batch / its recovery, so a pulled log says which path telemetry is on. */
    @Volatile private var batchDownReported = false

    /**
     * Every node [read] needs this tick, in one list: the batch reads exactly these, so a value is either served
     * from the batch or (no batch) by its own `cat` — the parse below is identical either way.
     */
    private fun tickPaths(policies: List<CpuPolicyInfo>): List<String> = buildList {
        policies.filterNot { it.isGpu }.forEach { add("${it.policyPath}/scaling_cur_freq") }
        policies.firstOrNull { it.isGpu }?.policyPath?.let { root ->
            GPU_NODES.forEach { add("$root/$it") }
            if (readsVendorGpuLimit) add("$root/$VENDOR_GPU_LIMIT_NODE")
        }
        BATTERY_NODES.forEach { add(it) }
        cpuZone?.let { add("$it/temp") }
        gpuZone?.let { add("$it/temp") }
    }.distinct()

    /** This tick's values from ONE root call, or null (no script dir, or a failed/malformed reply). */
    private fun readBatch(paths: List<String>): Map<String, String?>? {
        val dir = scriptDir ?: return null
        val reply = RootSupport.runScriptFileResult(dir, TelemetryBatch.SCRIPT_NAME, TelemetryBatch.script(paths))
        val parsed = TelemetryBatch.parse(reply.getOrNull(), paths)
        if (parsed == null) {
            if (!batchDownReported) {
                batchDownReported = true
                val r = reply.getOrNull()
                PulseLog.w(
                    "PulseTel",
                    "batch read failed (${if (reply.isFailure) "root failure" else "reply len=${r?.length ?: -1}:" +
                        "'${r?.take(60)?.replace('\n', ' ')}'"}) - reading values one by one",
                )
            }
            return null
        }
        if (batchDownReported) {
            batchDownReported = false
            PulseLog.w("PulseTel", "batch read recovered")
        }
        return parsed
    }

    fun read(policies: List<CpuPolicyInfo>): TelemetrySnapshot {
        resolveZones() // before the batch so the temp nodes are in it (the zone scan runs once per process)
        val batch = readBatch(tickPaths(policies))
        val node: (String) -> String? = { path ->
            if (batch != null && batch.containsKey(path)) batch[path] else cat(path)
        }
        val cpu = policies.filterNot { it.isGpu }.associate { policy ->
            policy.id to ((node("${policy.policyPath}/scaling_cur_freq")?.toIntOrNull() ?: 0) / 1000)
        }.filterValues { it > 0 }
        val cpuLoad = readCpuLoad(policies, cpu)
        val ram = readRam()

        val gpuPolicy = policies.firstOrNull { it.isGpu }
        val gpuRoot = gpuPolicy?.policyPath
        val gpuMhz = gpuRoot?.let {
            (node("$it/gpuclk")?.toLongOrNull()?.takeIf { hz -> hz > 0L }
                ?: node("$it/devfreq/cur_freq")?.toLongOrNull())
                ?.let { hz -> (hz / 1_000_000L).toInt() }
        }
        // Read back the live pwrlevel bounds (fastest = 0). The ceiling MHz comes from mapping max_pwrlevel
        // through the GPU's ascending freq table — same mapping the writer uses. Diagnostic for Batch 4.
        val gpuMaxLevel = gpuRoot?.let { node("$it/max_pwrlevel")?.toIntOrNull() }
        val gpuMinLevel = gpuRoot?.let { node("$it/min_pwrlevel")?.toIntOrNull() }
        val gpuCeilingMhz = gpuPolicy?.supportedFrequencies
            ?.takeIf { it.isNotEmpty() }
            ?.let { freqs ->
                val lvl = gpuMaxLevel ?: 0
                val idx = (freqs.size - 1 - lvl).coerceIn(0, freqs.lastIndex)
                freqs[idx] / 1000 // ascending kHz → MHz
            }
        val gpuBusy = gpuRoot?.let { root ->
            node("$root/gpu_busy_percentage")?.let { Regex("(\\d+)").find(it)?.groupValues?.get(1)?.toIntOrNull() }
        }
        // kgsl busy% is relative to the current (often idle-downclocked) frequency, so it reads
        // absurdly high at idle. Weight it by clock to show utilisation of full GPU capacity.
        val gpuMaxMhz = policies.firstOrNull { it.isGpu }?.selectableMaxFreq?.div(1000)
        val gpuLoad = if (gpuBusy != null && gpuMhz != null && gpuMaxMhz != null && gpuMaxMhz > 0) {
            (gpuBusy * gpuMhz / gpuMaxMhz).coerceIn(0, 100)
        } else {
            gpuBusy
        }
        val battery = node("/sys/class/power_supply/battery/capacity")?.toIntOrNull()
        // Unknown/missing status defaults to discharging so behaviour matches pre-status builds.
        val status = node("/sys/class/power_supply/battery/status")
        val isDischarging = BatteryMath.isDischarging(status)

        val currentUa = node("/sys/class/power_supply/battery/current_now")?.toLongOrNull()
        val drawMa = BatteryMath.milliamps(currentUa)
        val voltageUv = node("/sys/class/power_supply/battery/voltage_now")?.toLongOrNull()
        val drawW = BatteryMath.watts(currentUa, voltageUv)

        return TelemetrySnapshot(
            cpuClocksMhz = cpu,
            cpuLoadPercent = cpuLoad.overall,
            cpuCoreLoadsPercent = cpuLoad.perCore,
            cpuIowaitPercent = cpuLoad.iowaitPct,
            gpuMhz = gpuMhz,
            gpuCeilingMhz = gpuCeilingMhz,
            gpuMaxLevel = gpuMaxLevel,
            gpuMinLevel = gpuMinLevel,
            gpuBusyPercent = gpuBusy,
            gpuLoadPercent = gpuLoad,
            batteryPercent = battery,
            cpuTempC = readTemp(cpuZone, node),
            gpuTempC = readTemp(gpuZone, node) ?: readTemp(gpuRoot, node),
            batteryDrawMa = drawMa,
            batteryDrawW = drawW,
            isDischarging = isDischarging,
            ramUsedMb = ram.first,
            ramTotalMb = ram.second,
            ramUsedPercent = ram.third,
            gpuVendorMaxHz = if (readsVendorGpuLimit) {
                gpuRoot?.let { node("$it/$VENDOR_GPU_LIMIT_NODE")?.toLongOrNull() }
            } else {
                null
            },
        )
    }

    private companion object {
        /** Under the GPU root: every node [read] uses (incl. the clock fallback and the kgsl temp fallback). */
        val GPU_NODES = listOf("gpuclk", "devfreq/cur_freq", "max_pwrlevel", "min_pwrlevel", "gpu_busy_percentage", "temp")

        /** The devfreq limit AYANEO's modes set (read only with [readsVendorGpuLimit]). */
        const val VENDOR_GPU_LIMIT_NODE = "devfreq/max_freq"
        val BATTERY_NODES = listOf(
            "/sys/class/power_supply/battery/capacity",
            "/sys/class/power_supply/battery/status",
            "/sys/class/power_supply/battery/current_now",
            "/sys/class/power_supply/battery/voltage_now",
        )
    }
}

/**
 * Rough estimate of peak system power draw (watts) at the *current ceilings*. Snapdragon exposes
 * no power-prediction API, so this is a heuristic: each CPU cluster contributes ∝ cores × cap^EXP
 * weighted by its clock class, the GPU a flat share, normalised so all-uncapped ≈ [DEFAULT_PEAK_W].
 * The superlinear EXP reflects voltage rising with frequency, so capping the top bins saves
 * disproportionate power. It's a directional figure, not a lab measurement — always label it "est".
 */
object PowerEstimator {
    private const val EXP = 2.2
    private const val GPU_WEIGHT = 9.0
    const val DEFAULT_PEAK_W = 20f

    /**
     * 0..1: how much of the device's full-power envelope the *current ceilings* allow (1.0 =
     * everything uncapped). Used both to scale the watt estimate and to back-calibrate the
     * nominal peak from a real measured draw at full load (nominal ≈ measuredDraw / index).
     */
    fun relativeIndex(policies: List<CpuPolicyInfo>, caps: Map<Int, Int>): Float? {
        if (policies.isEmpty()) return null
        var index = 0.0
        var maxIndex = 0.0
        for (p in policies) {
            val maxF = p.selectableMaxFreq.toDouble()
            if (maxF <= 0.0) continue
            val cap = (caps[p.id] ?: p.currentMaxFreq).toDouble().coerceIn(0.0, maxF)
            val weight = if (p.isGpu) GPU_WEIGHT else p.cpuIds.size.coerceAtLeast(1) * (maxF / 1_000_000.0)
            index += weight * (cap / maxF).pow(EXP)
            maxIndex += weight
        }
        if (maxIndex <= 0.0) return null
        return (index / maxIndex).toFloat()
    }

    fun estimatePeakWatts(
        policies: List<CpuPolicyInfo>,
        caps: Map<Int, Int>,
        nominalPeakW: Float = DEFAULT_PEAK_W,
    ): Float? = relativeIndex(policies, caps)?.let { nominalPeakW * it }
}

/** CPU minimum-frequency floor via per-policy `scaling_min_freq`. Reversible (0 = lowest OPP). */
class CpuFloorController {
    /**
     * Raise each non-prime cluster's `scaling_min` to a percentage of its max, or (on `percent <= 0`) take that floor off.
     *
     * Lock discipline — this is deliberately PRIME-EXCLUSIVE on a raise (approach A):
     *  - The PRIME cluster's `scaling_min` is owned exclusively by the cap apply path (it lowers the prime
     *    min and `chmod 444`-locks it so the vendor perflock daemon can't re-raise it and clamp the prime
     *    `scaling_max` cap back up). Writing the prime min here at writable-644 would RELEASE that 444 lock,
     *    and if the floor% exceeded the cap% it would raise the prime min above the prime cap → the kernel
     *    clamps the prime `scaling_max` back UP and the cap silently breaks. The prime can't be meaningfully
     *    frequency-floored on this SoC anyway (the HAL pins its min ~3 GHz mid-game), so we skip it entirely.
     *  - Every other cluster's floor target is clamped to `min(floorTarget, currentScalingMax)` — read live —
     *    so a floor can never raise that cluster's min above its own cap (which the kernel would otherwise
     *    reject / clamp the cap up to satisfy). We only touch each cluster's min (writable 644), never its
     *    max, so the perf cap keeps biting.
     *  - Off (`percent <= 0`) drops the clusters a floor can raise to their lowest real step ([dropStatements]), and leaves
     *    the prime's min alone here too.
     */
    fun setFloor(policies: List<CpuPolicyInfo>, percent: Int): Boolean {
        val cpu = policies.filterNot { it.isGpu }
        if (cpu.isEmpty()) return false
        if (percent <= 0) {
            dropFloor(cpu)
            return true
        }
        // Raise: skip the PRIME (its min is the cap apply's 444-locked node) and clamp the rest to <= cap.
        val statements = floorableClusters(cpu).flatMap { p ->
            // Never raise this cluster's min above its current cap (scaling_max) — that would make the
            // kernel clamp the cap back up. Live-read the cap; fall back to the requested floor if absent.
            val cap = cat("${p.policyPath}/scaling_max_freq")?.toIntOrNull()
            val target = floorTargetFor(p, percent, cap)
            val path = "${p.policyPath}/scaling_min_freq"
            listOf("chmod 666 $path", "echo $target > $path", "chmod 644 $path")
        }
        if (statements.isEmpty()) return true // only a prime cluster exists (nothing safe to floor) — no-op success
        RootSupport.runRootStatements(statements)
        return true
    }

    /** See [dropStatements]. */
    fun dropFloor(policies: List<CpuPolicyInfo>) {
        RootSupport.runRootStatements(dropStatements(policies))
    }

    companion object {
        /**
         * Take a floor PULSE raised off the clusters it raised (never the prime: its min belongs to the cap apply) — for a
         * tier picked from the tile, Quick Access or a game's profile. To the lowest real step, not [CpuPolicyInfo.minFreq]:
         * that is what the node held when PULSE started, possibly the raised floor itself. Send it ONLY when a floor was
         * set: otherwise it would erase the vendor's own in-game floor.
         */
        fun dropStatements(cpu: List<CpuPolicyInfo>): List<String> =
            floorableClusters(cpu.filterNot { it.isGpu }).flatMap { p ->
                val path = "${p.policyPath}/scaling_min_freq"
                listOf("chmod 666 $path", "echo ${p.supportedFrequencies.minOrNull() ?: p.minFreq} > $path", "chmod 644 $path")
            }

        /** The CPU clusters a raise may floor: every cluster EXCEPT the prime (highest-freq policy). */
        internal fun floorableClusters(cpu: List<CpuPolicyInfo>): List<CpuPolicyInfo> {
            val primeId = cpu.maxByOrNull { it.selectableMaxFreq }?.id
            return cpu.filter { it.id != primeId }
        }

        /**
         * The `scaling_min` a cluster's floor should be written to: the nearest supported OPP to
         * `selectableMaxFreq * percent / 100`, then clamped to `<= currentCap` so the floor can never raise
         * the min above the cluster's own `scaling_max` cap. [currentCap] null ⇒ unknown ⇒ leave unclamped.
         */
        internal fun floorTargetFor(p: CpuPolicyInfo, percent: Int, currentCap: Int?): Int {
            val t = p.selectableMaxFreq * percent / 100
            val snapped = p.supportedFrequencies.minByOrNull { kotlin.math.abs(it - t) } ?: p.minFreq
            return if (currentCap != null) minOf(snapped, currentCap) else snapped
        }
    }
}
