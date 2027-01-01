package com.kei.pulse.data

import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * A light write that failed (the root channel was busy or down) must be retried, never recorded as done. 2.0.5 recorded
 * the brightness as set even when the write failed, so it never tried again and the lights stayed at the wrong
 * brightness; a failed color write waited for the 8 s re-check (found in the 2026-12-21 reviews).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RgbWriteRetryTest {

    private class FakeRoot(val failFirst: String) {
        val puts = mutableListOf<String>()
        private var failed = false

        fun run(cmd: String): Result<String?> = when {
            cmd.startsWith("settings get system joystick_led_light_picker_color") -> Result.success("#ff19f800,#ff19f800")
            cmd.startsWith("settings get system led_light_brightness_percent") -> Result.success("0.2")
            cmd.startsWith("settings get") -> Result.success("1,1")
            cmd.startsWith("settings put") -> {
                puts += cmd
                if (!failed && failFirst in cmd) {
                    failed = true
                    Result.failure(IllegalStateException("root channel busy"))
                } else {
                    Result.success("")
                }
            }
            else -> Result.success("")
        }
    }

    @Test fun `a failed brightness write is retried on the next update`() {
        val root = FakeRoot(failFirst = "led_light_brightness_percent")
        val rgb = RgbController(root = root::run)
        rgb.setColor(0, 255, 0)
        rgb.setColor(0, 255, 0)
        assertEquals(2, root.puts.count { "led_light_brightness_percent" in it })
    }

    @Test fun `a failed color write is retried on the next update, not 8 s later`() {
        val root = FakeRoot(failFirst = "joystick_led_light_picker_color")
        val rgb = RgbController(root = root::run)
        rgb.setColor(0, 255, 0)
        rgb.setColor(0, 255, 0)
        assertEquals(2, root.puts.count { "joystick_led_light_picker_color" in it })
    }

    @Test fun `a write that worked is not repeated`() {
        val root = FakeRoot(failFirst = "nothing-fails")
        val rgb = RgbController(root = root::run)
        rgb.setColor(0, 255, 0)
        rgb.setColor(0, 255, 0)
        assertEquals(1, root.puts.count { "led_light_brightness_percent" in it })
        assertEquals(1, root.puts.count { "joystick_led_light_picker_color" in it })
    }
}
