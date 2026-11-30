package com.kei.pulse.model

/**
 * A minimum Custom-fan duty set by ANDROID'S OWN thermal status (GitHub #27).
 *
 * The Custom fan's Hold-Target mode regulates the hotter of the CPU and GPU temperature to the user's target.
 * Android's thermal service judges heat from other sensors (skin, battery, board) and throttles on ITS
 * status. The two can disagree: the reporter (Odin 3, Sekiro, Hold Target 80 °C) ran the fan at a 25 %
 * median duty while Android reported status 3 (SEVERE) on every sample — vendor Smart, by contrast, ran 44 %
 * with status 0. A quiet fan that lets the OS throttle the game is the wrong trade, so once Android says the
 * device is hot, PULSE's fan can't go below a floor.
 *
 * Values are `PowerManager.THERMAL_STATUS_*` (0 NONE … 6 SHUTDOWN). Pure + tested.
 *
 * **Tuned on the Odin 3, 2026-11-12 (3DMark Wild Life Extreme stress test, user's quiet curve):** Android sat at
 * SEVERE for ~19 of 20 minutes while PULSE's fan sensor read 86–89 °C; the first values (MODERATE 40 /
 * SEVERE 60) held the fan at 60 % against the curve's ~39 % for the whole run and did NOT get Android out of
 * SEVERE — at full GPU load no fan duty can (88–94 °C even at 100 %). So, user-chosen: no floor at MODERATE
 * (Android: "UX not largely impacted"); SEVERE = 45 %, about stock Smart's duty (the #27 reporter's Smart
 * median was 44 % and kept Android at status 0 in a game) — never louder than stock, still enough for the
 * mid-load case the issue was about; CRITICAL+ = 100 % as the rare emergency. In ordinary games (soak: Dead
 * Cells, Subnautica, Wreckfest, Scourgebringer at ~62–65 °C) the status stayed 0 and the floor never fired.
 */
object ThermalFanFloor {

    const val STATUS_MODERATE = 2
    const val STATUS_SEVERE = 3
    const val STATUS_CRITICAL = 4

    /** Minimum fan duty % for an Android thermal status; 0 = no floor. */
    fun floorFor(status: Int): Int = when {
        status >= STATUS_CRITICAL -> 100
        status >= STATUS_SEVERE -> SEVERE_FLOOR_PERCENT
        else -> 0 // NONE / LIGHT / MODERATE: the user's curve or target stays in charge
    }

    /** About stock Smart's duty under the load where #27's quiet fan tipped Android into SEVERE. */
    const val SEVERE_FLOOR_PERCENT = 45

    /** The fan duty to drive: the curve/PI's wish, raised to the thermal floor when Android says it's hot. */
    fun apply(targetPercent: Int, status: Int): Int = maxOf(targetPercent, floorFor(status)).coerceAtMost(100)
}
