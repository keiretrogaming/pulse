package com.kei.pulse.model

import com.kei.pulse.data.AutoTuneController
import com.kei.pulse.data.FanController
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pins every per-device invariant row AND asserts the legacy consumers agree with the table — so a device
 * fact can never again live (and silently diverge) in two places. The bug class: an assumption true on the
 * Odin, false on the Thor/RP6, baked into imperative code.
 */
class DeviceProfilesTest {

    @Test fun `the Odin 3 Portal is an Odin 3 whose AAA Max limits are locked, nothing else`() {
        val portal = DeviceProfiles.forDevice("CQ8725S") { "Odin3 Portal" }
        assertEquals(DeviceProfiles.ODIN3_PORTAL, portal)
        assertTrue(portal.fullSpeedLocksCpu)
        assertEquals(DeviceProfiles.ODIN3, portal.copy(name = DeviceProfiles.ODIN3.name, fullSpeedLocksCpu = false))
        for (other in listOf("Odin3", "Odin3 Ultra", "", null)) {
            assertEquals(other, DeviceProfiles.ODIN3, DeviceProfiles.forDevice("CQ8725S") { other })
        }
        assertEquals(DeviceProfiles.SD8GEN2, DeviceProfiles.forDevice("QCS8550") { "Odin3 Portal" })
    }

    @Test fun `AAA Max holds the Performance governor everywhere but on the Duo`() {
        assertEquals("Balanced", DeviceProfiles.DUO_LITE_PLUS.governorLabel(PowerTier.MAX))
        val all = DeviceProfiles.run { listOf(ODIN3, ODIN3_PORTAL, SD8GEN2, POCKET_FIT_ELITE, UNKNOWN, DUO_LITE_PLUS) }
        for (p in all - DeviceProfiles.DUO_LITE_PLUS) assertEquals(p.name, "Performance", p.governorLabel(PowerTier.MAX))
        for (p in all) for (t in PowerTier.entries - PowerTier.MAX) assertEquals("${p.name} $t", t.governorLabel, p.governorLabel(t))
        // only where the maker's app was seen lowering an open limit
        assertEquals(listOf(DeviceProfiles.ODIN3_PORTAL, DeviceProfiles.DUO_LITE_PLUS), all.filter { it.fullSpeedLocksCpu })
    }

    @Test
    fun `soc resolution maps the three known devices and falls back conservatively`() {
        assertEquals(DeviceProfiles.ODIN3, DeviceProfiles.forSoc("CQ8725S"))
        assertEquals(DeviceProfiles.ODIN3, DeviceProfiles.forSoc(" cq8725s ")) // trims + case-insensitive
        assertEquals(DeviceProfiles.SD8GEN2, DeviceProfiles.forSoc("QCS8550"))
        assertEquals(DeviceProfiles.UNKNOWN, DeviceProfiles.forSoc(null))
        assertEquals(DeviceProfiles.UNKNOWN, DeviceProfiles.forSoc("SM8650"))
        assertEquals(DeviceProfiles.POCKET_FIT_ELITE, DeviceProfiles.forSoc("SM8750P"))
    }

    @Test
    fun `pocket fit elite row - the odin's chip settings, A16 custom-mode cap, 60-90-120-144 panel`() {
        val p = DeviceProfiles.POCKET_FIT_ELITE
        // the same CPU/GPU family as the Odin's Dragonwing Q8 (identical cpufreq + kgsl tables, recon 2026-11-26)
        // + PRIME_LIMIT, the AYANEO's alone (2026-12-29): its prime cores never left their limit
        assertEquals(DeviceProfiles.ODIN3.controllerRails + ControllerRail.PRIME_LIMIT, p.controllerRails)
        assertTrue(p.appliesOdinPowerTuning)
        assertTrue(p.autoTdpWritesCpuMax)
        assertEquals(CapMechanism.GAME_MODE_CUSTOM, p.capMechanism)
        assertFalse(p.a13ShellFpsOverride)
        assertEquals(listOf(60, 90, 120, 144), p.panelRates)
        // the fallback panel still offers 60 (the 144 Hz grid alone would not pace it)
        assertTrue(60 in FpsEnforcementPlan.offeredTargets(p, emptyList()))
    }

    @Test
    fun `only the pocket fit elite holds the session governor - its mode button switches governors`() {
        // AYANEO's mode button sets the governor (Eco = powersave held a game at 34 fps under AutoTDP, 2026-11-27);
        // AYN's modes never touch it (measured on the Odin twice), so every other row keeps the 2.0.2 behavior.
        assertTrue(DeviceProfiles.POCKET_FIT_ELITE.holdsSessionGovernor)
        for (p in listOf(DeviceProfiles.ODIN3, DeviceProfiles.SD8GEN2, DeviceProfiles.UNKNOWN)) {
            assertFalse(p.name, p.holdsSessionGovernor)
        }
    }

