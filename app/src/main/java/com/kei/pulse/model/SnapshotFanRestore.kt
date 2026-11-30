package com.kei.pulse.model

/**
 * Which fan mode a game-exit restore writes back from the pre-game snapshot (2026-11-14, Odin).
 *
 * The snapshot records whatever `fan_mode` read when the game started. With the user's global Custom fan
 * running, that is `6` — the vendor MANUAL passthrough PULSE drives itself, not a mode the user picked. The
 * restore used to write it back verbatim: harmless while the Custom fan is still the global choice (PULSE's
 * own loop takes it over within a tick), but if the Fan card had been changed since — or, on a fresh process,
 * before the loop engaged — it put the fan into passthrough with NOTHING driving the duty: the strand the
 * whole fan design exists to prevent. Seen live after an install-restart: `restored=…fan=6` and the
 * diagnostics flagged `fan-strand`.
 *
 * So passthrough is never restored: if a global PULSE fan mode is set, the fan arbiter owns the fan (it
 * re-engages the Custom loop or re-applies the vendor mode on its next tick) — write nothing; with none set,
 * hand the fan to the device's release mode (Smart). Pure + tested.
 *
 * And with a global PULSE fan mode set, NOTHING captured is written (2026-11-26, Odin): the global Custom fan
 * rests on Smart while the chip is cool, so a game started then captured Smart, and every exit wrote Smart
 * (through Silent) before the arbiter re-engaged Custom a moment later — the system fan tile flipped to Smart for
 * nothing. The arbiter puts the global mode back on its own. With no PULSE fan mode set (the system tile owns
 * the fan), a game's own fan is still handed back to the mode captured before the game.
 */
object SnapshotFanRestore {

    const val MANUAL_PASSTHROUGH = 6

    /** The fan mode to write, or null = write nothing (nothing captured, or the arbiter owns the fan). */
    fun modeToWrite(snapshotFan: Int?, managedFanMode: Int?, releaseMode: Int): Int? = when {
        snapshotFan == null -> null
        managedFanMode != null -> null // the arbiter owns the fan and puts the global mode back itself
        snapshotFan != MANUAL_PASSTHROUGH -> snapshotFan
        else -> releaseMode
    }
}
