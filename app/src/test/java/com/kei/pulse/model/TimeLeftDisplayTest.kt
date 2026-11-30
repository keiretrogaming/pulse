package com.kei.pulse.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TimeLeftDisplayTest {

    @Test
    fun theFirstSamplesAreAPlainMean() {
        var s: TimeLeftDisplay.Smoothed? = null
        s = TimeLeftDisplay.smooth(s, 3f, 1.5f)
        assertEquals(3f, s.watts, 1e-4f)
        s = TimeLeftDisplay.smooth(s, 9f, 1.5f)
        assertEquals(6f, s.watts, 1e-4f)
        s = TimeLeftDisplay.smooth(s, 6f, 1.5f)
        assertEquals(6f, s.watts, 1e-4f)
    }

    @Test
    fun laterSamplesMoveTheAverageSlowly() {
        var s: TimeLeftDisplay.Smoothed? = null
        repeat(200) { s = TimeLeftDisplay.smooth(s, 4f, 1.5f) }
        // One 12 W spike after the warm-up moves a minute-long average by well under a watt.
        val after = TimeLeftDisplay.smooth(s, 12f, 1.5f)
        assertTrue("moved ${after.watts - 4f} W", after.watts - 4f < 0.5f)
    }

    // The first readings after PULSE opens are few and spiky: the rail read 7 h 50 m, 6 h 50 m, 6 h 10 m within
    // four seconds of a restart (Odin 3, 2026-11-25). No time-left until about twelve seconds of readings exist.
    @Test
    fun noTimeLeftUntilEnoughReadings() {
        var s: TimeLeftDisplay.Smoothed? = null
        assertTrue(!TimeLeftDisplay.ready(s))
        repeat(TimeLeftDisplay.MIN_SAMPLES - 1) { s = TimeLeftDisplay.smooth(s, 5f, 1.5f) }
        assertTrue(!TimeLeftDisplay.ready(s))
        s = TimeLeftDisplay.smooth(s, 5f, 1.5f)
        assertTrue(TimeLeftDisplay.ready(s))
        assertTrue("about twelve seconds at the 1.5 s poll", TimeLeftDisplay.MIN_SAMPLES * 1.5f in 10f..15f)
    }

    // Steps grow with the time, like a phone's: at 12 hours a 1 % wobble in the draw is 7 minutes, so 10-minute
    // steps flicked 12 h 10 m / 12 h 00 m / 11 h 50 m (DroidDeck's launcher at ~2 W on the Odin 3, 2026-11-25).
    @Test
    fun stepsGrowWithTheTime() {
        assertEquals(3, TimeLeftDisplay.rounded(3))
        assertEquals(45, TimeLeftDisplay.rounded(47))
        assertEquals(60, TimeLeftDisplay.rounded(58))
        assertEquals(130, TimeLeftDisplay.rounded(132))
        assertEquals(195, TimeLeftDisplay.rounded(197))
        assertEquals(540, TimeLeftDisplay.rounded(532))
        assertEquals(720, TimeLeftDisplay.rounded(731))
        assertEquals(780, TimeLeftDisplay.rounded(762))
    }

    @Test
    fun theShownValueHoldsUntilTheEstimateMovesMostOfAStep() {
        assertEquals(130, TimeLeftDisplay.shown(null, 132))
        assertEquals(130, TimeLeftDisplay.shown(130, 136))
        assertEquals(130, TimeLeftDisplay.shown(130, 124))
        assertEquals(140, TimeLeftDisplay.shown(130, 138))
        assertEquals(110, TimeLeftDisplay.shown(130, 112))
        // At 12 hours the step is an hour: 11 h 50 m .. 12 h 40 m all keep showing 12 h.
        assertEquals(720, TimeLeftDisplay.shown(720, 710))
        assertEquals(720, TimeLeftDisplay.shown(720, 760))
        assertNull(TimeLeftDisplay.shown(130, null))
    }

    // The Odin 3 on 2026-11-25: scrolling PULSE swung the draw between about 3 and 9 W, and the rail read
    // 8 h 52 m -> 7 h 17 m -> 5 h 58 m -> 6 h 22 m within ten seconds. Same swings, 1.5 s apart: after a short
    // warm-up the shown value must not move by more than one step over a minute.
    @Test
    fun scrollingSwingsDoNotMoveTheShownTime() {
        val capacityWh = 30f
        val percent = 89
        var s: TimeLeftDisplay.Smoothed? = null
        var shown: Int? = null
        val seen = mutableListOf<Int>()
        val swings = listOf(3f, 9f, 4f, 8f, 3.5f, 6f, 9f, 3f)
        for (i in 0 until 80) {
            s = TimeLeftDisplay.smooth(s, swings[i % swings.size], 1.5f)
            val raw = (capacityWh * percent / 100f / s!!.watts * 60f).toInt()
            shown = TimeLeftDisplay.shown(shown, raw)
            if (i >= 20) seen += shown!!
        }
        assertTrue("shown time changed more than once: ${seen.distinct()}", seen.distinct().size <= 2)
    }
}
