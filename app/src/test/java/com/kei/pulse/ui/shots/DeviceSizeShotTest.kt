package com.kei.pulse.ui.shots

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.kei.pulse.model.AppSettings
import com.kei.pulse.model.OverlayElement
import com.kei.pulse.model.OverlayPreset
import com.kei.pulse.model.PulseThemeId
import com.kei.pulse.overlay.OverlayBody
import com.kei.pulse.overlay.OverlayConfig
import com.kei.pulse.overlay.QuickAccessNavIntent
import com.kei.pulse.ui.shots.ShotSupport.shoot
import com.kei.pulse.ui.theme.PulseTheme
import com.kei.pulse.ui.v2.SettingsCategory
import kotlinx.coroutines.flow.MutableSharedFlow
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The 2.0 screens at the real handheld size (832 × 468 dp, Odin 3 / Portal) — run with -Ppulse.shots=1. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = ShotScreens.DEVICE_QUALIFIERS)
class DeviceSizeShotTest {
    @get:Rule val rule = createComposeRule()

    @Before fun gate() = ShotSupport.requireShots()

    private fun quickAccess(name: String, theme: PulseThemeId, width: Dp, tabs: Int = 0, preset: OverlayPreset = OverlayPreset.COMPACT) {
        rule.mainClock.autoAdvance = false
        val nav = MutableSharedFlow<QuickAccessNavIntent>(extraBufferCapacity = 16)
        rule.setContent {
            ShotScreens.QuickAccessBar(
                AppSettings(themeId = theme, autoTdpDefaultEnabled = true, quickAccessEnabled = true, overlayPreset = preset, overlayScaleFull = 80),
                width,
                nav,
            )
        }
        rule.mainClock.advanceTimeBy(500)
        repeat(tabs) {
            nav.tryEmit(QuickAccessNavIntent.TAB_NEXT)
            rule.mainClock.advanceTimeBy(200)
        }
        nav.tryEmit(QuickAccessNavIntent.DOWN)
        rule.mainClock.advanceTimeBy(600)
        rule.shoot(name)
    }

    private fun fanPage(name: String, theme: PulseThemeId, hold: Boolean = false, width: Dp? = null) {
        rule.mainClock.autoAdvance = false
        rule.setContent {
            ShotScreens.FanPage(ShotScreens.settingsFor(theme), com.kei.pulse.data.FanController.CUSTOM, hold, width)
        }
        rule.mainClock.advanceTimeBy(1_500)
        rule.shoot(name)
    }

    @Test fun fanCyberpunk() = fanPage("dev_fan_cyberpunk", PulseThemeId.CYBERPUNK)
    @Test fun fanAdAstra() = fanPage("dev_fan_adastra", PulseThemeId.ADASTRA)
    @Test fun fanEclipse() = fanPage("dev_fan_eclipse", PulseThemeId.ECLIPSE)
    @Test fun fanRoninHold() = fanPage("dev_fan_ronin_hold", PulseThemeId.RONIN, hold = true)
    @Test fun fanSignalNarrow() = fanPage("dev_fan_signal_narrow", PulseThemeId.SIGNAL, width = 580.dp)

    /** The Fan tab with a Custom fan on the curve: the Curve offset row and the tab rail's icons. */
    @Test fun qaAdAstraFanCurve() {
        rule.mainClock.autoAdvance = false
        com.kei.pulse.overlay.QuickAccessMemory.lastTab = 1
        val nav = MutableSharedFlow<QuickAccessNavIntent>(extraBufferCapacity = 16)
        rule.setContent {
            ShotScreens.QuickAccessBar(
                AppSettings(
                    themeId = PulseThemeId.ADASTRA,
                    quickAccessEnabled = true,
                    managedFanMode = com.kei.pulse.data.FanController.CUSTOM,
                    fanSmartEnabled = false,
                    fanBias = -20,
                ),
                ShotScreens.odinPanelWidth,
                nav,
            )
        }
        rule.mainClock.advanceTimeBy(500)
        repeat(2) {
            nav.tryEmit(QuickAccessNavIntent.DOWN)
            rule.mainClock.advanceTimeBy(300)
        }
        rule.shoot("dev_qa_adastra_fan_curve")
    }

