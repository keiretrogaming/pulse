package com.kei.pulse.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * GitHub #41: the render scale chip said "Native" after a restart whatever the screen really ran at, because the scale only
 * lived in memory. PULSE now reads it from Android. PULSE's root calls return the FIRST output line only, and `wm size`
 * prints a changed size on the second — so the read must arrive as one line.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RenderScaleReadTest {
    // What PServer hands back: the first line of the command's output.
    private fun device(size: String, density: String = "Physical density: 369") = { cmd: String ->
        val out = when {
            cmd.startsWith("wm size") -> size
            cmd.startsWith("wm density") -> density
            else -> ""
        }
        Result.success((if ("tr '\\n' ' '" in cmd) out.replace("\n", " ") else out).lineSequence().first())
    }

    @Test fun `a 75 percent screen reads as 75, not Native`() {
        val c = DisplayController(device("Physical size: 1080x1920\nOverride size: 810x1440"))
        assertEquals(75, c.readScale())
    }

    @Test fun `an unchanged screen reads as native`() {
        assertEquals(100, DisplayController(device("Physical size: 1080x1920")).readScale())
    }

    @Test fun `every scale PULSE offers reads back as itself`() {
        val native = DisplayController.DisplaySpec(1080, 1920, 369)
        for (pct in DisplayController.SCALES.filter { it < 100 }) {
            var sent = ""
            DisplayController { cmd -> sent = cmd; Result.success("") }.applyScale(native, pct)
            val size = Regex("wm size (\\d+x\\d+)").find(sent)!!.groupValues[1]
            val back = DisplayController(device("Physical size: 1080x1920\nOverride size: $size")).readScale()
            assertEquals("scale $pct sent as $size", pct, back)
        }
    }

    @Test fun `no answer is unknown, never native`() {
        assertNull(DisplayController { Result.success(null) }.readScale())
        assertNull(DisplayController { Result.success("") }.readScale())
        assertNull(DisplayController { Result.failure(IllegalStateException("down")) }.readScale())
    }

    @Test fun `the native size is still the panel's own under a changed scale`() {
        val c = DisplayController(device("Physical size: 1080x1920\nOverride size: 810x1440"))
        assertEquals(DisplayController.DisplaySpec(1080, 1920, 369), c.readNative())
    }

    private val panel = DisplayController.DisplaySpec(1080, 1920, 369)

    @Test fun `a failed root call reports failure`() {
        val c = DisplayController { Result.failure(IllegalStateException("root channel down")) }
        assertTrue(!c.applyScale(panel, 75))
        assertTrue(!c.reset())
    }

    // `wm size` prints nothing when it worked. PServer hands that back as "", AYANEO's helper as null — and PULSE said
    // "The render scale didn't change" there after changing it.
    @Test fun `a change that prints nothing worked, on every root helper`() {
        for (silent in listOf("", null)) {
            val c = DisplayController { Result.success(silent) }
            assertTrue("reply=$silent", c.applyScale(panel, 75))
            assertTrue("reply=$silent", c.reset())
        }
    }
}
