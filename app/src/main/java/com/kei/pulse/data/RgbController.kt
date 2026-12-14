package com.kei.pulse.data

import android.content.Context
import android.content.SharedPreferences
import com.kei.pulse.root.RootSupport

/**
 * RGB joystick-LED control for AYN / Retroid handhelds.
 *
 * The stock settings apps (`com.rp.settings` on the RP6, `com.odin.settings` on the Odin 3 — they share the
 * vendor `com.ro.*` codebase) expose the joystick LEDs through **`Settings.System` keys** that a framework
 * service applies to the LED hardware — the **same pattern as the fan** (we set the vendor's own value and its
 * service drives the hardware; we never poke raw sysfs). **Confirmed identical on both the Retroid Pocket 6 and
 * the AYN Odin 3** (`settings list system`):
 *
 *   joystick_led_light_picker_color = #AARRGGBB,#AARRGGBB   one ARGB color per stick (left,right)
 *   joystick_light_enabled          = 1,1                   on/off per stick
 *   led_light_brightness_percent    = 0..1                  master brightness (float; RP6 default 1.0, Odin 0.08)
 *
 * Writes go through PServer as root via `settings put`. The color value starts with `#`, which a shell treats as
 * a comment, so it MUST be single-quoted in the command. The AYN Thor (same vendor code) is expected to match but
 * is unverified.
 *
 * **Self-gated by [available]** (the color key, or the on/off key, existing), so it is automatically inert on any device that does
 * NOT expose the vendor joystick key — no per-SoC list needed; the gate opens itself wherever the key is present.
 *
 * **The on/off switch (`joystick_light_enabled`):** picking Battery, Heat or Manual in PULSE switches the lights on,
 * once, at the pick ([switchLightsOnForPick]); picking Off puts the switch back ([off]). It used to be colour-only,
 * so a pick with the switch off ("0,0") left the lights dark (Odin 3, 2026-11-26). PULSE never re-forces the switch
 * afterwards, so the system tile still turns the lights off. The decisions are [com.kei.pulse.model.RgbLightSwitch].
 * On first use PULSE also captures the user's color so [off] restores it. (Use a *solid* system effect, not an
 * animated one, or the animation will override the color.)
 *
 * Phase 1: manual color + the two "info LED" mappings — [batteryColor] (Game-Boy-Color style green→red as it
 * drains) and [heatColor] (blue→orange→dark-red as it heats). Reactive-audio is a later phase.
 */
class RgbController(context: Context? = null) {

    // The user's TRUE pre-PULSE color + brightness, persisted so they survive a process death: captured the
    // first time PULSE writes over a NON-PULSE color, and [off] restores them even if THIS process never wrote
    // the LED (e.g. a crash mid-session). Null context (unit tests) ⇒ in-memory only, as before.
    private val prefs: SharedPreferences? = context?.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    /** AYANEO hardware drives its lights through AYANEO's own light settings instead ([AyaneoLights]); null elsewhere. */
    private val aya: AyaneoLights? = if (com.kei.pulse.model.DeviceLights.ayaneo) AyaneoLights(context, prefs) else null

    /** A custom ROM's kernel LEDs, used only with `su` when the vendor keys are absent (see [available]). */
    private val sysfs = SysfsLights(prefs)

    @Volatile private var useSysfs = false

    @Volatile private var availableCached: Boolean? = null
    @Volatile private var captured = false
    @Volatile private var savedColor: String? = null
    @Volatile private var savedBrightness: String? = null
    @Volatile private var brightnessLevel: Float? = null
    @Volatile private var lastWritten: String? = null
    @Volatile private var lastWriteMs: Long = 0L

    /** True only on hardware that exposes the vendor joystick-LED keys — false (and inert) elsewhere. */
    fun available(): Boolean {
        aya?.let { return it.available() }
        availableCached?.let { return it }
        // Read through the Result: the root channel reports an absent key as a SUCCESS with no text (it drops the
        // "null" `settings get` prints), which must not read as "no reply yet" (see [settingValue]).
        val color = settingValue(RootSupport.runRootCommandResult("settings get system $KEY_COLOR"))
        // The on/off key is read only when the colour key is genuinely absent — the common case costs one read.
        val enabled = if (color == ABSENT) {
            settingValue(RootSupport.runRootCommandResult("settings get system $KEY_ENABLED"))
        } else {
            null
        }
        // No PServer at all (an unsupported device): nothing will ever answer, so settle "no" for the process
        // instead of re-probing every second while an RGB mode is set.
        if (color == null && !com.kei.pulse.root.RootExec().rootAvailable) {
            availableCached = false
            PulseLog.d(TAG, "available=false (no root on this device)")
            return false
        }
        var ok = availableFrom(color, enabled) ?: return false // not ready yet — re-probe on the next call
        if (!ok && com.kei.pulse.root.RootExec().usingSu) {
            if (!sysfs.present()) return false // not latched: a failed root call looks the same as no LEDs
            useSysfs = true
            ok = true
        }
        availableCached = ok
        PulseLog.d(TAG, "available=$ok (color=$color enabled=${enabled ?: "-"})")
        return ok
    }

