package com.kei.pulse.model

import kotlin.math.abs

/**
 * What the battery chip's raw numbers mean (`/sys/class/power_supply/battery`). The ONE place they become watts and
 * watt-hours: the overlay, the side rail, Quick Access and the per-game average all come from here, so they can't
 * disagree. Units are the kernel's own: current µA, voltage µV, charge µAh, energy µWh. No value is ever rescaled by
 * how big it looks. AutoTDP reads these watts too, so a change here changes tuning. Pure; `BatteryMathTest` holds it.
 */
object BatteryMath {
    /** Nominal voltage of one lithium cell: turns a battery's µAh into Wh. */
    const val CELL_VOLTS = 3.85f

    /** On battery? Then current × voltage is the system's draw; else it is the charge going in. No status = on battery. */
    fun isDischarging(status: String?): Boolean = status == null || status.equals("Discharging", ignoreCase = true)

    /** |current| × voltage in watts; null when either is missing or it comes to nothing. The sign differs per device. */
    fun watts(currentUa: Long?, voltageUv: Long?): Float? {
        if (currentUa == null || voltageUv == null || voltageUv <= 0) return null
        return (abs(currentUa) / 1_000_000.0 * (voltageUv / 1_000_000.0)).toFloat().takeIf { it > 0f }
    }

    /** The current in whole mA, without its sign; null when missing or under 1 mA. */
    fun milliamps(currentUa: Long?): Int? = currentUa?.let { (abs(it) / 1000L).toInt() }?.takeIf { it > 0 }

    /**
     * The full battery in Wh: energy_full when exposed, else the size the chip has learned (charge_full) × [CELL_VOLTS],
     * never more than the battery is rated for (charge_full_design). The AYANEO's chip claims 9,681 mAh of an 8,400 mAh
     * battery, in charge units its own current sensor does not agree with (1.12x over 12 minutes, 2026-12-22), which made
     * time left read about that much too long. A rating far below the learned size is a wrong rating (some kernels give it
     * in mAh), so it is ignored.
     */
    fun capacityWh(energyFullUwh: Long?, chargeFullUah: Long?, ratedUah: Long?): Float? {
        energyFullUwh?.takeIf { it > 0 }?.let { return it / 1_000_000f }
        val learned = chargeFullUah?.takeIf { it > 0 }
        val rated = ratedUah?.takeIf { it > 0 && (learned == null || learned <= it + it / 2) }
        val uah = listOfNotNull(learned, rated).minOrNull() ?: return null
        return uah / 1_000_000f * CELL_VOLTS
    }
}
