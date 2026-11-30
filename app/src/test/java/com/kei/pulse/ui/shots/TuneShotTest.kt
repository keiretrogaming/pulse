package com.kei.pulse.ui.shots

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performClick
import com.kei.pulse.model.AppSettings
import com.kei.pulse.model.PowerTier
import com.kei.pulse.model.PulseThemeId
import com.kei.pulse.ui.shots.ShotSupport.shoot
import com.kei.pulse.ui.theme.PulseTheme
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Renders the 2.0 Tune screen in every theme (1280×720 dp, the boards' size) — run with -Ppulse.shots=1. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w1280dp-h720dp-land-mdpi")
class TuneShotTest {
    @get:Rule val rule = createComposeRule()

    @Before fun gate() = ShotSupport.requireShots()

    private fun render(name: String, settings: AppSettings, autoTdp: Boolean = true, tier: PowerTier = PowerTier.BALANCED) {
        rule.mainClock.autoAdvance = false
        rule.setContent { ShotScreens.Tune(settings, autoTdp, tier) }
        // Let the 1.5 s telemetry loop fill the two-minute trace.
        repeat(130) { rule.mainClock.advanceTimeBy(1_000) }
        rule.shoot(name)
    }

    @Test fun signal() = render("tune_signal", AppSettings(themeId = PulseThemeId.SIGNAL))
    @Test fun crimson() = render("tune_crimson", AppSettings(themeId = PulseThemeId.CRIMSON))
    @Test fun cyberpunk() = render("tune_cyberpunk", AppSettings(themeId = PulseThemeId.CYBERPUNK))
    @Test fun ronin() = render("tune_ronin", AppSettings(themeId = PulseThemeId.RONIN))
    @Test fun adastra() = render("tune_adastra", AppSettings(themeId = PulseThemeId.ADASTRA))
    @Test fun signalTierCustom() = render("tune_signal_custom", AppSettings(themeId = PulseThemeId.SIGNAL), autoTdp = false, tier = PowerTier.CUSTOM)

    /** 2x density on a 1080p handheld = 960 × 540 dp: the layout must still fit. */
    @Test @Config(qualifiers = "w960dp-h540dp-land-xhdpi")
    fun signalSmall() = render("tune_signal_960", AppSettings(themeId = PulseThemeId.SIGNAL))

    /** A narrow portrait window (split screen / a portrait panel): one column. */
    @Test @Config(qualifiers = "w480dp-h900dp-port-xhdpi")
    fun cyberpunkNarrow() = render("tune_cyberpunk_narrow", AppSettings(themeId = PulseThemeId.CYBERPUNK))

    /** The fan card's Edit opens the fan controls in place. */
    @Test fun signalFanEdit() {
        rule.mainClock.autoAdvance = false
        rule.setContent { ShotScreens.Tune(AppSettings(themeId = PulseThemeId.SIGNAL), autoTdp = true) }
        rule.mainClock.advanceTimeBy(2_000)
        rule.onAllNodesWithText("Edit")[0].performClick()
        rule.mainClock.advanceTimeBy(1_000)
        rule.shoot("tune_signal_fan_edit")
    }
}
