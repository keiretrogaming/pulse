package com.kei.pulse.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * The refresh-rate write plan (the Thor Screen-2 fix). On a DUAL-INTERNAL-display device (Thor: main +
 * "Screen-2"), ANY change to the GLOBAL peak/min_refresh_rate settings makes the vendor framework
 * recompute BOTH displays' policies and request a mode id that doesn't exist on Screen-2 ("invalid mode
 * 0/1" → the panel freezes; a later suspend/resume can wedge both panels until reboot — killed the bottom
 * screen twice in live testing, 2026-07-05). And `min_refresh_rate=120` is the ONLY lever that reaches
 * 120 (a preferred mode can't outvote the framework's default-60 vote), so there is NO safe per-target
 * >60 path. Policy: NEVER touch the globals (they're vendor-QS-tile-owned); every per-target write is the
 * per-display preferred-mode REQUEST; the single exception is the ONE-TIME migration delete of the
 * residue pre-1.19.7 builds left behind. Single-internal devices (Odin 3 / RP6 — even docked to a TV)
 * keep the proven global-settings path byte-identical.
 */
class RefreshRatePlanTest {

    // ── The TILE GATE (2026-07-24) ─────────────────────────────────────────────────────────────────
    //
    // The Thor CAN frame-cap — hardware-proven the same day (30→30.0-31.5, 40→40.2-40.9, 60→61.9-64.0 all
    // paced; 45 and 90 registered in SurfaceFlinger and did nothing, exactly like the RP6). What it cannot
    // do is REACH a panel mode above the vendor QS tile: PULSE never writes the globals there, and a
    // preferred-mode request can pin the panel BELOW the tile but never above it. So the Thor's usable
    // panel rates are its supported modes filtered by the tile ceiling, and the fps grid derives from
    // those. READING `peak_refresh_rate` was never the Screen-2 hazard — only WRITING it.

    @Test
    fun `single-panel devices use every supported mode — PULSE owns their globals`() {
        assertEquals(
            listOf(60, 120),
            RefreshRatePlan.effectiveRates(listOf(60, 120), dualInternal = false, tileCeilingHz = 60),
        )
    }

    @Test
    fun `dual-internal is capped by the vendor tile, because it cannot outvote it`() {
        // Tile at 120 (the state measured on the Thor): the full mode list is reachable ⇒ the fps grid
        // becomes {30,40,60,120}, matching the Odin and the RP6.
        assertEquals(
            listOf(60, 120),
            RefreshRatePlan.effectiveRates(listOf(60, 120), dualInternal = true, tileCeilingHz = 120),
        )
        // Tile at 60: 120 is unreachable, so it must not be offered — the grid narrows to {30,60} rather
        // than promising a rate the panel will never run.
        assertEquals(
            listOf(60),
            RefreshRatePlan.effectiveRates(listOf(60, 120), dualInternal = true, tileCeilingHz = 60),
        )
    }

    @Test
    fun `an unreadable tile falls back to the historical safe rate, never the panel max`() {
        // The Thor shipped 60-only for good reason. If the tile can't be read we assume the conservative
        // ceiling rather than optimistically pinning 120 on a device with the Screen-2 hazard.
        assertEquals(
            listOf(60),
            RefreshRatePlan.effectiveRates(listOf(60, 120), dualInternal = true, tileCeilingHz = null),
        )
    }

    @Test
    fun `the result is never empty — an empty rate list would erase the fps chips entirely`() {
        // A tile below every supported mode (or a nonsense read) must still leave the lowest real mode,
        // otherwise offeredTargets returns nothing and the UI shows no frame targets at all.
        assertEquals(
            listOf(60),
            RefreshRatePlan.effectiveRates(listOf(60, 120), dualInternal = true, tileCeilingHz = 30),
        )
        assertEquals(emptyList<Int>(), RefreshRatePlan.effectiveRates(emptyList(), dualInternal = true, tileCeilingHz = 120))
    }

    @Test
    fun `dual-internal devices write ONLY the per-display preferred mode — never the globals`() {
        assertEquals(
            "cmd display set-user-preferred-display-mode 1080 1920 60 0",
            RefreshRatePlan.setRateCommand(dualInternal = true, mainWidth = 1080, mainHeight = 1920, hz = 60),
        )
        // A manual 120 selection stays selectable (decoupled from the AutoTDP 60 clamp): it's a REQUEST —
        // honored when the vendor tile already allows 120, outvoted to 60 on stock globals. Still zero
        // global writes, so it can never trigger the Screen-2 recompute.
        assertEquals(
            "cmd display set-user-preferred-display-mode 1080 1920 120 0",
            RefreshRatePlan.setRateCommand(dualInternal = true, mainWidth = 1080, mainHeight = 1920, hz = 120),
        )
    }

    @Test
    fun `single-internal devices keep the legacy global settings write`() {
        assertEquals(
            "settings put system peak_refresh_rate 60; settings put system min_refresh_rate 60",
            RefreshRatePlan.setRateCommand(dualInternal = false, mainWidth = 1080, mainHeight = 1920, hz = 60),
        )
        // Geometry is irrelevant on the legacy path — even unknown it must not change the command.
        assertEquals(
            "settings put system peak_refresh_rate 90; settings put system min_refresh_rate 90",
            RefreshRatePlan.setRateCommand(dualInternal = false, mainWidth = null, mainHeight = null, hz = 90),
        )
    }

    @Test
    fun `dual-internal without readable panel geometry SKIPS the write entirely`() {
        // The legacy global write is the Screen-2-unsafe one — on a dual-internal device we never fall
        // back to it. A null command = the controller does nothing (and logs).
        assertNull(RefreshRatePlan.setRateCommand(dualInternal = true, mainWidth = null, mainHeight = 1920, hz = 60))
        assertNull(RefreshRatePlan.setRateCommand(dualInternal = true, mainWidth = 1080, mainHeight = null, hz = 60))
    }

    @Test
    fun `stock restore clears only the display-0 preference on dual-internal, null elsewhere`() {
        // The globals are NOT deleted on master-off: PULSE never wrote them, and deleting a vendor-tile
        // choice would both stomp it and recompute Screen-2's policy.
        assertEquals(
            "cmd display clear-user-preferred-display-mode 0",
            RefreshRatePlan.clearCommand(dualInternal = true),
        )
        assertNull(RefreshRatePlan.clearCommand(dualInternal = false))
    }

    @Test
    fun `one-time migration deletes the legacy global residue on dual-internal only`() {
        // Pre-1.19.7 builds wrote peak/min per-target; a stale min=120 OUTVOTES the preference and pins
        // the panel at 120 forever. The migration (caller gates on a persisted once-flag) deletes both;
        // deleting an absent key is policy-quiet, so a clean device pays nothing.
        assertEquals(
            "settings delete system peak_refresh_rate; settings delete system min_refresh_rate",
            RefreshRatePlan.migrationCommand(dualInternal = true),
        )
        assertNull(RefreshRatePlan.migrationCommand(dualInternal = false))
    }

    // --- what the UI offers (2026-11: the hand-written list offered 90 Hz on panels without it) ---

    @Test fun `the UI offers the panel's real modes only`() {
        assertEquals(listOf(60, 120), RefreshRatePlan.offeredRates(listOf(120, 60), listOf(60, 120)))
    }

    @Test fun `an unreadable panel falls back to the device profile's modes`() {
        assertEquals(listOf(60, 120), RefreshRatePlan.offeredRates(emptyList(), listOf(120, 60)))
    }

    @Test fun `a tile-bounded Thor offers only what it can reach`() {
        assertEquals(listOf(60), RefreshRatePlan.offeredRates(listOf(60), listOf(60, 120)))
    }

    @Test fun `a saved 90 Hz runs at the real mode it maps to`() {
        assertEquals(120, RefreshRatePlan.snapSaved(90, listOf(60, 120)))
    }

    @Test fun `real saved rates and null are left alone`() {
        assertEquals(60, RefreshRatePlan.snapSaved(60, listOf(60, 120)))
        assertEquals(null, RefreshRatePlan.snapSaved(null, listOf(60, 120)))
        assertEquals("unreadable panel keeps the value", 90, RefreshRatePlan.snapSaved(90, emptyList()))
    }

    // --- C9: the per-app dialog keeps a real rate the Thor's tile merely hides right now ---

    @Test fun `a saved 120 stays a chip and stays selected while the Thor tile sits at 60`() {
        val chips = RefreshRatePlan.dialogRates(offered = listOf(60), saved = 120, panelModes = listOf(60, 120))
        assertEquals(listOf(60, 120), chips)
        assertEquals(120, RefreshRatePlan.dialogInitial(120, chips))
    }

    @Test fun `a saved rate the panel never had is still snapped onto a real chip`() {
        val chips = RefreshRatePlan.dialogRates(offered = listOf(60, 120), saved = 90, panelModes = listOf(60, 120))
        assertEquals(listOf(60, 120), chips)
        assertEquals(120, RefreshRatePlan.dialogInitial(90, chips))
    }

    @Test fun `with nothing saved the dialog offers exactly the reachable rates`() {
        assertEquals(listOf(60, 120), RefreshRatePlan.dialogRates(listOf(60, 120), null, listOf(60, 120)))
        assertEquals(null, RefreshRatePlan.dialogInitial(null, listOf(60, 120)))
    }
}
