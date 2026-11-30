package com.kei.pulse.appwatch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Truth table for [ForegroundClassifier] — the neutral-foreground guard behind "the OSD must not pop up
 * over Settings" and "the global-default AutoTDP must not bind to a Settings screen".
 */
class ForegroundClassifierTest {

    private val self = "com.kei.pulse"
    private val systemUi = setOf("com.android.systemui", "com.android.settings")
    private val home = setOf("com.android.launcher3")
    private val ime = setOf("com.google.android.inputmethod.latin")

    private fun neutral(pkg: String) =
        ForegroundClassifier.isNeutralPackage(pkg, self, systemUi, home, ime)

    // --- Settings surfaces -------------------------------------------------------------------------

    @Test fun aospSettingsIsNeutral() = assertTrue(neutral("com.android.settings"))

    @Test fun aospSettingsSearchIsNeutral() = assertTrue(neutral("com.android.settings.intelligence"))

    /** The regression this commit fixes: the Odin's VENDOR settings app is `com.odin.settings`, not the
     *  AOSP package, so it slipped past the old `startsWith("com.android.settings")`-only guard and the
     *  OSD popped up over the device Settings menu. */
    @Test fun odinVendorSettingsIsNeutral() = assertTrue(neutral("com.odin.settings"))

    @Test fun siblingVendorSettingsIsNeutral() {
        // Same `*.settings` vendor convention on the other AYN/Retroid devices.
        assertTrue(neutral("com.thor.settings"))
        assertTrue(neutral("com.retroid.settings"))
    }

    @Test fun isSettingsPackageMatchesPrefixAndSuffix() {
        assertTrue(ForegroundClassifier.isSettingsPackage("com.android.settings"))
        assertTrue(ForegroundClassifier.isSettingsPackage("com.android.settings.intelligence"))
        assertTrue(ForegroundClassifier.isSettingsPackage("com.odin.settings"))
        assertFalse(ForegroundClassifier.isSettingsPackage("app.gamenative"))
    }

    // --- Other neutral surfaces --------------------------------------------------------------------

    @Test fun selfIsNeutral() = assertTrue(neutral(self))

    @Test fun systemUiIsNeutral() = assertTrue(neutral("com.android.systemui"))

    @Test fun homeLauncherIsNeutral() = assertTrue(neutral("com.android.launcher3"))

    @Test fun imeIsNeutral() = assertTrue(neutral("com.google.android.inputmethod.latin"))

    // --- Real apps/games are NOT neutral (still tuned + still get the OSD) --------------------------

    @Test fun gameIsNotNeutral() = assertFalse(neutral("app.gamenative"))

    @Test fun namedGameIsNotNeutral() = assertFalse(neutral("com.unknownworlds.subnautica"))
    // --- the principled rule: no launcher entry ⇒ a system surface (2026-11) ---

    private fun neutral(pkg: String, hasLauncherEntry: Boolean) = ForegroundClassifier.isNeutralPackage(
        pkg = pkg,
        selfPackage = "com.kei.pulse",
        systemUiPackages = setOf("com.android.systemui", "com.android.settings"),
        homePackages = setOf("com.odin.launcher"),
        imePackages = setOf("com.google.android.inputmethod.latin"),
        hasLauncherEntry = hasLauncherEntry,
    )

    @Test fun `the Android share sheet is neutral - it has no launcher entry`() {
        // Field evidence: PulseXition enter pkg=com.android.intentresolver bind=global-AutoTDP.
        assertTrue(neutral("com.android.intentresolver", hasLauncherEntry = false))
    }

    @Test fun `the permission dialog and the package installer are neutral by the same rule`() {
        assertTrue(neutral("com.android.permissioncontroller", hasLauncherEntry = false))
        assertTrue(neutral("com.google.android.packageinstaller", hasLauncherEntry = false))
    }

    @Test fun `a system surface nobody has named yet is neutral without a code change`() {
        assertTrue(neutral("com.vendor.some.future.dialog", hasLauncherEntry = false))
    }

    @Test fun `a launchable app is still tunable`() {
        assertFalse(neutral("app.gamenative", hasLauncherEntry = true))
        assertFalse(neutral("com.android.chrome", hasLauncherEntry = true))
    }

    @Test fun `an unknown launcher answer defaults to tunable, never to neutral`() {
        assertFalse(
            ForegroundClassifier.isNeutralPackage(
                pkg = "app.gamenative",
                selfPackage = "com.kei.pulse",
                systemUiPackages = emptySet(),
                homePackages = emptySet(),
                imePackages = emptySet(),
            ),
        )
    }

    @Test fun `the named surfaces stay neutral even though they have launcher or home entries`() {
        assertTrue(neutral("com.android.settings", hasLauncherEntry = true))
        assertTrue(neutral("com.odin.settings", hasLauncherEntry = true))
        assertTrue(neutral("com.odin.launcher", hasLauncherEntry = true))
        assertTrue(neutral("com.google.android.inputmethod.latin", hasLauncherEntry = true))
        assertTrue(neutral("com.kei.pulse", hasLauncherEntry = true))
    }

    // --- A HOME app that is itself a game environment (DroidDeck: Steam + Proton inside its own app) ---

    private val droidDeck = "com.droiddeck.launcher"
    private fun neutralAsHome(pkg: String, homeIsGame: Boolean, hasLauncherEntry: Boolean = true) =
        ForegroundClassifier.isNeutralPackage(
            pkg, self, systemUi, home + droidDeck, ime,
            hasLauncherEntry = hasLauncherEntry,
            homeIsGameEnvironment = homeIsGame,
        )

