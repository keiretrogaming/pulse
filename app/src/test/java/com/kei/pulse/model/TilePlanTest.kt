package com.kei.pulse.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The Quick Settings tile's rules: what it says, what a tap does, and how a pick of AutoTDP takes effect. */
class TilePlanTest {
    private val on = AppSettings(pulseEnabled = true, activeTierLabel = PowerTier.CUSTOM.label)

    private fun face(s: AppSettings, root: Boolean = true, profile: String? = null) = TilePlan.face(s, root, profile)

    // ── what it says ──

    @Test
    fun saysAutoTdpAndItsTargetNotTheTierUnderneath() {
        // Portal, 2026-11-29: the AutoTDP default was on over a saved "Custom" tier and the tile said "Custom".
        val f = face(on.copy(autoTdpDefaultEnabled = true, autoTdpFpsTarget = 60))
        assertEquals("PULSE", f.label)
        // (Without "fps": Android cut "AutoTDP 60 fps" to "AutoTDP 60 f.." on the Portal's tile.)
        assertEquals("AutoTDP 60", f.subtitle)
        assertTrue(f.lit)
    }

    @Test
    fun anUncappedTargetReadsMax() {
        assertEquals("AutoTDP Max", face(on.copy(autoTdpDefaultEnabled = true, autoTdpFpsTarget = 0)).subtitle)
    }

    @Test
    fun saysTheTierWhenAutoTdpIsOff() {
        PowerTier.entries.forEach { t ->
            val f = face(on.copy(activeTierLabel = t.label))
            assertEquals(t.label, f.subtitle)
            assertTrue(f.lit)
        }
    }

    @Test
    fun anUnknownTierReadsCustom() {
        assertEquals("Custom", face(on.copy(activeTierLabel = "")).subtitle)
    }

    @Test
    fun namesASavedProfileThatIsApplied() {
        assertEquals("My Profile", face(on, profile = "My Profile").subtitle)
        assertTrue(face(on, profile = "My Profile").lit)
    }

    @Test
    fun theStockProfileIsNamedAndUnlit() {
        val f = face(on, profile = TilePlan.STOCK_PROFILE)
        assertEquals("Stock", f.subtitle)
        assertFalse(f.lit)
    }

    @Test
    fun autoTdpOutranksASavedProfile() {
        val s = on.copy(autoTdpDefaultEnabled = true, autoTdpFpsTarget = 60)
        assertEquals("AutoTDP 60", face(s, profile = "My Profile").subtitle)
    }

    @Test
    fun pulseOffReadsOffAndIsUnlitWhateverIsSaved() {
        val f = face(on.copy(pulseEnabled = false, autoTdpDefaultEnabled = true), profile = "My Profile")
        assertEquals("Off", f.subtitle)
        assertFalse(f.lit)
    }

    @Test
    fun noRootChannelReadsUnavailable() {
        val f = face(on, root = false)
        assertEquals("Unavailable", f.subtitle)
        assertFalse(f.lit)
    }

    @Test
    fun whenATapChangesTheModeTheModeIsTheHeadline() {
        val f = face(on.copy(tileTapBehavior = TileInteractionBehavior.CYCLE_PROFILES, activeTierLabel = PowerTier.BALANCED.label))
        assertEquals("Balanced", f.label)
        assertEquals("PULSE", f.subtitle)
    }

    @Test
    fun offAndUnavailableStayUnderThePulseNameEvenInThatMode() {
        val cycling = on.copy(tileTapBehavior = TileInteractionBehavior.CYCLE_PROFILES)
        assertEquals(TilePlan.Face("PULSE", "Off", false), face(cycling.copy(pulseEnabled = false)))
        assertEquals(TilePlan.Face("PULSE", "Unavailable", false), face(cycling, root = false))
    }

    // ── what a tap does ──

    @Test
    fun aTapDoesWhatTheUserPicked() {
        assertEquals(TilePlan.Tap.SHOW_PANEL, TilePlan.tap(on.copy(tileTapBehavior = TileInteractionBehavior.SHOW_DIALOG), true))
        assertEquals(TilePlan.Tap.NEXT_MODE, TilePlan.tap(on.copy(tileTapBehavior = TileInteractionBehavior.CYCLE_PROFILES), true))
        assertEquals(TilePlan.Tap.OPEN_APP, TilePlan.tap(on.copy(tileTapBehavior = TileInteractionBehavior.OPEN_APP), true))
    }