    /** Remember the user's pre-PULSE color + brightness once, so [off] can restore them. */
    private fun captureOriginal() {
        if (captured) return
        captured = true
        val current = RootSupport.runRootCommand("settings get system $KEY_COLOR")?.trim()?.takeIf { it != "null" }
        // If the LED currently shows PULSE's OWN last-written color (we restarted/crashed while driving it),
        // keep the persisted true original instead of capturing PULSE's leftover as if it were the user's.
        if (prefs?.getBoolean(PREF_DONE, false) == true && current != null && current == prefs.getString(PREF_LAST, null)) {
            savedColor = prefs.getString(PREF_ORIG_COLOR, null)
            savedBrightness = prefs.getString(PREF_ORIG_BRIGHT, null)
            return
        }
        // Genuine pre-PULSE state (first use, or the user changed it while PULSE was off) — THIS is the original.
        savedColor = current
        savedBrightness = RootSupport.runRootCommand("settings get system $KEY_BRIGHTNESS")?.trim()?.takeIf { it != "null" }
        prefs?.edit()
            ?.putBoolean(PREF_DONE, true)
            ?.putString(PREF_ORIG_COLOR, savedColor)
            ?.putString(PREF_ORIG_BRIGHT, savedBrightness)
            ?.apply()
    }

    /**
     * Drive the (single, global) hardware brightness to [level] (0..1), writing only when it changes. Manual uses
     * 1.0 and bakes its real per-stick brightness into the color; the auto Battery/Heat modes use a dim
     * [AUTO_BRIGHTNESS] so the info-LED is a subtle glow rather than a beacon. [off] restores the captured original.
     */
    private fun applyBrightness(level: Float) {
        captureOriginal()
        if (brightnessLevel == level) return
        RootSupport.runRootCommand("settings put system $KEY_BRIGHTNESS $level")
        brightnessLevel = level
    }

    /** Set BOTH joystick LEDs to (r,g,b) 0..255 — used by the automatic Battery/Heat modes (dim info-LED). */
    fun setColor(r: Int, g: Int, b: Int) {
        aya?.let { it.show(r, g, b, AUTO_BRIGHTNESS); return }
        if (!available()) return
        if (useSysfs) {
            val color = (r.coerceIn(0, 255) shl 16) or (g.coerceIn(0, 255) shl 8) or b.coerceIn(0, 255)
            sysfs.show(color, AUTO_BRIGHTNESS, color, AUTO_BRIGHTNESS)
            return
        }
        applyBrightness(AUTO_BRIGHTNESS)
        val hex = "#ff%02x%02x%02x".format(r.coerceIn(0, 255), g.coerceIn(0, 255), b.coerceIn(0, 255))
        writeColorPair("$hex,$hex", "setColor")
    }

    /**
     * Manual full control: each stick its own color (ARGB at full value) and brightness (0..1, baked in here).
     * Brightness scales the RGB linearly — equivalent to HSV value, since the hardware brightness is set to max.
     */
    fun setManual(leftColor: Int, leftBrightness: Float, rightColor: Int, rightBrightness: Float) {
        // AYANEO has one color for both sticks: the left stick's.
        aya?.let { it.show((leftColor shr 16) and 0xFF, (leftColor shr 8) and 0xFF, leftColor and 0xFF, leftBrightness); return }
        if (!available()) return
        if (useSysfs) {
            sysfs.show(leftColor, leftBrightness, rightColor, rightBrightness)
            return
        }
        applyBrightness(1.0f)
        writeColorPair("${scaledHex(leftColor, leftBrightness)},${scaledHex(rightColor, rightBrightness)}", "setManual")
    }

