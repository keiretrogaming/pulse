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

    /** PULSE's scaler, and the one AYANEO's Balanced mode writes. */
    const val WALT = "walt"
    private const val SCHEDUTIL = "schedutil"

    /**
     * The governor to run between games while PULSE is on ([DeviceProfile.waltBetweenGames], the owner's choice
     * 2026-12-21): [WALT] in place of schedutil where the kernel ([available]) has it. Anything else is a mode the user
     * picked on AYANEO's button (Eco's powersave, Max's performance) and stays.
     */
    fun betweenGames(governor: String?, available: List<String>): String? =
        if (governor == SCHEDUTIL && WALT in available) WALT else governor

    /** The live governors after closing PULSE's hand-back: something was read, and no cluster is still on [WALT]. */
    fun handedBack(live: Collection<String?>): Boolean = live.any { it != null } && live.none { it == WALT }

    /** Log the first put-back of a session and then every 20th (a vendor that fights every step must not flood the log). */
    fun shouldLog(count: Int): Boolean = count >= 1 && (count - 1) % 20 == 0
}