    @Test
    fun withPulseOffEveryTapOnlyOpensTheApp() {
        TileInteractionBehavior.entries.forEach { b ->
            assertEquals(TilePlan.Tap.OPEN_APP, TilePlan.tap(on.copy(pulseEnabled = false, tileTapBehavior = b), true))
        }
    }

    @Test
    fun withoutRootEveryTapOnlyOpensTheApp() {
        TileInteractionBehavior.entries.forEach { b ->
            assertEquals(TilePlan.Tap.OPEN_APP, TilePlan.tap(on.copy(tileTapBehavior = b), false))
        }
    }

    // ── cycling ──

    @Test
    fun cyclesThroughEveryModeAndBack() {
        val seen = generateSequence(TilePlan.Mode.AUTO_TDP) { TilePlan.next(it, autoTdpAllowed = true) }.take(6).toList()
        assertEquals(
            listOf(
                TilePlan.Mode.AUTO_TDP, TilePlan.Mode.MAX, TilePlan.Mode.BALANCED, TilePlan.Mode.POWER_SAVING,
                TilePlan.Mode.CUSTOM, TilePlan.Mode.AUTO_TDP,
            ),
            seen,
        )
    }

    @Test
    fun withoutUsageAccessTheCycleSkipsAutoTdp() {
        assertEquals(TilePlan.Mode.MAX, TilePlan.next(TilePlan.Mode.CUSTOM, autoTdpAllowed = false))
        assertEquals(TilePlan.Mode.MAX, TilePlan.next(TilePlan.Mode.AUTO_TDP, autoTdpAllowed = false))
    }

    @Test
    fun theCurrentModeComesFromTheSameSettingsTheFaceShows() {
        assertEquals(TilePlan.Mode.AUTO_TDP, TilePlan.current(on.copy(autoTdpDefaultEnabled = true)))
        assertEquals(TilePlan.Mode.BALANCED, TilePlan.current(on.copy(activeTierLabel = PowerTier.BALANCED.label)))
        assertEquals(TilePlan.Mode.CUSTOM, TilePlan.current(on.copy(activeTierLabel = "??")))
    }

    @Test
    fun everyTierHasAMode() {
        assertEquals(PowerTier.entries.toSet(), TilePlan.Mode.entries.mapNotNull { it.tier }.toSet())
    }

    // ── AutoTDP picked while the watcher runs ──

    @Test
    fun withNoGameBoundAutoTdpStartsFromOpenClocks() {
        assertEquals(
            TilePlan.AutoTdpRoute.FROM_HOME,
            TilePlan.autoTdpRoute(gameBound = false, gameFollowsGlobal = true, sessionRunning = false),
        )
    }

    @Test
    fun aGameOnTheGlobalModeWithItsSessionStoppedIsStartedAgain() {
        // AutoTDP -> a tier -> AutoTDP from the pull-down, all inside one game: the game stayed bound after the tier
        // pick, so the ordinary bind path (it acts on a CHANGE of game) would never start the session again.
        assertEquals(
            TilePlan.AutoTdpRoute.RESTART_GAME,
            TilePlan.autoTdpRoute(gameBound = true, gameFollowsGlobal = true, sessionRunning = false),
        )
    }

    @Test
    fun aRunningSessionOnTheGlobalModeIsLeftAlone() {
        assertEquals(
            TilePlan.AutoTdpRoute.ALREADY_ON,
            TilePlan.autoTdpRoute(gameBound = true, gameFollowsGlobal = true, sessionRunning = true),
        )
    }

    @Test
    fun aGameWithItsOwnProfileKeepsItAndAutoTdpWaitsForTheExit() {
        listOf(true, false).forEach { running ->
            assertEquals(
                TilePlan.AutoTdpRoute.AFTER_GAME,
                TilePlan.autoTdpRoute(gameBound = true, gameFollowsGlobal = false, sessionRunning = running),
            )
        }
    }

    // ── leaving a game after that ──

