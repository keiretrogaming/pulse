package com.kei.pulse.model

/**
 * Leaves the fan in the vendor's own SLEEP state after PULSE hands its Custom fan back at screen-off.
 *
 * What the vendor fan service (`com.odin.settings`, shared by every supported handheld) does, measured on the
 * Odin 3 Portal, Odin 3, Thor and Retroid Pocket Nova on 2026-11-26:
 *  1. **Screen off → fan off**, in every mode (Smart AND PULSE's manual passthrough `fan_mode=6`), hot or cool:
 *     about 0.55–0.7 s after the power key it writes `duty=0` and `state=0` (the fan's power switch). On the
 *     Portal its own curve wanted 82 % one second earlier and it still switched the fan off.
 *  2. **Screen on → fan on**: it sets `state=1` and resumes its curve, even when someone else wrote the `0`.
 *  3. **Any `fan_mode` write turns the fan on, whatever the screen is doing** — its mode apply sets `state=1`
 *     for every mode but 0 and starts the curve. It never checks the screen.
 *
 * PULSE's screen-off hand-back (Custom → Smart) is a `fan_mode` write landing 0.4–1.1 s after the key: a race
 * with (1). When PULSE lands first, the vendor switches the fan off right after — stock behaviour. When it lands
 * second, (3) turns the fan back on and nothing turns it off until the next wake: the fan ran the whole sleep
 * (user report, Portal; reproduced: 23 % with the screen off for 48 s and counting).
 *
 * The cure re-applies (1) after the hand-back: wait for the vendor's own switch-off window to pass, and if the
 * fan is still powered while the screen is off, write the same two values the vendor writes. The mode stays
 * Smart (vendor-regulated, never PULSE's passthrough), and (2) powers the fan back on at wake.
 */
object SleepFan {
    /** How long after the hand-back to look: past the vendor's own switch-off (≤ ~0.7 s after the key). */
    const val SETTLE_MS = 1_500L

    /** The short wake lock that keeps the SoC up through the hand-back and the settle (never held longer). */
    const val WAKE_LOCK_MS = 4_000L

    enum class Action {
        /** The screen came back on: the vendor's wake handler owns the fan now. */
        SKIP_AWAKE,

        /** The fan is already off: the vendor switched it off after PULSE's hand-back (stock behaviour). */
        SKIP_ALREADY_OFF,

        /** The power switch could not be read: change nothing. */
        SKIP_UNREADABLE,

        /** Powered with the screen off: PULSE's hand-back turned it back on. Put it to sleep. */
        SWITCH_OFF,
    }

    fun decide(screenOn: Boolean, powerState: String?): Action = when {
        screenOn -> Action.SKIP_AWAKE
        powerState?.trim() == "0" -> Action.SKIP_ALREADY_OFF
        powerState?.trim() == "1" -> Action.SWITCH_OFF
        else -> Action.SKIP_UNREADABLE
    }

    /** The vendor's own screen-off values, in the vendor's order, read back in the same root call. */
    fun switchOffCommand(dutyPath: String, statePath: String): String =
        "echo 0 > $dutyPath; echo 0 > $statePath; cat $statePath"

    /** Undo for the one case the screen came on mid-write: power the fan back on (the vendor curve runs). */
    fun powerOnCommand(statePath: String): String = "echo 1 > $statePath"
}
