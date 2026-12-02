package com.kei.pulse.ui.shots

import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.test.platform.app.InstrumentationRegistry
import com.kei.pulse.model.AppSettings
import com.kei.pulse.model.AutoTdpBias
import com.kei.pulse.model.PowerTier
import com.kei.pulse.model.PulseThemeId
import com.kei.pulse.model.TilePlan
import com.kei.pulse.ui.shots.ShotSupport.shoot
import com.kei.pulse.ui.theme.PulseTheme
import com.kei.pulse.ui.v2.AdaptiveUiScale
import com.kei.pulse.ui.v2.TilePanel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The panel the Quick Settings tile opens: every mode and the frame target in one screen, with a controller or by
 * touch, and nothing cut off (the old one's Cancel and Apply buttons were below the bottom edge on the Portal).
 */
@OptIn(ExperimentalTestApi::class, androidx.compose.ui.ExperimentalComposeUiApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = TilePanelTest.PORTAL)
class TilePanelTest {
    @get:Rule val rule = createComposeRule()

    companion object {
        const val PORTAL = "w832dp-h420dp-land-xhdpi"
        const val NOVA = "w640dp-h480dp-land-xhdpi"
        const val PORTRAIT = "w420dp-h832dp-port-xhdpi"
    }

    private val modes = mutableListOf<TilePlan.Mode>()
    private val targets = mutableListOf<Int>()
    private val biases = mutableListOf<AutoTdpBias>()
    private var opened = 0
    private var dismissed = 0
    private var live by mutableStateOf<TilePlan.Mode?>(null)
    private var note by mutableStateOf<String?>(null)

    private fun show(
        autoTdp: Boolean = true,
        tier: PowerTier = PowerTier.CUSTOM,
        theme: PulseThemeId = PulseThemeId.ADASTRA,
        controller: Boolean = true,
        fps: Int = 60,
        wattCaps: Boolean = true,
    ) {
        InstrumentationRegistry.getInstrumentation().setInTouchMode(!controller)
        rule.mainClock.autoAdvance = false
        val settings = AppSettings(themeId = theme, autoTdpDefaultEnabled = autoTdp, activeTierLabel = tier.label, autoTdpFpsTarget = fps)
        rule.setContent {
            val inputMode = LocalInputModeManager.current
            if (controller) LaunchedEffect(Unit) { inputMode.requestInputMode(InputMode.Keyboard) }
            PulseTheme(settings = settings) {
                AdaptiveUiScale {
                    TilePanel(
                        mode = live ?: TilePlan.current(settings),
                        fpsTarget = settings.autoTdpFpsTarget,
                        fpsOptions = listOf(30, 40, 60, 120),
                        bias = settings.autoTdpBias,
                        showWattCaps = wattCaps,
                        note = note,
                        onMode = { modes += it },
                        onFpsTarget = { targets += it },
                        onBias = { biases += it },
                        onOpenApp = { opened++ },
                        onDismiss = { dismissed++ },
                    )
                }
            }
        }
        rule.mainClock.advanceTimeBy(1_500)
    }

    private fun press(key: Key, times: Int = 1) = repeat(times) {
        rule.onRoot().performKeyInput { pressKey(key) }
        rule.mainClock.advanceTimeBy(700)
    }

    private fun change(block: () -> Unit) {
        rule.runOnUiThread {
            block()
            Snapshot.sendApplyNotifications()
        }
        rule.mainClock.advanceTimeBy(700)
    }

    private fun modeTile(text: String) = rule.onNode(hasTestTag("mode-tile") and hasText(text))

    private fun control(text: String) = rule.onNode(hasText(text) and hasClickAction())

    private fun fits() {
        val root = rule.onRoot().fetchSemanticsNode().size
        listOf("AutoTDP", "Custom", "Power Saving", "Open PULSE", "120", "Efficient", "Smooth").forEach { name ->
            val n = control(name).fetchSemanticsNode()
            val bottom = n.positionInRoot.y + n.size.height
            assertTrue("$name is cut off: bottom $bottom of ${root.height}", bottom <= root.height && n.positionInRoot.y >= 0)
            assertTrue("$name is off the side", n.positionInRoot.x >= 0 && n.positionInRoot.x + n.size.width <= root.width)
        }
    }

    @Test fun fitsThePortal() { show(); fits() }

    @Test @Config(qualifiers = NOVA) fun fitsTheNova() { show(theme = PulseThemeId.RONIN, wattCaps = false); fits() }

    @Test @Config(qualifiers = NOVA) fun fitsTheNovaInTheWidestTheme() { show(theme = PulseThemeId.CYBERPUNK, wattCaps = false); fits() }

    @Test fun fitsThePortalInEclipse() { show(theme = PulseThemeId.ECLIPSE); fits() }

    @Test @Config(qualifiers = NOVA) fun fitsTheNovaInEclipse() { show(theme = PulseThemeId.ECLIPSE, wattCaps = false); fits() }

    @Test @Config(qualifiers = PORTRAIT) fun fitsAPortraitScreen() { show(theme = PulseThemeId.SIGNAL); fits() }

    @Test
    fun theCurrentModeIsTheSelectedOne() {
        show(autoTdp = false, tier = PowerTier.BALANCED)
        modeTile("Balanced").assertIsSelected()
    }

    @Test
    fun aControllerStartsOnTheModesAndPicksOne() {
        show()
        control("AutoTDP").assertIsFocused()
        press(Key.DirectionRight, 2)
        modeTile("Balanced").assertIsFocused()
        press(Key.DirectionCenter)
        assertEquals(listOf(TilePlan.Mode.BALANCED), modes)
    }

    @Test
    fun aControllerReachesTheTargetTheBiasAndTheApp() {
        show()
        press(Key.DirectionDown)
        press(Key.DirectionCenter)
        assertEquals("down from the modes lands on the frame target", 1, targets.size)
        press(Key.DirectionRight, 4)
        press(Key.DirectionCenter)
        assertEquals("right of the target is the bias", 1, biases.size)
        press(Key.DirectionUp, 2)
        press(Key.DirectionCenter)
        assertEquals("up past the modes is the app", 1, opened)
    }

    @Test
    fun aTierHasNoTargetOrBias() {
        show(autoTdp = false, tier = PowerTier.CUSTOM)
        assertTrue(rule.onAllNodes(hasText("120")).fetchSemanticsNodes().isEmpty())
        assertTrue(rule.onAllNodes(hasText("Efficient")).fetchSemanticsNodes().isEmpty())
        press(Key.DirectionUp)
        press(Key.DirectionCenter)
        assertEquals(1, opened)
    }

    @Test
    fun aPickIsConfirmedInThePanelWithoutMovingAnything() {
        show()
        val before = modeTop()
        change { note = "Balanced is on" }
        assertEquals(1, rule.onAllNodes(hasText("Balanced is on")).fetchSemanticsNodes().size)
        assertEquals(before, modeTop(), 1f)
    }

    @Test
    @Config(qualifiers = PORTRAIT)
    fun theLongestNoteLeavesTheAppButtonAloneOnAPortraitScreen() {
        show(theme = PulseThemeId.CYBERPUNK)
        val before = control("Open PULSE").fetchSemanticsNode().size
        change { note = "Power Saving is set. This game keeps its own profile." }
        assertEquals(1, rule.onAllNodes(hasText("keeps its own profile", substring = true)).fetchSemanticsNodes().size)
        assertEquals(before, control("Open PULSE").fetchSemanticsNode().size)
        fits()
    }

    @Test
    fun theModesStayWhereTheyAreWhenAutoTdpsOwnRowGoes() {
        show()
        val before = modeTop()
        change { live = TilePlan.Mode.MAX }
        assertTrue("the AutoTDP row should be gone", rule.onAllNodes(hasText("120")).fetchSemanticsNodes().isEmpty())
        assertEquals(before, modeTop(), 1f)
    }

    @Test
    @Config(qualifiers = PORTRAIT)
    fun theModesStayWhereTheyAreOnAPortraitScreenToo() {
        show()
        val before = modeTop()
        change { live = TilePlan.Mode.MAX }
        assertTrue("the AutoTDP row should be gone", rule.onAllNodes(hasText("120")).fetchSemanticsNodes().isEmpty())
        assertEquals(before, modeTop(), 1f)
    }

    private fun modeTop() = modeTile("Custom").fetchSemanticsNode().positionInRoot.y

    @Test
    fun everyModeCanBePickedByTouch() {
        show(autoTdp = false, tier = PowerTier.BALANCED, controller = false)
        listOf("AutoTDP", "AAA / Max", "Power Saving", "Custom").forEach { name ->
            rule.onAllNodes(hasClickAction()).fetchSemanticsNodes()
            rule.onNode(hasText(name.replace(" / ", " / ")).or(hasText(name)) and hasClickAction()).performClick()
            rule.mainClock.advanceTimeBy(300)
        }
        assertEquals(listOf(TilePlan.Mode.AUTO_TDP, TilePlan.Mode.MAX, TilePlan.Mode.POWER_SAVING, TilePlan.Mode.CUSTOM), modes)
    }

    @Test
    fun theModeThatIsOnIsNotSetAgainButATierCanBe() {
        show(controller = false)
        control("AutoTDP").performClick()
        rule.mainClock.advanceTimeBy(300)
        assertTrue(modes.isEmpty())
    }

    @Test
    fun aTargetIsPickedByTouch() {
        show(controller = false)
        control("40").performClick()
        rule.mainClock.advanceTimeBy(300)
        assertEquals(listOf(40), targets)
    }

    @Test
    fun aBiasIsPickedByTouch() {
        show(controller = false)
        rule.onNode(hasText("Smooth") and hasClickAction()).performClick()
        rule.mainClock.advanceTimeBy(300)
        assertEquals(listOf(AutoTdpBias.SMOOTH), biases)
    }

    @Test
    fun aTapOutsideClosesItAndOneInsideDoesNot() {
        show(controller = false)
        rule.onNode(hasText("PULSE")).performTouchInput { click() }
        rule.mainClock.advanceTimeBy(300)
        assertEquals(0, dismissed)
        rule.onRoot().performTouchInput { click(Offset(width / 2f, 4f)) }
        rule.mainClock.advanceTimeBy(300)
        assertEquals(1, dismissed)
    }

    private fun shot(theme: PulseThemeId, autoTdp: Boolean = true) {
        ShotSupport.requireShots()
        show(theme = theme, autoTdp = autoTdp, tier = PowerTier.BALANCED)
        rule.shoot("tile_panel_${theme.name.lowercase()}${if (autoTdp) "" else "_tier"}")
    }

    @Test fun shotSignal() = shot(PulseThemeId.SIGNAL)
    @Test fun shotCrimson() = shot(PulseThemeId.CRIMSON)
    @Test fun shotCyberpunk() = shot(PulseThemeId.CYBERPUNK)
    @Test fun shotRonin() = shot(PulseThemeId.RONIN)
    @Test fun shotAdAstra() = shot(PulseThemeId.ADASTRA)
    @Test fun shotEclipse() = shot(PulseThemeId.ECLIPSE)
    @Test fun shotAdAstraTier() = shot(PulseThemeId.ADASTRA, autoTdp = false)
    @Test @Config(qualifiers = NOVA) fun shotNova() {
        ShotSupport.requireShots()
        show(theme = PulseThemeId.RONIN, wattCaps = false)
        rule.shoot("tile_panel_nova")
    }
}
