package com.kei.pulse.ui.shots

import androidx.compose.ui.test.junit4.createComposeRule
import com.kei.pulse.model.PulseThemeId
import com.kei.pulse.ui.shots.ShotSupport.shoot
import com.kei.pulse.ui.v2.SettingsCategory
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The 2.0 Settings screen (category list, detail pane, overlay preview) — run with -Ppulse.shots=1. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w1280dp-h720dp-land-mdpi")
class SettingsShotTest {
    @get:Rule val rule = createComposeRule()

    @Before fun gate() = ShotSupport.requireShots()

    private fun render(name: String, theme: PulseThemeId, category: SettingsCategory) {
        rule.mainClock.autoAdvance = false
        rule.setContent { ShotScreens.Settings(ShotScreens.settingsFor(theme), category) }
        rule.mainClock.advanceTimeBy(600)
        rule.shoot(name)
    }

    @Test fun signalOverlay() = render("settings_signal_overlay", PulseThemeId.SIGNAL, SettingsCategory.OVERLAY)
    @Test fun crimsonOverlay() = render("settings_crimson_overlay", PulseThemeId.CRIMSON, SettingsCategory.OVERLAY)
    @Test fun cyberpunkOverlay() = render("settings_cyberpunk_overlay", PulseThemeId.CYBERPUNK, SettingsCategory.OVERLAY)
    @Test fun roninOverlay() = render("settings_ronin_overlay", PulseThemeId.RONIN, SettingsCategory.OVERLAY)
    @Test fun adastraOverlay() = render("settings_adastra_overlay", PulseThemeId.ADASTRA, SettingsCategory.OVERLAY)
    @Test fun signalAppearance() = render("settings_signal_appearance", PulseThemeId.SIGNAL, SettingsCategory.APPEARANCE)
    @Test fun signalGeneral() = render("settings_signal_general", PulseThemeId.SIGNAL, SettingsCategory.GENERAL)
    @Test fun signalProfiles() = render("settings_signal_profiles", PulseThemeId.SIGNAL, SettingsCategory.PROFILES)
    @Test fun signalDiagnostics() = render("settings_signal_diagnostics", PulseThemeId.SIGNAL, SettingsCategory.DIAGNOSTICS)

    @Test @Config(qualifiers = "w960dp-h540dp-land-xhdpi")
    fun signalOverlaySmall() = render("settings_signal_overlay_960", PulseThemeId.SIGNAL, SettingsCategory.OVERLAY)

    @Test @Config(qualifiers = "w480dp-h900dp-port-xhdpi")
    fun signalNarrowList() = render("settings_signal_narrow", PulseThemeId.SIGNAL, SettingsCategory.GENERAL)
}