    @Test
    fun `only the pocket fit elite hands the clocks back to the vendor's own mode`() {
        // AYANEO keeps its five modes in /data/system/aya (2026-12-04); AYN's modes only raise floors and keep no such
        // file, so every other row keeps handing back what it captured.
        assertTrue(DeviceProfiles.POCKET_FIT_ELITE.followsVendorModes)
        for (p in listOf(DeviceProfiles.ODIN3, DeviceProfiles.SD8GEN2, DeviceProfiles.UNKNOWN)) {
            assertFalse(p.name, p.followsVendorModes)
        }
    }

    @Test
    fun `only the pocket fit elite swaps schedutil for walt between games`() {
        // The owner's choice (2026-12-21). Every other row runs walt from the factory: nothing to swap, nothing to write.
        assertTrue(DeviceProfiles.POCKET_FIT_ELITE.waltBetweenGames)
        for (p in listOf(DeviceProfiles.ODIN3, DeviceProfiles.SD8GEN2, DeviceProfiles.DUO_LITE_PLUS, DeviceProfiles.UNKNOWN)) {
            assertFalse(p.name, p.waltBetweenGames)
        }
    }

    @Test
    fun `only the pocket fit elite clears the stuck Qualcomm CPU floor`() {
        // Its video-mode panel makes the display service leave a CPU-max request held (2026-11-30); the Odin 3 runs the same
        // service with a command-mode panel and never hits it — and no AYN or Retroid row may ever restart a vendor service.
        assertTrue(DeviceProfiles.POCKET_FIT_ELITE.clearsStuckVendorFloor)
        for (p in listOf(DeviceProfiles.ODIN3, DeviceProfiles.SD8GEN2, DeviceProfiles.UNKNOWN)) {
            assertFalse(p.name, p.clearsStuckVendorFloor)
        }
    }

    @Test
    fun `dual-internal-display detection matches the thor family only`() {
        // The Screen-2 fix's product-model prong: the SoC can't distinguish Thor from RP6 (both QCS8550).
        // startsWith so future "AYN Thor Pro/Max" variants route to the safe per-display refresh path too.
        assertTrue(DeviceProfiles.hasDualInternalDisplays("AYN Thor"))
        assertTrue(DeviceProfiles.hasDualInternalDisplays(" ayn thor pro "))
        assertFalse(DeviceProfiles.hasDualInternalDisplays("Odin3"))
        assertFalse(DeviceProfiles.hasDualInternalDisplays("Retroid Pocket 6"))
        assertFalse(DeviceProfiles.hasDualInternalDisplays(null))
    }

    @Test
    fun `odin row - floored prime, A15 cap syntax, 60-120 panel, watt tuning on`() {
        val p = DeviceProfiles.ODIN3
        assertTrue(p.primeIsVendorFloored)
        assertEquals(CapMechanism.GAME_MODE_CUSTOM, p.capMechanism)
        assertEquals(listOf(60, 120), p.panelRates)
        assertTrue(p.appliesOdinPowerTuning)
        assertEquals(FanController.SMART, p.fanReleaseMode)
    }

    @Test
    fun `sd 8 gen 2 row - scaling prime, A13 overlay cap syntax, NO 90hz panel mode, watt tuning off`() {
        val p = DeviceProfiles.SD8GEN2
        assertFalse("the 8 Gen 2 prime genuinely scales — the Odin watt cap/settle must not apply", p.primeIsVendorFloored)
        // A13 DOES have a per-app cap — the long-held "it doesn't" was a syntax error (`--mode 4` is A14+).
        // This row is THE RP6 FIX: it used to read honorsGameModeFpsCap=false, which is why the device sent
        // no cap at all and AutoTDP could only nudge the panel refresh.
        assertEquals(CapMechanism.GAME_MODE_OVERLAY, p.capMechanism)
        // Measured on the RP6 2026-07-24 via Display.supportedModes. The old table claimed a 90 Hz mode that
        // does not exist on either unit — the phantom fact that made AutoTDP offer an unreachable 90 target.
        assertEquals(listOf(60, 120), p.panelRates)
        assertFalse("neither the Thor nor the RP6 has a 90 Hz panel mode", 90 in p.panelRates)
        assertFalse(p.appliesOdinPowerTuning)
        assertEquals(FanController.SMART, p.fanReleaseMode)
    }

    @Test
    fun `unknown device gets conservative defaults and NEVER a speculative cap write`() {
        val p = DeviceProfiles.UNKNOWN
        assertFalse(p.primeIsVendorFloored)
        assertEquals("a cap we can't prove clears must never be written", CapMechanism.NONE, p.capMechanism)
        assertFalse(p.appliesOdinPowerTuning)
        assertEquals(FanController.SMART, p.fanReleaseMode)
    }

    // ── Consumers must agree with the table (no second copy of a device fact) ───────────────────────

    @Test
    fun `perappconfig fps targets delegate to the derived grid, never to a second copy of the facts`() {
        val panel = listOf(60, 120)
        for (soc in listOf("CQ8725S", "QCS8550", null, "SM8650")) {
            // Every SoC resolves through FpsEnforcementPlan — one law, no per-device list, no topology
            // special case. The Thor's bound now arrives as a NARROWED rate list (the vendor tile ceiling
            // via RefreshRatePlan.effectiveRates), not as a second copy of a device fact in here.
            assertEquals(
                soc ?: "null",
                FpsEnforcementPlan.offeredTargets(DeviceProfiles.forSoc(soc), panel),
                PerAppConfig.fpsTargetsFor(soc, panel),
            )
        }
    }

