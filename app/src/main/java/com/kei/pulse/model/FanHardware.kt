package com.kei.pulse.model

import com.kei.pulse.data.FanController
import com.kei.pulse.data.FanMode

/**
 * Where a device's fan lives and what its firmware lets PULSE do with it. Two families:
 *
 *  - **AYN / Retroid** ([AYN]): a MAX31760 behind `/sys/class/gpio5_pwm2/` (duty 0..`period`=50000, a power switch
 *    `state`), plus the vendor's fan MODES in `Settings.System fan_mode` (Silent 1 / Smart 4 / Sport 5; PULSE's Custom
 *    writes 6 = manual passthrough). Unchanged from every earlier PULSE.
 *  - **AYANEO** ([ayaneo]): a standard Linux pwm-fan (`hwmon/hwmonN/pwm1` 0–255, `fan1_input` a working RPM sensor).
 *    There is no fan-mode setting: AYANEO's own app keeps whatever fan mode the user picked there by re-writing `pwm1`
 *    every 5 s (measured on the Pocket FIT Elite, 2026-11-26). PULSE offers that as the "AYANEO" mode (PULSE hands off)
 *    and its own Custom fan, whose 120 ms re-pin catches AYANEO's 5 s writes — the same way it catches the Odin
 *    vendor's duty slams. If PULSE stops or dies, AYANEO takes the fan back within 5 s by itself.
 *
 * On a fan without vendor modes, the mode numbers PULSE uses everywhere still mean the same thing: [FanController.CUSTOM]
 * = PULSE drives the fan, [FanController.SMART] = the vendor does ([normalizeMode] folds Silent/Sport into it).
 */
