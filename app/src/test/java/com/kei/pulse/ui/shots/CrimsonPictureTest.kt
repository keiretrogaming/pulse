package com.kei.pulse.ui.shots

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziTaskType
import com.github.takahirom.roborazzi.captureRoboImage
import com.kei.pulse.R
import com.kei.pulse.model.AppSettings
import com.kei.pulse.model.OverlayElement
import com.kei.pulse.model.OverlayPreset
import com.kei.pulse.model.PulseThemeId
import com.kei.pulse.overlay.OverlayBody
import com.kei.pulse.overlay.OverlayConfig
import com.kei.pulse.overlay.crimsonPictureShown
import com.kei.pulse.ui.theme.PulseTheme
import com.kei.pulse.ui.theme.CRIMSON_STAR_R
import com.kei.pulse.ui.theme.CRIMSON_STAR_X
import com.kei.pulse.ui.theme.CRIMSON_STAR_Y
import com.kei.pulse.ui.theme.crimsonTallPicture
import com.kei.pulse.ui.theme.crimsonTallPlacement
import com.kei.pulse.ui.theme.CRIMSON_LOOP_REACH
import com.kei.pulse.ui.theme.CRIMSON_WIDE_R
import com.kei.pulse.ui.theme.CRIMSON_WIDE_X
import com.kei.pulse.ui.theme.crimsonWidePlacement
import com.kei.pulse.ui.v2.heat
import androidx.compose.ui.graphics.luminance
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import kotlin.math.abs

