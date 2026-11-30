package com.kei.pulse.model

/**
 * Holding the AutoTDP session's CPU governor against a vendor mode switch ([DeviceProfile.holdsSessionGovernor]).
 *
 * Why (2026-11-27, AYANEO Pocket FIT Elite, Megabonk under AutoTDP 60 Efficient): AYANEO's mode button sets the governor
 * itself (Eco = powersave, Max = performance, the default = schedutil, one mode = WALT + a 2.2 GHz cap + 120 Hz). PULSE
 * kept its clock caps through every mode but never put its governor back, so Eco's powersave held the main cores at their
 * lowest clock and the game fell to 34 fps, and the session ended up on schedutil. AYN's modes never touch the governor
 * (measured on the Odin twice), which is why the other rows leave this off. Pure.
 */
object GovernorHold {
    /**
     * The CPU clusters (policy id -> live governor) that moved off [session]. A cluster that reads nothing is parked
     * (all-offline) or unreadable: never a drift. No session governor = nothing is held.
     */
    fun drifted(session: String?, live: Map<Int, String?>): Map<Int, String> {
        if (session.isNullOrBlank()) return emptyMap()
        return live.mapNotNull { (id, gov) ->
            gov?.trim()?.takeIf { it.isNotEmpty() && !it.equals(session, ignoreCase = true) }?.let { id to it }
        }.toMap()
    }

    /** Log the first put-back of a session and then every 20th (a vendor that fights every step must not flood the log). */
    fun shouldLog(count: Int): Boolean = count >= 1 && (count - 1) % 20 == 0
}
