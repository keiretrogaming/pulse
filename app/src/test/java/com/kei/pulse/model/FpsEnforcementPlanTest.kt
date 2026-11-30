package com.kei.pulse.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * THE DIVISOR LAW, calibrated on the 2026-07-24 RP6 experiment (Subnautica, panel pinned 120 Hz,
 * AutoTDP targeting 120 so the clocks stayed free — the cap was the only variable):
 *
 * | requested | 120 ÷ req | override registered | measured fps | paces? |
 * |---|---|---|---|---|
 * | 90 | 1.33 | ✅ 90.0 | **120.0** | ❌ |
 * | 60 | 2.0  | ✅ 60.0 | **63.1**  | ✅ |
 * | 45 | 2.67 | ✅ 45.0 | **120.0** | ❌ |
 * | 40 | 3.0  | ✅ 40.0 | **40.6**  | ✅ |
 * | 30 | 4.0  | ✅ 30.0 | **31.2**  | ✅ |
 *
 * `frameRateOverride` is **vsync division, not a limiter** — it cannot synthesise a 45 Hz cadence on a
 * 120 Hz panel. A non-divisor REGISTERS in SurfaceFlinger and is then silently ignored by the compositor,
 * which is exactly how this project mis-recorded the per-device grid twice: "the override registered" was
 * read as proof the cap bit. So the grid is a property of the PANEL (panelMax ÷ n), never of the Android
 * version — the Odin's proven {30,40,60,120} and the Thor's {30} are the same law at 120 Hz and 60 Hz.
 */
class FpsEnforcementPlanTest {

    private val odin = DeviceProfiles.ODIN3 // GAME_MODE_CUSTOM (A15), panel {60,120}
    private val sd8gen2 = DeviceProfiles.SD8GEN2 // GAME_MODE_OVERLAY (A13), panel {60,120}
    private val unknown = DeviceProfiles.UNKNOWN // CapMechanism.NONE — never a speculative write
    private val panel120 = listOf(60, 120)

    /** Deliberately mixes divisors, non-divisors and junk — the cross-product probe set. */
    private val probeTargets = listOf(0, 24, 30, 40, 45, 50, 60, 72, 90, 100, 120, 144)

    // ── The law itself ─────────────────────────────────────────────────────────────────────────────

    @Test
    fun `cap grid is panel max divided by an integer, floored at 30`() {
        assertEquals(listOf(30, 40, 60, 120), FpsEnforcementPlan.capRatesFor(120))
        assertEquals(listOf(30, 60), FpsEnforcementPlan.capRatesFor(60))
        assertEquals(listOf(30, 45, 90), FpsEnforcementPlan.capRatesFor(90))
        assertEquals(listOf(30), FpsEnforcementPlan.capRatesFor(30))
        // A 144 Hz panel would pace 144/72/48/36 — nothing here is hardcoded to our three devices.
        assertEquals(listOf(36, 48, 72, 144), FpsEnforcementPlan.capRatesFor(144))
    }

    @Test
    fun `45 and 90 are NOT in the grid at panel 120 — measured, they registered and did not pace`() {
        val grid = FpsEnforcementPlan.capRatesFor(120)
        assertFalse("120/45 = 2.67 — measured 120.0 fps, the cap did nothing", 45 in grid)
        assertFalse("120/90 = 1.33 — measured 120.0 fps, the cap did nothing", 90 in grid)
    }

    @Test
    fun `nothing below the 30 fps floor is ever offered`() {
        for (panel in listOf(60, 90, 120, 144)) {
            assertTrue(
                "panel $panel",
                FpsEnforcementPlan.capRatesFor(panel).all { it >= FpsEnforcementPlan.MIN_CAP_FPS },
            )
        }
        assertEquals(emptyList<Int>(), FpsEnforcementPlan.capRatesFor(0))
        assertEquals(emptyList<Int>(), FpsEnforcementPlan.capRatesFor(-120))
        assertEquals("a 24 Hz panel can't pace anything at or above 30", emptyList<Int>(), FpsEnforcementPlan.capRatesFor(24))
    }

    // ── The offered grid (what both UIs show) ──────────────────────────────────────────────────────

    @Test
    fun `a device with a cap mechanism offers the divisor grid`() {
        assertEquals(listOf(30, 40, 60, 120), FpsEnforcementPlan.offeredTargets(odin, panel120))
        // THE RP6 FIX: identical grid to the Odin. The mechanism differs, the grid does not.
        assertEquals(listOf(30, 40, 60, 120), FpsEnforcementPlan.offeredTargets(sd8gen2, panel120))
    }

    @Test
    fun `a device with NO cap mechanism offers only real panel modes — the refresh path is all it has`() {
        assertEquals(listOf(60, 120), FpsEnforcementPlan.offeredTargets(unknown, panel120))
        assertFalse("40 is unenforceable with no cap mechanism", 40 in FpsEnforcementPlan.offeredTargets(unknown, panel120))
    }

