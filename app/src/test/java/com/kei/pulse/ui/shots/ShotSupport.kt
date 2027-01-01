package com.kei.pulse.ui.shots

import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.onRoot
import com.github.takahirom.roborazzi.captureRoboImage
import com.kei.pulse.ui.theme.BackgroundMotion
import org.junit.Assume
import java.io.File

/**
 * The 2.0 UI screenshot harness. These tests render real Compose screens on the JVM (Robolectric, native
 * graphics) so the redesign can be checked without a device. They only run with `-Ppulse.shots=1`; the normal
 * suite skips them (an Assume, so they report as skipped, never as failures). They fail when a screen no longer matches
 * its saved picture; `-Ppulse.recordShots=1` saves new ones after an intended change.
 */
object ShotSupport {
    fun requireShots() {
        Assume.assumeTrue("screenshot tests run with -Ppulse.shots=1", System.getProperty("pulse.shots") == "1")
        holdStill()
    }

    /** The background moves and is laid out anew every launch; a picture that must match the saved one needs it still. */
    fun holdStill() {
        BackgroundMotion.seed = { 618L }
        BackgroundMotion.millis = { 12_000L }
    }

    fun ComposeContentTestRule.shoot(name: String) {
        val dir = File(System.getProperty("pulse.shotsDir") ?: "build/ui2-shots").apply { mkdirs() }
        onRoot().captureRoboImage(File(dir, "$name.png").path)
    }
}
