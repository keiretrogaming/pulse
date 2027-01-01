package com.kei.pulse.ui.shots

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import com.kei.pulse.model.AppSettings
import com.kei.pulse.overlay.QuickAccessNavIntent
import kotlinx.coroutines.flow.MutableSharedFlow
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** "Stock" is a choice for one game. In the Global scope it changed nothing and could never show as selected. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w1280dp-h1400dp-land-mdpi")
class QuickAccessGlobalModesTest {
    @get:Rule val rule = createComposeRule()

    private fun bar(perGame: Boolean) {
        rule.mainClock.autoAdvance = false
        val s = AppSettings(quickAccessEnabled = true, quickAccessPerGameScope = perGame)
        rule.setContent { ShotScreens.QuickAccessBar(s, 424.dp, MutableSharedFlow<QuickAccessNavIntent>()) }
        rule.mainClock.advanceTimeBy(800)
    }

    @Test fun `per game offers Stock`() {
        bar(perGame = true)
        rule.onNodeWithText("Don't tune this game").assertExists()
    }

    @Test fun `global does not`() {
        bar(perGame = false)
        rule.onNodeWithText("AutoTDP").assertExists()
        rule.onNodeWithText("Stock").assertDoesNotExist()
    }
}