/** Crimson's pictures: where they are drawn, and that they end without a line. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w832dp-h444dp-land-xhdpi")
class CrimsonPictureTest {
    @get:Rule val rule = createComposeRule()

    private fun picture(id: Int): Bitmap =
        BitmapFactory.decodeResource(ApplicationProvider.getApplicationContext<android.content.Context>().resources, id)

    /**
     * The first mock-up faded its picture to solid black on a panel that is a little see-through, which left a line where
     * it stopped (2026-12-01). The pictures fade by their own alpha instead: nothing is left of them at the foot.
     */
    @Test fun overlayPicturesFadeToNothing() {
        for (id in listOf(R.drawable.crimson_head, R.drawable.crimson_qa)) {
            val b = picture(id)
            fun alpha(y: Int) = (0 until b.width step 40).map { b.getPixel(it, y) ushr 24 }.average()
            assertTrue("top", alpha(0) > 250)
            assertTrue("foot ${alpha(b.height - 1)}", alpha(b.height - 1) < 1.0)
            // and gradually: no row differs from the next by more than a few steps
            val rows = (0 until b.height).map { alpha(it) }
            val step = rows.zipWithNext { p, q -> abs(p - q) }.max()
            assertTrue("largest step $step", step < 4.0)
        }
    }

    /** Over a bright game, down the panel's empty left edge: no row stands out from the next. */
    @OptIn(ExperimentalRoborazziApi::class)
    @Test fun noLineUnderTheOverlayPicture() {
        rule.mainClock.autoAdvance = false
        rule.setContent {
            PulseTheme(settings = AppSettings(themeId = PulseThemeId.CRIMSON)) {
                Box(Modifier.fillMaxSize().background(Color(0xFFB0C0D0))) {
                    Box(Modifier.align(Alignment.TopStart)) {
                        OverlayBody(ShotScreens.osdStats(60f, hot = false), OverlayConfig(OverlayPreset.FULL, 100, true, OverlayElement.entries.toSet(), 100, 100))
                    }
                }
            }
        }
        rule.mainClock.advanceTimeBy(500)
        val file = File.createTempFile("crimson", ".png")
        rule.onRoot().captureRoboImage(file.path, roborazziOptions = RoborazziOptions(taskType = RoborazziTaskType.Record))
        val b = BitmapFactory.decodeFile(file.path)
        file.delete()
        // 10 dp inside the panel (its text starts at 16 dp), from the dim ground at the foot of the picture to the cores
        fun row(y: Int) = (26..36).map { val p = b.getPixel(it, y); ((p shr 16) and 255) + ((p shr 8) and 255) + (p and 255) }.average()
        val rows = (236..420).map(::row)
        val step = rows.zipWithNext { p, q -> abs(p - q) }.max()
        assertTrue("largest step between rows: $step", step < 6.0)
    }

    @Test fun pictureNeedsTheBigFrameRate() {
        assertTrue(crimsonPictureShown(OverlayElement.entries.toSet()))
        assertTrue(crimsonPictureShown(setOf(OverlayElement.FPS)))
        assertFalse(crimsonPictureShown(OverlayElement.entries.toSet() - OverlayElement.FPS))
        assertFalse(crimsonPictureShown(emptySet()))
    }

    @Test fun tallPictureOnTheSquarerScreens() {
        assertFalse("Odin, Portal", crimsonTallPicture(832, 444))
        assertFalse("Thor, main screen", crimsonTallPicture(832, 468))
        assertTrue("Nova", crimsonTallPicture(640, 480))
        assertTrue("Thor, second screen", crimsonTallPicture(672, 585))
    }

    /** The squarer screens: the picture covers the whole screen, the star sits low and right of centre, and stays whole. */
    @Test fun tallPictureCoversAndPlacesTheStar() {
        val art = picture(R.drawable.crimson_world_tall)
        for ((w, h) in listOf(1280f to 960f, 1240f to 1080f, 960f to 720f, 1344f to 1170f)) {
            val (left, top, iw, ih) = crimsonTallPlacement(w, h, art.width.toFloat(), art.height.toFloat())
            assertTrue("covers $w x $h", left <= 0f && top <= 0f && left + iw >= w && top + ih >= h)
            val sx = left + CRIMSON_STAR_X * iw
            val sy = top + CRIMSON_STAR_Y * ih
            val r = CRIMSON_STAR_R * iw
            assertTrue("star x ${sx / w} on $w x $h", sx / w in 0.55f..0.70f)
            assertTrue("star y ${sy / h} on $w x $h", sy / h in 0.24f..0.36f)
            assertTrue("star whole across on $w x $h", sx - r > 0f && sx + r < w)
        }
    }

    /**
     * The wide screens: the star stands clear of the profile chip, whose width follows the device's name (measured on
     * the devices, 2026-12-02, in dp at 369 dpi). The Odin 3 keeps the place it had before (about 592 dp).
     */
    @Test fun wideStarClearsTheChip() {
        val art = picture(R.drawable.crimson_world)
        val d = 369f / 160f
        val w = 1920f
        val h = 1080f
        fun star(chipDp: Float?): Pair<FloatArray, Float> {
            val p = crimsonWidePlacement(w, h, art.width.toFloat(), art.height.toFloat(), chipDp?.times(d), 16 * d)
            return p to p[0] + CRIMSON_WIDE_X * p[2]
        }
        for (chip in listOf(483f, 514f, 532f, 557f, null)) {
            val (p, sx) = star(chip)
            val (left, top, iw, ih) = p
            assertTrue("covers ($chip)", left <= 0f && top <= 0f && left + iw >= w && top + ih >= h)
            val loop = sx - 0.66f * CRIMSON_WIDE_R * iw
            if (chip != null) assertTrue("loop at ${loop / d} dp clears the chip at $chip dp", loop >= chip * d)
            if (chip != null && left < 0f && left > w - iw) assertTrue("16 dp of air ($chip)", sx - CRIMSON_LOOP_REACH * CRIMSON_WIDE_R * iw >= (chip + 16f) * d - 1f)
        }
        assertEquals("the Odin 3 keeps its place", 592f, star(483f).second / d, 6f)
        assertEquals("the place before the chip is known", 592f, star(null).second / d, 6f)
    }

    @Test fun heatOnlyGetsBrighter() {
        val l = (0..20).map { heat(it / 20f).luminance() }
        l.zipWithNext { a, b -> assertTrue(b >= a) }
        assertEquals(heat(1f), heat(3f))
        assertEquals(heat(0f), heat(-1f))
    }
}
