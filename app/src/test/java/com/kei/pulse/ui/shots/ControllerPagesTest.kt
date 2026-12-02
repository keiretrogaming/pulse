package com.kei.pulse.ui.shots

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.click
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.material3.Surface
import androidx.compose.ui.test.isDialog
import androidx.test.platform.app.InstrumentationRegistry
import androidx.compose.ui.unit.dp
import com.kei.pulse.data.FanController
import com.kei.pulse.model.AppSettings
import com.kei.pulse.model.DeviceSpecs
import com.kei.pulse.ui.theme.PulseTheme
import com.kei.pulse.ui.v2.AdaptiveUiScale
import com.kei.pulse.ui.v2.DevicePage
import com.kei.pulse.ui.v2.DevicePageState
import com.kei.pulse.ui.v2.NavDest
import com.kei.pulse.ui.v2.PulsePages
import com.kei.pulse.model.PerformanceProfile
import com.kei.pulse.model.PowerTier
import com.kei.pulse.model.ProfileSource
import com.kei.pulse.model.PulseThemeId
import com.kei.pulse.model.UiScale
import com.kei.pulse.ui.v2.SettingsCategory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Every page works with a controller alone (the walk on the Portal and the Nova, 2026-11-27, found two faults):
 * D-pad down must reach the END of a page — it used to stop at the last button, the "more below" arrow still up and
 * the bottom cut off — and up must come back to its top; and the Games search field must not open the on-screen
 * keyboard (or hold the D-pad) just because focus passed over it.
 */
@OptIn(ExperimentalTestApi::class, androidx.compose.ui.ExperimentalComposeUiApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = ControllerPagesTest.PORTAL)
class ControllerPagesTest {
    @get:Rule val rule = createComposeRule()

    companion object {
        /** The Portal with both system bars showing. */
        const val PORTAL = "w832dp-h420dp-land-xhdpi"

        /** The Retroid Pocket Nova: 1280 x 960 px at 320 dpi. */
        const val NOVA = "w640dp-h480dp-land-xhdpi"
    }

    private fun step(ms: Long = 700) = rule.mainClock.advanceTimeBy(ms)

    /** As after a controller press: Android leaves touch mode on one, which the test's injected keys skip. */
    private fun show(content: @Composable () -> Unit) {
        InstrumentationRegistry.getInstrumentation().setInTouchMode(false) // for windows opened from the page
        rule.mainClock.autoAdvance = false
        rule.setContent {
            val inputMode = LocalInputModeManager.current
            LaunchedEffect(Unit) { inputMode.requestInputMode(InputMode.Keyboard) }
            content()
        }
        step(1_500)
    }

    private fun press(key: Key, times: Int = 1) = repeat(times) {
        rule.onRoot().performKeyInput { pressKey(key) }
        step()
    }

    private fun rail(label: String) = rule.onNode(hasText(label) and hasClickAction())

    private fun page(text: String) = rule.onNode(hasScrollAction() and hasAnyDescendant(hasText(text)))

