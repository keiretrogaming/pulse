package com.kei.pulse.model

/**
 * The Quick Settings tile's rules, all from the saved settings: what it says, what a tap does, which mode comes next,
 * and how a pick of AutoTDP takes effect while a game is running. The tile sets the GLOBAL mode (what Quick Access
 * calls "All games"); a game with its own profile keeps it. Pure; `TilePlanTest` holds it.
 */
object TilePlan {
    /** The five modes of the main screen. [tier] null = AutoTDP. */
    enum class Mode(val tier: PowerTier?) {
        AUTO_TDP(null),
        MAX(PowerTier.MAX),
        BALANCED(PowerTier.BALANCED),
        POWER_SAVING(PowerTier.POWER_SAVING),
        CUSTOM(PowerTier.CUSTOM),
        ;

        companion object {
            fun of(tier: PowerTier): Mode = entries.first { it.tier == tier }
        }
    }

    /** What the tile shows. [lit] = the highlighted look: PULSE is on and something is set. */
    data class Face(val label: String, val subtitle: String, val lit: Boolean)

    enum class Tap { OPEN_APP, SHOW_PANEL, NEXT_MODE }

    /** How a pick of AutoTDP takes effect when the watcher is running (see [autoTdpRoute]). */
    enum class AutoTdpRoute {
        /** No game is being tuned: open the clocks, then start AutoTDP for the app in front, if it is one it tunes. */
        FROM_HOME,

        /** The game follows the global mode but its AutoTDP was stopped (a tier was picked mid-game): start it again. */
        RESTART_GAME,

        /** The game has its own profile and keeps it; AutoTDP is what the device goes to when the game is left. */
        AFTER_GAME,

        /** AutoTDP is already tuning it. */
        ALREADY_ON,
    }

    /** What came of a pick, for the message shown afterwards. */
    enum class Outcome { APPLIED, GAME_KEEPS_OWN, NOTHING_SAVED, FAILED }

    const val STOCK_PROFILE = "Stock"
    private const val APP = "PULSE"
    private const val OFF = "Off"
    private const val UNAVAILABLE = "Unavailable"
    private const val SET_UP_IN_APP = "Nothing saved yet, set it up in the app."

    fun current(settings: AppSettings): Mode = when {
        settings.autoTdpDefaultEnabled -> Mode.AUTO_TDP
        else -> Mode.of(PowerTier.entries.firstOrNull { it.label == settings.activeTierLabel } ?: PowerTier.CUSTOM)
    }

    /** A mode as the panel and the messages write it; AutoTDP carries its frame target. */
    fun modeText(mode: Mode, fpsTarget: Int): String = tileText(mode, fpsTarget) + if (mode.tier == null && fpsTarget > 0) " fps" else ""

    /** The same for the tile, which has room for about a dozen characters. */
    private fun tileText(mode: Mode, fpsTarget: Int): String =
        mode.tier?.label ?: if (fpsTarget > 0) "AutoTDP $fpsTarget" else "AutoTDP Max"

    /** [profileName] = the saved profile that is applied, if one is (the built-in [STOCK_PROFILE] included). */
    fun face(settings: AppSettings, rootAvailable: Boolean, profileName: String?): Face {
        if (!rootAvailable) return Face(APP, UNAVAILABLE, lit = false)
        if (!settings.pulseEnabled) return Face(APP, OFF, lit = false)
        val profile = profileName?.takeIf { it.isNotBlank() && !settings.autoTdpDefaultEnabled }
        val text = profile ?: tileText(current(settings), settings.autoTdpFpsTarget)
        val lit = profile != STOCK_PROFILE
        // When a tap changes the mode, the mode is the headline.
        return if (settings.tileTapBehavior == TileInteractionBehavior.CYCLE_PROFILES) Face(text, APP, lit) else Face(APP, text, lit)
    }

    /** With PULSE off it must not touch the device (or with no root, cannot): every tap just opens the app. */
    fun tap(settings: AppSettings, rootAvailable: Boolean): Tap = when {
        !settings.pulseEnabled || !rootAvailable -> Tap.OPEN_APP
        settings.tileTapBehavior == TileInteractionBehavior.SHOW_DIALOG -> Tap.SHOW_PANEL
        settings.tileTapBehavior == TileInteractionBehavior.CYCLE_PROFILES -> Tap.NEXT_MODE
        else -> Tap.OPEN_APP
    }

    /** The next mode round. AutoTDP needs Usage access to see the game, so without it the cycle skips it. */
    fun next(current: Mode, autoTdpAllowed: Boolean): Mode {
        val ring = Mode.entries.filter { autoTdpAllowed || it != Mode.AUTO_TDP }
        return ring[(ring.indexOf(current) + 1) % ring.size]
    }

    /**
     * [gameBound] = the watcher is applying something to a game; [gameFollowsGlobal] = that game has no profile of its
     * own; [sessionRunning] = AutoTDP is tuning it now.
     */
    fun autoTdpRoute(gameBound: Boolean, gameFollowsGlobal: Boolean, sessionRunning: Boolean): AutoTdpRoute = when {
        !gameBound -> AutoTdpRoute.FROM_HOME
        !gameFollowsGlobal -> AutoTdpRoute.AFTER_GAME
        sessionRunning -> AutoTdpRoute.ALREADY_ON
        else -> AutoTdpRoute.RESTART_GAME
    }

    /** The Android pop-up after a tap that steps to the next mode. */
    fun message(mode: Mode, outcome: Outcome, fpsTarget: Int): String {
        val text = modeText(mode, fpsTarget)
        return when (outcome) {
            Outcome.APPLIED -> "$APP: $text"
            Outcome.NOTHING_SAVED -> "$APP: $text. $SET_UP_IN_APP"
            else -> note(mode, outcome, fpsTarget)
        }
    }

    /** The same inside the panel, which already says PULSE. */
    fun note(mode: Mode, outcome: Outcome, fpsTarget: Int): String {
        val text = modeText(mode, fpsTarget)
        return when (outcome) {
            Outcome.APPLIED -> "$text is on"
            Outcome.GAME_KEEPS_OWN -> "$text is set. This game keeps its own profile."
            Outcome.NOTHING_SAVED -> "$text is on. $SET_UP_IN_APP"
            Outcome.FAILED -> "Couldn't set $text"
        }
    }

    /** [gameBehind] = a game is being tuned under the panel: it is paused, so the new rate shows once the panel closes. */
    fun targetNote(fps: Int, gameBehind: Boolean): String = "Target ${if (fps > 0) "$fps fps" else "Max"}" + seenLater(gameBehind)

    fun biasNote(bias: AutoTdpBias, gameBehind: Boolean): String = "Bias ${bias.label}" + seenLater(gameBehind)

    private fun seenLater(gameBehind: Boolean): String = if (gameBehind) ". You'll see it back in the game." else ""
}
