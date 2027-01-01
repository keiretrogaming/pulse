package com.kei.pulse.ui.shots

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import com.kei.pulse.model.PerAppConfig
import com.kei.pulse.model.PulseThemeId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The battery time next to a game on the Games page. The side rail and the overlay give no time below 0.5 W
 * (`MIN_LEFT_WATTS`), because it comes out absurd; the Games page must not either. Found by reading the code on
 * 2026-12-28, not on a handheld: 0.3 W is an example below that limit, 9.7 W and 31 Wh are the Games screenshots' own.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = ShotScreens.DEVICE_QUALIFIERS)
class GamesTimeLeftTest {
    @get:Rule val rule = createComposeRule()

    /** Every text in Thronefall's row on the real Games page (31 Wh battery), with [avgW] as its saved average. */
    private fun rowTexts(avgW: Float): List<String> {
        val game = PerAppConfig(
            packageName = "com.thronefall.game",
            profileBinding = PerAppConfig.AUTO_BINDING,
            fpsTarget = 60,
            measuredAvgW = avgW,
        )
        ShotScreens.installFakeGames()
        rule.mainClock.autoAdvance = false
        rule.setContent { ShotScreens.Games(ShotScreens.settingsFor(PulseThemeId.SIGNAL), extraConfigs = listOf(game)) }
        val row = hasText("Thronefall") and hasClickAction()
        rule.waitUntil(10_000) {
            rule.mainClock.advanceTimeBy(100)
            rule.onAllNodes(row).fetchSemanticsNodes().isNotEmpty()
        }
        return rule.onNode(row).fetchSemanticsNode().config[SemanticsProperties.Text].map { it.text }
    }

    private fun timeIn(row: List<String>): String? = row.firstOrNull { it.startsWith("≈") }

    @Test
    fun aGameThatDrewAlmostNothingShowsItsWattsButNoTime() {
        val row = rowTexts(avgW = 0.3f)
        assertTrue("the row should show its watts: $row", "0.3 W avg" in row)
        assertEquals("no battery time below 0.5 W, as in the side rail and overlay", null, timeIn(row))
    }

    @Test
    fun aNormalGameKeepsItsTime() {
        val row = rowTexts(avgW = 9.7f)
        assertTrue("the row should show its watts: $row", "9.7 W avg" in row)
        assertEquals("≈ 3h 11m", timeIn(row))
    }
}