    @Test
    fun `autotune odin power tuning delegates to the table`() {
        for (soc in listOf("CQ8725S", "QCS8550", null, "SM8650")) {
            assertEquals(
                soc ?: "null",
                DeviceProfiles.forSoc(soc).appliesOdinPowerTuning,
                AutoTuneController.appliesOdinPowerTuning(soc),
            )
        }
    }

    @Test
    fun `only the pocket fit elite limits its prime cores`() {
        for (p in listOf(DeviceProfiles.ODIN3, DeviceProfiles.ODIN3_PORTAL, DeviceProfiles.SD8GEN2, DeviceProfiles.DUO_LITE_PLUS, DeviceProfiles.UNKNOWN)) {
            assertFalse(p.name, ControllerRail.PRIME_LIMIT in p.controllerRails)
        }
        for (model in listOf("AYN Thor", "Odin3", "Odin3 Portal", "Retroid Pocket Nova", "Retroid Pocket Duo Lite Plus")) {
            assertFalse(model, ControllerRail.PRIME_LIMIT in DeviceProfiles.modelRails(model))
        }
    }

    // ── The AutoTDP controller rails (2026-11-21 plan): each one is switched on per device only after its own A/B ──

    @Test
    fun `controller rails - the odin runs the proven ones, every other device the 1-20 controller`() {
        // + THERMAL_STANDDOWN (2026-11-22, Portal heavy city: the ceilings cut the main cluster the game was bound on)
        assertEquals(
            setOf(
                ControllerRail.RAISE_WRITTEN_ONLY, ControllerRail.LATE_FRAME, ControllerRail.KNEE_MEMORY, ControllerRail.MAIN_FLOOR,
                ControllerRail.THERMAL_STANDDOWN, ControllerRail.ANDROID_THERMAL, ControllerRail.THERMAL_BUDGET,
                ControllerRail.MAIN_CEILING,
            ),
            DeviceProfiles.ODIN3.controllerRails,
        )
        // SD 8 Gen 2: the Odin's controller rails after their own A/B (Phase 4, the Retroid Pocket Nova) + the GPU
        // level-table fix (the Thor + the Nova); the Thor's heat stand-down stays the Thor's by model
        assertEquals(
            setOf(ControllerRail.RAISE_WRITTEN_ONLY, ControllerRail.LATE_FRAME, ControllerRail.KNEE_MEMORY, ControllerRail.LEVEL_STEPS),
            DeviceProfiles.SD8GEN2.controllerRails,
        )
        // the A13 shell fps override: the SD 8 Gen 2 row only (set + clear proven on its firmwares); never the Odin's
        // custom-mode path or unknown hardware
        assertTrue(DeviceProfiles.SD8GEN2.a13ShellFpsOverride)
        assertFalse(DeviceProfiles.ODIN3.a13ShellFpsOverride)
        assertFalse(DeviceProfiles.UNKNOWN.a13ShellFpsOverride)
        assertTrue(DeviceProfiles.UNKNOWN.controllerRails.isEmpty())
    }

    @Test
    fun `rail lists parse leniently and label canonically`() {
        assertEquals(setOf(ControllerRail.RAISE_WRITTEN_ONLY, ControllerRail.LATE_FRAME),
            ControllerRail.parseList("late_frame, RAISE_WRITTEN_ONLY"))
        assertEquals(emptySet<ControllerRail>(), ControllerRail.parseList("none"))
        assertEquals(emptySet<ControllerRail>(), ControllerRail.parseList(null))
        assertEquals(setOf(ControllerRail.KNEE_MEMORY), ControllerRail.parseList("bogus,KNEE_MEMORY\n"))
        assertEquals("none", ControllerRail.label(emptySet()))
        assertEquals("RAISE_WRITTEN_ONLY,LATE_FRAME",
            ControllerRail.label(setOf(ControllerRail.LATE_FRAME, ControllerRail.RAISE_WRITTEN_ONLY)))
        ControllerRail.entries.forEach { r -> assertEquals(setOf(r), ControllerRail.parseList(ControllerRail.label(setOf(r)))) }
    }

    @Test
    fun `autotdp writes no CPU max on the SD 8 Gen 2 only`() {
        // Thor A/Bs vs stock clocks (2026-11-22): the LITTLE cap cost Coffee Talk 2x late frames for no watts;
        // uncapped, Coffee Talk and Thronefall both matched stock. The Odin keeps its main-cluster harvest.
        assertFalse(DeviceProfiles.SD8GEN2.autoTdpWritesCpuMax)
        assertTrue(DeviceProfiles.ODIN3.autoTdpWritesCpuMax)
        assertTrue(DeviceProfiles.UNKNOWN.autoTdpWritesCpuMax)
    }
}