    @Test
    fun `an unreadable panel falls back to the profile table, never to an empty chip row`() {
        assertEquals(FpsEnforcementPlan.offeredTargets(odin, odin.panelRates), FpsEnforcementPlan.offeredTargets(odin, emptyList()))
        assertTrue(FpsEnforcementPlan.offeredTargets(odin, emptyList()).isNotEmpty())
        assertTrue(FpsEnforcementPlan.offeredTargets(unknown, emptyList()).isNotEmpty())
    }

    // ── Resolution ─────────────────────────────────────────────────────────────────────────────────

    @Test
    fun `odin caps every offered target and pins the panel to max for latency`() {
        for (t in listOf(30, 40, 60, 120)) {
            val e = FpsEnforcementPlan.resolve(odin, t, panel120)
            assertEquals("cap for $t", t, e.capFps)
            assertEquals("panel max — the cap does the pacing, max scanout minimizes latency", 120, e.refreshHz)
            assertFalse("a real cap is never target-only", e.targetOnly)
        }
    }

    @Test
    fun `RP6 gets a REAL cap on every offered target — the whole point of this batch`() {
        // Before: honorsGameModeFpsCap=false ⇒ the RP6 sent no cap at all and only nudged the panel.
        for (t in listOf(30, 40, 60, 120)) {
            val e = FpsEnforcementPlan.resolve(sd8gen2, t, panel120)
            assertEquals("overlay cap for $t", t, e.capFps)
            assertEquals(120, e.refreshHz)
            assertFalse(e.targetOnly)
        }
    }

    @Test
    fun `a non-divisor never reaches the device — it registers in SF and silently does nothing`() {
        for (t in listOf(45, 90, 50, 100)) {
            assertNull("$t is not a divisor of 120", FpsEnforcementPlan.resolve(odin, t, panel120).capFps)
            assertNull("$t is not a divisor of 120", FpsEnforcementPlan.resolve(sd8gen2, t, panel120).capFps)
        }
    }

    @Test
    fun `NONE hardware never gets a cap command and rides the refresh path`() {
        for (t in probeTargets) {
            assertNull("no speculative writes on unmatched hardware", FpsEnforcementPlan.resolve(unknown, t, panel120).capFps)
        }
        assertEquals(60, FpsEnforcementPlan.resolve(unknown, 60, panel120).refreshHz)
        assertFalse("a panel pinned AT the target genuinely enforces it", FpsEnforcementPlan.resolve(unknown, 60, panel120).targetOnly)
        assertEquals("30 rides its clean multiple", 60, FpsEnforcementPlan.resolve(unknown, 30, panel120).refreshHz)
        assertTrue(FpsEnforcementPlan.resolve(unknown, 30, panel120).targetOnly)
    }

    @Test
    fun `a device bounded to 60 by its vendor tile gets the 60Hz grid, not a special case`() {
        // The Thor. Its ceiling arrives as a NARROWED rate list (RefreshRatePlan.effectiveRates), so the
        // same law applies: at a 60 ceiling the panel max is 60 ⇒ {30,60}, and a 60 target caps with the
        // panel pinned at 60. No per-device flag anywhere in this file.
        val tileBounded = listOf(60)
        assertEquals(listOf(30, 60), FpsEnforcementPlan.offeredTargets(sd8gen2, tileBounded))
        val e = FpsEnforcementPlan.resolve(sd8gen2, 60, tileBounded)
        assertEquals("60 divides 60 — a real cap", 60, e.capFps)
        assertEquals("pinned to the highest mode it may reach", 60, e.refreshHz)
        assertFalse(e.targetOnly)
        // 120 can never be emitted while the tile bounds the list to 60 — the safety property that
        // replaced the old hard-coded Thor clamp.
        assertNull(FpsEnforcementPlan.resolve(sd8gen2, 120, tileBounded).capFps)
        assertEquals(60, FpsEnforcementPlan.resolve(sd8gen2, 120, tileBounded).refreshHz)
    }

    @Test
    fun `an unreadable panel enforces nothing rather than guessing`() {
        val e = FpsEnforcementPlan.resolve(odin, 60, emptyList())
        assertNull("never write a refresh rate we can't prove is a real mode", e.refreshHz)
        assertNull(e.capFps)
        assertTrue(e.targetOnly)
    }

    @Test
    fun `legacy Max target rides the panel max`() {
        assertEquals(120, FpsEnforcementPlan.refreshFor(0, listOf(60, 90, 120)))
        assertEquals(120, FpsEnforcementPlan.resolve(odin, 0, panel120).refreshHz)
        assertNull("Max is not a cap", FpsEnforcementPlan.resolve(odin, 0, panel120).capFps)
    }

