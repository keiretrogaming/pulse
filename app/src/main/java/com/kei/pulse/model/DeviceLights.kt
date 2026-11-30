package com.kei.pulse.model

/**
 * Which joystick-light path this device uses. AYN and Retroid: the vendor `Settings.System` keys
 * ([com.kei.pulse.data.RgbController]). AYANEO (Pocket FIT Elite): AYANEO's own light settings, which its side-panel app
 * applies over its serial link to the controller chip ([com.kei.pulse.data.AyaneoLights], [AyaneoLightPlan]) — PULSE never
 * talks to that link itself. On AYANEO both sticks share one color.
 */
object DeviceLights {
    fun isAyaneo(manufacturer: String?): Boolean = manufacturer?.trim()?.equals("AYANEO", ignoreCase = true) == true

    /** Every device PULSE knows has a light path now; [com.kei.pulse.data.RgbController.available] still gates the work. */
    fun pulseDrives(manufacturer: String?): Boolean = true

    /** Each stick can have its own color (false on AYANEO, where both share one). */
    fun perStick(manufacturer: String?): Boolean = !isAyaneo(manufacturer)

    /** The stick the Manual controls edit: the stored choice, or both at once where both sticks share one color. */
    fun manualTarget(stored: RgbStick, perStick: Boolean): RgbStick = if (perStick) stored else RgbStick.BOTH

    /** The (left, right) colors to draw for Manual: the right stick shows the left's where both share one color. */
    fun shownColors(left: Int, right: Int, perStick: Boolean): Pair<Int, Int> = left to (if (perStick) right else left)

    private val manufacturer: String? by lazy { runCatching { android.os.Build.MANUFACTURER }.getOrNull() }

    /** This device, decided once per process. JVM unit tests (no Build values) are AYN-like. */
    val ayaneo: Boolean get() = isAyaneo(manufacturer)
    val perStickHere: Boolean get() = perStick(manufacturer)
    val supported: Boolean get() = pulseDrives(manufacturer)
}
