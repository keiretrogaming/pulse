package com.kei.pulse.ui.shots

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import com.kei.pulse.model.AppSettings
import com.kei.pulse.model.PowerTier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowToast

/**
 * Modes picked quickly, one after the other (2026-12-26, Portal): the card above the buttons grew, the row moved down, and the
 * second tap switched Aggressive park off. And the messages queued, so an old one named a mode that was no longer on.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w960dp-h540dp-land-xhdpi") // the Portal and the Odin 3
class ModePicksTest {
    @get:Rule val rule = createComposeRule()

    private var autoTdp by mutableStateOf(false)
    private var tier by mutableStateOf(PowerTier.BALANCED)
    private var message by mutableStateOf<String?>(null)
    private val picks = mutableListOf<PowerTier?>()
    private var parkTaps = 0

    private var others = 0

    private fun tune() {
        rule.mainClock.autoAdvance = false
        rule.setContent {
            ShotScreens.Tune(
                AppSettings(), autoTdp, tier, statusMessage = message, onAggressivePark = { parkTaps++ },
                onMode = { picks += it; autoTdp = it == null; if (it != null) tier = it }, onOther = { others++ },
            )
        }
        rule.mainClock.advanceTimeBy(800)
    }

    /** [title]'s mode button: the lowest of that name (AutoTDP's card, above, has a Balanced of its own). */
    private fun tile(title: String) = rule.onAllNodesWithText(title).fetchSemanticsNodes().maxBy { it.positionInRoot.y }

    private fun spot(title: String): Offset = tile(title).run { positionInRoot + Offset(size.width / 2f, size.height / 2f) }

    private fun tapAt(at: Offset, thenMs: Long = 300) {
        rule.onRoot().performTouchInput { click(at) }
        rule.mainClock.advanceTimeBy(thenMs)
    }

    /** Down until the mode buttons are in the middle. (`performScrollTo` waits for an idle page; this one never is.) */
    private fun scrolledToTheModes() {
        tune()
        val page = rule.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.ScrollBy)).fetchSemanticsNodes().maxBy { it.size.width }
        val down = spot("Custom").y - page.size.height / 2f
        rule.runOnUiThread { page.config[SemanticsActions.ScrollBy].action!!.invoke(0f, down) }
        rule.mainClock.advanceTimeBy(1_000)
    }

    private fun quickPicks() {
        scrolledToTheModes()
        val custom = spot("Custom")
        tapAt(spot("AutoTDP"))
        assertEquals("the row stays under the finger when the card above it grows", custom.y, spot("Custom").y, 2f)
        tapAt(custom)
        assertEquals("a second quick tap picks what it was aimed at", listOf(null, PowerTier.CUSTOM), picks)
        assertEquals("the row stays when the card shrinks again", custom.y, spot("Custom").y, 2f)
        assertEquals("nothing else was touched", 0, parkTaps + others)
        // a third and fourth, and nothing is left over
        tapAt(spot("AutoTDP"))
        tapAt(spot("Balanced"))
        assertEquals("the row is still there after more of them", custom.y, spot("Custom").y, 2f)
        assertEquals(PowerTier.BALANCED, picks.last())
    }

    @Test fun `a second quick pick lands on the mode it was aimed at, Portal and Odin 3`() = quickPicks()

    @Test @Config(qualifiers = "w640dp-h480dp-land-xhdpi") fun `the same on the Nova`() = quickPicks()

    /** At the very top of the page there is nothing to scroll back, so the row has to move up when AutoTDP's controls close. */
    @Test @Config(qualifiers = "w960dp-h1400dp-xhdpi")
    fun `a quick second tap where a mode button just was changes nothing else`() {
        autoTdp = true
        tune()
        val custom = spot("Custom")
        tapAt(custom, thenMs = 100)
        assertNotEquals("the row moved", custom.y, spot("Custom").y, 2f)
        tapAt(custom, thenMs = 30) // Custom's own controls are here now
        tapAt(spot("60 Hz"), thenMs = 30)
        assertEquals(listOf<PowerTier?>(PowerTier.CUSTOM), picks)
        rule.mainClock.advanceTimeBy(1_000)
        assertEquals("nothing else was touched", 0, parkTaps + others)
        tapAt(spot("60 Hz"))
        assertEquals("a moment later the page takes taps again", 1, others)
    }

    @Test fun `a new message replaces the old one instead of waiting behind it`() {
        tune()
        message = "Balanced is on"
        rule.mainClock.advanceTimeBy(200)
        val first = ShadowToast.getLatestToast()
        assertEquals("Balanced is on", ShadowToast.getTextOfLatestToast())
        message = "Power Saving is on"
        rule.mainClock.advanceTimeBy(200)
        assertEquals("Power Saving is on", ShadowToast.getTextOfLatestToast())
        assertTrue("the first one is taken down", shadowOf(first).isCancelled)
    }
}
