package com.kei.pulse.ui.shots

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import com.kei.pulse.model.PulseThemeId
import com.kei.pulse.ui.v2.SettingsCategory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * On a wide screen Settings shows the categories and the page side by side. Every category shared one scroll
 * position, so after scrolling down one category the next one opened part-way down with its title
 * out of view (Odin 3, 2026-11-25). Each category now opens at its top.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = ShotScreens.DEVICE_QUALIFIERS)
class SettingsCategoryScrollTest {
    @get:Rule val rule = createComposeRule()

    private fun step(ms: Long = 600) = rule.mainClock.advanceTimeBy(ms)

    private fun page(text: String): SemanticsNodeInteraction = rule.onNode(hasScrollAction() and hasAnyDescendant(hasText(text)))

    private fun SemanticsNodeInteraction.scrolled(): Float =
        fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange].value()

    private fun SemanticsNodeInteraction.maxScroll(): Float =
        fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange].maxValue()

    @Test
    fun aNewCategoryOpensAtItsTop() {
        rule.mainClock.autoAdvance = false
        rule.setContent { ShotScreens.Settings(ShotScreens.settingsFor(PulseThemeId.SIGNAL), SettingsCategory.GENERAL) }
        step()
        val general = page("PULSE is active")
        general.performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, 5_000f) }
        step(1_000)
        val generalScrolled = general.scrolled()
        assertTrue("General should have scrolled", generalScrolled > 0f)

        // A long page, so a carried-over position would show (a page that fits can't be scrolled at all).
        rule.onNode(hasText("Overlay & Quick Access") and hasClickAction()).performClick()
        step()
        val overlay = page("Show in-game overlay")
        assertTrue("the Overlay page should be longer than the screen", overlay.maxScroll() > generalScrolled)
        assertEquals(0f, overlay.scrolled())
    }
}