data class FanHardware(
    val name: String,
    /** The fan speed node PULSE writes (0..period). */
    val dutyPath: String,
    /** The node holding the speed scale, or null when it is fixed ([fixedPeriod]). */
    val periodPath: String?,
    val fixedPeriod: Int,
    /** Fan speed readback (AYN: an unreliable tach; AYANEO: real RPM). */
    val speedPath: String,
    /** The fan's power switch (AYN `state`), or null when there is none. */
    val statePath: String?,
    /** The vendor fan-mode `Settings.System` key, or null when PULSE cannot set the vendor's modes. */
    val modeKey: String?,
    /** The modes PULSE offers on this fan. */
    val modes: List<FanMode>,
) {
    val hasVendorModes: Boolean get() = modeKey != null

    /** Run when PULSE stops driving a kernel fan: about two thirds speed. Null where the vendor takes the fan back. */
    val releaseCommand: String?
        get() = if (dutyPath.endsWith("/cur_state")) "echo $safeSpeed > $dutyPath" else null

    /**
     * With `su` the vendor's fan service may not exist (custom ROM), and then nothing takes an AYN fan back when
     * PULSE lets go. So power it on at about two thirds speed BEFORE the vendor mode write: stock firmware overrides
     * this at once, anything else keeps a safe speed. Null on fans without a power switch.
     */
    val suReleaseCommand: String?
        get() = statePath?.let { "echo 1 > $it; echo $safeSpeed > $dutyPath" }

    private val safeSpeed: Int get() = (fixedPeriod * 2 + 2) / 3

    /** A mode PULSE can actually run here: without vendor modes, everything but Custom means "the vendor's fan". */
    fun normalizeMode(mode: Int): Int =
        if (hasVendorModes || mode == FanController.CUSTOM) mode else FanController.SMART

    companion object {
        val AYN = FanHardware(
            name = "AYN gpio5_pwm2",
            dutyPath = "/sys/class/gpio5_pwm2/duty",
            periodPath = "/sys/class/gpio5_pwm2/period",
            fixedPeriod = 50_000,
            speedPath = "/sys/class/gpio5_pwm2/speed",
            statePath = "/sys/class/gpio5_pwm2/state",
            modeKey = "fan_mode",
            modes = listOf(
                FanMode(FanController.SILENT, "Silent"),
                FanMode(FanController.SMART, "Smart"),
                FanMode(FanController.SPORT, "Sport"),
                FanMode(FanController.CUSTOM, "Custom"),
            ),
        )

        const val AYANEO_HWMON_DIR = "/sys/devices/platform/soc/soc:pwm-fan/hwmon"

        fun ayaneo(hwmon: String): FanHardware = FanHardware(
            name = "AYANEO pwm-fan",
            dutyPath = "$AYANEO_HWMON_DIR/$hwmon/pwm1",
            periodPath = null,
            fixedPeriod = 255,
            speedPath = "$AYANEO_HWMON_DIR/$hwmon/fan1_input",
            statePath = null,
            modeKey = null,
            modes = listOf(FanMode(FanController.SMART, "AYANEO"), FanMode(FanController.CUSTOM, "Custom")),
        )

        /** Prints `gpio` for the AYN node, else `<dir> <max_state>` of the kernel's pwm-fan cooling device. */
        const val DISCOVER_CMD = "if [ -e /sys/class/gpio5_pwm2/duty ]; then echo gpio; else " +
            "for d in /sys/class/thermal/cooling_device*; do " +
            "[ \"\$(cat \$d/type)\" = pwm-fan ] && echo \"\$d \$(cat \$d/max_state)\" && break; done; fi"

        /**
         * A custom ROM's fan: the kernel's pwm-fan cooling device (`cur_state` 0..`max_state`, no RPM, no vendor
         * modes). The kernel's thermal control is left enabled; PULSE only re-pins its own value.
         */
        fun coolingDevice(dir: String, maxState: Int): FanHardware = FanHardware(
            name = "kernel pwm-fan",
            dutyPath = "$dir/cur_state",
            periodPath = null,
            fixedPeriod = maxState,
            speedPath = "/dev/null",
            statePath = null,
            modeKey = null,
            modes = listOf(FanMode(FanController.SMART, "System"), FanMode(FanController.CUSTOM, "Custom")),
        )

        /** Read [DISCOVER_CMD]'s reply; anything unrecognised means the AYN layout. */
        fun fromDiscovery(reply: String?): FanHardware {
            val parts = reply?.trim()?.split(' ').orEmpty()
            val dir = parts.getOrNull(0)?.takeIf { it.startsWith("/sys/class/thermal/cooling_device") }
            val max = parts.getOrNull(1)?.toIntOrNull()?.takeIf { it > 0 }
            return if (dir != null && max != null) coolingDevice(dir, max) else AYN
        }

        /** AYANEO hardware gets its pwm-fan (the listed hwmon dir, else hwmon0); everything else, unknown included, AYN. */
        fun resolve(manufacturer: String?, hwmonDirs: List<String>?): FanHardware =
            if (manufacturer?.trim()?.equals("AYANEO", ignoreCase = true) == true) {
                ayaneo(hwmonDirs.orEmpty().filter { it.startsWith("hwmon") }.minOrNull() ?: "hwmon0")
            } else {
                AYN
            }

        @Volatile private var discovered: FanHardware? = null

        private val firmware: FanHardware by lazy {
            runCatching {
                resolve(android.os.Build.MANUFACTURER, java.io.File(AYANEO_HWMON_DIR).list()?.toList())
            }.getOrDefault(AYN)
        }

        /** This device's fan. JVM unit tests (no Build values) get [AYN]. */
        val current: FanHardware get() = discovered ?: firmware

        /**
         * With `su` only (custom ROMs): look for the fan as root, since apps cannot read the thermal nodes. Blocks,
         * so call it off the main thread. A failed call is retried next time.
         */
        @Synchronized
        fun discover() {
            if (discovered != null || firmware != AYN) return
            if (!com.kei.pulse.root.RootExec().usingSu) return
            com.kei.pulse.root.RootSupport.runRootCommandResult(DISCOVER_CMD)
                .onSuccess { discovered = fromDiscovery(it) }
        }
    }
}