    @Test
    fun theExitAfterAnAutoTdpPickLandsOnOpenClocksNotTheOldTiersCaps() {
        val before = PerAppRestoreState(
            values = mapOf(0 to 2_400_000, 6 to 3_072_000),
            activeTierLabel = "Custom",
            fanMode = 4,
            refreshRateHz = 120,
            governor = "walt",
        ).retargetedTo(PowerTier.BALANCED)
        val after = before.retargetedToOpenClocks(mapOf(0 to 3_532_800, 6 to 4_320_000))
        assertEquals(mapOf(0 to 3_532_800, 6 to 4_320_000), after.values)
        assertEquals(null, after.reapplyTierOrNull)
        assertEquals("the tier underneath stays the one last picked", "Balanced", after.activeTierLabel)
        assertEquals(4, after.fanMode)
        assertEquals(120, after.refreshRateHz)
    }

    @Test
    fun theExitAfterAnAutoTdpPickDoesNotBringTheOldTiersGovernorBack() {
        val under = PerAppRestoreState(values = mapOf(0 to 1), activeTierLabel = "AAA / Max", governor = "performance")
        assertEquals("walt", under.retargetedToOpenClocks(mapOf(0 to 2), stockGovernor = "walt").governor)
        assertEquals("unknown kernel: keep what was captured", "performance", under.retargetedToOpenClocks(mapOf(0 to 2)).governor)
    }

    // ── what the user is told ──

    @Test
    fun thePanelSaysItInItsOwnWords() {
        assertEquals("Balanced is on", TilePlan.note(TilePlan.Mode.BALANCED, TilePlan.Outcome.APPLIED, 60))
        assertEquals("AutoTDP 60 fps is on", TilePlan.note(TilePlan.Mode.AUTO_TDP, TilePlan.Outcome.APPLIED, 60))
        assertEquals(
            "Balanced is set. This game keeps its own profile.",
            TilePlan.note(TilePlan.Mode.BALANCED, TilePlan.Outcome.GAME_KEEPS_OWN, 60),
        )
        assertEquals("Couldn't set Balanced", TilePlan.note(TilePlan.Mode.BALANCED, TilePlan.Outcome.FAILED, 60))
        assertEquals(
            "Custom is on. Nothing saved yet, set it up in the app.",
            TilePlan.note(TilePlan.Mode.CUSTOM, TilePlan.Outcome.NOTHING_SAVED, 60),
        )
    }

    @Test
    fun aTargetOrBiasPickedOverAGameSaysWhenItShows() {
        // The game is paused behind the panel, so a new frame rate can only be seen once it is closed.
        assertEquals("Target 40 fps. You'll see it back in the game.", TilePlan.targetNote(40, gameBehind = true))
        assertEquals("Target 40 fps", TilePlan.targetNote(40, gameBehind = false))
        assertEquals("Target Max", TilePlan.targetNote(0, gameBehind = false))
        assertEquals("Bias Smooth. You'll see it back in the game.", TilePlan.biasNote(AutoTdpBias.SMOOTH, gameBehind = true))
        assertEquals("Bias Smooth", TilePlan.biasNote(AutoTdpBias.SMOOTH, gameBehind = false))
    }

    @Test
    fun saysWhatHappened() {
        assertEquals("PULSE: Balanced", TilePlan.message(TilePlan.Mode.BALANCED, TilePlan.Outcome.APPLIED, 60))
        assertEquals("PULSE: AutoTDP 60 fps", TilePlan.message(TilePlan.Mode.AUTO_TDP, TilePlan.Outcome.APPLIED, 60))
        assertEquals(
            "Balanced is set. This game keeps its own profile.",
            TilePlan.message(TilePlan.Mode.BALANCED, TilePlan.Outcome.GAME_KEEPS_OWN, 60),
        )
        assertEquals("Couldn't set Balanced", TilePlan.message(TilePlan.Mode.BALANCED, TilePlan.Outcome.FAILED, 60))
        assertEquals(
            "PULSE: Custom. Nothing saved yet, set it up in the app.",
            TilePlan.message(TilePlan.Mode.CUSTOM, TilePlan.Outcome.NOTHING_SAVED, 60),
        )
    }
}