    private fun writeColorPair(colorPair: String, tag: String) {
        val now = System.currentTimeMillis()
        // Re-assert an unchanged color on a slow cadence so we RECOVER if a stock RGB effect overran us (it
        // continuously rewrites the key), without flicker-fighting it every tick. A change always writes now.
        val changed = colorPair != lastWritten
        if (!changed && now - lastWriteMs < REASSERT_MS) return
        // Single-quote the color: it starts with '#', which the shell would otherwise treat as a comment.
        RootSupport.runRootCommand("settings put system $KEY_COLOR '$colorPair'")
        lastWritten = colorPair
        lastWriteMs = now
        // Remember PULSE's own write so a later captureOriginal can tell its leftover from the user's color.
        prefs?.edit()?.putString(PREF_LAST, colorPair)?.apply()
        // Durable only on an actual color CHANGE — the 8s re-assert of the same color is steady-state noise
        // (like the fan re-pin lines) and stays logcat-only so it can't flood a pulled log.
        if (changed) PulseLog.d(TAG, "$tag $colorPair") else android.util.Log.d(TAG, "$tag $colorPair (re-assert)")
    }

    /**
     * The user picked a lit mode (Battery, Heat or Manual) in PULSE: switch both joystick lights on, once, now. The
     * switch as it was before PULSE first turned it on is kept (persisted) so [off] can put it back. Blocking (root):
     * call it off the main thread.
     */
    fun switchLightsOnForPick() {
        aya?.let { it.switchLightsOnForPick(); return }
        if (!available() || useSysfs) return
        val current = RootSupport.runRootCommand("settings get system $KEY_ENABLED")?.trim()
        val write = com.kei.pulse.model.RgbLightSwitch.onPick(current) ?: return
        // The user's own switch is captured only the first time: a later pick (after they turned the lights off with
        // the system tile) must not record PULSE's earlier "on" as the original.
        if (prefs?.getString(PREF_SWITCH_SET, null) == null) {
            prefs?.edit()?.putString(PREF_SWITCH_ORIG, current)?.apply()
        }
        RootSupport.runRootCommand("settings put system $KEY_ENABLED '$write'")
        prefs?.edit()?.putString(PREF_SWITCH_SET, write)?.apply()
        PulseLog.d(TAG, "lights on for pick: $current → $write")
    }

    /** Put the on/off switch back if PULSE turned it on and the user hasn't changed it since. */
    private fun restoreLightSwitch() {
        val set = prefs?.getString(PREF_SWITCH_SET, null) ?: return
        val original = prefs.getString(PREF_SWITCH_ORIG, null)
        val current = RootSupport.runRootCommand("settings get system $KEY_ENABLED")?.trim()
        val write = com.kei.pulse.model.RgbLightSwitch.onOff(current, set, original)
        if (write != null) RootSupport.runRootCommand("settings put system $KEY_ENABLED '$write'")
        prefs.edit().remove(PREF_SWITCH_SET).remove(PREF_SWITCH_ORIG).apply()
        PulseLog.d(TAG, "light switch on Off: $current → ${write ?: "left as is"}")
    }

    /** Hand the LEDs back: restore the user's captured color + brightness, and the on/off switch if PULSE turned it on. */
    fun off() {
        aya?.let { it.off(); return }
        if (!available()) return
        if (useSysfs) {
            sysfs.off()
            return
        }
        restoreLightSwitch()
        // If THIS process never captured (PULSE wrote the LED then died before [off]), pull the persisted true
        // original so we still hand the LEDs back instead of stranding them on PULSE's color.
        if (!captured) {
            if (prefs?.getBoolean(PREF_DONE, false) != true) return // never captured anywhere — nothing to restore
            captured = true
            savedColor = prefs.getString(PREF_ORIG_COLOR, null)
            savedBrightness = prefs.getString(PREF_ORIG_BRIGHT, null)
        }
        val cmds = buildList {
            savedColor?.let { add("settings put system $KEY_COLOR '$it'") }
            savedBrightness?.let { add("settings put system $KEY_BRIGHTNESS '$it'") }
        }
        if (cmds.isNotEmpty()) RootSupport.runRootStatements(cmds) // packed: never one over-long inline command
        PulseLog.d(TAG, "off → color=${savedColor ?: "—"} bright=${savedBrightness ?: "—"}")
        brightnessLevel = null
        lastWritten = null
    }

