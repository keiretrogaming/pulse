package com.kei.pulse.ui.shots

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import com.kei.pulse.model.AppSettings
import com.kei.pulse.overlay.AutoTdpReadout
import com.kei.pulse.overlay.QuickAccessNavIntent
import com.kei.pulse.ui.shots.ShotSupport.shoot
import kotlinx.coroutines.flow.MutableSharedFlow
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The bar says under Target when the game does not hold the picked fps, right where the user picks another one. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w1280dp-h720dp-land-mdpi")
class QuickAccessHoldHintTest {
    @get:Rule val rule = createComposeRule()

    private fun bar(runsAt: Int?) {
        rule.mainClock.autoAdvance = false
        val settings = AppSettings(autoTdpDefaultEnabled = true, autoTdpFpsTarget = 40, quickAccessEnabled = true)
        rule.setContent {
            ShotScreens.QuickAccessBar(settings, 424.dp, MutableSharedFlow<QuickAccessNavIntent>(), AutoTdpReadout(emptyList(), targetFps = 40, runsAtFps = runsAt))
        }
        rule.mainClock.advanceTimeBy(800)
    }

    @Test fun `a target the game ignores is said under the Target row`() {
        bar(runsAt = 60)
        rule.onNodeWithText("This game isn't holding 40. It runs at 60. Try 30.").assertExists()
        if (System.getProperty("pulse.shots") != null) rule.shoot("qa_hold_hint")
    }

    @Test fun `a held target shows no hint`() {
        bar(runsAt = null)
        rule.onNodeWithText("isn't holding", substring = true).assertDoesNotExist()
    }
}
