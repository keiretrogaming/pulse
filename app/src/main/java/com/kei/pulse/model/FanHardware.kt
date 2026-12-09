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
    val invertedPwm: Boolean = false,
) {
    val hasVendorModes: Boolean get() = modeKey != null

    // The Pocket S Mini tach rises as raw pwm1 falls; 0 is full fan, 255 is off.
    fun dutyForPercent(percent: Int, period: Int): Int =
        normalizedDuty(FanCurve.percentToDuty(percent, period).toLong(), period.toLong()).toInt()

    fun normalizedDuty(duty: Long, period: Long): Long =
        if (invertedPwm) period - duty else duty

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

        /** AYANEO hardware gets its pwm-fan (the listed hwmon dir, else hwmon0); everything else, unknown included, AYN. */
        fun resolve(manufacturer: String?, hwmonDirs: List<String>?, device: String? = null): FanHardware =
            if (manufacturer?.trim()?.equals("AYANEO", ignoreCase = true) == true) {
                ayaneo(hwmonDirs.orEmpty().filter { it.startsWith("hwmon") }.minOrNull() ?: "hwmon0").copy(
                    invertedPwm = device.equals("PocketSmini", ignoreCase = true),
                )
            } else {
                AYN
            }

        /** This device's fan, decided once per process. JVM unit tests (no Build values) get [AYN]. */
        val current: FanHardware by lazy {
            runCatching {
                resolve(android.os.Build.MANUFACTURER, java.io.File(AYANEO_HWMON_DIR).list()?.toList(), android.os.Build.DEVICE)
            }.getOrDefault(AYN)
        }
    }
}
