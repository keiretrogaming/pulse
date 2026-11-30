package com.kei.pulse.root

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The root-call census (master plan Phase 1.1): PULSE made ~28–30 root calls per second in-game on 2026-11-17 and
 * nothing measured which call site cost what. The census groups every PServer call by the SHAPE of its command and
 * emits one summary line per window, so the overhead cut is ranked by evidence, not by reading code.
 */
class RootCensusTest {

    @Test fun `a generated script is keyed by its file name`() =
        assertEquals(
            "script:fps-probe.sh",
            RootCensus.keyOf("sh /data/user/0/com.kei.pulse/files/root-scripts/fps-probe.sh"),
        )

    @Test fun `digits collapse so one node read is one key`() {
        val a = RootCensus.keyOf("cat '/sys/devices/system/cpu/cpufreq/policy0/scaling_cur_freq' 2>/dev/null")
        val b = RootCensus.keyOf("cat '/sys/devices/system/cpu/cpufreq/policy6/scaling_cur_freq' 2>/dev/null")
        assertEquals(a, b)
        assertTrue(a, a.contains("policy#"))
    }

    @Test fun `written values collapse so a write site is one key`() =
        assertEquals(
            RootCensus.keyOf("chmod 666 /x/scaling_max_freq; echo 1555200 > /x/scaling_max_freq"),
            RootCensus.keyOf("chmod 666 /x/scaling_max_freq; echo 2227200 > /x/scaling_max_freq"),
        )

    @Test fun `a settings put is keyed by table and name, never by value`() {
        val a = RootCensus.keyOf("settings put system joystick_led_light_picker_color '#ffaa00ff,#ff00aaff'")
        val b = RootCensus.keyOf("settings put system joystick_led_light_picker_color '#ff112233,#ff445566'")
        assertEquals("settings put system joystick_led_light_picker_color", a)
        assertEquals(a, b)
    }

    @Test fun `only the first line counts and whitespace collapses`() =
        assertEquals("cat /a", RootCensus.keyOf("  cat   /a\necho second"))

    @Test fun `keys are bounded in length`() =
        assertTrue(RootCensus.keyOf("x".repeat(500)).length <= RootCensus.KEY_MAX)

    @Test fun `nothing is emitted inside the window`() {
        val c = RootCensus(windowMs = 60_000)
        assertNull(c.record("cat /a", 1_000_000, ok = true, nowMs = 0))
        assertNull(c.record("cat /a", 1_000_000, ok = true, nowMs = 59_999))
    }

    @Test fun `crossing the window emits totals ranked by calls, then resets`() {
        val c = RootCensus(windowMs = 60_000)
        c.record("cat /a", 2_000_000, ok = true, nowMs = 0)
        c.record("cat /b", 1_000_000, ok = true, nowMs = 10)
        c.record("cat /b", 1_000_000, ok = false, nowMs = 20)
        val line = c.record("cat /b", 1_000_000, ok = true, nowMs = 60_000)
        assertNotNull(line)
        line!!
        assertTrue(line, line.startsWith("census 60s calls=4 rate=0.1/s ms=5 fail=1 |"))
        // cat /b (3 calls) ranks above cat /a (1 call)
        assertTrue(line, line.indexOf("cat /b") < line.indexOf("cat /a"))
        assertTrue(line, line.contains("cat /b c=3 ms=3 f=1"))
        // the next window starts empty
        assertNull(c.record("cat /a", 1_000_000, ok = true, nowMs = 60_001))
        val next = c.record("cat /a", 1_000_000, ok = true, nowMs = 120_000)
        assertTrue(next!!, next.startsWith("census 60s calls=2 "))
    }

    @Test fun `only the top N keys are listed`() {
        val c = RootCensus(windowMs = 1_000, topN = 2)
        c.record("cat /a", 0, ok = true, nowMs = 0)
        repeat(2) { c.record("cat /b", 0, ok = true, nowMs = 1) }
        repeat(3) { c.record("cat /c", 0, ok = true, nowMs = 2) }
        val line = c.record("cat /c", 0, ok = true, nowMs = 1_000)!!
        assertTrue(line, line.contains("cat /c") && line.contains("cat /b"))
        assertTrue(line, !line.contains("cat /a"))
    }

    @Test fun `distinct keys are capped so a runaway command shape cannot grow the map`() {
        val c = RootCensus(windowMs = 1_000_000, maxKeys = 3)
        for (i in 0 until 10) c.record("cat /n$i/x${"y".repeat(i)}", 0, ok = true, nowMs = 0)
        val line = c.record("cat /z", 0, ok = true, nowMs = 1_000_000)!!
        assertTrue(line, line.contains(RootCensus.OTHER_KEY))
    }
}