    /** The game-start banner, top-centre, in [theme]. */
    private fun banner(name: String, theme: PulseThemeId, banner: com.kei.pulse.model.SwitchBanner) {
        rule.mainClock.autoAdvance = false
        rule.setContent {
            com.kei.pulse.ui.theme.PulseTheme(settings = AppSettings(themeId = theme)) {
                androidx.compose.foundation.layout.Box(
                    // Bright stripes: anything that shows through the banner is obvious.
                    androidx.compose.ui.Modifier.fillMaxSize().background(
                        androidx.compose.ui.graphics.Brush.linearGradient(
                            0f to androidx.compose.ui.graphics.Color(0xFFFFD000), 0.05f to androidx.compose.ui.graphics.Color(0xFFFFD000),
                            0.05f to androidx.compose.ui.graphics.Color(0xFF00C0FF), 0.1f to androidx.compose.ui.graphics.Color(0xFF00C0FF),
                            start = androidx.compose.ui.geometry.Offset.Zero, end = androidx.compose.ui.geometry.Offset(80f, 80f),
                            tileMode = androidx.compose.ui.graphics.TileMode.Repeated,
                        ),
                    ),
                ) {
                    com.kei.pulse.overlay.SwitchBannerCard(
                        banner,
                        androidx.compose.ui.Modifier.align(androidx.compose.ui.Alignment.TopCenter).padding(top = 14.dp),
                    )
                }
            }
        }
        rule.mainClock.advanceTimeBy(500)
        rule.shoot(name)
    }

    @Test fun bannerEnterCyberpunk() = banner("dev_banner_cyberpunk", PulseThemeId.CYBERPUNK,
        com.kei.pulse.model.SwitchBanner.autoTdpEntry("Coffee Talk Tokyo", com.kei.pulse.model.AutoTdpBias.EFFICIENT, 60))
    @Test fun bannerExitAdAstra() = banner("dev_banner_exit_adastra", PulseThemeId.ADASTRA,
        com.kei.pulse.model.SwitchBanner.exit(false, "Custom"))

    @Test fun bannerEnterEclipse() = banner("dev_banner_eclipse", PulseThemeId.ECLIPSE,
        com.kei.pulse.model.SwitchBanner.autoTdpEntry("Coffee Talk Tokyo", com.kei.pulse.model.AutoTdpBias.EFFICIENT, 60))

    @Test fun qaSignal() = quickAccess("dev_qa_signal", PulseThemeId.SIGNAL, ShotScreens.odinPanelWidth)
    @Test fun qaCrimson() = quickAccess("dev_qa_crimson", PulseThemeId.CRIMSON, ShotScreens.odinPanelWidth)
    @Test fun qaCyberpunk() = quickAccess("dev_qa_cyberpunk", PulseThemeId.CYBERPUNK, ShotScreens.odinPanelWidth)
    @Test fun qaRonin() = quickAccess("dev_qa_ronin", PulseThemeId.RONIN, ShotScreens.odinPanelWidth)
    @Test fun qaAdAstra() = quickAccess("dev_qa_adastra", PulseThemeId.ADASTRA, ShotScreens.odinPanelWidth)
    @Test fun qaEclipse() = quickAccess("dev_qa_eclipse", PulseThemeId.ECLIPSE, ShotScreens.odinPanelWidth)
    @Test fun qaEclipseMin() = quickAccess("dev_qa_eclipse_280", PulseThemeId.ECLIPSE, ShotScreens.minPanelWidth)
    @Test fun qaEclipseMax() = quickAccess("dev_qa_eclipse_max", PulseThemeId.ECLIPSE, ShotScreens.maxPanelWidth)
    @Test fun qaEclipseFan() = quickAccess("dev_qa_eclipse_fan", PulseThemeId.ECLIPSE, ShotScreens.odinPanelWidth, tabs = 1)
    @Test fun qaEclipseSystem() = quickAccess("dev_qa_eclipse_system", PulseThemeId.ECLIPSE, ShotScreens.odinPanelWidth, tabs = 4)
    @Test fun qaAdAstraMin() = quickAccess("dev_qa_adastra_280", PulseThemeId.ADASTRA, ShotScreens.minPanelWidth)

    @Test fun qaAdAstraBottom() {
        rule.mainClock.autoAdvance = false
        val nav = MutableSharedFlow<QuickAccessNavIntent>(extraBufferCapacity = 64)
        rule.setContent {
            ShotScreens.QuickAccessBar(AppSettings(themeId = PulseThemeId.ADASTRA, autoTdpDefaultEnabled = true, quickAccessEnabled = true), ShotScreens.odinPanelWidth, nav)
        }
        rule.mainClock.advanceTimeBy(600)
        repeat(15) {
            nav.tryEmit(QuickAccessNavIntent.DOWN)
            rule.mainClock.advanceTimeBy(250)
        }
        rule.mainClock.advanceTimeBy(1_000)
        rule.shoot("dev_qa_adastra_bottom")
    }
    @Test fun qaAdAstraFan() = quickAccess("dev_qa_adastra_fan", PulseThemeId.ADASTRA, ShotScreens.odinPanelWidth, tabs = 1)
    @Test fun qaCyberpunkOverlayTab() = quickAccess("dev_qa_cyberpunk_overlay", PulseThemeId.CYBERPUNK, ShotScreens.odinPanelWidth, tabs = 3)
    @Test fun qaAdAstraOverlayTabFull() = quickAccess("dev_qa_adastra_overlay_full", PulseThemeId.ADASTRA, ShotScreens.odinPanelWidth, tabs = 3, preset = OverlayPreset.FULL)

