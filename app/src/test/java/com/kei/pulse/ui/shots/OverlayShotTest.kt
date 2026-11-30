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
import androidx.compose.ui.unit.dp
import com.kei.pulse.model.AppSettings
import com.kei.pulse.model.OverlayElement
import com.kei.pulse.model.OverlayPreset
import com.kei.pulse.model.PulseThemeId
import com.kei.pulse.overlay.OverlayBody
import com.kei.pulse.overlay.OverlayConfig
import com.kei.pulse.ui.shots.ShotSupport.shoot
import com.kei.pulse.ui.theme.PulseTheme
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The 2.0 in-game overlay (Detailed, Compact, Full) over a dusk backdrop, in every theme. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w1280dp-h720dp-land-mdpi")
class OverlayShotTest {
    @get:Rule val rule = createComposeRule()

    @Before fun gate() = ShotSupport.requireShots()

    private fun render(name: String, theme: PulseThemeId) {
        rule.mainClock.autoAdvance = false
        val all = OverlayElement.entries.toSet()
        rule.setContent {
            PulseTheme(settings = AppSettings(themeId = theme)) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(Brush.verticalGradient(listOf(Color(0xFF1E2A44), Color(0xFF4A3B52), Color(0xFF15121A), Color(0xFF0E0C12)))),
                ) {
                    Box(Modifier.align(Alignment.TopStart)) {
                        OverlayBody(ShotScreens.osdStats(60f, hot = false), OverlayConfig(OverlayPreset.DETAILED, 90, true, all - OverlayElement.CORE_BARS - OverlayElement.SOC_NAME))
                    }
                    Box(Modifier.align(Alignment.TopCenter).width(620.dp)) {
                        OverlayBody(ShotScreens.osdStats(60f, hot = false), OverlayConfig(OverlayPreset.COMPACT, 90, true, OverlayPreset.COMPACT.elements))
                    }
                    Box(Modifier.align(Alignment.TopEnd)) {
                        OverlayBody(ShotScreens.osdStats(59f, hot = true), OverlayConfig(OverlayPreset.FULL, 90, true, all))
                    }
                    Box(Modifier.align(Alignment.BottomStart).padding(bottom = 40.dp)) {
                        OverlayBody(ShotScreens.osdStats(60f, hot = false), OverlayConfig(OverlayPreset.DETAILED, 90, false, OverlayPreset.DETAILED.elements))
                    }
                }
            }
        }
        rule.mainClock.advanceTimeBy(500)
        rule.shoot(name)
    }

    @Test fun signal() = render("osd_signal", PulseThemeId.SIGNAL)
    @Test fun crimson() = render("osd_crimson", PulseThemeId.CRIMSON)
    @Test fun cyberpunk() = render("osd_cyberpunk", PulseThemeId.CYBERPUNK)
    @Test fun ronin() = render("osd_ronin", PulseThemeId.RONIN)
    @Test fun adastra() = render("osd_adastra", PulseThemeId.ADASTRA)
}