    /** 2026-11-14 Odin: PC games run INSIDE DroidDeck, which is also the HOME app, so the OSD, the Quick
     *  Access bar and global AutoTDP all stood down over them. Android classes DroidDeck as a game. */
    @Test fun `a game-category home app is not neutral`() =
        assertFalse(neutralAsHome(droidDeck, homeIsGame = true))

    @Test fun `an ordinary home launcher stays neutral`() {
        assertTrue(neutralAsHome("com.android.launcher3", homeIsGame = false))
        assertTrue(neutralAsHome(droidDeck, homeIsGame = false))
    }

    @Test fun `game category never un-neutrals PULSE, systemui, Settings, an IME or a no-launcher surface`() {
        assertTrue(neutralAsHome("com.kei.pulse", homeIsGame = true))
        assertTrue(neutralAsHome("com.android.systemui", homeIsGame = true))
        assertTrue(neutralAsHome("com.odin.settings", homeIsGame = true))
        assertTrue(neutralAsHome("com.google.android.inputmethod.latin", homeIsGame = true))
        assertTrue(neutralAsHome(droidDeck, homeIsGame = true, hasLauncherEntry = false))
    }

    // --- Thor: the second panel's home activity is not a main-screen foreground change ---

    @Test fun `the second-screen home activity is recognised by its resolved class`() {
        val known = setOf("com.ayn.launcher.SecondScreenHome")
        assertTrue(ForegroundClassifier.isSecondaryHomeActivity("com.ayn.launcher.SecondScreenHome", known))
    }

    @Test fun `the vendor naming convention is the fallback when nothing resolves`() {
        assertTrue(
            ForegroundClassifier.isSecondaryHomeActivity("com.iisu.iisulauncher.SecondaryHomeActivity", emptySet()),
        )
    }

    @Test fun `ordinary activities and missing class names are never skipped`() {
        assertFalse(ForegroundClassifier.isSecondaryHomeActivity("app.gamenative.MainActivity", emptySet()))
        assertFalse(ForegroundClassifier.isSecondaryHomeActivity("com.iisu.iisulauncher.HomeActivity", emptySet()))
        assertFalse(ForegroundClassifier.isSecondaryHomeActivity(null, emptySet()))
        assertFalse(ForegroundClassifier.isSecondaryHomeActivity("", setOf("x")))
    }

    // --- The Quick Settings tile's panel is drawn over the game like the pull-down it came from: opening it must not
    //     end the game's session (any other PULSE screen still does) ---

    @Test fun `the tile panel is not a change of foreground app`() {
        assertTrue(ForegroundClassifier.isTilePanelActivity("com.kei.pulse.TileControlActivity"))
        assertFalse(ForegroundClassifier.isTilePanelActivity("com.kei.pulse.MainActivity"))
        assertFalse(ForegroundClassifier.isTilePanelActivity("com.droiddeck.launcher.FrontEndActivity"))
        assertFalse(ForegroundClassifier.isTilePanelActivity(null))
    }

    @Test fun `the tile panel class it names is the real one`() {
        assertTrue(ForegroundClassifier.isTilePanelActivity(com.kei.pulse.TileControlActivity::class.java.name))
    }

    // --- PULSE's own UI hides the OSD only when it is on the MAIN display (2026-11-15, Thor: PULSE open on
    //     Screen-2 (display 4) made Subnautica on the main panel read neutral=true — no OSD, no QA combo) ---

    @Test fun `PULSE's UI on the main display covers the game`() =
        assertTrue(ForegroundClassifier.uiCoversForeground(0))

    @Test fun `PULSE's UI on a second screen does not cover the game on the main panel`() =
        assertFalse(ForegroundClassifier.uiCoversForeground(4))

    @Test fun `an unknown UI display keeps the old rule - PULSE's UI covers the screen`() =
        assertTrue(ForegroundClassifier.uiCoversForeground(null))

    // --- The MAIN display's real top app (2026-11-15, Thor: PULSE opened on Screen-2 mid-game was the newest
    //     ACTIVITY_RESUMED event — UsageEvents carry no display — and AutoTDP exited Subnautica 5 s later) ---

    @Test fun `the main display's top package is parsed from the real dumpsys line`() = assertEquals(
        "com.unknownworlds.subnautica",
        ForegroundClassifier.parseTopResumedPackage(
            "    topResumedActivity=ActivityRecord{46e532f u0 com.unknownworlds.subnautica/com.unity3d.player.UnityPlayerActivity} t52}",
        ),
    )

    @Test fun `a short activity name parses too`() = assertEquals(
        "com.kei.pulse",
        ForegroundClassifier.parseTopResumedPackage("topResumedActivity=ActivityRecord{8d59d51 u0 com.kei.pulse/.MainActivity} t54}"),
    )

    @Test fun `no line or an unexpected line gives no answer - the caller keeps the usage-event answer`() {
        assertEquals(null, ForegroundClassifier.parseTopResumedPackage(null))
        assertEquals(null, ForegroundClassifier.parseTopResumedPackage(""))
        assertEquals(null, ForegroundClassifier.parseTopResumedPackage("Display #0 (activities from top to bottom):"))
    }

    @Test fun `the main-display query fits one inline PServer call`() =
        assertTrue(ForegroundClassifier.MAIN_DISPLAY_TOP_CMD.length <= com.kei.pulse.root.RootStatements.INLINE_BUDGET)
}
