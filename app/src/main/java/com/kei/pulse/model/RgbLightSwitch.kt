package com.kei.pulse.model

/**
 * The system's joystick-light on/off switch (`joystick_light_enabled`, "left,right" as 0/1, e.g. "1,1") and what
 * PULSE does with it. PULSE used to only recolour the lights, so picking Battery with the switch off ("0,0" on the
 * Odin 3, 2026-11-26) left them dark. Now:
 *
 * - [onPick]: the user picked Battery, Heat or Manual in PULSE → both sticks on. Once, at the pick: PULSE never
 *   re-forces it, so the system tile still turns the lights off.
 * - [onOff]: the user picked Off → the switch goes back to how it was before PULSE turned it on, unless the user
 *   has changed it since (then it is already as they want it).
 *
 * A value in any other shape (absent key, another vendor's format) is never touched. Pure; RgbController reads and
 * writes the key.
 */
object RgbLightSwitch {
    const val ON = "1,1"

    private val PAIR = Regex("^[01],[01]$")

    /** The value to write when a lit mode is picked, or null for nothing (already on, or a value PULSE doesn't know). */
    fun onPick(current: String?): String? {
        val v = current?.trim() ?: return null
        if (!PAIR.matches(v)) return null
        return if (v == ON) null else ON
    }

    /**
     * The value to write when Off is picked, or null for nothing. [pulseSet] is what PULSE wrote at the pick (null if
     * it never turned them on); [original] the switch before that.
     */
    fun onOff(current: String?, pulseSet: String?, original: String?): String? {
        if (pulseSet == null || original == null) return null
        if (current?.trim() != pulseSet) return null // changed since (system tile): leave it
        if (!PAIR.matches(original) || original == pulseSet) return null
        return original
    }
}
