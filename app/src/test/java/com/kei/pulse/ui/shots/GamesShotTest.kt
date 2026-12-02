package com.kei.pulse.ui.shots

import androidx.compose.ui.test.junit4.createComposeRule
import com.kei.pulse.model.AppSettings
import com.kei.pulse.model.PulseThemeId
import com.kei.pulse.ui.shots.ShotSupport.shoot
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The 2.0 Games (per-app profiles) screen with a few fake launcher apps — run with -Ppulse.shots=1. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w1280dp-h720dp-land-mdpi")
class GamesShotTest {
    @get:Rule val rule = createComposeRule()

    @Before fun gate() = ShotSupport.requireShots()

    private fun render(name: String, theme: PulseThemeId) {
        ShotScreens.installFakeGames()
        rule.mainClock.autoAdvance = false
        rule.setContent { ShotScreens.Games(AppSettings(themeId = theme)) }
        repeat(6) {
            Thread.sleep(150)
            rule.mainClock.advanceTimeBy(200)
        }
        rule.shoot(name)
    }

    @Test fun signal() = render("games_signal", PulseThemeId.SIGNAL)
    @Test fun ronin() = render("games_ronin", PulseThemeId.RONIN)
    @Test fun eclipse() = render("games_eclipse", PulseThemeId.ECLIPSE)
}