    private fun tune(name: String, theme: PulseThemeId) {
        rule.mainClock.autoAdvance = false
        rule.setContent { ShotScreens.Tune(AppSettings(themeId = theme), autoTdp = true) }
        repeat(130) { rule.mainClock.advanceTimeBy(1_000) }
        rule.shoot(name)
    }

    /** The controller focus ring on the fan card's Edit button, in each theme's own style. */
    private fun focus(name: String, theme: PulseThemeId) {
        rule.mainClock.autoAdvance = false
        rule.setContent {
            val inputMode = androidx.compose.ui.platform.LocalInputModeManager.current
            androidx.compose.runtime.LaunchedEffect(Unit) {
                @OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
                inputMode.requestInputMode(androidx.compose.ui.input.InputMode.Keyboard)
            }
            ShotScreens.Tune(AppSettings(themeId = theme), autoTdp = true)
        }
        rule.mainClock.advanceTimeBy(1_500)
        rule.onAllNodesWithText("Edit")[0].requestFocus()
        rule.mainClock.advanceTimeBy(500)
        rule.shoot(name)
    }

    @Test fun focusSignal() = focus("dev_focus_signal", PulseThemeId.SIGNAL)
    @Test fun focusCyberpunk() = focus("dev_focus_cyberpunk", PulseThemeId.CYBERPUNK)
    @Test fun focusRonin() = focus("dev_focus_ronin", PulseThemeId.RONIN)
    @Test fun focusAdAstra() = focus("dev_focus_adastra", PulseThemeId.ADASTRA)
    @Test fun focusEclipse() = focus("dev_focus_eclipse", PulseThemeId.ECLIPSE)

    /** The Mode row on its own, at the width it has on the Odin's Tune screen (scrolling a test screen hangs:
     *  the animated background never lets it go idle). */
    private fun modes(name: String, theme: PulseThemeId) {
        rule.mainClock.autoAdvance = false
        rule.setContent {
            PulseTheme(settings = AppSettings(themeId = theme)) {
                Box(Modifier.fillMaxSize().background(Color(0xFF101420)).padding(24.dp)) {
                    Box(Modifier.width(520.dp)) {
                        com.kei.pulse.ui.v2.ModeTiles(
                            autoTdpOn = true, activeTier = com.kei.pulse.model.PowerTier.BALANCED,
                            onAutoTdp = {}, onSelectTier = {}, onLeaveAutoTdpForTier = {}, columns = 5,
                        )
                    }
                }
            }
        }
        rule.mainClock.advanceTimeBy(600)
        rule.shoot(name)
    }

    @Test fun modesAdAstra() = modes("dev_modes_adastra", PulseThemeId.ADASTRA)
    @Test fun modesEclipse() = modes("dev_modes_eclipse", PulseThemeId.ECLIPSE)
    @Test fun modesCyberpunk() = modes("dev_modes_cyberpunk", PulseThemeId.CYBERPUNK)

    @Test fun tuneAdAstra() = tune("dev_tune_adastra", PulseThemeId.ADASTRA)
    @Test fun tuneEclipse() = tune("dev_tune_eclipse", PulseThemeId.ECLIPSE)
    @Test fun tuneCyberpunk() = tune("dev_tune_cyberpunk", PulseThemeId.CYBERPUNK)
    @Test fun tuneSignal() = tune("dev_tune_signal", PulseThemeId.SIGNAL)
    @Test fun tuneRonin() = tune("dev_tune_ronin", PulseThemeId.RONIN)

    private fun settings(name: String, theme: PulseThemeId, category: SettingsCategory) {
        rule.mainClock.autoAdvance = false
        rule.setContent { ShotScreens.Settings(ShotScreens.settingsFor(theme), category) }
        rule.mainClock.advanceTimeBy(600)
        rule.shoot(name)
    }

