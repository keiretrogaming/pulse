package com.kei.pulse.appwatch

import android.content.Context
import com.kei.pulse.model.TilePlan

/**
 * The game the watcher is tuning, as PULSE's own page needs to know it. A mode picked while one is running goes through the
 * watcher, as the tile's picks do: the game keeps its own profile (or gets the new mode whole), and leaving it lands on the
 * pick. An interface only so a test can play the watcher.
 */
interface GameSession {
    /** A game is being tuned, or was just left and its hand-back is still to come. */
    fun running(): Boolean

    /** PULSE is on the main screen: the game was left a moment ago, it isn't being played on the other one. */
    fun beingLeft(): Boolean

    /** Set the global [mode] the way the tile does. */
    suspend fun pick(mode: TilePlan.Mode): TilePlan.Outcome

    object None : GameSession {
        override fun running() = false
        override fun beingLeft() = false
        override suspend fun pick(mode: TilePlan.Mode) = TilePlan.Outcome.FAILED
    }
}

/** The running [ForegroundAppMonitorService]'s. */
class WatchedGame(private val context: Context) : GameSession {
    override fun running() = ForegroundAppMonitorService.gameBound()
    override fun beingLeft() = ForegroundAppMonitorService.uiInForeground
    override suspend fun pick(mode: TilePlan.Mode) = ForegroundAppMonitorService.setGlobalMode(context, mode, from = "tune")
}