    @Test
    fun `refreshFor picks the smallest clean multiple, then the smallest rate at or above, then max`() {
        val rates = listOf(60, 90, 120)
        assertEquals("30 divides 60", 60, FpsEnforcementPlan.refreshFor(30, rates))
        assertEquals("40 divides only 120", 120, FpsEnforcementPlan.refreshFor(40, rates))
        assertEquals(90, FpsEnforcementPlan.refreshFor(90, rates))
        assertEquals("no clean multiple, no rate ≥ 200 ⇒ panel max", 120, FpsEnforcementPlan.refreshFor(200, rates))
        assertEquals("no clean multiple of 100 ⇒ smallest rate ≥ 100", 120, FpsEnforcementPlan.refreshFor(100, rates))
        assertNull(FpsEnforcementPlan.refreshFor(60, emptyList()))
    }

    // ── The invariant that stops the whole bug class ───────────────────────────────────────────────

    @Test
    fun `HARD RULE — a refresh write is a real panel mode and a cap is always a true divisor`() {
        val panels = listOf(listOf(60, 120), listOf(60), listOf(60, 90, 120), listOf(120), listOf(60, 90, 120, 144))
        for (profile in listOf(odin, sd8gen2, unknown)) {
            for (panel in panels) {
                for (t in probeTargets) {
                    val e = FpsEnforcementPlan.resolve(profile, t, panel)
                    e.refreshHz?.let { hz ->
                        assertTrue("refresh $hz must be a real mode of $panel", hz in panel)
                    }
                    e.capFps?.let { cap ->
                        assertTrue("a cap needs a mechanism", profile.capMechanism != CapMechanism.NONE)
                        val hz = e.refreshHz
                        assertTrue("a cap pins a real panel mode", hz != null)
                        assertEquals("cap $cap must divide the pinned rate $hz exactly", 0, hz!! % cap)
                        assertTrue("cap $cap must be in the derived grid", cap in FpsEnforcementPlan.capRatesFor(hz))
                    }
                }
            }
        }
    }

    // ── Multi-mode panels (AYANEO Pocket FIT Elite: 60/90/120/144) ─────────────────────────────────

    private val panel144 = listOf(60, 90, 120, 144)

    @Test
    fun `a 144 Hz panel offers every target that paces on one of its modes - 60 included`() {
        assertEquals(
            listOf(30, 36, 40, 45, 48, 60, 72, 90, 120, 144),
            FpsEnforcementPlan.offeredTargets(odin, panel144),
        )
    }

    @Test
    fun `a cap paces at the highest panel mode it divides`() {
        val expected = mapOf(30 to 120, 36 to 144, 40 to 120, 45 to 90, 48 to 144, 60 to 120, 72 to 144, 90 to 90, 120 to 120, 144 to 144)
        for ((target, hz) in expected) {
            val e = FpsEnforcementPlan.resolve(odin, target, panel144)
            assertEquals("cap for $target", target, e.capFps)
            assertEquals("panel for $target", hz, e.refreshHz)
            assertFalse(e.targetOnly)
        }
    }

    @Test
    fun `a cap measured not to pace on a device is never offered or sent there`() {
        // Pocket FIT Elite, Nine Kings with its own limit off and the clocks free (2026-11-26): 45 at 90 Hz read
        // 39.7-43.4 fps over 15 s, while 30 at 90 Hz held 29.5 and every other cap held within 1 fps.
        val aya = DeviceProfiles.POCKET_FIT_ELITE
        val offered = FpsEnforcementPlan.offeredTargets(aya, panel144)
        assertEquals(listOf(30, 36, 40, 48, 60, 72, 90, 120, 144), offered)
        assertNull(FpsEnforcementPlan.resolve(aya, 45, panel144).capFps)
        // the Odin (no exclusions) still offers 45 on the same panel
        assertTrue(45 in FpsEnforcementPlan.offeredTargets(odin, panel144))
    }

    @Test
    fun `60-120 and 60-only panels are unchanged by the multi-mode rule`() {
        for (profile in listOf(odin, sd8gen2)) {
            assertEquals(listOf(30, 40, 60, 120), FpsEnforcementPlan.offeredTargets(profile, panel120))
            assertEquals(listOf(30, 60), FpsEnforcementPlan.offeredTargets(profile, listOf(60)))
            for (t in listOf(30, 40, 60, 120)) assertEquals(120, FpsEnforcementPlan.resolve(profile, t, panel120).refreshHz)
            for (t in listOf(30, 60)) assertEquals(60, FpsEnforcementPlan.resolve(profile, t, listOf(60)).refreshHz)
        }
    }

    @Test
    fun `HARD RULE — every OFFERED target is enforceable on that device`() {
        for (profile in listOf(odin, sd8gen2, unknown)) {
            for (panel in listOf(listOf(60, 120), listOf(60), listOf(60, 90, 120), panel144)) {
                for (t in FpsEnforcementPlan.offeredTargets(profile, panel)) {
                    val e = FpsEnforcementPlan.resolve(profile, t, panel)
                    assertFalse(
                        "offered target $t on ${profile.name} @ $panel is target-only — a chip that lies",
                        e.targetOnly,
                    )
                }
            }
        }
    }
}
