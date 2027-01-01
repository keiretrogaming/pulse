package com.kei.pulse.model

import kotlin.math.roundToInt

/**
 * Media volume as the percent Quick Access shows, on a device with [max] volume steps. Both directions used to round down,
 * so on the 15 steps these handhelds have, one press up (5 %) landed on the step it was already on (2026-12-21 review).
 */
object VolumeSteps {
    fun toPercent(index: Int, max: Int): Int = (index * 100f / max).roundToInt().coerceIn(0, 100)

    /** The step for [percent]. A change too small for one step still moves one, in its direction. */
    fun toIndex(percent: Int, max: Int, current: Int): Int {
        val wanted = percent.coerceIn(0, 100)
        val step = (wanted * max / 100f).roundToInt()
        val shown = toPercent(current, max)
        return when {
            step != current || wanted == shown -> step
            wanted > shown -> current + 1
            else -> current - 1
        }.coerceIn(0, max)
    }
}
