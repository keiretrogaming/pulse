package com.kei.pulse.model

/**
 * How PULSE drives the AYANEO Pocket FIT Elite's joystick lights: through AYANEO's OWN light settings, which its side-panel
 * app (`com.ayaneo.gamewindow`) watches (`ShareTextObserver` on `AyaShareProvider`, Settings.System `ayaneo/share/…`)
 * and applies over its serial link to the controller chip. PULSE never talks to that link itself.
 *
 * Learned on the device (2026-11-26):
 *  - `aya_rgb_mode.conf` "0" = one steady color (the mode PULSE uses); `aya_rgb_default_mode_color.conf` "R,G,B";
 *    `aya_rgb_default_mode_bright.conf` 0–100; `aya_rgb_is_open.conf` "true"/"false".
 *  - **A color change turns the lights ON**: AYANEO's app answers it by writing `is_open=true` itself. So "on" is written
 *    last, and switching off is ONLY `is_open=false`, written after the app has applied any color restore.
 *  - There is no left/right split in AYANEO's modes: both sticks share one color.
 */
object AyaneoLightPlan {
    const val PREFIX = "ayaneo/share/"
    const val KEY_OPEN = "${PREFIX}aya_rgb_is_open.conf"
    const val KEY_MODE = "${PREFIX}aya_rgb_mode.conf"
    const val KEY_COLOR = "${PREFIX}aya_rgb_default_mode_color.conf"
    const val KEY_BRIGHT = "${PREFIX}aya_rgb_default_mode_bright.conf"

    /** AYANEO's steady single-color mode. */
    const val MODE_STEADY = "0"

    /** How long AYANEO's app needs to apply a color change before an "off" can stick (it re-opens on a color change). */
    const val APPLY_SETTLE_MS = 1_500L

    /** One light state as AYANEO stores it (strings exactly as `settings get` prints them; null = key absent). */
    data class State(val open: String?, val mode: String?, val color: String?, val bright: String?) {
        fun serialize(): String = listOf(open, mode, color, bright).joinToString("|") { it ?: "null" }

        companion object {
            fun parse(text: String?): State? {
                val parts = text?.trim()?.split('|') ?: return null
                if (parts.size != 4) return null
                fun v(s: String) = s.trim().takeUnless { it.isEmpty() || it == "null" }
                return State(v(parts[0]), v(parts[1]), v(parts[2]), v(parts[3]))
            }
        }
    }

    /** One root command that prints all four values on ONE line (the root channel returns the first line only). */
    val READ_COMMAND: String = "echo \"" + listOf(KEY_OPEN, KEY_MODE, KEY_COLOR, KEY_BRIGHT)
        .joinToString("|") { "\$(settings get system $it)" } + "\""

    fun colorValue(r: Int, g: Int, b: Int): String = "${r.coerceIn(0, 255)},${g.coerceIn(0, 255)},${b.coerceIn(0, 255)}"

    /** PULSE's 0..1 brightness on AYANEO's 0–100 scale (at least 1, so a lit mode is never accidentally dark). */
    fun brightValue(level: Float): String = (level.coerceIn(0f, 1f) * 100).toInt().coerceIn(1, 100).toString()

    /** The lit state PULSE wants for a color. */
    fun lit(r: Int, g: Int, b: Int, brightness: Float): State =
        State(open = "true", mode = MODE_STEADY, color = colorValue(r, g, b), bright = brightValue(brightness))

    /**
     * A color step smaller than this (largest channel difference from what is SHOWN) is not written at all. ~4 °C of the
     * Heat ramp (blue -> orange moves ~13 per channel per °C) and ~10 % of the Battery ramp.
     */
    const val COLOR_DEADBAND = 48

    /**
     * Whether moving from [shown] to [want] is only a small color drift (same mode, on/off and brightness, every channel
     * within [COLOR_DEADBAND]). AYANEO's app re-applies the light from scratch on every color write, which shows as a
     * pulse (user, 2026-11-26: "heat flickers or pulsates" while Heat followed a 1 °C wobble every second). So the shown
     * color stays until the wanted one has moved far enough — it then steps, and compares against the NEW shown color.
     */
    fun isSmallDrift(shown: State?, want: State): Boolean {
        if (shown == null || shown.open != want.open || shown.mode != want.mode || shown.bright != want.bright) return false
        val a = shown.color?.split(',')?.mapNotNull { it.trim().toIntOrNull() } ?: return false
        val b = want.color?.split(',')?.mapNotNull { it.trim().toIntOrNull() } ?: return false
        if (a.size != 3 || b.size != 3) return false
        return (0..2).all { kotlin.math.abs(a[it] - b[it]) < COLOR_DEADBAND }
    }

    private fun put(key: String, value: String) = "settings put system $key '$value'"

    /** The writes that take the lights from [current] (null = unknown) to lit [want]: changed fields only, "on" LAST. */
    fun showWrites(current: State?, want: State): List<String> = buildList {
        if (want.mode != null && current?.mode != want.mode) add(put(KEY_MODE, want.mode))
        if (want.color != null && current?.color != want.color) add(put(KEY_COLOR, want.color))
        if (want.bright != null && current?.bright != want.bright) add(put(KEY_BRIGHT, want.bright))
        if (current?.open != "true") add(put(KEY_OPEN, "true"))
    }

    /**
     * Handing the lights back to [original]. Lights that were ON: first the mode/color/brightness (each only if it differs
     * from [current]), then, after [APPLY_SETTLE_MS] when anything was written, the switch back on. Lights that were OFF
     * (or had no switch value): ONLY the switch goes off — any mode/color/brightness write makes AYANEO switch the lights on
     * (measured 2026-11-27, a brightness-only write while off), so restoring the old color first flashed it for ~1.5 s.
     * User choice: no flash; AYANEO's own light menu keeps PULSE's last color until changed there. Returns the two batches.
     */
    fun restoreWrites(current: State?, original: State): Pair<List<String>, List<String>> {
        if (original.open != "true") {
            return emptyList<String>() to (if (current?.open != "false") listOf(put(KEY_OPEN, "false")) else emptyList())
        }
        val first = buildList {
            original.mode?.let { if (current?.mode != it) add(put(KEY_MODE, it)) }
            original.color?.let { if (current?.color != it) add(put(KEY_COLOR, it)) }
            original.bright?.let { if (current?.bright != it) add(put(KEY_BRIGHT, it)) }
        }
        val second = if (first.isNotEmpty() || current?.open != "true") listOf(put(KEY_OPEN, "true")) else emptyList()
        return first to second
    }
}
