package com.kei.pulse.ui.shots

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import com.kei.pulse.model.AppSettings
import com.kei.pulse.ui.theme.PulseTheme
import com.kei.pulse.ui.v2.NavDest
import com.kei.pulse.ui.v2.PulsePages
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The side rail is ONE rail for all three pages. On the Portal (2026-11-25), picking Games and then pressing
 * D-pad down jumped UP to Tune: every page drew its own rail, so the button just pressed was thrown away with
 * the old page, focus was lost, and the next D-pad press started again from the first item. The battery at the
 * foot of the rail also showed on Tune only.
 */
@OptIn(ExperimentalTestApi::class, androidx.compose.ui.ExperimentalComposeUiApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = ShotScreens.DEVICE_QUALIFIERS)
class RailNavigationTest {
    @get:Rule val rule = createComposeRule()

    private fun step(ms: Long = 300) = rule.mainClock.advanceTimeBy(ms)

    private fun railButton(label: String) = rule.onNode(hasText(label) and hasClickAction())

    private var dest by mutableStateOf(NavDest.TUNE)

    /**
     * [keyMode]: as after a controller press (Android leaves touch mode on a key press, which the test's injected
     * keys skip; in touch mode the rail buttons don't take focus at all).
     */
    private fun show(keyMode: Boolean = false) {
        rule.mainClock.autoAdvance = false
        rule.setContent {
            if (keyMode) {
                val inputMode = LocalInputModeManager.current
                LaunchedEffect(Unit) { inputMode.requestInputMode(InputMode.Keyboard) }
            }
            PulseTheme(settings = AppSettings()) {
                PulsePages(
                    selected = dest,
                    onNavigate = { dest = it },
                    linked = true,
                    railFooter = { Text("RAIL-BATTERY") },
                    tune = { Page("Tune page") },
                    games = { Page("Games page") },
                    settings = { Page("Settings page") },
                )
            }
        }
        step()
    }

    @Test
    fun dpadDownAfterPickingAPageMovesToTheNextRailButton() {
        show(keyMode = true)
        railButton("Games").requestFocus()
        step()
        railButton("Games").assertIsFocused()
        railButton("Games").performKeyInput { pressKey(Key.Enter) }
        step()
        assertEquals(NavDest.GAMES, dest)
        railButton("Games").assertIsFocused()

        rule.onRoot().performKeyInput { pressKey(Key.DirectionDown) }
        step()
        railButton("Settings").assertIsFocused()
    }

    @Test
    fun theRailFooterShowsOnEveryPage() {
        show()
        for (page in NavDest.entries) {
            rule.runOnUiThread {
                dest = page
                Snapshot.sendApplyNotifications()
            }
            step()
            assertTrue(
                "no rail battery on $page",
                rule.onAllNodesWithText("RAIL-BATTERY").fetchSemanticsNodes().size == 1,
            )
        }
    }

    @androidx.compose.runtime.Composable
    private fun Page(title: String) {
        Column {
            Text(title)
            Button(onClick = {}) { Text("$title action") }
        }
    }
}
