package com.kei.pulse.ui.shots

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import com.kei.pulse.ui.v2.fadeBelow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The page fades into the background itself: no dark slab with edges over a picture theme (Ad Astra, 2026-11-29). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class FadeBelowTest {
    @get:Rule val rule = createComposeRule()

    private var more by mutableStateOf(true)

    private lateinit var view: android.view.View

    private fun pixel(fromBottom: Int): Int = rule.runOnIdle {
        val bmp = android.graphics.Bitmap.createBitmap(view.width, view.height, android.graphics.Bitmap.Config.ARGB_8888)
        view.draw(android.graphics.Canvas(bmp))
        val d = view.resources.displayMetrics.density
        bmp.getPixel((50 * d).toInt(), (200 * d).toInt() - 1 - fromBottom)
    }

    /** Drawn on its own, so a faded-out pixel is a see-through one: whatever is behind the page shows there. */
    @Test
    fun thePageItselfFadesOutAndNothingDarkIsLaidOver() {
        rule.setContent {
            view = LocalView.current
            Box(Modifier.size(100.dp, 200.dp).fadeBelow(more)) { Box(Modifier.fillMaxSize().background(Color.Red)) }
        }
        rule.waitForIdle()
        val red = android.graphics.Color.RED
        assertTrue("the foot of the page is see-through", android.graphics.Color.alpha(pixel(0)) < 8)
        val half = pixel(26)
        assertTrue("half-way it is half there", android.graphics.Color.alpha(half) in 40..140)
        assertTrue("in its own colour", android.graphics.Color.red(half) > 245 && android.graphics.Color.green(half) < 10)
        assertEquals("above the fade the page is untouched", red, pixel(60))

        more = false
        rule.waitForIdle()
        assertEquals("at the end nothing fades", red, pixel(0))
    }
}
