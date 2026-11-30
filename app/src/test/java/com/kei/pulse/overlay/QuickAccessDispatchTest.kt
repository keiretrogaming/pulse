package com.kei.pulse.overlay

import com.kei.pulse.model.AutoTdpBias
import com.kei.pulse.model.PowerTier
import com.kei.pulse.overlay.QuickAccessDispatch.Route
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The Quick Access routing matrix. The rows that were broken in the field are the "unbound" ones: a game
 * with no profile following a global tier has `boundPackage == null`, and every per-game pick on it used to
 * be dropped until the game was re-entered.
 */
class QuickAccessDispatchTest {

    private val game = "app.gamenative"

    private val modeActions = listOf(
        QuickAccessAction.ToggleAutoTdp,
        QuickAccessAction.SetTier(PowerTier.BALANCED),
        QuickAccessAction.SetTier(PowerTier.CUSTOM),
        QuickAccessAction.SetStockMode,
        QuickAccessAction.SetFpsTarget(40),
        QuickAccessAction.SetBias(AutoTdpBias.SMOOTH),
        QuickAccessAction.SetAggressivePark(false),
    )

    @Test fun `field bug - picking AutoTDP on an unbound game that follows a global tier binds it now`() {
        assertEquals(Route.Bind, QuickAccessDispatch.route(QuickAccessAction.ToggleAutoTdp, true, game, boundPackage = null))
    }

    @Test fun `every per-game pick on an unbound game binds it`() {
        modeActions.forEach { action ->
            assertEquals(action.toString(), Route.Bind, QuickAccessDispatch.route(action, true, game, null))
        }
    }

    @Test fun `every per-game pick on the bound game edits the running session`() {
        modeActions.forEach { action ->
            assertEquals(action.toString(), Route.LiveEdit, QuickAccessDispatch.route(action, true, game, game))
        }
    }

    @Test fun `All games scope always edits the global default, bound or not`() {
        modeActions.forEach { action ->
            assertEquals(action.toString(), Route.Global, QuickAccessDispatch.route(action, false, game, null))
            assertEquals(action.toString(), Route.Global, QuickAccessDispatch.route(action, false, game, game))
        }
    }

    @Test fun `no foreground game means nothing to apply`() {
        assertEquals(Route.NoTarget, QuickAccessDispatch.route(QuickAccessAction.ToggleAutoTdp, true, null, null))
    }

    @Test fun `system and global-only controls are not per-app actions`() {
        listOf(
            QuickAccessAction.SetBrightness(50),
            QuickAccessAction.SetVolume(50),
            QuickAccessAction.SetPowerTarget(65),
            QuickAccessAction.SetGpuCap(525_000),
        ).forEach { action ->
            assertEquals(action.toString(), Route.NotPerApp, QuickAccessDispatch.route(action, true, game, null))
        }
    }
}
