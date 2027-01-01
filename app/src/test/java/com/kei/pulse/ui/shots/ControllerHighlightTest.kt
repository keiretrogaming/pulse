package com.kei.pulse.ui.shots

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.requestFocus
import com.kei.pulse.model.AppSettings
import com.kei.pulse.model.PowerTier
import com.kei.pulse.model.PulseThemeId
import com.kei.pulse.ui.theme.pulseStyleFor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.abs

/**
 * With a controller you must see where you are. In Custom the floor, governor and refresh buttons were only tinted a shade and
 * the CPU / GPU sliders showed nothing at all (2026-12-26 review). Every control of the page draws the theme's focus ring.
 */
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w960dp-h2600dp-xhdpi") // tall enough to draw the whole page
class ControllerHighlightTest {
    @get:Rule val rule = createComposeRule()

    private val control = SemanticsMatcher("a control in use") { n ->
        SemanticsProperties.Disabled !in n.config &&
            (SemanticsActions.OnClick in n.config || SemanticsActions.SetProgress in n.config)
    }

    private fun name(n: SemanticsNode): String {
        val own = n.config.getOrNull(SemanticsProperties.Text)?.joinToString { it.text }
            ?: n.config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString()
        return own ?: if (SemanticsActions.SetProgress in n.config) "a slider" else "an unnamed control"
    }

    @Test fun `every control in Custom shows the controller's highlight`() {
        rule.mainClock.autoAdvance = false
        val ring = pulseStyleFor(PulseThemeId.SIGNAL).accentBright
        rule.setContent {
            val inputMode = LocalInputModeManager.current
            LaunchedEffect(Unit) { inputMode.requestInputMode(InputMode.Keyboard) }
            ShotScreens.Tune(AppSettings(themeId = PulseThemeId.SIGNAL), autoTdp = false, tier = PowerTier.CUSTOM)
        }
        rule.mainClock.advanceTimeBy(1_500)
        val controls = rule.onAllNodes(control)
        val count = controls.fetchSemanticsNodes().size
        assertTrue("found only $count controls", count > 25)
        val bare = (0 until count).mapNotNull { i ->
            controls[i].requestFocus()
            rule.mainClock.advanceTimeBy(300)
            val node = controls[i].fetchSemanticsNode()
            if (ringAround(node, ring)) null else "${name(node)} at ${node.positionInRoot}"
        }
        assertEquals("controls without a highlight", emptyList<String>(), bare)
    }

    /** The ring's bright line above or below the control, up to 40 px out (a slider's ring is taller than its own box). */
    private fun ringAround(node: SemanticsNode, ring: Color): Boolean {
        val view = (rule.onNode(isRoot()).fetchSemanticsNode().root as ViewRootForTest).view
        val px = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888).also { view.draw(Canvas(it)) }
        val box = node.boundsInRoot
        val x = box.center.x.toInt().coerceIn(0, px.width - 1)
        fun near(c: Color) = abs(c.red - ring.red) + abs(c.green - ring.green) + abs(c.blue - ring.blue) < 0.12f
        val above = (box.top.toInt() - 40) until box.top.toInt()
        val below = (box.bottom.toInt() + 1)..(box.bottom.toInt() + 40)
        return (above + below).any { y -> y in 0 until px.height && near(Color(px.getPixel(x, y))) }
    }
}
