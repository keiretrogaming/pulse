package com.kei.pulse.model

import com.kei.pulse.model.AyaneoLightPlan.KEY_BRIGHT
import com.kei.pulse.model.AyaneoLightPlan.KEY_COLOR
import com.kei.pulse.model.AyaneoLightPlan.KEY_MODE
import com.kei.pulse.model.AyaneoLightPlan.KEY_OPEN
import com.kei.pulse.model.AyaneoLightPlan.State
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AyaneoLightPlanTest {
    private fun put(k: String, v: String) = "settings put system $k '$v'"

    @Test
    fun `the four values read back in one line and parse, absent keys included`() {
        assertEquals(
            "echo \"\$(settings get system $KEY_OPEN)|\$(settings get system $KEY_MODE)|" +
                "\$(settings get system $KEY_COLOR)|\$(settings get system $KEY_BRIGHT)\"",
            AyaneoLightPlan.READ_COMMAND,
        )
        assertEquals(State("false", "0", "255,0,0", "98"), State.parse("false|0|255,0,0|98"))
        assertEquals(State(null, "0", null, "98"), State.parse("null|0||98"))
        assertNull(State.parse("garbage"))
        assertNull(State.parse(null))
        assertEquals("false|0|255,0,0|98", State("false", "0", "255,0,0", "98").serialize())
    }

    @Test
    fun `values use AYANEO's formats`() {
        assertEquals("0,128,255", AyaneoLightPlan.colorValue(0, 128, 255))
        assertEquals("255,0,0", AyaneoLightPlan.colorValue(300, -5, 0))
        assertEquals("20", AyaneoLightPlan.brightValue(0.2f))
        assertEquals("100", AyaneoLightPlan.brightValue(1f))
        assertEquals("a lit mode is never brightness 0", "1", AyaneoLightPlan.brightValue(0f))
    }

    @Test
    fun `showing a color writes mode, color and brightness first and switches on LAST`() {
        val want = AyaneoLightPlan.lit(0, 0, 255, 0.2f)
        assertEquals(
            listOf(put(KEY_MODE, "0"), put(KEY_COLOR, "0,0,255"), put(KEY_BRIGHT, "20"), put(KEY_OPEN, "true")),
            AyaneoLightPlan.showWrites(State("false", "3", "255,0,0", "98"), want),
        )
        // unknown current state: everything, still on last
        assertEquals(put(KEY_OPEN, "true"), AyaneoLightPlan.showWrites(null, want).last())
    }

    @Test
    fun `only what changed is written - an unchanged lit state writes nothing`() {
        val want = AyaneoLightPlan.lit(0, 255, 0, 0.2f)
        assertTrue(AyaneoLightPlan.showWrites(want, want).isEmpty())
        assertEquals(
            listOf(put(KEY_COLOR, "255,190,0")),
            AyaneoLightPlan.showWrites(want, AyaneoLightPlan.lit(255, 190, 0, 0.2f)),
        )
    }

    @Test
    fun `handing back an OFF original only switches off - no color or brightness write, so no flash`() {
        // Any mode/color/brightness write makes AYANEO switch the lights ON (measured 2026-11-27: a brightness-only write
        // while off flipped is_open to true), so restoring the old color first flashed it for ~1.5 s (user: "the color goes
        // red for a second then off"). User choice: no flash; AYANEO's own menu keeps PULSE's last color.
        val original = State("false", "0", "255,0,0", "98")
        val current = AyaneoLightPlan.lit(0, 0, 255, 0.2f)
        val (first, second) = AyaneoLightPlan.restoreWrites(current, original)
        assertTrue(first.isEmpty())
        assertEquals(listOf(put(KEY_OPEN, "false")), second)
    }

    @Test
    fun `an OFF original with the lights already off writes nothing`() {
        val (first, second) = AyaneoLightPlan.restoreWrites(
            State("false", "0", "0,0,255", "20"), State("false", "0", "255,0,0", "98"),
        )
        assertTrue(first.isEmpty())
        assertTrue(second.isEmpty())
    }

    @Test
    fun `an absent on-switch counts as off - only the switch is written`() {
        val (first, second) = AyaneoLightPlan.restoreWrites(AyaneoLightPlan.lit(1, 2, 3, 1f), State(null, "0", "255,0,0", "98"))
        assertTrue(first.isEmpty())
        assertEquals(listOf(put(KEY_OPEN, "false")), second)
    }

    @Test
    fun `handing back an ON original leaves the lights on`() {
        val original = State("true", "3", "0,255,0", "60")
        val (first, second) = AyaneoLightPlan.restoreWrites(AyaneoLightPlan.lit(1, 2, 3, 1f), original)
        assertEquals(listOf(put(KEY_MODE, "3"), put(KEY_COLOR, "0,255,0"), put(KEY_BRIGHT, "60")), first)
        assertEquals(listOf(put(KEY_OPEN, "true")), second)
    }

    @Test
    fun `a small color drift waits, a real change or a mode-brightness change does not`() {
        val shown = AyaneoLightPlan.lit(51, 92, 204, 0.2f)
        assertTrue(AyaneoLightPlan.isSmallDrift(shown, AyaneoLightPlan.lit(38, 89, 216, 0.2f)))
        // the device log's 1 °C Heat wobble (51,92,204 <-> 114,107,140 is ~5 °C) - a real step still goes through
        assertEquals(false, AyaneoLightPlan.isSmallDrift(shown, AyaneoLightPlan.lit(114, 107, 140, 0.2f)))
        // one degree of Heat ramp (~13 per channel) stays put
        assertTrue(AyaneoLightPlan.isSmallDrift(shown, AyaneoLightPlan.lit(64, 95, 191, 0.2f)))
        assertEquals(false, AyaneoLightPlan.isSmallDrift(shown, AyaneoLightPlan.lit(51, 92, 204, 1f)))
        assertEquals(false, AyaneoLightPlan.isSmallDrift(null, shown))
    }

    @Test
    fun `nothing to hand back writes nothing`() {
        val s = State("false", "0", "255,0,0", "98")
        val (first, second) = AyaneoLightPlan.restoreWrites(s, s)
        assertTrue(first.isEmpty())
        assertTrue(second.isEmpty())
    }
}
