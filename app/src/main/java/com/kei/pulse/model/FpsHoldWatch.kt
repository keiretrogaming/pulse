package com.kei.pulse.model

import kotlin.math.roundToInt

/**
 * Notices a game that does not hold the fps the user picked: it keeps presenting well ABOVE the target, so the cap is not
 * limiting it. Loop Hero on the Thor (2026-12-21): 40 picked, Android accepted the cap, the game ran at 59.7 — it asks for a
 * 60 Hz screen, and 40 does not divide 60. PULSE's page said 40 and nothing else. Display only: AutoTDP never reads this.
 *
 * One [sample] per poll (~1 s). It takes [CONFIRM] readings in a row to say so, because opening the Quick Access bar or a
 * cap change makes a game run fast for a few seconds, and [RELEASE] good ones to stop. Nothing is judged while the bar is
 * open. A game too heavy to REACH the target is a different thing (the watt and heat notes cover it).
 */
class FpsHoldWatch {
    private var target = 0
    private var game: String? = null
    private var over = 0
    private var good = 0
    private var missing = 0
    private var runsAt: Int? = null

    /**
     * Feeds one reading of [game] ([fps] null = none, or a held one); returns the fps it runs at instead, or null. With
     * [barOpen] the reading says nothing about the cap (the bar draws its own frames and takes the game's focus), so the
     * answer stays what it was before the bar opened.
     */
    fun sample(targetFps: Int, fps: Float?, game: String? = null, barOpen: Boolean = false): Int? {
        if (targetFps != target || game != this.game) {
            target = targetFps
            this.game = game
            over = 0
            good = 0
            missing = 0
            runsAt = null
        }
        if (targetFps <= 0) return null
        if (barOpen) {
            over = 0
            return runsAt
        }
        if (fps == null) {
            if (++missing >= STALE) {
                over = 0
                runsAt = null // nothing is being drawn any more
            }
            return runsAt
        }
        missing = 0
        if (fps > targetFps * OVER_FRAC) {
            good = 0
            if (++over >= CONFIRM) runsAt = fps.roundToInt()
        } else {
            over = 0
            if (++good >= RELEASE) runsAt = null
        }
        return runsAt
    }

    companion object {
        private const val OVER_FRAC = 1.12f
        private const val CONFIRM = 6
        private const val RELEASE = 3
        private const val STALE = 5

        /**
         * Whether the note is for [pkg] at all: a game, or an app the user gave its own profile. An app that runs PC games
         * inside itself counts only while one runs ([gameId], see [GameIdentity]) — its own menus are not a game, and
         * DroidDeck's app list draws at 120 whatever the cap (AYANEO, 2026-12-21).
         */
        fun speaksFor(pkg: String, isHome: Boolean, gameId: String?, isGame: Boolean, hasProfile: Boolean): Boolean =
            if (isHome || GameIdentity.isContainer(pkg)) gameId != null else isGame || hasProfile
    }
}
