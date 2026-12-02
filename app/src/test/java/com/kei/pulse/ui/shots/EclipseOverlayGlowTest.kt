package com.kei.pulse.ui.shots

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziTaskType
import com.github.takahirom.roborazzi.captureRoboImage
import com.kei.pulse.model.AppSettings
import com.kei.pulse.model.OverlayElement
import com.kei.pulse.model.OverlayPreset
import com.kei.pulse.model.PulseThemeId
import com.kei.pulse.overlay.OverlayBody
import com.kei.pulse.overlay.OverlayConfig
import com.kei.pulse.ui.theme.PulseTheme
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import android.graphics.BitmapFactory

/**
 * Eclipse's star shines past the panel's corner. The overlay's opacity used to cut that light off square (Portal, Nova
 * and Thor, 2026-12-01): an opacity under 100 % draws into a layer exactly as big as what it wraps.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w832dp-h444dp-land-xhdpi")
class EclipseOverlayGlowTest {
    @get:Rule val rule = createComposeRule()

    @Test fun compactLightIsWhole() = lightPastTheEdge(OverlayPreset.COMPACT)

    @Test fun detailedLightIsWhole() = lightPastTheEdge(OverlayPreset.DETAILED)

    @Test fun fullLightIsWhole() = lightPastTheEdge(OverlayPreset.FULL)

    @OptIn(ExperimentalRoborazziApi::class)
    private fun lightPastTheEdge(preset: OverlayPreset) {
        val elements = if (preset == OverlayPreset.COMPACT) preset.elements else OverlayElement.entries.toSet()
        rule.mainClock.autoAdvance = false
        rule.setContent {
            PulseTheme(settings = AppSettings(themeId = PulseThemeId.ECLIPSE)) {
                Box(Modifier.fillMaxSize().background(Color(0xFF202020))) {
                    Box(Modifier.align(Alignment.TopStart)) {
                        OverlayBody(ShotScreens.osdStats(60f, hot = false), OverlayConfig(preset, 80, true, elements, 100, 100))
                    }
                }
            }
        }
        rule.mainClock.advanceTimeBy(1_000)
        val file = File.createTempFile("eclipse_glow", ".png")
        rule.onRoot().captureRoboImage(file.path, roborazziOptions = RoborazziOptions(taskType = RoborazziTaskType.Record))
        val img = BitmapFactory.decodeFile(file.path)
        fun lum(x: Int, y: Int) = (img.getPixel(x, y) shr 16) and 0xFF
        val back = lum(img.width - 4, img.height - 4)
        // The outermost column and row anything is drawn in. Light that fades out barely shows there; light that is cut off
        // ends in a hard step.
        val rows = 0 until 400
        val x = (0 until img.width).first { c -> rows.any { kotlin.math.abs(lum(c, it) - back) > 2 } }
        val y = rows.first { r -> (0 until img.width).any { kotlin.math.abs(lum(it, r) - back) > 2 } }
        val stepX = rows.maxOf { lum(x, it) - back }
        val stepY = (0 until img.width).maxOf { lum(it, y) - back }
        if (System.getenv("GLOW_OUT") != null) file.copyTo(File(System.getenv("GLOW_OUT"), "glow_$preset.png"), overwrite = true)
        file.delete()
        assertTrue("$preset: the light ends in a hard step on the left (column $x, +$stepX)", stepX < 14)
        assertTrue("$preset: the light ends in a hard step at the top (row $y, +$stepY)", stepY < 14)
    }
}
