package com.kei.pulse.ui.shots

import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.assertCountEquals
import com.kei.pulse.model.AppSettings
import com.kei.pulse.model.OverlayPreset
import com.kei.pulse.model.PulseThemeId
import com.kei.pulse.overlay.OverlayBody
import com.kei.pulse.overlay.OverlayConfig
import com.kei.pulse.overlay.powerFlagged
import com.kei.pulse.ui.theme.PulseTheme
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Loop Hero on the Thor, 2026-12-21: 40 picked, 60 running. The log said so, but the Detailed overlay the user looks at still
 * read "Smooth · 40 fps", and the note had turned the 4 W draw amber as if it were a watt problem.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w1280dp-h720dp-land-mdpi")
class OverlayHoldNoteTest {
    @get:Rule val rule = createComposeRule()

    private fun count(preset: OverlayPreset, runsAt: Int?, expected: Int) {
        rule.mainClock.autoAdvance = false
        var theme by mutableStateOf(PulseThemeId.SIGNAL)
        rule.setContent {
            key(theme) {
                PulseTheme(settings = AppSettings(themeId = theme)) {
                    OverlayBody(
                        ShotScreens.osdStats(60f, hot = false, targetFps = 40, runsAt = runsAt),
                        OverlayConfig(preset, 90, true, preset.elements),
                    )
                }
            }
        }
        for (t in PulseThemeId.entries) {
            theme = t
            rule.mainClock.advanceTimeBy(400)
            rule.onAllNodesWithText("40 FPS NOT HOLDING", substring = true).assertCountEquals(expected)
        }
    }

    @Test fun `Detailed says it in every theme`() = count(OverlayPreset.DETAILED, runsAt = 60, expected = 1)

    @Test fun `Full says it once in every theme`() = count(OverlayPreset.FULL, runsAt = 60, expected = 1)

    @Test fun `a held target adds nothing to Detailed`() = count(OverlayPreset.DETAILED, runsAt = null, expected = 0)

    @Test fun `the draw turns amber for watts and heat, not for a missed fps target`() {
        assertTrue(powerFlagged(ShotScreens.osdStats(59f, hot = true)))
        assertFalse(powerFlagged(ShotScreens.osdStats(60f, hot = false, targetFps = 40, runsAt = 60)))
        assertFalse(powerFlagged(ShotScreens.osdStats(60f, hot = false)))
    }
}
