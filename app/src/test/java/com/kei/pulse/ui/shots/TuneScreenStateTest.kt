package com.kei.pulse.ui.shots

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.kei.pulse.model.AppSettings
import com.kei.pulse.model.PowerTier
import com.kei.pulse.ui.shots.ShotSupport.shoot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** What Tune shows and reads when PULSE is off, and when its screen is in the background (2026-12-21 review). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w1280dp-h720dp-land-mdpi")
class TuneScreenStateTest {
    @get:Rule val rule = createComposeRule()

    @Before fun still() = ShotSupport.holdStill()

    private fun off(autoTdp: Boolean, onChange: (Boolean) -> Unit = {}) {
        rule.mainClock.autoAdvance = false
        rule.setContent { ShotScreens.Tune(AppSettings(pulseEnabled = false), autoTdp, onPulseEnabledChange = onChange) }
        rule.mainClock.advanceTimeBy(800)
    }

    /** A control's heading. It carries the current value ("CPU GOVERNOR · WALT"), hence the match on its start. */
    private fun row(label: String) = rule.onNode(
        SemanticsMatcher("heading $label") { n ->
            n.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text.startsWith(label, ignoreCase = true) }
        },
    )

    @Test fun `with PULSE off Tune claims nothing and offers no controls`() {
        off(autoTdp = false)
        rule.onNodeWithText("PULSE is off").assertExists()
        for (gone in listOf("Applied", "Fan")) rule.onNodeWithText(gone).assertDoesNotExist()
        for (gone in listOf("CPU governor", "Render scale")) row(gone).assertDoesNotExist()
        if (System.getProperty("pulse.shots") == "1") rule.shoot("tune_pulse_off")
    }

    @Test fun `nor with AutoTDP as the saved mode`() {
        off(autoTdp = true)
        rule.onNodeWithText("PULSE is off").assertExists()
        rule.onNodeWithText("On for every game").assertDoesNotExist()
    }

    // AutoTDP never sets the render scale, so hiding it only left a lowered one with no way back (owner, 2026-12-22).
    @Test @Config(qualifiers = "w960dp-h1400dp-xhdpi") // tall enough to draw the whole page
    fun `with AutoTDP on the render scale stays, the governor and refresh rate it sets itself do not`() {
        rule.mainClock.autoAdvance = false
        rule.setContent { ShotScreens.Tune(AppSettings(), autoTdp = true) }
        rule.mainClock.advanceTimeBy(800)
        row("Render scale").assertExists()
        if (System.getProperty("pulse.shots") == "1") rule.shoot("tune_autotdp_render_scale")
        for (gone in listOf("CPU governor", "Refresh rate")) row(gone).assertDoesNotExist()
    }

    @Test fun `in Custom all three are there`() {
        rule.mainClock.autoAdvance = false
        rule.setContent { ShotScreens.Tune(AppSettings(), autoTdp = false, tier = PowerTier.CUSTOM) }
        rule.mainClock.advanceTimeBy(800)
        for (shown in listOf("Render scale", "CPU governor", "Refresh rate")) row(shown).assertExists()
    }

    @Test fun `it turns on from there`() {
        var asked: Boolean? = null
        off(autoTdp = false) { asked = it }
        rule.onNodeWithText("Turn PULSE on").performClick()
        assertEquals(true, asked)
    }

    @Test fun `the clock readings stop while the screen is in the background`() {
        val owner = object : LifecycleOwner {
            val registry = LifecycleRegistry.createUnsafe(this)
            override val lifecycle: Lifecycle get() = registry
        }
        owner.registry.currentState = Lifecycle.State.RESUMED
        var reads = 0
        rule.mainClock.autoAdvance = false
        rule.setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides owner) {
                ShotScreens.Tune(AppSettings(), autoTdp = true, onRefreshLiveValues = { reads++ })
            }
        }
        rule.mainClock.advanceTimeBy(3_000)
        assertTrue("it reads while shown ($reads)", reads >= 3)
        rule.runOnUiThread { owner.registry.currentState = Lifecycle.State.CREATED } // a game is in front
        rule.mainClock.advanceTimeBy(1_100)
        val then = reads
        rule.mainClock.advanceTimeBy(5_000)
        assertEquals("reads behind a game", then, reads)
        rule.runOnUiThread { owner.registry.currentState = Lifecycle.State.RESUMED }
        rule.mainClock.advanceTimeBy(1_100)
        assertTrue("and starts again on return", reads > then)
    }

    /**
     * The user, 2026-12-26: the governor could be picked under AAA / Max and Power Saving. Each preset sets its own, so the
     * pick fought the preset and was not even saved. It belongs to Custom, like the other manual controls.
     */
    @Test fun `the CPU governor can be picked in Custom only`() {
        val mode = mutableStateOf<PowerTier?>(PowerTier.CUSTOM) // null = AutoTDP
        rule.mainClock.autoAdvance = false
        rule.setContent { ShotScreens.Tune(AppSettings(), autoTdp = mode.value == null, tier = mode.value ?: PowerTier.CUSTOM) }
        fun show(m: PowerTier?) {
            mode.value = m
            rule.mainClock.advanceTimeBy(600)
        }
        show(PowerTier.CUSTOM)
        row("CPU governor").assertExists()
        for (preset in PowerTier.entries - PowerTier.CUSTOM) {
            show(preset)
            row("CPU governor").assertDoesNotExist()
            row("Refresh rate").assertExists()
        }
        show(null)
        row("CPU governor").assertDoesNotExist()
    }
}