    @Test fun settingsAdAstraOverlay() = settings("dev_settings_adastra_overlay", PulseThemeId.ADASTRA, SettingsCategory.OVERLAY)
    @Test fun settingsEclipseGeneral() = settings("dev_settings_eclipse_general", PulseThemeId.ECLIPSE, SettingsCategory.GENERAL)
    @Test fun settingsEclipseProfiles() = settings("dev_settings_eclipse_profiles", PulseThemeId.ECLIPSE, SettingsCategory.PROFILES)
    @Test fun settingsEclipseOverlay() = settings("dev_settings_eclipse_overlay", PulseThemeId.ECLIPSE, SettingsCategory.OVERLAY)
    @Test fun settingsEclipseAppearance() = settings("dev_settings_eclipse_appearance", PulseThemeId.ECLIPSE, SettingsCategory.APPEARANCE)
    @Test fun settingsCrimsonAppearance() = settings("dev_settings_crimson_appearance", PulseThemeId.CRIMSON, SettingsCategory.APPEARANCE)
    @Test fun settingsSignalGeneral() = settings("dev_settings_signal_general", PulseThemeId.SIGNAL, SettingsCategory.GENERAL)
    @Test fun settingsRoninProfiles() = settings("dev_settings_ronin_profiles", PulseThemeId.RONIN, SettingsCategory.PROFILES)
    @Test fun settingsAdAstraAppearance() = settings("dev_settings_adastra_appearance", PulseThemeId.ADASTRA, SettingsCategory.APPEARANCE)

    @Test fun gamesCyberpunk() {
        ShotScreens.installFakeGames()
        rule.mainClock.autoAdvance = false
        rule.setContent { ShotScreens.Games(AppSettings(themeId = PulseThemeId.CYBERPUNK)) }
        repeat(6) {
            Thread.sleep(150)
            rule.mainClock.advanceTimeBy(200)
        }
        rule.shoot("dev_games_cyberpunk")
    }

    private fun overlay(name: String, theme: PulseThemeId) {
        rule.mainClock.autoAdvance = false
        val all = OverlayElement.entries.toSet()
        rule.setContent {
            PulseTheme(settings = AppSettings(themeId = theme)) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(Brush.verticalGradient(listOf(Color(0xFF1E2A44), Color(0xFF4A3B52), Color(0xFF15121A)))),
                ) {
                    Box(Modifier.align(Alignment.TopStart).padding(8.dp)) {
                        OverlayBody(ShotScreens.osdStats(60f, hot = false), OverlayConfig(OverlayPreset.DETAILED, 90, true, all - OverlayElement.CORE_BARS - OverlayElement.SOC_NAME))
                    }
                    Box(Modifier.align(Alignment.TopEnd).padding(8.dp)) {
                        OverlayBody(ShotScreens.osdStats(59f, hot = true), OverlayConfig(OverlayPreset.FULL, 90, true, all))
                    }
                    Box(Modifier.align(Alignment.BottomCenter).padding(8.dp)) {
                        OverlayBody(ShotScreens.osdStats(60f, hot = false), OverlayConfig(OverlayPreset.COMPACT, 90, true, OverlayPreset.COMPACT.elements))
                    }
                }
            }
        }
        rule.mainClock.advanceTimeBy(500)
        rule.shoot(name)
    }

    @Test fun overlayAdAstra() = overlay("dev_osd_adastra", PulseThemeId.ADASTRA)
    @Test fun overlayEclipse() = overlay("dev_osd_eclipse", PulseThemeId.ECLIPSE)

    /** Full at 100 % beside Full at 75 % and Detailed at 85 %, on the real screen. */
    @Test fun overlaySizes() {
        rule.mainClock.autoAdvance = false
        val all = OverlayElement.entries.toSet()
        rule.setContent {
            PulseTheme(settings = AppSettings(themeId = PulseThemeId.ADASTRA)) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(Brush.verticalGradient(listOf(Color(0xFF1E2A44), Color(0xFF4A3B52), Color(0xFF15121A)))),
                ) {
                    Box(Modifier.align(Alignment.TopStart).padding(8.dp)) {
                        OverlayBody(ShotScreens.osdStats(59f, hot = true), OverlayConfig(OverlayPreset.FULL, 90, true, all, 100, 100))
                    }
                    Box(Modifier.align(Alignment.TopCenter).padding(8.dp)) {
                        OverlayBody(ShotScreens.osdStats(59f, hot = true), OverlayConfig(OverlayPreset.FULL, 90, true, all, 75, 75))
                    }
                    Box(Modifier.align(Alignment.TopEnd).padding(8.dp)) {
                        OverlayBody(ShotScreens.osdStats(60f, hot = false), OverlayConfig(OverlayPreset.DETAILED, 90, true, all - OverlayElement.CORE_BARS - OverlayElement.SOC_NAME, 85, 85))
                    }
                }
            }
        }
        rule.mainClock.advanceTimeBy(500)
        rule.shoot("dev_osd_sizes_adastra")
    }
    @Test fun overlayCyberpunk() = overlay("dev_osd_cyberpunk", PulseThemeId.CYBERPUNK)
}
