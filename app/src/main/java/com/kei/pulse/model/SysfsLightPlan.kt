package com.kei.pulse.model

/**
 * Joystick lights on a custom ROM: the kernel's multicolor LEDs, `/sys/class/leds/<left|right>:stick:<n>/` with
 * `multi_intensity` ("R G B", the order the Retroid Pocket 6 uses) and `brightness`. Pure command building and
 * parsing; [com.kei.pulse.data.SysfsLights] runs them as root.
 */
object SysfsLightPlan {
    /** Prints `yes` when the stick LEDs exist. */
    const val PROBE_CMD = "[ -e /sys/class/leds/left:stick:0/multi_intensity ] && echo yes"

    /** One line, `path|R G B|brightness;` per LED, so the user's own colors can be put back. */
    const val SNAPSHOT_CMD = "for d in /sys/class/leds/*:stick:*; do " +
        "printf '%s|%s|%s;' \$d \"\$(cat \$d/multi_intensity)\" \"\$(cat \$d/brightness)\"; done"

    private val PATH = Regex("^/sys/class/leds/(left|right):stick:[0-9]+$")
    private val RGB = Regex("^[0-9]+ [0-9]+ [0-9]+$")

    /** Color and brightness (percent of each LED's own maximum) for all LEDs of one [side] (`left`/`right`). */
    fun setCommand(side: String, r: Int, g: Int, b: Int, percent: Int): String =
        "for d in /sys/class/leds/$side:stick:*; do " +
            "echo '${r.coerceIn(0, 255)} ${g.coerceIn(0, 255)} ${b.coerceIn(0, 255)}' > \$d/multi_intensity; " +
            "echo \$((\$(cat \$d/max_brightness) * ${percent.coerceIn(0, 100)} / 100)) > \$d/brightness; done"

    /** The writes that restore a [SNAPSHOT_CMD] reply. Anything not shaped like our own output is dropped. */
    fun restoreStatements(snapshot: String): List<String> = snapshot.split(';').flatMap { entry ->
        val parts = entry.split('|')
        val path = parts.getOrNull(0)?.trim().orEmpty()
        val color = parts.getOrNull(1)?.trim().orEmpty()
        val brightness = parts.getOrNull(2)?.trim()?.toIntOrNull()
        if (parts.size == 3 && PATH.matches(path) && RGB.matches(color) && brightness != null) {
            listOf("echo '$color' > $path/multi_intensity", "echo $brightness > $path/brightness")
        } else {
            emptyList()
        }
    }
}