    private val SemanticsNodeInteraction.axis get() = fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange]

    /** Focus is on something inside the page (not lost, not wandered off to the rail). */
    private fun focusInside(text: String): Boolean =
        runCatching { rule.onNode(hasScrollAction() and hasAnyDescendant(hasText(text)) and hasAnyDescendant(isFocused())).fetchSemanticsNode() }.isSuccess

    /** Down to the end, up to the top, with focus inside the page all the way and never under the bottom fade. */
    private fun walks(text: String, presses: Int = 40) {
        assertTrue("focus should be inside the page", focusInside(text))
        repeat(presses) {
            val before = page(text).axis.value()
            press(Key.DirectionDown)
            // (A press that only scrolled may push the focused control off the top: nothing to check then.)
            if (focusMoved()) clearOfTheFade(text)
            assertTrue("down must not scroll back up", page(text).axis.value() >= before - 1f)
        }
        assertEquals("D-pad down should reach the end of the page", page(text).axis.maxValue(), page(text).axis.value(), 1f)
        assertTrue("down must not leave the page", focusInside(text))
        press(Key.DirectionUp, presses)
        assertEquals("D-pad up should come back to the top", 0f, page(text).axis.value(), 1f)
        assertTrue("up must not leave the page", focusInside(text))
    }

    private var lastFocus: Int? = null

    private val scale: Float
        get() = with(InstrumentationRegistry.getInstrumentation().targetContext.resources.configuration) {
            UiScale.factor(screenWidthDp.toFloat(), screenHeightDp.toFloat())
        }

    private fun focusMoved(): Boolean {
        val now = rule.onNode(isFocused()).fetchSemanticsNode().id
        return (now != lastFocus).also { lastFocus = now }
    }

    /** The focused control is fully readable: above the bottom fade, unless the page can't scroll any further. */
    private fun clearOfTheFade(text: String) {
        val axis = page(text).axis
        if (axis.value() >= axis.maxValue() - 1f) return
        val node = rule.onNode(isFocused()).fetchSemanticsNode()
        val box = page(text).fetchSemanticsNode()
        // The page draws at PULSE's own interface scale, not the device's.
        val fade = with(rule.density) { 52.dp.toPx() } * scale
        if (node.size.height + fade * 1.5f > box.size.height) return
        val bottom = node.positionInRoot.y + node.size.height
        val limit = box.positionInRoot.y + box.size.height - fade
        assertTrue("the focused control is under the fade: bottom $bottom, limit $limit", bottom <= limit + 1f)
    }

    private fun tuneWalk(autoTdp: Boolean, tier: PowerTier = PowerTier.BALANCED, theme: PulseThemeId = PulseThemeId.ADASTRA) {
        show { ShotScreens.Tune(AppSettings(themeId = theme), autoTdp = autoTdp, tier = tier) }
        rail("Tune").requestFocus()
        step()
        press(Key.DirectionRight)
        walks("Power · 2 min", presses = if (tier == PowerTier.CUSTOM) 60 else 30)
    }

    @Test fun tuneAutoTdpPortal() = tuneWalk(autoTdp = true)

    @Test @Config(qualifiers = NOVA) fun tuneAutoTdpNova() = tuneWalk(autoTdp = true, theme = PulseThemeId.RONIN)

    @Test fun tuneAutoTdpPortalEclipse() = tuneWalk(autoTdp = true, theme = PulseThemeId.ECLIPSE)

    @Test @Config(qualifiers = NOVA) fun tuneAutoTdpNovaEclipse() = tuneWalk(autoTdp = true, theme = PulseThemeId.ECLIPSE)

    @Test fun tuneCustomPortal() = tuneWalk(autoTdp = false, tier = PowerTier.CUSTOM)

    @Test @Config(qualifiers = NOVA) fun tuneCustomNova() = tuneWalk(autoTdp = false, tier = PowerTier.CUSTOM, theme = PulseThemeId.RONIN)

    private fun pageShown(text: String) = runCatching { page(text).fetchSemanticsNode() }.isSuccess

    private fun settingsWalk(category: SettingsCategory) {
        val text = category.blurb
        show { ShotScreens.Settings(ShotScreens.settingsFor(PulseThemeId.RONIN), category) }
        rail("Settings").requestFocus()
        step()
        press(Key.DirectionRight)
        // A narrow screen lists the categories first; a wide one shows the page beside them.
        if (pageShown(text)) {
            press(Key.DirectionRight)
        } else {
            rule.onNode(hasText(category.title) and hasClickAction()).requestFocus()
            press(Key.Enter)
        }
        if (!focusInside(text)) press(Key.DirectionRight)
        // Opened over the list (narrow): the test's window has no focus to continue from, so start on the first switch.
        if (!focusInside(text)) {
            rule.onAllNodes(isToggleable())[0].requestFocus()
            step()
        }
        walks(text, presses = 45)
    }

    @Test fun settingsGeneralPortal() = settingsWalk(SettingsCategory.GENERAL)

    @Test fun settingsProfilesPortal() = settingsWalk(SettingsCategory.PROFILES)

    @Test fun settingsOverlayPortal() = settingsWalk(SettingsCategory.OVERLAY)

    @Test fun settingsAppearancePortal() = settingsWalk(SettingsCategory.APPEARANCE)

    @Test fun settingsDiagnosticsPortal() = settingsWalk(SettingsCategory.DIAGNOSTICS)

    @Test @Config(qualifiers = NOVA) fun settingsProfilesNova() = settingsWalk(SettingsCategory.PROFILES)

    @Test @Config(qualifiers = NOVA) fun settingsOverlayNova() = settingsWalk(SettingsCategory.OVERLAY)

    @Test @Config(qualifiers = NOVA) fun settingsDiagnosticsNova() = settingsWalk(SettingsCategory.DIAGNOSTICS)

    /** The sleep profile picker is a text field too: the D-pad crosses it, and A opens its list. */
    @Test
    fun sleepPickerIsCrossedAndAOpensIt() {
        val profiles = listOf("Quiet night", "Night watch").map {
            PerformanceProfile(id = it, name = it, maxFrequencies = emptyMap(), source = ProfileSource.USER)
        }
        val settings = ShotScreens.settingsFor(PulseThemeId.SIGNAL).copy(sleepProfileEnabled = true, sleepProfileId = "Quiet night")
        show { ShotScreens.Settings(settings, SettingsCategory.GENERAL, profiles) }
        val field = { rule.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.EditableText)) }
        field().requestFocus()
        step()
        field().assertIsFocused()
        press(Key.DirectionDown)
        assertFalse("down must leave the picker", field().fetchSemanticsNode().config[SemanticsProperties.Focused])
        field().requestFocus()
        step()
        press(Key.DirectionCenter)
        assertTrue("A should open the list", rule.onAllNodes(hasText("Night watch")).fetchSemanticsNodes().isNotEmpty())
    }

    private fun fanWalk(hold: Boolean) {
        show { ShotScreens.FanPage(AppSettings(themeId = PulseThemeId.SIGNAL), FanController.CUSTOM, hold) }
        rule.onNode(hasText("Custom") and hasClickAction()).requestFocus()
        step()
        walks("Custom")
    }

    @Test fun fanCurvePortal() = fanWalk(hold = false)

    @Test fun fanHoldPortal() = fanWalk(hold = true)

    @Test @Config(qualifiers = NOVA) fun fanCurveNova() = fanWalk(hold = false)

    @Test @Config(qualifiers = NOVA) fun fanHoldNova() = fanWalk(hold = true)

    @Test @Config(qualifiers = NOVA) fun settingsGeneralNova() = settingsWalk(SettingsCategory.GENERAL)

    @Test @Config(qualifiers = NOVA) fun settingsAppearanceNova() = settingsWalk(SettingsCategory.APPEARANCE)

    private fun deviceWalk() {
        val fixed = DeviceSpecs.Fixed(
            manufacturer = "ayn", model = "Odin3 Portal", socModel = "CQ8725S",
            batteryDesignUah = 9_281_000, batteryFullUah = 10_546_000, batteryCycles = 8, ufsLifeA = "0x01", ufsLifeB = "0x01",
        )
        show {
            PulseTheme(settings = AppSettings(themeId = PulseThemeId.ADASTRA)) {
                AdaptiveUiScale {
                    Surface {
                        PulsePages(
                            selected = NavDest.DEVICE, onNavigate = {}, linked = true, tune = {}, games = {}, settings = {},
                            device = { DevicePage(DevicePageState(), readFixed = { fixed }, readLive = { DeviceSpecs.Live() }) },
                        )
                    }
                }
            }
        }
        rail("Device").requestFocus()
        step()
        press(Key.DirectionRight)
        walks("Spec sheet", presses = 12)
    }

    @Test fun devicePortal() = deviceWalk()

    @Test @Config(qualifiers = NOVA) fun deviceNova() = deviceWalk()

    // ── The Games page ──

    /** A long list: every row reachable, the last one in full, and back up to the search field. */
    private fun longGamesList() {
        ShotScreens.installFakeGames(extra = 40)
        show { ShotScreens.Games(AppSettings(themeId = PulseThemeId.RONIN)) }
        repeat(6) {
            Thread.sleep(150)
            step(200)
        }
        search.requestFocus()
        step()
        press(Key.DirectionDown, 60)
        val grid = { rule.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange) and hasAnyDescendant(hasText("Not configured"))) }
        assertEquals(grid().axis.maxValue(), grid().axis.value(), 1f)
        press(Key.DirectionUp, 60)
        assertEquals(0f, grid().axis.value(), 1f)
        search.assertIsFocused()
    }

    @Test fun longGamesListPortal() = longGamesList()

    @Test @Config(qualifiers = NOVA) fun longGamesListNova() = longGamesList()

    private fun focusedOn(text: String) = runCatching { rule.onNode(hasText(text) and isFocused()).fetchSemanticsNode() }.isSuccess

    /** The per-game window: down shows its closing text, then goes on to its buttons. */
    private fun gameWindow() {
        games()
        rule.onNode(hasText("Megabonk") and hasClickAction()).requestFocus()
        step()
        press(Key.Enter)
        step()
        rule.onNode(hasText("None") and hasClickAction()).requestFocus()
        step()
        val area = { rule.onNode(hasScrollAction() and hasAnyDescendant(hasText("None"))) }
        assertTrue("the window should need scrolling", area().axis.maxValue() > 0f)
        var atEnd = false
        repeat(40) {
            rule.onNode(isDialog()).performKeyInput { pressKey(Key.DirectionDown) }
            step()
            atEnd = atEnd || area().axis.value() >= area().axis.maxValue() - 1f
            if (focusedOn("Save") || focusedOn("Cancel") || focusedOn("Remove")) {
                assertTrue("the end of the window should be on screen before its buttons take focus", atEnd)
                return
            }
        }
        throw AssertionError("D-pad down should reach the window's buttons")
    }

    @Test fun gameWindowPortal() = gameWindow()

    @Test @Config(qualifiers = NOVA) fun gameWindowNova() = gameWindow()

    // ── The Games search field ─────────────────────────────────────────────────────────────────────────────

    private val search get() = rule.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.EditableText))

    private fun games() {
        ShotScreens.installFakeGames()
        show { ShotScreens.Games(AppSettings(themeId = PulseThemeId.RONIN)) }
        repeat(6) {
            Thread.sleep(150)
            step(200)
        }
    }

    /** True while the field takes typing (which is what opens the on-screen keyboard). */
    private fun typing() = search.fetchSemanticsNode().config.getOrNull(SemanticsProperties.IsEditable) == true

    private fun theFieldIsPassedOver() {
        games()
        search.requestFocus()
        step()
        search.assertIsFocused()
        assertFalse("focus alone must not open the keyboard", typing())
        press(Key.DirectionDown)
        assertFalse("down must leave the search field", search.fetchSemanticsNode().config[SemanticsProperties.Focused])
        press(Key.DirectionUp)
        search.assertIsFocused()
        assertFalse(typing())
        press(Key.DirectionLeft)
        assertFalse("left must leave the search field", search.fetchSemanticsNode().config[SemanticsProperties.Focused])
    }

    @Test fun searchIsPassedOverPortal() = theFieldIsPassedOver()

    @Test @Config(qualifiers = NOVA) fun searchIsPassedOverNova() = theFieldIsPassedOver()

    @Test fun pressingAOnTheSearchFieldStartsTyping() {
        games()
        search.requestFocus()
        step()
        press(Key.DirectionCenter) // what Android turns the A button into
        search.assertIsFocused()
        assertTrue("A should open the keyboard", typing())
        press(Key.DirectionDown) // the D-pad still leaves it, and typing ends
        assertFalse(search.fetchSemanticsNode().config[SemanticsProperties.Focused])
        assertFalse(typing())
    }

    @Test fun tappingTheSearchFieldStartsTyping() {
        games()
        search.performTouchInput { click() }
        step()
        search.assertIsFocused()
        assertTrue("a tap should open the keyboard", typing())
    }
}