    companion object {
        private const val TAG = "PulseRgb"
        private const val KEY_COLOR = "joystick_led_light_picker_color"
        private const val KEY_ENABLED = "joystick_light_enabled"
        private const val KEY_BRIGHTNESS = "led_light_brightness_percent"

        // Persisted original-color capture (survives process death — see [captureOriginal]/[off]).
        private const val PREFS_NAME = "pulse_rgb"
        private const val PREF_DONE = "orig_captured"
        private const val PREF_ORIG_COLOR = "orig_color"
        private const val PREF_ORIG_BRIGHT = "orig_brightness"
        private const val PREF_LAST = "pulse_last_color"
        // The on/off switch: what PULSE wrote at a pick, and the user's switch before that.
        private const val PREF_SWITCH_SET = "pulse_set_switch"
        private const val PREF_SWITCH_ORIG = "orig_switch"

        /**
         * The availability decision from the two `settings get` replies. `null` return = UNKNOWN (root not ready
         * — the binder race at service start), which the caller must never latch as "unsupported".
         *
         * The colour key existing is the normal signal (Odin 3 / Thor / RP6 have it from the factory, so their
         * behaviour is unchanged). The Retroid Pocket 5 ships the on/off key but creates the colour key only
         * the first time something sets a colour, so a colour-key-only gate left its LEDs permanently
         * "unsupported" (GitHub #35). `settings get` prints the literal `null` for an absent key.
         */
        /** What `settings get` prints for a key that does not exist. */
        internal const val ABSENT = "null"

        /**
         * A `settings get` reply as text: the value, [ABSENT] for a missing key, or null when there was no reply
         * (a failure). The root channel turns the printed "null" into a successful reply with no text, so the
         * missing-key case has to be restored here; reading it as "no reply" kept the Retroid Pocket Nova's lights
         * "not ready" forever (2026-11-26).
         */
        internal fun settingValue(reply: Result<String?>): String? =
            reply.fold(onSuccess = { it?.trim()?.takeIf { v -> v.isNotEmpty() } ?: ABSENT }, onFailure = { null })

        /** [availableFrom] on the two replies as the root channel gives them. */
        internal fun availableFromReplies(color: Result<String?>, enabled: Result<String?>?): Boolean? =
            availableFrom(settingValue(color), enabled?.let(::settingValue))

        internal fun availableFrom(colorReply: String?, enabledReply: String?): Boolean? = when {
            colorReply.isNullOrEmpty() -> null
            colorReply != "null" -> true
            enabledReply.isNullOrEmpty() -> null
            else -> enabledReply != "null"
        }

        /** Re-assert an unchanged color at least this often, to recover from the stock effect overriding us. */
        private const val REASSERT_MS = 8_000L

        /** Battery/Heat info-LED hardware brightness — a subtle glow, not a beacon. */
        private const val AUTO_BRIGHTNESS = 0.2f

        /** Scale an ARGB color's RGB channels by [brightness] (0..1) and format as the vendor `#ffRRGGBB`. */
        private fun scaledHex(color: Int, brightness: Float): String {
            val b = brightness.coerceIn(0f, 1f)
            val r = (((color shr 16) and 0xFF) * b).toInt().coerceIn(0, 255)
            val g = (((color shr 8) and 0xFF) * b).toInt().coerceIn(0, 255)
            val bl = ((color and 0xFF) * b).toInt().coerceIn(0, 255)
            return "#ff%02x%02x%02x".format(r, g, bl)
        }

        // Info-LED temperature stops (°C) — tuned for a handheld: cool idle ~35, warm ~55, hot ~75.
        private const val COOL_C = 35
        private const val WARM_C = 55
        private const val HOT_C = 75

        /** Battery → color: full green at 100 %, amber at 50 %, red as it nears empty (Game Boy Color vibe). */
        fun batteryColor(pct: Int): Triple<Int, Int, Int> {
            val green = Triple(0, 255, 0)
            val amber = Triple(255, 190, 0)
            val red = Triple(255, 0, 0)
            return when {
                pct >= 100 -> green
                pct >= 50 -> lerp(amber, green, (pct - 50) / 50f)
                pct >= 0 -> lerp(red, amber, pct / 50f)
                else -> red
            }
        }

        /** Temperature → color: blue when cool, through orange, to dark red when hot. */
        fun heatColor(tempC: Int): Triple<Int, Int, Int> {
            val blue = Triple(0, 80, 255)
            val orange = Triple(255, 140, 0)
            val darkRed = Triple(160, 0, 0)
            return when {
                tempC <= COOL_C -> blue
                tempC <= WARM_C -> lerp(blue, orange, (tempC - COOL_C).toFloat() / (WARM_C - COOL_C))
                tempC <= HOT_C -> lerp(orange, darkRed, (tempC - WARM_C).toFloat() / (HOT_C - WARM_C))
                else -> darkRed
            }
        }

        private fun lerp(a: Triple<Int, Int, Int>, b: Triple<Int, Int, Int>, t: Float): Triple<Int, Int, Int> {
            val tt = t.coerceIn(0f, 1f)
            fun c(x: Int, y: Int) = (x + (y - x) * tt).toInt().coerceIn(0, 255)
            return Triple(c(a.first, b.first), c(a.second, b.second), c(a.third, b.third))
        }
    }
}
