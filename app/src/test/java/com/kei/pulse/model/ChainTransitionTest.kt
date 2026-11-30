package com.kei.pulse.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The game → game chain contract (community PR #7's failure scenarios, as a truth table). */
class ChainTransitionTest {

    private val smart = 4
    private val sport = 5

    private fun config(fan: Int? = null, refresh: Int? = null, binding: String? = "tier:BALANCED") =
        PerAppConfig(packageName = "game.b", profileBinding = binding, fanMode = fan, refreshRateHz = refresh)

    // --- what an incoming binding owns ---

    @Test fun `a plain binding owns exactly the extras it sets`() {
        assertEquals(
            ChainTransition.Incoming(setsFan = false, setsRefresh = false),
            ChainTransition.incoming(config(), isAutoTdp = false, autoTdpForcesSmartFan = true),
        )
        assertEquals(
            ChainTransition.Incoming(setsFan = true, setsRefresh = true),
            ChainTransition.incoming(config(fan = sport, refresh = 60), isAutoTdp = false, autoTdpForcesSmartFan = false),
        )
    }

    @Test fun `AutoTDP always owns the refresh rate and owns the fan only when it forces Smart`() {
        assertEquals(
            ChainTransition.Incoming(setsFan = true, setsRefresh = true),
            ChainTransition.incoming(null, isAutoTdp = true, autoTdpForcesSmartFan = true),
        )
        // The user's global Custom fan keeps running through AutoTDP — the session does not set the fan.
        assertEquals(
            ChainTransition.Incoming(setsFan = false, setsRefresh = true),
            ChainTransition.incoming(config(fan = sport), isAutoTdp = true, autoTdpForcesSmartFan = false),
        )
    }

    // --- leak 1: the permanent one ---

    @Test fun `a tier game then an AutoTDP game captures fan and refresh before AutoTDP changes them`() {
        // Game A (a tier, no extras) captured neither. B = AutoTDP forces Smart + a refresh rate.
        val plan = ChainTransition.onSwitch(
            snapshotFan = null,
            snapshotRefresh = null,
            incoming = ChainTransition.Incoming(setsFan = true, setsRefresh = true),
        )
        assertTrue("without this the exit restore has no fan mode to put back", plan.captureFan)
        assertTrue("without this the exit restore has no refresh rate to put back", plan.captureRefresh)
        assertNull(plan.restoreFan)
        assertNull(plan.restoreRefresh)
    }

    @Test fun `a second binding with its own fan captures the pre-game fan first`() {
        val plan = ChainTransition.onSwitch(null, null, ChainTransition.Incoming(setsFan = true, setsRefresh = false))
        assertTrue(plan.captureFan)
        assertFalse(plan.captureRefresh)
    }

    // --- leak 2: the in-session one ---

    @Test fun `a game that sets no fan does not inherit the previous game's fan`() {
        // A set Sport (snapshot captured the pre-game Smart). B sets nothing ⇒ back to Smart for B.
        val plan = ChainTransition.onSwitch(
            snapshotFan = smart,
            snapshotRefresh = null,
            incoming = ChainTransition.Incoming(setsFan = false, setsRefresh = false),
        )
        assertEquals(smart, plan.restoreFan)
        assertFalse(plan.captureFan)
    }

    @Test fun `a game that sets no refresh does not inherit the previous game's refresh`() {
        val plan = ChainTransition.onSwitch(null, 120, ChainTransition.Incoming(setsFan = false, setsRefresh = false))
        assertEquals(120, plan.restoreRefresh)
    }

    @Test fun `leaving AutoTDP for a plain tier hands back both controls AutoTDP took`() {
        val plan = ChainTransition.onSwitch(sport, 60, ChainTransition.Incoming(setsFan = false, setsRefresh = false))
        assertEquals(sport, plan.restoreFan)
        assertEquals(60, plan.restoreRefresh)
    }

    // --- already-captured controls are never re-captured (that would capture the PREVIOUS game's value) ---

    @Test fun `a control already in the snapshot is never captured again`() {
        val plan = ChainTransition.onSwitch(smart, 120, ChainTransition.Incoming(setsFan = true, setsRefresh = true))
        assertFalse(plan.captureFan)
        assertFalse(plan.captureRefresh)
        assertNull("the incoming binding owns it — nothing to hand back", plan.restoreFan)
        assertNull(plan.restoreRefresh)
        assertTrue(plan.isNoOp)
    }

    // --- the common case costs nothing ---

    @Test fun `two plain bindings with nothing captured is a no-op`() {
        val plan = ChainTransition.onSwitch(null, null, ChainTransition.Incoming(setsFan = false, setsRefresh = false))
        assertTrue(plan.isNoOp)
    }

    // --- a global PULSE fan owns the fan between games (Odin soak, 2026-11-12) ---

    @Test fun `with a global fan mode set, a game switch never rewrites the fan`() {
        // Dead Cells (AutoTDP, global Custom fan driving) -> Subnautica (a Custom tier, no fan of its own).
        val plan = ChainTransition.onSwitch(
            snapshotFan = smart,
            snapshotRefresh = 120,
            incoming = ChainTransition.Incoming(setsFan = false, setsRefresh = false),
            globalFanManaged = true,
        )
        assertNull("the fan arbitration puts the global mode back itself", plan.restoreFan)
        assertEquals("the refresh rate is still handed back", 120, plan.restoreRefresh)
    }

    @Test fun `with no global fan mode, the chain still restores the pre-game fan`() {
        val plan = ChainTransition.onSwitch(
            snapshotFan = smart,
            snapshotRefresh = null,
            incoming = ChainTransition.Incoming(setsFan = false, setsRefresh = false),
            globalFanManaged = false,
        )
        assertEquals(smart, plan.restoreFan)
    }
}
